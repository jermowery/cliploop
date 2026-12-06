// SPDX-License-Identifier: GPL-3.0-or-later

import { isFormatSupported, resolveSupportedWebmCodec } from '../media/capabilities';
import type { InspectedVideo } from '../media/videoExtractor';
import {
  FORMAT_META,
  type AppState,
  type BrowserCapabilities,
  type ConversionProgress,
  type ConversionResult,
  type ConversionSettings,
  type DiscardConfirmation,
  type OutputFormat,
  type VideoInfo,
} from '../types';
import type { ClipLoopCore } from '../wasm/wasmBridge';

export const TRIM_STEP_MS = 500;
export const MIN_CLIP_MS = 100;

export interface AppDependencies {
  core: ClipLoopCore;
  capabilities: BrowserCapabilities;
  inspectVideo: (file: File) => Promise<InspectedVideo>;
  convertVideo: (params: {
    file: File;
    videoInfo: VideoInfo;
    settings: ConversionSettings;
    estimate: NonNullable<AppState['estimate']>;
    signal: AbortSignal;
    onProgress: (progress: ConversionProgress) => void;
  }) => Promise<ConversionResult>;
  fetchText: (url: string) => Promise<string>;
  downloadResult: (result: ConversionResult) => void;
  shareResult: (result: ConversionResult) => Promise<boolean>;
  createObjectUrl: (blob: Blob) => string;
  revokeObjectUrl: (url: string) => void;
  applySwUpdate?: () => void;
  initialOffline?: boolean;
}

type StateListener = (state: AppState) => void;

function clamp(value: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, value));
}

function sanitizeSettings(settings: ConversionSettings, durationMs: number): ConversionSettings {
  const safeDuration = Math.max(0, Math.round(durationMs));
  const clampedStart = clamp(Math.round(settings.startMs), 0, safeDuration);
  const minEnd =
    safeDuration > MIN_CLIP_MS ? Math.min(safeDuration, clampedStart + MIN_CLIP_MS) : safeDuration;
  const clampedEnd = clamp(Math.round(settings.endMs), minEnd, safeDuration);
  const maxFps = settings.format === 'WEBM' ? 60 : 30;

  return {
    ...settings,
    fps: clamp(Math.round(settings.fps), 1, maxFps),
    maxDimensionPx:
      settings.maxDimensionPx === null
        ? null
        : clamp(Math.round(settings.maxDimensionPx), 64, 4096),
    quality: clamp(Math.round(settings.quality), 1, 100),
    loopCount: Math.max(0, Math.round(settings.loopCount)),
    startMs: clampedStart,
    endMs: clampedEnd,
    // Web Canvas WebP only encodes lossy VP8, so keep losslessWebp false on Web.
    losslessWebp: false,
  };
}

function areSettingsEqual(a: ConversionSettings, b: ConversionSettings): boolean {
  return (
    a.format === b.format &&
    a.fps === b.fps &&
    a.maxDimensionPx === b.maxDimensionPx &&
    a.quality === b.quality &&
    a.loopCount === b.loopCount &&
    a.startMs === b.startMs &&
    a.endMs === b.endMs &&
    a.dither === b.dither &&
    a.webmCodec === b.webmCodec &&
    a.includeAudio === b.includeAudio
  );
}

function isAbortError(error: unknown): boolean {
  return error instanceof DOMException && error.name === 'AbortError';
}

export class AppController {
  private state: AppState;
  private readonly deps: AppDependencies;
  private readonly listeners = new Set<StateListener>();
  private activeAbortController: AbortController | null = null;
  private selectionSequence = 0;

  constructor(deps: AppDependencies) {
    this.deps = deps;
    this.state = {
      stage: 'HOME',
      videoFile: null,
      videoInfo: null,
      previewThumbnailUrl: null,
      settings: null,
      estimate: null,
      progress: null,
      result: null,
      resultObjectUrl: null,
      isSaved: false,
      errorMessage: null,
      snackbarMessage: null,
      showAboutModal: false,
      showLicensesView: false,
      pendingConfirmation: null,
      capabilities: deps.capabilities,
      isOffline: deps.initialOffline ?? false,
      swUpdateAvailable: false,
      gplLicenseText: null,
      apacheLicenseText: null,
      workboxLicenseText: null,
    };
  }

  getState(): AppState {
    return this.state;
  }

  subscribe(listener: StateListener): () => void {
    this.listeners.add(listener);
    return () => {
      this.listeners.delete(listener);
    };
  }

  private setState(updater: (prev: AppState) => AppState): void {
    this.state = updater(this.state);
    for (const listener of this.listeners) {
      listener(this.state);
    }
  }

  private revokeResultUrl(): void {
    if (this.state.resultObjectUrl) {
      this.deps.revokeObjectUrl(this.state.resultObjectUrl);
    }
  }

