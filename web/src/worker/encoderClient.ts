// SPDX-License-Identifier: GPL-3.0-or-later

import type { ConversionProgress, OutputFormat, WebmCodec } from '../types';
import type { WorkerRequest, WorkerResponse } from './workerProtocol';

export interface BeginWorkerJobParams {
  format: OutputFormat;
  width: number;
  height: number;
  loopCount: number;
  totalFrames: number;
  webmCodec?: WebmCodec;
  hasAudio?: boolean;
  audioSampleRate?: number;
  audioChannels?: number;
  opusCodecPrivate?: ArrayBuffer | null;
}

export interface WorkerLike {
  postMessage(message: WorkerRequest, transfer?: Transferable[]): void;
  addEventListener(type: 'message', listener: (event: MessageEvent<WorkerResponse>) => void): void;
  addEventListener(type: 'error', listener: (event: ErrorEvent) => void): void;
  removeEventListener(
    type: 'message',
    listener: (event: MessageEvent<WorkerResponse>) => void,
  ): void;
  removeEventListener(type: 'error', listener: (event: ErrorEvent) => void): void;
  terminate(): void;
}

export interface WorkerJobHandle {
  jobId: number;
  sendGifFrame: (
    index: number,
    rgbaBuffer: ArrayBuffer,
    delayMs: number,
    dither: boolean,
  ) => Promise<void>;
  sendWebpFrame: (index: number, webpBuffer: ArrayBuffer, durationMs: number) => Promise<void>;
  sendWebmVideoChunk: (
    index: number,
    dataBuffer: ArrayBuffer,
    timestampUs: number,
    isKeyFrame: boolean,
  ) => void;
  sendWebmAudioChunk: (dataBuffer: ArrayBuffer, timestampUs: number) => void;
  finish: () => Promise<Uint8Array>;
  cancel: () => void;
}

const MAX_IN_FLIGHT_FRAMES = 2;

export class EncoderWorkerClient {
  private worker: WorkerLike | null = null;
  private nextJobId = 1;
  private readyPromise: Promise<void> | null = null;
  private readonly createWorker: () => WorkerLike;

  constructor(
    createWorker: () => WorkerLike = () =>
      new Worker(new URL('./encoderWorker.ts', import.meta.url), { type: 'module' }),
  ) {
    this.createWorker = createWorker;
  }

  private ensureWorker(): WorkerLike {
    if (!this.worker) {
      this.worker = this.createWorker();
    }
    return this.worker;
  }

  private resetWorker(): void {
    this.worker?.terminate();
    this.worker = null;
    this.readyPromise = null;
  }

  async init(): Promise<void> {
    if (this.readyPromise) return this.readyPromise;
    const worker = this.ensureWorker();
    this.readyPromise = new Promise<void>((resolve, reject) => {
      const cleanup = () => {
        worker.removeEventListener('message', onMessage);
        worker.removeEventListener('error', onError);
      };
      const onMessage = (event: MessageEvent<WorkerResponse>) => {
        if (event.data.type === 'ready') {
          cleanup();
          resolve();
        } else if (event.data.type === 'error' && event.data.jobId === null) {
          cleanup();
          this.resetWorker();
          reject(new Error(event.data.message));
        }
      };
      const onError = (event: ErrorEvent) => {
        cleanup();
        this.resetWorker();
        reject(new Error(event.message || 'Failed to start encoder worker.'));
      };
      worker.addEventListener('message', onMessage);
      worker.addEventListener('error', onError);
      worker.postMessage({ type: 'init' } satisfies WorkerRequest);
    });
    return this.readyPromise;
  }

