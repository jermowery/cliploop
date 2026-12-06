// SPDX-License-Identifier: GPL-3.0-or-later

import type {
  ConversionSettings,
  OutputEstimate,
  OutputFormat,
  VideoInfo,
  WebmCodec,
} from '../types';

export interface ClipLoopCore {
  defaultSettings(format: OutputFormat, durationMs: number, hasAudio: boolean): ConversionSettings;
  estimateOutput(video: VideoInfo, settings: ConversionSettings): OutputEstimate;
  computeSampleTimestampsUs(startMs: number, endMs: number, fps: number): Float64Array;
  computeGifFrameDelaysMs(durationMs: number, frameCount: number): Int32Array;
  computeWebpFrameDurationMs(fps: number): number;
  estimateWebmBitrateBps(width: number, height: number, fps: number, quality: number): number;
  beginGifSession(width: number, height: number, loopCount: number): number;
  addGifFrameRgba(sessionId: number, rgba: Uint8Array, delayMs: number, dither: boolean): void;
  finishGifSession(sessionId: number): Uint8Array;
  beginWebpSession(width: number, height: number, loopCount: number): number;
  addWebpFrame(sessionId: number, singleFrameWebp: Uint8Array, durationMs: number): void;
  finishWebpSession(sessionId: number): Uint8Array;
  beginWebmSession(
    width: number,
    height: number,
    codec: WebmCodec,
    hasAudio: boolean,
    audioSampleRate: number,
    audioChannels: number,
    opusCodecPrivate?: Uint8Array,
  ): number;
  addWebmVideoChunk(
    sessionId: number,
    data: Uint8Array,
    timestampUs: number,
    isKeyFrame: boolean,
  ): void;
  addWebmAudioChunk(sessionId: number, data: Uint8Array, timestampUs: number): void;
  finishWebmSession(sessionId: number): Uint8Array;
  disposeSession(sessionId: number): void;
  beginEtaTracker(): number;
  updateEta(
    trackerId: number,
    currentFrame: number,
    totalFrames: number,
    nowMs: number,
  ): number | null;
  disposeEtaTracker(trackerId: number): void;
}

export interface SharedWasmExports {
  defaultSettingsJson(formatName: string, durationMs: number, hasAudio: boolean): string;
  estimateOutputJson(
    width: number,
    height: number,
    durationMs: number,
    hasAudio: boolean,
    formatName: string,
    fps: number,
    maxDimensionPx: number,
    quality: number,
    startMs: number,
    endMs: number,
    dither: boolean,
    losslessWebp: boolean,
    webmCodec: string,
    includeAudio: boolean,
  ): string;
  computeSampleTimestampsUs(startMs: number, endMs: number, fps: number): unknown;
  computeGifFrameDelaysMs(durationMs: number, frameCount: number): unknown;
  computeWebpFrameDurationMs(fps: number): number;
  estimateWebmBitrateBps(width: number, height: number, fps: number, quality: number): number;
  beginGifSession(width: number, height: number, loopCount: number): number;
  addGifFrameRgba(sessionId: number, rgba: Uint8Array, delayMs: number, dither: boolean): void;
  finishGifSession(sessionId: number): unknown;
  beginWebpSession(width: number, height: number, loopCount: number): number;
  addWebpFrame(sessionId: number, singleFrameWebp: Uint8Array, durationMs: number): void;
  finishWebpSession(sessionId: number): unknown;
  beginWebmSession(
    width: number,
    height: number,
    videoCodec: string,
    hasAudio: boolean,
    audioSampleRate: number,
    audioChannels: number,
    audioCodecPrivate: Uint8Array | null,
  ): number;
  addWebmVideoChunk(
    sessionId: number,
    data: Uint8Array,
    timestampUs: number,
    isKeyframe: boolean,
  ): void;
  addWebmAudioChunk(sessionId: number, data: Uint8Array, timestampUs: number): void;
  finishWebmSession(sessionId: number): unknown;
  disposeSession(sessionId: number): void;
  beginEtaTracker(): number;
  updateEta(trackerId: number, currentFrame: number, totalFrames: number, nowMs: number): number;
  disposeEtaTracker(trackerId: number): void;
}

function isJsonRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null;
}

function readOutputFormat(value: unknown): OutputFormat {
  if (value === 'GIF' || value === 'WEBP' || value === 'WEBM') {
    return value;
  }
  throw new Error(`Invalid OutputFormat from Wasm: ${JSON.stringify(value)}`);
}

function readWebmCodec(value: unknown): WebmCodec {
  if (value === 'VP8' || value === 'VP9') {
    return value;
  }
  throw new Error(`Invalid WebmCodec from Wasm: ${JSON.stringify(value)}`);
}

function readNumber(obj: Record<string, unknown>, key: string): number {
  const val = obj[key];
  if (typeof val !== 'number' || !Number.isFinite(val)) {
    throw new Error(`Invalid numeric field '${key}' from Wasm: ${JSON.stringify(val)}`);
  }
  return val;
}

function readBoolean(obj: Record<string, unknown>, key: string): boolean {
  const val = obj[key];
  if (typeof val !== 'boolean') {
    throw new Error(`Invalid boolean field '${key}' from Wasm: ${JSON.stringify(val)}`);
  }
  return val;
}

