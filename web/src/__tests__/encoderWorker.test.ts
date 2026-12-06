// SPDX-License-Identifier: GPL-3.0-or-later

import { describe, expect, it } from 'bun:test';
import type { ConversionSettings, OutputEstimate, OutputFormat, VideoInfo } from '../types';
import type { ClipLoopCore } from '../wasm/wasmBridge';
import { EncoderWorkerClient, type WorkerLike } from '../worker/encoderClient';
import { createWorkerDispatcher } from '../worker/encoderWorker';
import type { WorkerRequest, WorkerResponse } from '../worker/workerProtocol';

function createStubCore(overrides: Partial<ClipLoopCore> = {}): ClipLoopCore {
  return {
    defaultSettings: (format: OutputFormat, durationMs: number): ConversionSettings => ({
      format,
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
    }),
    estimateOutput: (_video: VideoInfo): OutputEstimate => ({
      width: 320,
      height: 240,
      frameCount: 12,
      durationMs: 1_000,
      estimatedBytes: 4096,
      hasPlaybackPerformanceWarning: false,
    }),
    computeSampleTimestampsUs: () => new Float64Array([0, 100_000]),
    computeGifFrameDelaysMs: () => new Int32Array([50, 50]),
    computeWebpFrameDurationMs: () => 42,
    estimateWebmBitrateBps: () => 1_000_000,
    beginGifSession: () => 101,
    addGifFrameRgba: () => undefined,
    finishGifSession: () => new Uint8Array([0x47, 0x49, 0x46, 0x38, 0x39, 0x61, 0x3b]),
    beginWebpSession: () => 202,
    addWebpFrame: () => undefined,
    finishWebpSession: () => new Uint8Array([0x52, 0x49, 0x46, 0x46]),
    beginWebmSession: () => 303,
    addWebmVideoChunk: () => undefined,
    addWebmAudioChunk: () => undefined,
    finishWebmSession: () => new Uint8Array([0x1a, 0x45, 0xdf, 0xa3]),
    disposeSession: () => undefined,
    beginEtaTracker: () => 901,
    updateEta: () => 500,
    disposeEtaTracker: () => undefined,
    ...overrides,
  };
}

class MockWorker implements WorkerLike {
  readonly posted: WorkerRequest[] = [];
  terminated = false;
  private readonly messageListeners = new Set<(event: never) => void>();
  private readonly errorListeners = new Set<(event: never) => void>();

  postMessage(message: WorkerRequest): void {
    this.posted.push(message);
  }

  addEventListener(type: 'message' | 'error', listener: (event: never) => void): void {
    if (type === 'message') {
      this.messageListeners.add(listener);
    } else {
      this.errorListeners.add(listener);
    }
  }

  removeEventListener(type: 'message' | 'error', listener: (event: never) => void): void {
    if (type === 'message') {
      this.messageListeners.delete(listener);
    } else {
      this.errorListeners.delete(listener);
    }
  }

  emitMessage(data: WorkerResponse): void {
    const event = new MessageEvent<WorkerResponse>('message', { data });
    for (const listener of Array.from(this.messageListeners)) {
      Reflect.apply(listener, this, [event]);
    }
  }

  emitError(message: string): void {
    const event = new ErrorEvent('error', { message });
    for (const listener of Array.from(this.errorListeners)) {
      Reflect.apply(listener, this, [event]);
    }
  }

  terminate(): void {
    this.terminated = true;
  }
}

