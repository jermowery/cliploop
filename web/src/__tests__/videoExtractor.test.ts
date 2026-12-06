// SPDX-License-Identifier: GPL-3.0-or-later

import { describe, expect, it } from 'bun:test';
import { sliceAndResampleTo48kHz, type OfflineAudioContextLike } from '../media/audioEncoder';
import {
  interleaveWebmChunks,
  prepareWebmAudio,
  probeHasAudio,
  seekVideo,
  type SeekableVideo,
} from '../media/videoExtractor';
import { encodeAndMuxWebm } from '../media/webmPipeline';
import type {
  BrowserCapabilities,
  ConversionProgress,
  ConversionSettings,
  OutputEstimate,
  OutputFormat,
  VideoInfo,
} from '../types';
import type { ClipLoopCore } from '../wasm/wasmBridge';
import type { WorkerJobHandle } from '../worker/encoderClient';

describe('interleaveWebmChunks', () => {
  it('merges video and audio chunks in ascending timestamp order with video first on ties', () => {
    const video = [
      {
        kind: 'video' as const,
        index: 0,
        buffer: new ArrayBuffer(4),
        timestampUs: 0,
        isKeyFrame: true,
      },
      {
        kind: 'video' as const,
        index: 1,
        buffer: new ArrayBuffer(4),
        timestampUs: 40_000,
        isKeyFrame: false,
      },
      {
        kind: 'video' as const,
        index: 2,
        buffer: new ArrayBuffer(4),
        timestampUs: 35_000_000,
        isKeyFrame: true,
      },
    ];
    const audio = [
      { buffer: new ArrayBuffer(2), timestampUs: 0 },
      { buffer: new ArrayBuffer(2), timestampUs: 20_000 },
      { buffer: new ArrayBuffer(2), timestampUs: 34_980_000 },
    ];

    const merged = interleaveWebmChunks(video, audio);
    expect(merged.map((c) => [c.kind, c.timestampUs])).toEqual([
      ['video', 0],
      ['audio', 0],
      ['audio', 20_000],
      ['video', 40_000],
      ['audio', 34_980_000],
      ['video', 35_000_000],
    ]);
  });
});

describe('seekVideo', () => {
  it('skips redundant seek when video is already at target time and readyState >= 2', async () => {
    let seekSetCount = 0;
    let currentTime = 0;
    const fakeVideo: SeekableVideo = {
      duration: 2.0,
      readyState: 2,
      get currentTime() {
        return currentTime;
      },
      set currentTime(val: number) {
        seekSetCount++;
        currentTime = val;
      },
      addEventListener: () => undefined,
      removeEventListener: () => undefined,
    };

    await seekVideo(fakeVideo, 0);
    expect(seekSetCount).toBe(0);
  });

  it('clamps seek target slightly before duration and rejects immediately when aborted', async () => {
    const assignedTimes: number[] = [];
    const listeners = new Map<string, EventListenerOrEventListenerObject>();
    const fakeVideo: SeekableVideo = {
      duration: 2.0,
      readyState: 2,
      get currentTime() {
        return 0;
      },
      set currentTime(value: number) {
        assignedTimes.push(value);
        queueMicrotask(() => {
          const listener = listeners.get('seeked');
          if (typeof listener === 'function') {
            listener(new Event('seeked'));
          }
        });
      },
      addEventListener: (name, fn) => {
        listeners.set(name, fn);
      },
      removeEventListener: (name) => {
        listeners.delete(name);
      },
    };

    await seekVideo(fakeVideo, 2.5);
    expect(assignedTimes).toEqual([1.999]);

    const abortController = new AbortController();
    abortController.abort();
    let seekAbortError: unknown = null;
    try {
      await seekVideo(fakeVideo, 0.5, abortController.signal);
    } catch (err) {
      seekAbortError = err;
    }
    expect(seekAbortError).toMatchObject({ name: 'AbortError' });
  });
});