  startJob(
    params: BeginWorkerJobParams,
    onProgress: (progress: ConversionProgress) => void,
  ): WorkerJobHandle {
    const worker = this.ensureWorker();
    const jobId = this.nextJobId++;
    let settled = false;
    let terminalError: Error | null = null;
    let inFlightCount = 0;
    const ackQueue: Array<{ resolve: () => void; reject: (err: Error) => void }> = [];

    let resolveResult: ((bytes: Uint8Array) => void) | null = null;
    let rejectResult: ((error: Error) => void) | null = null;

    const resultPromise = new Promise<Uint8Array>((resolve, reject) => {
      resolveResult = resolve;
      rejectResult = reject;
    });
    // Prevent unhandled rejection noise when abort/error occurs before finish() is awaited.
    void resultPromise.catch(() => undefined);

    const releaseAckWaiters = (error?: Error) => {
      while (ackQueue.length > 0) {
        const waiter = ackQueue.shift();
        if (waiter) {
          if (error) {
            waiter.reject(error);
          } else {
            waiter.resolve();
          }
        }
      }
    };

    const cleanup = () => {
      worker.removeEventListener('message', onMessage);
      worker.removeEventListener('error', onError);
    };

    const failJob = (error: Error, terminateWorker: boolean) => {
      if (settled) return;
      settled = true;
      terminalError = error;
      cleanup();
      if (terminateWorker) {
        this.resetWorker();
      }
      releaseAckWaiters(error);
      rejectResult?.(error);
    };

    const onMessage = (event: MessageEvent<WorkerResponse>) => {
      const msg = event.data;
      if (msg.type === 'ready') return;
      if (msg.jobId !== jobId && msg.jobId !== null) return;

      if (msg.type === 'frame-ack') {
        inFlightCount = Math.max(0, inFlightCount - 1);
        const waiter = ackQueue.shift();
        waiter?.resolve();
      } else if (msg.type === 'progress') {
        onProgress({
          currentFrame: msg.currentFrame,
          totalFrames: msg.totalFrames,
          fraction: msg.fraction,
          statusText: msg.statusText,
          estimatedRemainingMs: msg.estimatedRemainingMs,
        });
      } else if (msg.type === 'complete') {
        if (settled) return;
        settled = true;
        cleanup();
        releaseAckWaiters();
        resolveResult?.(new Uint8Array(msg.resultBuffer));
      } else if (msg.type === 'error') {
        failJob(new Error(msg.message), false);
      }
    };

    const onError = (event: ErrorEvent) => {
      failJob(new Error(event.message || 'Encoder worker crashed.'), true);
    };

    worker.addEventListener('message', onMessage);
    worker.addEventListener('error', onError);

    const transfers: Transferable[] = [];
    if (params.opusCodecPrivate) {
      transfers.push(params.opusCodecPrivate);
    }

    worker.postMessage(
      {
        type: 'begin',
        jobId,
        format: params.format,
        width: params.width,
        height: params.height,
        loopCount: params.loopCount,
        totalFrames: params.totalFrames,
        webmCodec: params.webmCodec,
        hasAudio: params.hasAudio,
        audioSampleRate: params.audioSampleRate,
        audioChannels: params.audioChannels,
        opusCodecPrivate: params.opusCodecPrivate ?? null,
      } satisfies WorkerRequest,
      transfers,
    );

    const waitForSlot = async (): Promise<void> => {
      if (settled) {
        throw terminalError ?? new DOMException('Conversion cancelled', 'AbortError');
      }
      if (inFlightCount < MAX_IN_FLIGHT_FRAMES) {
        return;
      }
      await new Promise<void>((resolve, reject) => {
        ackQueue.push({ resolve, reject });
      });
    };

    return {
      jobId,
      async sendGifFrame(index, rgbaBuffer, delayMs, dither) {
        await waitForSlot();
        if (settled) {
          throw terminalError ?? new DOMException('Conversion cancelled', 'AbortError');
        }
        inFlightCount++;
        worker.postMessage(
          { type: 'gif-frame', jobId, index, rgbaBuffer, delayMs, dither } satisfies WorkerRequest,
          [rgbaBuffer],
        );
      },
      async sendWebpFrame(index, webpBuffer, durationMs) {
        await waitForSlot();
        if (settled) {
          throw terminalError ?? new DOMException('Conversion cancelled', 'AbortError');
        }
        inFlightCount++;
        worker.postMessage(
          { type: 'webp-frame', jobId, index, webpBuffer, durationMs } satisfies WorkerRequest,
          [webpBuffer],
        );
      },
      sendWebmVideoChunk(index, dataBuffer, timestampUs, isKeyFrame) {
        if (settled) {
          throw terminalError ?? new DOMException('Conversion cancelled', 'AbortError');
        }
        worker.postMessage(
          {
            type: 'webm-video-chunk',
            jobId,
            index,
            dataBuffer,
            timestampUs,
            isKeyFrame,
          } satisfies WorkerRequest,
          [dataBuffer],
        );
      },
      sendWebmAudioChunk(dataBuffer, timestampUs) {
        if (settled) {
          throw terminalError ?? new DOMException('Conversion cancelled', 'AbortError');
        }
        worker.postMessage(
          { type: 'webm-audio-chunk', jobId, dataBuffer, timestampUs } satisfies WorkerRequest,
          [dataBuffer],
        );
      },
      finish() {
        if (!settled) {
          worker.postMessage({ type: 'finish', jobId } satisfies WorkerRequest);
        }
        return resultPromise;
      },
      cancel() {
        // Terminate immediately so queued Wasm frames stop burning CPU right away.
        failJob(new DOMException('Conversion cancelled', 'AbortError'), true);
      },
    };
  }

  dispose(): void {
    this.resetWorker();
  }
}