describe('encoderWorker dispatcher', () => {
  it('disposes active Wasm session and ETA tracker when frame encoding throws', async () => {
    const disposedSessions: number[] = [];
    const disposedTrackers: number[] = [];
    const responses: WorkerResponse[] = [];

    const core = createStubCore({
      addGifFrameRgba: () => {
        throw new Error('Quantizer failed');
      },
      disposeSession: (id) => disposedSessions.push(id),
      disposeEtaTracker: (id) => disposedTrackers.push(id),
    });

    const dispatch = createWorkerDispatcher(
      async () => core,
      (res) => responses.push(res),
    );

    await dispatch({
      type: 'begin',
      jobId: 7,
      format: 'GIF',
      width: 2,
      height: 2,
      loopCount: 0,
      totalFrames: 2,
    });
    await dispatch({
      type: 'gif-frame',
      jobId: 7,
      index: 0,
      rgbaBuffer: new ArrayBuffer(16),
      delayMs: 40,
      dither: true,
    });

    expect(disposedSessions).toEqual([101]);
    expect(disposedTrackers).toEqual([901]);
    expect(responses).toEqual([{ type: 'error', jobId: 7, message: 'Quantizer failed' }]);
  });

  it('clears cached corePromise when Wasm init fails so a subsequent init retries cleanly', async () => {
    let attempts = 0;
    const responses: WorkerResponse[] = [];
    const dispatch = createWorkerDispatcher(
      async () => {
        attempts++;
        if (attempts === 1) {
          throw new Error('Wasm fetch offline failure');
        }
        return createStubCore();
      },
      (res) => responses.push(res),
    );

    await dispatch({ type: 'init' });
    await dispatch({ type: 'init' });

    expect(attempts).toBe(2);
    expect(responses).toEqual([
      { type: 'error', jobId: null, message: 'Wasm fetch offline failure' },
      { type: 'ready' },
    ]);
  });
});