function parseDefaultSettings(jsonText: string): ConversionSettings {
  const parsed: unknown = JSON.parse(jsonText);
  if (!isJsonRecord(parsed)) {
    throw new Error('Invalid settings JSON from Wasm.');
  }
  const rawMaxDim = parsed.maxDimensionPx;
  const maxDimensionPx =
    rawMaxDim === null || rawMaxDim === undefined
      ? null
      : typeof rawMaxDim === 'number' && Number.isFinite(rawMaxDim)
        ? rawMaxDim
        : (() => {
            throw new Error(`Invalid maxDimensionPx from Wasm: ${JSON.stringify(rawMaxDim)}`);
          })();

  return {
    format: readOutputFormat(parsed.format),
    fps: readNumber(parsed, 'fps'),
    maxDimensionPx,
    quality: readNumber(parsed, 'quality'),
    loopCount: readNumber(parsed, 'loopCount'),
    startMs: readNumber(parsed, 'startMs'),
    endMs: readNumber(parsed, 'endMs'),
    dither: readBoolean(parsed, 'dither'),
    losslessWebp: readBoolean(parsed, 'losslessWebp'),
    webmCodec: readWebmCodec(parsed.webmCodec),
    includeAudio: readBoolean(parsed, 'includeAudio'),
  };
}

function parseOutputEstimate(jsonText: string): OutputEstimate {
  const parsed: unknown = JSON.parse(jsonText);
  if (!isJsonRecord(parsed)) {
    throw new Error('Invalid estimate JSON from Wasm.');
  }
  return {
    width: readNumber(parsed, 'width'),
    height: readNumber(parsed, 'height'),
    frameCount: readNumber(parsed, 'frameCount'),
    durationMs: readNumber(parsed, 'durationMs'),
    estimatedBytes: readNumber(parsed, 'estimatedBytes'),
    hasPlaybackPerformanceWarning: readBoolean(parsed, 'hasPlaybackPerformanceWarning'),
  };
}

function requireFloat64Array(value: unknown): Float64Array {
  if (value instanceof Float64Array) return value;
  throw new Error('Expected Float64Array from Wasm.');
}

function requireInt32Array(value: unknown): Int32Array {
  if (value instanceof Int32Array) return value;
  throw new Error('Expected Int32Array from Wasm.');
}

function requireUint8Array(value: unknown): Uint8Array {
  if (value instanceof Uint8Array) return value;
  throw new Error('Expected Uint8Array from Wasm.');
}

export function createWasmCoreFromExports(exports: SharedWasmExports): ClipLoopCore {
  return {
    defaultSettings(format, durationMs, hasAudio) {
      return parseDefaultSettings(exports.defaultSettingsJson(format, durationMs, hasAudio));
    },

    estimateOutput(video, settings) {
      return parseOutputEstimate(
        exports.estimateOutputJson(
          video.width,
          video.height,
          video.durationMs,
          video.hasAudio,
          settings.format,
          settings.fps,
          settings.maxDimensionPx ?? 0,
          settings.quality,
          settings.startMs,
          settings.endMs,
          settings.dither,
          settings.losslessWebp,
          settings.webmCodec,
          settings.includeAudio,
        ),
      );
    },

    computeSampleTimestampsUs(startMs, endMs, fps) {
      return requireFloat64Array(exports.computeSampleTimestampsUs(startMs, endMs, fps));
    },

    computeGifFrameDelaysMs(durationMs, frameCount) {
      return requireInt32Array(exports.computeGifFrameDelaysMs(durationMs, frameCount));
    },

    computeWebpFrameDurationMs(fps) {
      return exports.computeWebpFrameDurationMs(fps);
    },

    estimateWebmBitrateBps(width, height, fps, quality) {
      return exports.estimateWebmBitrateBps(width, height, fps, quality);
    },

    beginGifSession(width, height, loopCount) {
      return exports.beginGifSession(width, height, loopCount);
    },

    addGifFrameRgba(sessionId, rgba, delayMs, dither) {
      exports.addGifFrameRgba(sessionId, rgba, delayMs, dither);
    },

    finishGifSession(sessionId) {
      return requireUint8Array(exports.finishGifSession(sessionId));
    },

    beginWebpSession(width, height, loopCount) {
      return exports.beginWebpSession(width, height, loopCount);
    },

    addWebpFrame(sessionId, singleFrameWebp, durationMs) {
      exports.addWebpFrame(sessionId, singleFrameWebp, durationMs);
    },

    finishWebpSession(sessionId) {
      return requireUint8Array(exports.finishWebpSession(sessionId));
    },

    beginWebmSession(
      width,
      height,
      codec,
      hasAudio,
      audioSampleRate,
      audioChannels,
      opusCodecPrivate,
    ) {
      return exports.beginWebmSession(
        width,
        height,
        codec,
        hasAudio,
        audioSampleRate,
        audioChannels,
        opusCodecPrivate ?? null,
      );
    },

    addWebmVideoChunk(sessionId, data, timestampUs, isKeyFrame) {
      exports.addWebmVideoChunk(sessionId, data, timestampUs, isKeyFrame);
    },

    addWebmAudioChunk(sessionId, data, timestampUs) {
      exports.addWebmAudioChunk(sessionId, data, timestampUs);
    },

    finishWebmSession(sessionId) {
      return requireUint8Array(exports.finishWebmSession(sessionId));
    },

    disposeSession(sessionId) {
      exports.disposeSession(sessionId);
    },

    beginEtaTracker() {
      return exports.beginEtaTracker();
    },

    updateEta(trackerId, currentFrame, totalFrames, nowMs) {
      const remaining = exports.updateEta(trackerId, currentFrame, totalFrames, nowMs);
      return remaining < 0 ? null : remaining;
    },

    disposeEtaTracker(trackerId) {
      exports.disposeEtaTracker(trackerId);
    },
  };
}

let cachedCorePromise: Promise<ClipLoopCore> | null = null;

export function loadWasmCore(): Promise<ClipLoopCore> {
  if (!cachedCorePromise) {
    cachedCorePromise = import('@cliploop/shared')
      .then((mod) => createWasmCoreFromExports(mod))
      .catch((error: unknown) => {
        cachedCorePromise = null;
        throw error;
      });
  }
  return cachedCorePromise;
}