describe('probeHasAudio', () => {
  it('uses explicit browser hints when available and defaults to uncertain true otherwise', () => {
    expect(probeHasAudio({ mozHasAudio: false })).toEqual({
      hasAudio: false,
      uncertain: false,
    });
    expect(probeHasAudio({ audioTracks: { length: 1 } })).toEqual({
      hasAudio: true,
      uncertain: false,
    });
    expect(probeHasAudio({ webkitAudioDecodedByteCount: 1024 })).toEqual({
      hasAudio: true,
      uncertain: false,
    });
    expect(probeHasAudio({})).toEqual({
      hasAudio: true,
      uncertain: true,
    });
  });
});

describe('prepareWebmAudio', () => {
  it('aborts promptly when signal is already aborted', async () => {
    const controller = new AbortController();
    controller.abort();
    const caps: BrowserCapabilities = {
      webpEncodeSupported: true,
      webmVp8Supported: true,
      webmVp9Supported: true,
      opusAudioSupported: true,
      webmSupported: true,
    };
    const file = new File([new Uint8Array([1, 2, 3])], 'big-clip.mp4', { type: 'video/mp4' });

    let audioAbortError: unknown = null;
    try {
      await prepareWebmAudio(file, 0, 1_000, caps, controller.signal);
    } catch (err) {
      audioAbortError = err;
    }
    expect(audioAbortError).toMatchObject({ name: 'AbortError' });
  });
});

function createStubAudioBuffer(
  sampleRate: number,
  numberOfChannels: number,
  length: number,
): AudioBuffer {
  const channelData = new Float32Array(length);
  return {
    sampleRate,
    numberOfChannels,
    length,
    duration: length / sampleRate,
    getChannelData: () => channelData,
    copyFromChannel: () => undefined,
    copyToChannel: () => undefined,
  };
}

describe('sliceAndResampleTo48kHz', () => {
  it('downmixes 48 kHz 6-channel surround audio instead of short-circuiting', async () => {
    const sixChannel48k = createStubAudioBuffer(48_000, 6, 48_000);
    const renderedStereo = createStubAudioBuffer(48_000, 2, 48_000);

    const offlineCalls: Array<{ channels: number; length: number; sampleRate: number }> = [];
    const startCalls: Array<{ when?: number; offset?: number; duration?: number }> = [];
    let connected = false;

    const result = await sliceAndResampleTo48kHz(
      sixChannel48k,
      0,
      1_000,
      new AbortController().signal,
      (channels, length, sampleRate): OfflineAudioContextLike => {
        offlineCalls.push({ channels, length, sampleRate });
        return {
          createBufferSource: () => ({
            buffer: null,
            connectToDestination: () => {
              connected = true;
            },
            start: (when?: number, offset?: number, duration?: number) => {
              startCalls.push({ when, offset, duration });
            },
          }),
          startRendering: async () => renderedStereo,
        };
      },
    );

    expect(offlineCalls).toEqual([{ channels: 2, length: 48_000, sampleRate: 48_000 }]);
    expect(connected).toBe(true);
    expect(startCalls).toEqual([{ when: 0, offset: 0, duration: 1 }]);
    expect(result).toEqual({
      buffer: renderedStereo,
      startSample: 0,
      totalSamples: 48_000,
    });
  });

  it('slices trimmed window before resampling so OfflineAudioContext renders only the selected duration', async () => {
    // 20 seconds of 44.1 kHz stereo audio; trimmed to [10_000ms, 13_000ms] (3 seconds).
    const longBuffer = createStubAudioBuffer(44_100, 2, 44_100 * 20);
    const renderedTrimmed = createStubAudioBuffer(48_000, 2, 144_000);

    const offlineCalls: Array<{ channels: number; length: number; sampleRate: number }> = [];
    const startCalls: Array<{ when?: number; offset?: number; duration?: number }> = [];

    const result = await sliceAndResampleTo48kHz(
      longBuffer,
      10_000,
      13_000,
      new AbortController().signal,
      (channels, length, sampleRate): OfflineAudioContextLike => {
        offlineCalls.push({ channels, length, sampleRate });
        return {
          createBufferSource: () => ({
            buffer: null,
            connectToDestination: () => undefined,
            start: (when?: number, offset?: number, duration?: number) => {
              startCalls.push({ when, offset, duration });
            },
          }),
          startRendering: async () => renderedTrimmed,
        };
      },
    );

    expect(offlineCalls).toEqual([{ channels: 2, length: 144_000, sampleRate: 48_000 }]);
    expect(startCalls).toEqual([{ when: 0, offset: 10, duration: 3 }]);
    expect(result).toEqual({
      buffer: renderedTrimmed,
      startSample: 0,
      totalSamples: 144_000,
    });
  });

  it('short-circuits without OfflineAudioContext when already 48 kHz stereo', async () => {
    const stereo48k = createStubAudioBuffer(48_000, 2, 48_000 * 5);
    let offlineCalled = false;

    const result = await sliceAndResampleTo48kHz(
      stereo48k,
      1_000,
      2_500,
      new AbortController().signal,
      () => {
        offlineCalled = true;
        throw new Error('OfflineAudioContext should not be called');
      },
    );

    expect(offlineCalled).toBe(false);
    expect(result).toEqual({
      buffer: stereo48k,
      startSample: 48_000,
      totalSamples: 72_000,
    });
  });
});