  setOfflineStatus(isOffline: boolean): void {
    if (this.state.isOffline === isOffline) return;
    this.setState((prev) => ({ ...prev, isOffline }));
  }

  setSwUpdateAvailable(available: boolean): void {
    if (this.state.swUpdateAvailable === available) return;
    this.setState((prev) => ({ ...prev, swUpdateAvailable: available }));
  }

  applySwUpdate(): void {
    if (this.state.stage === 'CONVERTING') return;
    this.deps.applySwUpdate?.();
  }

  dismissError(): void {
    if (this.state.errorMessage === null) return;
    this.setState((prev) => ({ ...prev, errorMessage: null }));
  }

  dismissSnackbar(): void {
    if (this.state.snackbarMessage === null) return;
    this.setState((prev) => ({ ...prev, snackbarMessage: null }));
  }

  async selectVideoFile(file: File): Promise<void> {
    const previousState = this.state;
    const hadPreviousVideo = previousState.videoInfo !== null && previousState.settings !== null;

    this.activeAbortController?.abort();
    this.activeAbortController = null;
    if (!hadPreviousVideo) {
      this.revokeResultUrl();
    }
    const seq = ++this.selectionSequence;

    this.setState((prev) => ({
      ...prev,
      stage: 'LOADING_VIDEO',
      errorMessage: null,
      snackbarMessage: null,
      pendingConfirmation: null,
    }));

    try {
      const inspected = await this.deps.inspectVideo(file);
      if (seq !== this.selectionSequence) return;

      if (hadPreviousVideo) {
        this.revokeResultUrl();
      }

      const defaults = sanitizeSettings(
        this.deps.core.defaultSettings(
          'GIF',
          inspected.videoInfo.durationMs,
          inspected.videoInfo.hasAudio,
        ),
        inspected.videoInfo.durationMs,
      );
      const estimate = this.deps.core.estimateOutput(inspected.videoInfo, defaults);

      this.setState((prev) => ({
        ...prev,
        stage: 'EDITOR',
        videoFile: file,
        videoInfo: inspected.videoInfo,
        previewThumbnailUrl: inspected.previewThumbnailUrl,
        settings: defaults,
        estimate,
        progress: null,
        result: null,
        resultObjectUrl: null,
        isSaved: false,
        errorMessage: null,
        pendingConfirmation: null,
      }));
    } catch (error) {
      if (seq !== this.selectionSequence) return;
      const message =
        error instanceof Error && error.message
          ? error.message
          : 'Unable to read the selected video.';

      if (hadPreviousVideo) {
        // Keep existing Editor/Result video intact if "Change Video" fails.
        this.setState((prev) => ({
          ...prev,
          stage: previousState.result ? 'RESULT' : 'EDITOR',
          videoFile: previousState.videoFile,
          videoInfo: previousState.videoInfo,
          previewThumbnailUrl: previousState.previewThumbnailUrl,
          settings: previousState.settings,
          estimate: previousState.estimate,
          result: previousState.result,
          resultObjectUrl: previousState.resultObjectUrl,
          isSaved: previousState.isSaved,
          errorMessage: message,
          pendingConfirmation: null,
        }));
      } else {
        this.setState((prev) => ({
          ...prev,
          stage: 'HOME',
          videoFile: null,
          videoInfo: null,
          previewThumbnailUrl: null,
          settings: null,
          estimate: null,
          errorMessage: message,
          pendingConfirmation: null,
        }));
      }
    }
  }

  selectFormat(format: OutputFormat): void {
    const { videoInfo, settings, capabilities } = this.state;
    if (!videoInfo) return;
    if (!isFormatSupported(format, capabilities)) {
      this.setState((prev) => ({
        ...prev,
        errorMessage: `${FORMAT_META[format].displayName} encoding is not supported in this browser.`,
      }));
      return;
    }

    const freshDefaults = this.deps.core.defaultSettings(
      format,
      videoInfo.durationMs,
      videoInfo.hasAudio,
    );
    const resolvedCodec = resolveSupportedWebmCodec(freshDefaults.webmCodec, capabilities);
    const merged = sanitizeSettings(
      settings
        ? {
            ...freshDefaults,
            webmCodec: resolvedCodec,
            startMs: settings.startMs,
            endMs: settings.endMs,
            loopCount: settings.loopCount,
          }
        : { ...freshDefaults, webmCodec: resolvedCodec },
      videoInfo.durationMs,
    );
    const estimate = this.deps.core.estimateOutput(videoInfo, merged);
    this.setState((prev) => ({
      ...prev,
      settings: merged,
      estimate,
      errorMessage: null,
    }));
  }

