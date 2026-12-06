// SPDX-License-Identifier: GPL-3.0-or-later

import { fireEvent, waitFor, within } from '@testing-library/dom';
import { afterEach, describe, expect, it } from 'bun:test';
import type {
  BrowserCapabilities,
  ConversionResult,
  ConversionSettings,
  OutputEstimate,
  OutputFormat,
  VideoInfo,
} from '../types';
import { AppController, type AppDependencies } from '../ui/appController';
import { mountClipLoopApp } from '../ui/renderApp';
import type { ClipLoopCore } from '../wasm/wasmBridge';

function createTestCore(): ClipLoopCore {
  return {
    defaultSettings(
      format: OutputFormat,
      durationMs: number,
      hasAudio: boolean,
    ): ConversionSettings {
      if (format === 'GIF') {
        return {
          format: 'GIF',
          fps: 12,
          maxDimensionPx: 480,
          quality: 80,
          loopCount: 0,
          startMs: 0,
          endMs: durationMs,
          dither: true,
          losslessWebp: false,
          webmCodec: 'VP8',
          includeAudio: false,
        };
      }
      if (format === 'WEBP') {
        return {
          format: 'WEBP',
          fps: 15,
          maxDimensionPx: 720,
          quality: 75,
          loopCount: 0,
          startMs: 0,
          endMs: durationMs,
          dither: true,
          losslessWebp: false,
          webmCodec: 'VP8',
          includeAudio: false,
        };
      }
      return {
        format: 'WEBM',
        fps: 24,
        maxDimensionPx: 1080,
        quality: 75,
        loopCount: 0,
        startMs: 0,
        endMs: durationMs,
        dither: true,
        losslessWebp: false,
        webmCodec: 'VP8',
        includeAudio: hasAudio,
      };
    },

    estimateOutput(video: VideoInfo, settings: ConversionSettings): OutputEstimate {
      const longest = Math.max(video.width, video.height);
      const scale =
        settings.maxDimensionPx && longest > settings.maxDimensionPx
          ? settings.maxDimensionPx / longest
          : 1;
      const width = Math.max(2, Math.floor((video.width * scale) / 2) * 2);
      const height = Math.max(2, Math.floor((video.height * scale) / 2) * 2);
      const durationMs = Math.max(100, settings.endMs - settings.startMs);
      const frameCount = Math.max(1, Math.round((durationMs * settings.fps) / 1000));
      const maxDim = Math.max(width, height);
      const hasPlaybackPerformanceWarning =
        (settings.format === 'GIF' && (maxDim > 480 || settings.fps > 15)) ||
        (settings.format === 'WEBP' &&
          (maxDim > 720 || settings.fps > 20 || settings.quality >= 90)) ||
        (settings.format === 'WEBM' &&
          (maxDim > 1080 || settings.fps > 30 || settings.quality >= 90));

      return {
        width,
        height,
        frameCount,
        durationMs,
        estimatedBytes: frameCount * width * 32,
        hasPlaybackPerformanceWarning,
      };
    },

    computeSampleTimestampsUs: () => new Float64Array([0, 100_000]),
    computeGifFrameDelaysMs: () => new Int32Array([50, 50]),
    computeWebpFrameDurationMs: () => 67,
    estimateWebmBitrateBps: () => 1_000_000,
    beginGifSession: () => 1,
    addGifFrameRgba: () => undefined,
    finishGifSession: () => new Uint8Array([0x47, 0x49, 0x46, 0x38, 0x39, 0x61, 0x3b]),
    beginWebpSession: () => 2,
    addWebpFrame: () => undefined,
    finishWebpSession: () => new Uint8Array([0x52, 0x49, 0x46, 0x46]),
    beginWebmSession: () => 3,
    addWebmVideoChunk: () => undefined,
    addWebmAudioChunk: () => undefined,
    finishWebmSession: () => new Uint8Array([0x1a, 0x45, 0xdf, 0xa3]),
    disposeSession: () => undefined,
    beginEtaTracker: () => 1,
    updateEta: () => null,
    disposeEtaTracker: () => undefined,
  };
}