describe('EncoderWorkerClient', () => {
  it('enforces bounded 2-frame backpressure via frame-ack and terminates immediately on cancel', async () => {
    const workers: MockWorker[] = [];
    const client = new EncoderWorkerClient(() => {
      const w = new MockWorker();
      workers.push(w);
      return w;
    });

    const initPromise = client.init();
    workers[0]?.emitMessage({ type: 'ready' });
    await initPromise;

    const job = client.startJob(
      { format: 'GIF', width: 2, height: 2, loopCount: 0, totalFrames: 4 },
      () => undefined,
    );

    // First 2 frames send immediately without blocking.
    await job.sendGifFrame(0, new ArrayBuffer(16), 40, true);
    await job.sendGifFrame(1, new ArrayBuffer(16), 40, true);

    // Frame 2 pauses until frame-ack arrives.
    let thirdFrameSent = false;
    const thirdPromise = job.sendGifFrame(2, new ArrayBuffer(16), 40, true).then(() => {
      thirdFrameSent = true;
    });
    await Promise.resolve();
    expect(thirdFrameSent).toBe(false);

    workers[0]?.emitMessage({ type: 'frame-ack', jobId: job.jobId, index: 0 });
    await thirdPromise;
    expect(thirdFrameSent).toBe(true);

    // Cancelling immediately terminates the worker and rejects finish() with AbortError.
    const finishPromise = job.finish();
    job.cancel();
    expect(workers[0]?.terminated).toBe(true);
    let cancelError: unknown = null;
    try {
      await finishPromise;
    } catch (err) {
      cancelError = err;
    }
    expect(cancelError).toMatchObject({ name: 'AbortError' });

    // Next init() spawns a brand new worker cleanly.
    const nextInit = client.init();
    expect(workers).toHaveLength(2);
    workers[1]?.emitMessage({ type: 'ready' });
    await nextInit;
  });

  it('recovers from worker crash during init by spawning a fresh worker on retry', async () => {
    const workers: MockWorker[] = [];
    const client = new EncoderWorkerClient(() => {
      const w = new MockWorker();
      workers.push(w);
      return w;
    });

    const firstInit = client.init();
    workers[0]?.emitError('Worker network error');
    let initError: unknown = null;
    try {
      await firstInit;
    } catch (err) {
      initError = err;
    }
    expect(initError).toBeInstanceOf(Error);
    if (initError instanceof Error) {
      expect(initError.message).toContain('Worker network error');
    }
    expect(workers[0]?.terminated).toBe(true);

    const retryInit = client.init();
    expect(workers).toHaveLength(2);
    workers[1]?.emitMessage({ type: 'ready' });
    await retryInit;
    client.dispose();
    expect(workers[1]?.terminated).toBe(true);
  });

  it('propagates real mid-frame Worker error instead of AbortError and emits zero unhandled rejections', async () => {
    const unhandled: unknown[] = [];
    const onUnhandled = (event: PromiseRejectionEvent) => {
      unhandled.push(event.reason);
    };
    const onProcessUnhandled = (reason: unknown) => {
      unhandled.push(reason);
    };
    window.addEventListener('unhandledrejection', onUnhandled);
    process.on('unhandledRejection', onProcessUnhandled);

    try {
      const workers: MockWorker[] = [];
      const client = new EncoderWorkerClient(() => {
        const w = new MockWorker();
        workers.push(w);
        return w;
      });

      const initPromise = client.init();
      workers[0]?.emitMessage({ type: 'ready' });
      await initPromise;

      const job = client.startJob(
        { format: 'GIF', width: 2, height: 2, loopCount: 0, totalFrames: 3 },
        () => undefined,
      );

      await job.sendGifFrame(0, new ArrayBuffer(16), 40, true);
      workers[0]?.emitMessage({ type: 'error', jobId: job.jobId, message: 'Quantizer failed' });

      let sendErr: unknown = null;
      try {
        await job.sendGifFrame(1, new ArrayBuffer(16), 40, true);
      } catch (err) {
        sendErr = err;
      }
      expect(sendErr).toBeInstanceOf(Error);
      if (sendErr instanceof Error) {
        expect(sendErr.message).toBe('Quantizer failed');
        expect(sendErr.name).not.toBe('AbortError');
      }

      await new Promise((r) => setTimeout(r, 10));
      expect(unhandled).toEqual([]);
    } finally {
      window.removeEventListener('unhandledrejection', onUnhandled);
      process.off('unhandledRejection', onProcessUnhandled);
    }
  });

  it('triggers zero unhandled rejections when job.cancel() runs mid-loop without calling finish()', async () => {
    const unhandled: unknown[] = [];
    const onUnhandled = (event: PromiseRejectionEvent) => {
      unhandled.push(event.reason);
    };
    const onProcessUnhandled = (reason: unknown) => {
      unhandled.push(reason);
    };
    window.addEventListener('unhandledrejection', onUnhandled);
    process.on('unhandledRejection', onProcessUnhandled);

    try {
      const workers: MockWorker[] = [];
      const client = new EncoderWorkerClient(() => {
        const w = new MockWorker();
        workers.push(w);
        return w;
      });

      const initPromise = client.init();
      workers[0]?.emitMessage({ type: 'ready' });
      await initPromise;

      const job = client.startJob(
        { format: 'GIF', width: 2, height: 2, loopCount: 0, totalFrames: 4 },
        () => undefined,
      );

      await job.sendGifFrame(0, new ArrayBuffer(16), 40, true);
      await job.sendGifFrame(1, new ArrayBuffer(16), 40, true);
      const pendingSend = job.sendGifFrame(2, new ArrayBuffer(16), 40, true);
      job.cancel();

      let pendingErr: unknown = null;
      try {
        await pendingSend;
      } catch (err) {
        pendingErr = err;
      }
      expect(pendingErr).toMatchObject({ name: 'AbortError' });

      await new Promise((r) => setTimeout(r, 10));
      expect(unhandled).toEqual([]);
    } finally {
      window.removeEventListener('unhandledrejection', onUnhandled);
      process.off('unhandledRejection', onProcessUnhandled);
    }
  });
});