  updateSettings(patch: Partial<ConversionSettings>): void {
    const { videoInfo, settings } = this.state;
    if (!videoInfo || !settings) return;
    const updated = sanitizeSettings({ ...settings, ...patch }, videoInfo.durationMs);
    const estimate = this.deps.core.estimateOutput(videoInfo, updated);
    this.setState((prev) => ({
      ...prev,
      settings: updated,
      estimate,
      errorMessage: null,
    }));
  }

  stepTrim(edge: 'start' | 'end', deltaMs: number): void {
    const { videoInfo, settings } = this.state;
    if (!videoInfo || !settings) return;
    const durationMs = videoInfo.durationMs;
    const minGap = durationMs > MIN_CLIP_MS ? MIN_CLIP_MS : 0;

    if (edge === 'start') {
      const maxStart = Math.max(0, settings.endMs - minGap);
      const nextStart = clamp(settings.startMs + deltaMs, 0, maxStart);
      this.updateSettings({ startMs: nextStart });
    } else {
      const minEnd = Math.min(durationMs, settings.startMs + minGap);
      const nextEnd = clamp(settings.endMs + deltaMs, minEnd, durationMs);
      this.updateSettings({ endMs: nextEnd });
    }
  }

  async startConversion(): Promise<void> {
    const { videoFile, videoInfo, settings, estimate } = this.state;
    if (!videoFile || !videoInfo || !settings || !estimate) return;

    this.activeAbortController?.abort();
    const abortController = new AbortController();
    this.activeAbortController = abortController;
    this.revokeResultUrl();

    this.setState((prev) => ({
      ...prev,
      stage: 'CONVERTING',
      progress: {
        currentFrame: 0,
        totalFrames: estimate.frameCount,
        fraction: 0,
        statusText: 'Preparing frames…',
        estimatedRemainingMs: null,
      },
      result: null,
      resultObjectUrl: null,
      isSaved: false,
      errorMessage: null,
      snackbarMessage: null,
      pendingConfirmation: null,
    }));

    try {
      const result = await this.deps.convertVideo({
        file: videoFile,
        videoInfo,
        settings,
        estimate,
        signal: abortController.signal,
        onProgress: (progress) => {
          if (this.activeAbortController !== abortController) return;
          this.setState((prev) => ({ ...prev, progress }));
        },
      });

      if (this.activeAbortController !== abortController) return;
      this.activeAbortController = null;
      const resultObjectUrl = this.deps.createObjectUrl(result.blob);

      this.setState((prev) => ({
        ...prev,
        stage: 'RESULT',
        result,
        resultObjectUrl,
        progress: null,
        isSaved: false,
        pendingConfirmation: null,
      }));
    } catch (error) {
      if (this.activeAbortController !== abortController) {
        return;
      }
      this.activeAbortController = null;
      const fallbackStage = this.state.videoInfo ? 'EDITOR' : 'HOME';
      if (isAbortError(error)) {
        this.setState((prev) => ({
          ...prev,
          stage: fallbackStage,
          progress: null,
          pendingConfirmation: null,
          snackbarMessage: 'Conversion cancelled.',
        }));
      } else {
        const message =
          error instanceof Error && error.message ? error.message : 'Conversion failed.';
        this.setState((prev) => ({
          ...prev,
          stage: fallbackStage,
          progress: null,
          pendingConfirmation: null,
          errorMessage: message,
        }));
      }
    }
  }

  requestCancelConversion(): void {
    if (this.state.stage !== 'CONVERTING') return;
    this.setState((prev) => ({ ...prev, pendingConfirmation: 'CANCEL_CONVERSION' }));
  }

  saveResult(): void {
    const { result } = this.state;
    if (!result) return;
    this.deps.downloadResult(result);
    this.setState((prev) => ({
      ...prev,
      isSaved: true,
      pendingConfirmation: null,
      snackbarMessage: `Saved ${FORMAT_META[result.format].displayName} (${result.fileName}).`,
    }));
  }

  async shareResult(): Promise<void> {
    const { result } = this.state;
    if (!result) return;
    try {
      const shared = await this.deps.shareResult(result);
      if (!shared) {
        this.setState((prev) => ({
          ...prev,
          snackbarMessage: 'Web Share is unavailable here — use Save to download.',
        }));
      }
    } catch (error) {
      if (!isAbortError(error)) {
        this.setState((prev) => ({
          ...prev,
          snackbarMessage: 'Could not open Web Share — use Save to download.',
        }));
      }
    }
  }

  editSettings(): void {
    if (this.state.stage === 'RESULT' && !this.state.isSaved) {
      this.setState((prev) => ({
        ...prev,
        pendingConfirmation: 'DISCARD_UNSAVED_RESULT_TO_EDITOR',
      }));
      return;
    }
    this.performEditAgain();
  }