function createWebmTestCore(overrides: Partial<ClipLoopCore> = {}): ClipLoopCore {
  return {
    defaultSettings: (format: OutputFormat, durationMs: number): ConversionSettings => ({
      format,
      fps: 2,
      maxDimensionPx: 480,
      quality: 80,
      loopCount: 0,
      startMs: 0,
      endMs: durationMs,
      dither: false,
      losslessWebp: false,
      webmCodec: 'VP8',
      includeAudio: false,
    }),
    estimateOutput: (video: VideoInfo): OutputEstimate => ({
      width: video.width,
      height: video.height,
      frameCount: 2,
      durationMs: 1_000,
      estimatedBytes: 4096,
      hasPlaybackPerformanceWarning: false,
    }),
    computeSampleTimestampsUs: () => new Float64Array([0, 500_000]),
    computeGifFrameDelaysMs: () => new Int32Array([500, 500]),
    computeWebpFrameDurationMs: () => 500,
    estimateWebmBitrateBps: () => 500_000,
    beginGifSession: () => 1,
    addGifFrameRgba: () => undefined,
    finishGifSession: () => new Uint8Array(0),
    beginWebpSession: () => 2,
    addWebpFrame: () => undefined,
    finishWebpSession: () => new Uint8Array(0),
    beginWebmSession: () => 3,
    addWebmVideoChunk: () => undefined,
    addWebmAudioChunk: () => undefined,
    finishWebmSession: () => new Uint8Array(0),
    disposeSession: () => undefined,
    beginEtaTracker: () => 777,
    updateEta: () => 500,
    disposeEtaTracker: () => undefined,
    ...overrides,
  };
}