function createHarness(overrides: Partial<AppDependencies> = {}) {
  const root = document.createElement('div');
  document.body.append(root);

  const defaultCaps: BrowserCapabilities = {
    webpEncodeSupported: true,
    webmVp8Supported: true,
    webmVp9Supported: true,
    opusAudioSupported: true,
    webmSupported: true,
  };

  const sampleVideoInfo: VideoInfo = {
    displayName: 'sample-clip.mp4',
    durationMs: 3_017,
    width: 1280,
    height: 720,
    fileSizeBytes: 245_760,
    hasAudio: true,
    hasAudioConfirmed: true,
    mimeType: 'video/mp4',
  };

  const downloadedResults: ConversionResult[] = [];
  let urlCounter = 1;

  const controller = new AppController({
    core: createTestCore(),
    capabilities: defaultCaps,
    inspectVideo: async () => ({
      videoInfo: sampleVideoInfo,
      previewThumbnailUrl: 'data:image/jpeg;base64,AA==',
    }),
    convertVideo: async ({ settings, estimate }) => {
      const blob = new Blob([new Uint8Array([0x47, 0x49, 0x46, 0x38, 0x39, 0x61, 0x3b])], {
        type: settings.format === 'GIF' ? 'image/gif' : 'image/webp',
      });
      return {
        format: settings.format,
        blob,
        mimeType: blob.type,
        fileName: `sample-clip.${settings.format.toLowerCase()}`,
        width: estimate.width,
        height: estimate.height,
        frameCount: estimate.frameCount,
        durationMs: estimate.durationMs,
        fileSizeBytes: blob.size,
        audioOmittedNotice: null,
      };
    },
    fetchText: async (url) => `License content from ${url}`,
    downloadResult: (result) => {
      downloadedResults.push(result);
    },
    shareResult: async () => false,
    createObjectUrl: () => `blob:mock-${urlCounter++}`,
    revokeObjectUrl: () => undefined,
    initialOffline: false,
    ...overrides,
  });

  const unmount = mountClipLoopApp(root, controller);
  return { root, controller, downloadedResults, unmount };
}

afterEach(() => {
  document.body.innerHTML = '';
});