  newVideo(): void {
    const { stage, isSaved } = this.state;
    if (stage === 'RESULT' && !isSaved) {
      this.setState((prev) => ({
        ...prev,
        pendingConfirmation: 'DISCARD_UNSAVED_RESULT_TO_HOME',
      }));
      return;
    }
    if (stage === 'EDITOR' && this.hasModifiedEditorSettings()) {
      this.setState((prev) => ({ ...prev, pendingConfirmation: 'LEAVE_EDITOR' }));
      return;
    }
    this.performClearVideo();
  }

  navigateBack(): void {
    const { pendingConfirmation, showLicensesView, showAboutModal, stage } = this.state;
    if (pendingConfirmation) {
      this.dismissConfirmation();
    } else if (showLicensesView) {
      this.closeLicensesView();
    } else if (showAboutModal) {
      this.closeAboutModal();
    } else if (stage === 'RESULT') {
      this.editSettings();
    } else if (stage === 'CONVERTING') {
      this.requestCancelConversion();
    } else if (stage === 'EDITOR' || stage === 'LOADING_VIDEO') {
      this.newVideo();
    }
  }

  confirmDiscard(): void {
    const confirmation: DiscardConfirmation | null = this.state.pendingConfirmation;
    if (!confirmation) return;
    this.setState((prev) => ({ ...prev, pendingConfirmation: null }));

    switch (confirmation) {
      case 'CANCEL_CONVERSION':
        this.activeAbortController?.abort();
        break;
      case 'DISCARD_UNSAVED_RESULT_TO_EDITOR':
        this.performEditAgain();
        break;
      case 'DISCARD_UNSAVED_RESULT_TO_HOME':
      case 'LEAVE_EDITOR':
        this.performClearVideo();
        break;
    }
  }

  dismissConfirmation(): void {
    if (this.state.pendingConfirmation === null) return;
    this.setState((prev) => ({ ...prev, pendingConfirmation: null }));
  }

  openAboutModal(): void {
    this.setState((prev) => ({ ...prev, showAboutModal: true, showLicensesView: false }));
    void this.ensureLicensesLoaded();
  }

  closeAboutModal(): void {
    if (!this.state.showAboutModal) return;
    this.setState((prev) => ({ ...prev, showAboutModal: false }));
  }

  openLicensesView(): void {
    this.setState((prev) => ({ ...prev, showAboutModal: false, showLicensesView: true }));
    void this.ensureLicensesLoaded();
  }

  closeLicensesView(): void {
    if (!this.state.showLicensesView) return;
    this.setState((prev) => ({ ...prev, showLicensesView: false }));
  }

  private performEditAgain(): void {
    this.revokeResultUrl();
    this.setState((prev) => ({
      ...prev,
      stage: 'EDITOR',
      result: null,
      resultObjectUrl: null,
      isSaved: false,
      errorMessage: null,
      pendingConfirmation: null,
    }));
  }

  private performClearVideo(): void {
    this.selectionSequence++;
    this.activeAbortController?.abort();
    this.activeAbortController = null;
    this.revokeResultUrl();
    this.setState((prev) => ({
      ...prev,
      stage: 'HOME',
      videoFile: null,
      videoInfo: null,
      previewThumbnailUrl: null,
      settings: null,
      estimate: null,
      progress: null,
      result: null,
      resultObjectUrl: null,
      isSaved: false,
      errorMessage: null,
      pendingConfirmation: null,
    }));
  }

  private hasModifiedEditorSettings(): boolean {
    const { videoInfo, settings } = this.state;
    if (!videoInfo || !settings) return false;
    const baseline = sanitizeSettings(
      this.deps.core.defaultSettings('GIF', videoInfo.durationMs, videoInfo.hasAudio),
      videoInfo.durationMs,
    );
    return !areSettingsEqual(settings, baseline);
  }

  private async ensureLicensesLoaded(): Promise<void> {
    if (
      this.state.gplLicenseText !== null &&
      this.state.apacheLicenseText !== null &&
      this.state.workboxLicenseText !== null
    ) {
      return;
    }
    const [gpl, apache, workbox] = await Promise.all([
      this.state.gplLicenseText ?? this.deps.fetchText('./licenses/gpl_v3.txt').catch(() => ''),
      this.state.apacheLicenseText ??
        this.deps.fetchText('./licenses/apache_2_0.txt').catch(() => ''),
      this.state.workboxLicenseText ??
        this.deps.fetchText('./licenses/WORKBOX-MIT.txt').catch(() => ''),
    ]);
    this.setState((prev) => ({
      ...prev,
      gplLicenseText: gpl,
      apacheLicenseText: apache,
      workboxLicenseText: workbox,
    }));
  }
}