describe('encodeAndMuxWebm', () => {
  it('tracks encoding ETA with beginEtaTracker/updateEta and disposes tracker in finally', async () => {
    const prevVideoEncoder = Object.getOwnPropertyDescriptor(globalThis, 'VideoEncoder');
    const prevVideoFrame = Object.getOwnPropertyDescriptor(globalThis, 'VideoFrame');

    const sentVideoChunks: number[] = [];
    const progressEvents: ConversionProgress[] = [];
    const etaCalls: Array<{ id: number; done: number; total: number }> = [];
    const disposedTrackers: number[] = [];
    let trackerBeginCount = 0;

    class StubVideoFrame {
      close(): void {}
    }

    class StubVideoEncoder {
      state = 'unconfigured';
      encodeQueueSize = 0;
      private encodedCount = 0;
      private readonly onOutput: (chunk: {
        byteLength: number;
        timestamp: number;
        type: 'key' | 'delta';
        copyTo(dest: Uint8Array): void;
      }) => void;

      constructor(init: {
        output: (chunk: {
          byteLength: number;
          timestamp: number;
          type: 'key' | 'delta';
          copyTo(dest: Uint8Array): void;
        }) => void;
      }) {
        this.onOutput = init.output;
      }

      configure(): void {
        this.state = 'configured';
      }

      encode(_frame: unknown, options?: { keyFrame?: boolean }): void {
        const timestamp = this.encodedCount * 500_000;
        this.encodedCount++;
        const type = options?.keyFrame ? 'key' : 'delta';
        this.onOutput({
          byteLength: 4,
          timestamp,
          type,
          copyTo: (dest: Uint8Array) => dest.set([1, 2, 3, 4]),
        });
      }

      async flush(): Promise<void> {}

      close(): void {
        this.state = 'closed';
      }

      addEventListener(): void {}
      removeEventListener(): void {}
    }

    Object.defineProperty(globalThis, 'VideoEncoder', {
      value: StubVideoEncoder,
      configurable: true,
      writable: true,
    });
    Object.defineProperty(globalThis, 'VideoFrame', {
      value: StubVideoFrame,
      configurable: true,
      writable: true,
    });

    try {
      const video = document.createElement('video');
      let currentTime = 0;
      Object.defineProperty(video, 'duration', { value: 2.0, configurable: true });
      Object.defineProperty(video, 'readyState', { value: 2, configurable: true });
      Object.defineProperty(video, 'currentTime', {
        get: () => currentTime,
        set: (value: number) => {
          currentTime = value;
          queueMicrotask(() => video.dispatchEvent(new Event('seeked')));
        },
        configurable: true,
      });

      const canvas = document.createElement('canvas');
      const ctx = { drawImage: () => undefined };
      const etaValues = [900, 450];
      const core = createWebmTestCore({
        beginEtaTracker: () => {
          trackerBeginCount++;
          return 42;
        },
        updateEta: (id, done, total) => {
          etaCalls.push({ id, done, total });
          return etaValues[done - 1] ?? 0;
        },
        disposeEtaTracker: (id) => {
          disposedTrackers.push(id);
        },
      });

      const job: WorkerJobHandle = {
        jobId: 1,
        sendGifFrame: async () => undefined,
        sendWebpFrame: async () => undefined,
        sendWebmVideoChunk: (index) => {
          sentVideoChunks.push(index);
        },
        sendWebmAudioChunk: () => undefined,
        finish: async () => new Uint8Array(0),
        cancel: () => undefined,
      };

      await encodeAndMuxWebm({
        video,
        canvas,
        ctx,
        timestampsUs: new Float64Array([0, 500_000]),
        settings: core.defaultSettings('WEBM', 1_000, false),
        estimate: {
          width: 320,
          height: 240,
          frameCount: 2,
          durationMs: 1_000,
          estimatedBytes: 4096,
          hasPlaybackPerformanceWarning: false,
        },
        audioResult: null,
        core,
        job,
        signal: new AbortController().signal,
        onProgress: (p) => progressEvents.push(p),
      });

      expect(trackerBeginCount).toBe(1);
      expect(etaCalls).toEqual([
        { id: 42, done: 1, total: 2 },
        { id: 42, done: 2, total: 2 },
      ]);
      expect(disposedTrackers).toEqual([42]);
      expect(progressEvents).toHaveLength(2);
      expect(progressEvents[0]?.fraction).toBeCloseTo(0.425, 5);
      expect(progressEvents[0]?.estimatedRemainingMs).toBe(900);
      expect(progressEvents[1]?.fraction).toBeCloseTo(0.85, 5);
      expect(progressEvents[1]?.estimatedRemainingMs).toBe(450);
    } finally {
      if (prevVideoEncoder) {
        Object.defineProperty(globalThis, 'VideoEncoder', prevVideoEncoder);
      } else {
        Reflect.deleteProperty(globalThis, 'VideoEncoder');
      }
      if (prevVideoFrame) {
        Object.defineProperty(globalThis, 'VideoFrame', prevVideoFrame);
      } else {
        Reflect.deleteProperty(globalThis, 'VideoFrame');
      }
    }
  });
});
