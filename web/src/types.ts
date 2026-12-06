// SPDX-License-Identifier: GPL-3.0-or-later

export type OutputFormat = 'GIF' | 'WEBP' | 'WEBM';

export type WebmCodec = 'VP8' | 'VP9';

export type ScreenStage = 'HOME' | 'LOADING_VIDEO' | 'EDITOR' | 'CONVERTING' | 'RESULT';

export type DiscardConfirmation =
  | 'CANCEL_CONVERSION'
  | 'DISCARD_UNSAVED_RESULT_TO_EDITOR'
  | 'DISCARD_UNSAVED_RESULT_TO_HOME'
  | 'LEAVE_EDITOR';

export const APP_VERSION = '1.5.0';
export const APP_TITLE_VERSION = `ClipLoop ${APP_VERSION}`;

export interface VideoInfo {
  displayName: string;
  durationMs: number;
  width: number;
  height: number;
  fileSizeBytes: number | null;
  hasAudio: boolean;
  hasAudioConfirmed: boolean;
  mimeType: string;
}

export interface ConversionSettings {
  format: OutputFormat;
  fps: number;
  maxDimensionPx: number | null;
  quality: number;
  loopCount: number;
  startMs: number;
  endMs: number;
  dither: boolean;
  losslessWebp: boolean;
  webmCodec: WebmCodec;
  includeAudio: boolean;
}

export interface OutputEstimate {
  width: number;
  height: number;
  frameCount: number;
  durationMs: number;
  estimatedBytes: number;
  hasPlaybackPerformanceWarning: boolean;
}

export interface ConversionProgress {
  currentFrame: number;
  totalFrames: number;
  fraction: number;
  statusText: string;
  estimatedRemainingMs: number | null;
}

export interface ConversionResult {
  format: OutputFormat;
  blob: Blob;
  mimeType: string;
  fileName: string;
  width: number;
  height: number;
  frameCount: number;
  durationMs: number;
  fileSizeBytes: number;
  audioOmittedNotice: string | null;
}

export interface BrowserCapabilities {
  webpEncodeSupported: boolean;
  webmVp8Supported: boolean;
  webmVp9Supported: boolean;
  opusAudioSupported: boolean;
  webmSupported: boolean;
}

export interface AppState {
  stage: ScreenStage;
  videoFile: File | null;
  videoInfo: VideoInfo | null;
  previewThumbnailUrl: string | null;
  settings: ConversionSettings | null;
  estimate: OutputEstimate | null;
  progress: ConversionProgress | null;
  result: ConversionResult | null;
  resultObjectUrl: string | null;
  isSaved: boolean;
  errorMessage: string | null;
  snackbarMessage: string | null;
  showAboutModal: boolean;
  showLicensesView: boolean;
  pendingConfirmation: DiscardConfirmation | null;
  capabilities: BrowserCapabilities;
  isOffline: boolean;
  swUpdateAvailable: boolean;
  gplLicenseText: string | null;
  apacheLicenseText: string | null;
  workboxLicenseText: string | null;
}

export const FORMAT_META: Record<
  OutputFormat,
  { displayName: string; fileExtension: string; mimeType: string }
> = {
  GIF: { displayName: 'GIF', fileExtension: 'gif', mimeType: 'image/gif' },
  WEBP: { displayName: 'WebP', fileExtension: 'webp', mimeType: 'image/webp' },
  WEBM: { displayName: 'WebM', fileExtension: 'webm', mimeType: 'video/webm' },
};

export const RESOLUTION_PRESETS: ReadonlyArray<{ label: string; maxDimensionPx: number | null }> = [
  { label: 'Original', maxDimensionPx: null },
  { label: '1080p', maxDimensionPx: 1080 },
  { label: '720p', maxDimensionPx: 720 },
  { label: '480p', maxDimensionPx: 480 },
  { label: '360p', maxDimensionPx: 360 },
];
