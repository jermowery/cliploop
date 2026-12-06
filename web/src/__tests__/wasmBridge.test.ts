// SPDX-License-Identifier: GPL-3.0-or-later

import { describe, expect, it } from 'bun:test';
import { createWasmCoreFromExports, type SharedWasmExports } from '../wasm/wasmBridge';

function createFakeWasmExports(overrides: Partial<SharedWasmExports> = {}): SharedWasmExports {
  return {
    defaultSettingsJson: (formatName, durationMs, hasAudio) =>
      JSON.stringify({
        format: formatName,
        fps: formatName === 'WEBM' ? 24 : formatName === 'WEBP' ? 15 : 12,
        maxDimensionPx: formatName === 'WEBM' ? 1080 : formatName === 'WEBP' ? 720 : 480,
        quality: formatName === 'GIF' ? 80 : 75,
        loopCount: 0,
        startMs: 0,
        endMs: durationMs,
        dither: true,
        losslessWebp: false,
        webmCodec: 'VP8',
        includeAudio: formatName === 'WEBM' && hasAudio,
      }),
    estimateOutputJson: () =>
      JSON.stringify({
        width: 480,
        height: 270,
        frameCount: 24,
        durationMs: 2_000,
        estimatedBytes: 120_000,
        hasPlaybackPerformanceWarning: false,
      }),
    computeSampleTimestampsUs: () => new Float64Array([0, 83_333]),
    computeGifFrameDelaysMs: () => new Int32Array([80, 80]),
    computeWebpFrameDurationMs: (fps) => Math.max(16, Math.round(1000 / fps)),
    estimateWebmBitrateBps: () => 850_000,
    beginGifSession: () => 11,
    addGifFrameRgba: () => undefined,
    finishGifSession: () => new Uint8Array([0x47, 0x49, 0x46, 0x38, 0x39, 0x61, 0x3b]),
    beginWebpSession: () => 12,
    addWebpFrame: () => undefined,
    finishWebpSession: () => new Uint8Array([0x52, 0x49, 0x46, 0x46]),
    beginWebmSession: () => 13,
    addWebmVideoChunk: () => undefined,
    addWebmAudioChunk: () => undefined,
    finishWebmSession: () => new Uint8Array([0x1a, 0x45, 0xdf, 0xa3]),
    disposeSession: () => undefined,
    beginEtaTracker: () => 21,
    updateEta: (_id, current) => (current < 2 ? -1 : 1_200),
    disposeEtaTracker: () => undefined,
    ...overrides,
  };
}

describe('wasmBridge', () => {
  it('parses validated JSON payloads, WebP frame duration, and typed arrays from Wasm exports', () => {
    const core = createWasmCoreFromExports(createFakeWasmExports());

    const defaults = core.defaultSettings('WEBP', 2_000, true);
    expect(defaults.maxDimensionPx).toBe(720);
    expect(defaults.fps).toBe(15);

    const estimate = core.estimateOutput(
      {
        displayName: 'clip.mp4',
        durationMs: 2_000,
        width: 1280,
        height: 720,
        fileSizeBytes: 1000,
        hasAudio: true,
        hasAudioConfirmed: true,
        mimeType: 'video/mp4',
      },
      defaults,
    );
    expect(estimate.width).toBe(480);
    expect(estimate.frameCount).toBe(24);
    expect(core.computeWebpFrameDurationMs(15)).toBe(67);
    expect(core.computeSampleTimestampsUs(0, 2000, 12)).toBeInstanceOf(Float64Array);
    expect(core.computeGifFrameDelaysMs(2000, 2)).toBeInstanceOf(Int32Array);
    expect(core.finishGifSession(11)).toBeInstanceOf(Uint8Array);
    expect(core.updateEta(21, 1, 10, 100)).toBeNull();
    expect(core.updateEta(21, 2, 10, 200)).toBe(1_200);
  });

  it('rejects malformed Wasm outputs instead of silently casting corrupt data', () => {
    const badJsonCore = createWasmCoreFromExports(
      createFakeWasmExports({
        defaultSettingsJson: () => JSON.stringify({ format: 'INVALID' }),
        computeSampleTimestampsUs: () => [0, 1],
      }),
    );

    expect(() => badJsonCore.defaultSettings('GIF', 1000, false)).toThrow();
    expect(() => badJsonCore.computeSampleTimestampsUs(0, 1000, 12)).toThrow('Float64Array');
  });
});