describe('createWorkerDispatcher', () => {
  it('serializes concurrent messages in strict FIFO order while loadCore is pending', async () => {
    const trace: string[] = [];
    const responses: WorkerResponse[] = [];
    const loadDeferred: { resolve?: (core: ClipLoopCore) => void } = {};
    let frameCount = 0;

    const core = createStubCore({
      beginGifSession: () => {
        trace.push('beginGifSession');
        return 101;
      },
      addGifFrameRgba: () => {
        trace.push(`addGifFrame:${frameCount}`);
        frameCount++;
      },
      finishGifSession: () => {
        trace.push('finishGifSession');
        return new Uint8Array([0x47, 0x49, 0x46, 0x38, 0x39, 0x61, 0x3b]);
      },
      disposeSession: () => {
        trace.push('disposeSession');
      },
    });

    const dispatch = createWorkerDispatcher(
      () =>
        new Promise<ClipLoopCore>((resolve) => {
          trace.push('loadCore:start');
          loadDeferred.resolve = resolve;
        }),
      (response) => {
        responses.push(response);
      },
    );

    const pBegin = dispatch({
      type: 'begin',
      jobId: 1,
      format: 'GIF',
      width: 2,
      height: 2,
      loopCount: 0,
      totalFrames: 2,
    });
    const pFrame0 = dispatch({
      type: 'gif-frame',
      jobId: 1,
      index: 0,
      rgbaBuffer: new ArrayBuffer(16),
      delayMs: 50,
      dither: true,
    });
    const pFrame1 = dispatch({
      type: 'gif-frame',
      jobId: 1,
      index: 1,
      rgbaBuffer: new ArrayBuffer(16),
      delayMs: 50,
      dither: true,
    });
    const pFinish = dispatch({ type: 'finish', jobId: 1 });

    // Let the queued begin task invoke loadCore; subsequent tasks wait on messageQueue.
    await Promise.resolve();
    expect(trace).toEqual(['loadCore:start']);

    loadDeferred.resolve?.(core);
    await Promise.all([pBegin, pFrame0, pFrame1, pFinish]);

    expect(trace).toEqual([
      'loadCore:start',
      'beginGifSession',
      'addGifFrame:0',
      'addGifFrame:1',
      'finishGifSession',
      'disposeSession',
    ]);
    expect(responses.map((r) => r.type)).toEqual([
      'frame-ack',
      'progress',
      'frame-ack',
      'progress',
      'complete',
    ]);
  });

  it('recovers loadCore after rejection and emits null ETA while muxing WebM in FIFO order', async () => {
    const responses: WorkerResponse[] = [];
    const core = createStubCore();
    let attempt = 0;

    const dispatch = createWorkerDispatcher(
      async () => {
        attempt++;
        if (attempt === 1) {
          throw new Error('Transient Wasm init failure');
        }
        return core;
      },
      (response) => {
        responses.push(response);
      },
    );

    await Promise.all([
      dispatch({
        type: 'begin',
        jobId: 1,
        format: 'WEBM',
        width: 2,
        height: 2,
        loopCount: 0,
        totalFrames: 1,
      }),
      dispatch({
        type: 'begin',
        jobId: 2,
        format: 'WEBM',
        width: 2,
        height: 2,
        loopCount: 0,
        totalFrames: 1,
      }),
      dispatch({
        type: 'webm-video-chunk',
        jobId: 2,
        index: 0,
        dataBuffer: new ArrayBuffer(4),
        timestampUs: 0,
        isKeyFrame: true,
      }),
      dispatch({ type: 'finish', jobId: 2 }),
    ]);

    expect(attempt).toBe(2);
    expect(responses[0]).toEqual({
      type: 'error',
      jobId: 1,
      message: 'Transient Wasm init failure',
    });
    expect(responses[1]).toEqual({
      type: 'progress',
      jobId: 2,
      currentFrame: 1,
      totalFrames: 1,
      fraction: 1,
      statusText: 'Muxing WebM…',
      estimatedRemainingMs: null,
    });
    expect(responses[2]?.type).toBe('complete');
  });
});