describe('ClipLoop Web UI', () => {
  it('renders Home screen without any Play Store promo button and opens About & Workbox MIT/GPLv3 Licenses', async () => {
    const { root, unmount } = createHarness();
    const view = within(root);

    expect(view.getByRole('heading', { name: 'Convert Videos Offline' })).toBeInTheDocument();
    expect(view.queryByText(/Google Play/i)).not.toBeInTheDocument();

    fireEvent.click(view.getByTestId('about_button'));
    const aboutDialog = view.getByTestId('about_dialog');
    expect(aboutDialog).toHaveAttribute('open');
    expect(view.getByText(/GPL-3\.0-or-later/)).toBeInTheDocument();

    // Pressing Escape (cancel event) or native close syncs state cleanly so dialog reopens.
    fireEvent(aboutDialog, new Event('cancel', { cancelable: true }));
    expect(aboutDialog).not.toHaveAttribute('open');

    fireEvent.click(view.getByTestId('about_button'));
    expect(aboutDialog).toHaveAttribute('open');
    aboutDialog.removeAttribute('open');
    fireEvent(aboutDialog, new Event('close'));
    fireEvent.click(view.getByTestId('about_button'));
    expect(aboutDialog).toHaveAttribute('open');

    fireEvent.click(view.getByTestId('open_licenses_button'));
    expect(view.getByTestId('licenses_view')).toBeInTheDocument();

    fireEvent.click(view.getByTestId('toggle_gpl_text'));
    fireEvent.click(view.getByTestId('toggle_workbox_text'));

    await waitFor(() => {
      expect(view.getByTestId('gpl_license_full_text')).toHaveTextContent('gpl_v3.txt');
      expect(view.getByTestId('workbox_license_full_text')).toHaveTextContent('WORKBOX-MIT.txt');
    });

    unmount();
  });

  it('loads Editor with 480p GIF defaults, hides fake Lossless WebP toggle, and renders WebM codec options', async () => {
    const { root, controller, unmount } = createHarness();
    const view = within(root);

    const file = new File([new Uint8Array([1, 2, 3])], 'sample-clip.mp4', { type: 'video/mp4' });
    await controller.selectVideoFile(file);

    expect(view.getByTestId('resolution_readout')).toHaveTextContent('480×270');
    expect(view.getByTestId('fps_readout')).toHaveTextContent('12 fps');
    expect(view.getByTestId('estimated_size_bar')).toBeVisible();
    expect(view.getByTestId('playback_performance_warning')).not.toBeVisible();

    // Trim end slider uses step="1" so non-50-multiple durations like 3017ms are reachable.
    const endSlider = view.getByTestId<HTMLInputElement>('trim_end_slider');
    expect(endSlider.step).toBe('1');
    expect(endSlider.value).toBe('3017');

    // Exceeding GIF 480px threshold reveals the Playback Performance Warning card.
    fireEvent.click(view.getByTestId('preset_720'));
    expect(view.getByTestId('resolution_readout')).toHaveTextContent('720×404');
    expect(view.getByTestId('playback_performance_warning')).toBeVisible();

    // Switching to WebP hides fake Lossless WebP toggle.
    fireEvent.click(view.getByTestId('format_WEBP'));
    expect(view.getByTestId('resolution_readout')).toHaveTextContent('720×404');
    expect(view.getByTestId('fps_readout')).toHaveTextContent('15 fps');
    expect(view.queryByTestId('lossless_webp_switch')).not.toBeInTheDocument();

    // Switching to WebM shows VP8/VP9 chips and Include audio switch.
    fireEvent.click(view.getByTestId('format_WEBM'));
    expect(view.getByTestId('codec_VP8')).toBeInTheDocument();
    expect(view.getByTestId('codec_VP9')).toBeInTheDocument();
    expect(view.getByTestId('include_audio_switch')).toBeChecked();

    unmount();
  });

  it('keeps Cancel confirmation dialog buttons intact across live progress ticks', async () => {
    const callbacks: {
      onProgress?: (p: {
        currentFrame: number;
        totalFrames: number;
        fraction: number;
        statusText: string;
        estimatedRemainingMs: number | null;
      }) => void;
    } = {};

    const { root, controller, unmount } = createHarness({
      convertVideo: ({ signal, onProgress }) => {
        callbacks.onProgress = onProgress;
        return new Promise((_resolve, reject) => {
          signal.addEventListener('abort', () => {
            reject(new DOMException('Conversion cancelled', 'AbortError'));
          });
        });
      },
    });
    const view = within(root);

    await controller.selectVideoFile(
      new File([new Uint8Array([1])], 'clip.mp4', { type: 'video/mp4' }),
    );
    fireEvent.click(view.getByTestId('convert_button'));
    expect(view.getByRole('heading', { name: 'Converting to GIF' })).toBeInTheDocument();

    fireEvent.click(view.getByTestId('cancel_button'));
    const confirmBtnBefore = view.getByTestId('confirm_discard_button');
    expect(view.getByTestId('discard_confirmation_dialog')).toHaveAttribute('open');

    // Emit multiple progress ticks while dialog is open.
    callbacks.onProgress?.({
      currentFrame: 2,
      totalFrames: 10,
      fraction: 0.2,
      statusText: 'Encoding GIF frame 2 of 10',
      estimatedRemainingMs: 2_000,
    });
    callbacks.onProgress?.({
      currentFrame: 3,
      totalFrames: 10,
      fraction: 0.3,
      statusText: 'Encoding GIF frame 3 of 10',
      estimatedRemainingMs: 1_500,
    });

    // Exact same button instance remains mounted so clicks never get dropped mid-conversion.
    expect(view.getByTestId('confirm_discard_button')).toBe(confirmBtnBefore);

    fireEvent.click(confirmBtnBefore);
    await waitFor(() => {
      expect(controller.getState().stage).toBe('EDITOR');
    });

    unmount();
  });

  it('converts a clip, shows Result preview, prompts before discarding unsaved result, and saves on Save click', async () => {
    const { root, controller, downloadedResults, unmount } = createHarness();
    const view = within(root);

    const file = new File([new Uint8Array([1, 2, 3])], 'sample-clip.mp4', { type: 'video/mp4' });
    await controller.selectVideoFile(file);

    fireEvent.click(view.getByTestId('convert_button'));
    await waitFor(() => {
      expect(view.getByRole('heading', { name: 'GIF Ready' })).toBeInTheDocument();
    });

    expect(view.getByTestId('result_image_preview')).toHaveAttribute('src', 'blob:mock-1');

    fireEvent.click(view.getByTestId('edit_settings_button'));
    expect(view.getByTestId('discard_confirmation_dialog')).toHaveAttribute('open');
    fireEvent.click(view.getByTestId('dismiss_discard_button'));
    expect(view.getByTestId('discard_confirmation_dialog')).not.toHaveAttribute('open');

    fireEvent.click(view.getByTestId('save_button'));
    expect(downloadedResults).toHaveLength(1);
    expect(view.getByTestId('save_button')).toHaveTextContent('Saved');

    fireEvent.click(view.getByTestId('edit_settings_button'));
    expect(view.getByTestId('convert_button')).toBeInTheDocument();

    unmount();
  });
});
