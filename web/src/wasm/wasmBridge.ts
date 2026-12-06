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

interface RawWasmExports {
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
  computeSampleTimestampsUs(startMs: number, endMs: number, fps: number): Float64Array;
  computeGifFrameDelaysMs(durationMs: number, frameCount: number): Int32Array;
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
    codec: string,
    hasAudio: boolean,
    audioSampleRate: number,
    audioChannels: number,
    opusCodecPrivate: Uint8Array | null,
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
  updateEta(trackerId: number, currentFrame: number, totalFrames: number, nowMs: number): number;
  disposeEtaTracker(trackerId: number): void;
}

interface RawDefaultSettingsPayload {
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

interface RawEstimatePayload {
  width: number;
  height: number;
  frameCount: number;
  durationMs: number;
  estimatedBytes: number;
  hasPlaybackPerformanceWarning: boolean;
}

export function createWasmCoreFromExports(exports: RawWasmExports): ClipLoopCore {
  return {
    defaultSettings(format, durationMs, hasAudio) {
      const raw = JSON.parse(
        exports.defaultSettingsJson(format, durationMs, hasAudio),
      ) as RawDefaultSettingsPayload;
      return {
        format: raw.format,
        fps: raw.fps,
        maxDimensionPx: raw.maxDimensionPx,
        quality: raw.quality,
        loopCount: raw.loopCount,
        startMs: raw.startMs,
        endMs: raw.endMs,
        dither: raw.dither,
        losslessWebp: raw.losslessWebp,
        webmCodec: raw.webmCodec,
        includeAudio: raw.includeAudio,
      };
    },

    estimateOutput(video, settings) {
      const raw = JSON.parse(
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
      ) as RawEstimatePayload;
      return {
        width: raw.width,
        height: raw.height,
        frameCount: raw.frameCount,
        durationMs: raw.durationMs,
        estimatedBytes: raw.estimatedBytes,
        hasPlaybackPerformanceWarning: raw.hasPlaybackPerformanceWarning,
      };
    },

    computeSampleTimestampsUs(startMs, endMs, fps) {
      return exports.computeSampleTimestampsUs(startMs, endMs, fps);
    },

    computeGifFrameDelaysMs(durationMs, frameCount) {
      return exports.computeGifFrameDelaysMs(durationMs, frameCount);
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
      return exports.finishGifSession(sessionId);
    },

    beginWebpSession(width, height, loopCount) {
      return exports.beginWebpSession(width, height, loopCount);
    },

    addWebpFrame(sessionId, singleFrameWebp, durationMs) {
      exports.addWebpFrame(sessionId, singleFrameWebp, durationMs);
    },

    finishWebpSession(sessionId) {
      return exports.finishWebpSession(sessionId);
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
      return exports.finishWebmSession(sessionId);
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
    cachedCorePromise = import('@cliploop/shared').then((mod) =>
      createWasmCoreFromExports(mod as unknown as RawWasmExports),
    );
  }
  return cachedCorePromise;
}
