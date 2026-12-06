// SPDX-License-Identifier: GPL-3.0-or-later

import type { ConversionProgress, OutputFormat, WebmCodec } from '../types';
import type { WorkerRequest, WorkerResponse } from './encoderWorker';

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

export class EncoderWorkerClient {
  private worker: Worker | null = null;
  private nextJobId = 1;
  private readyPromise: Promise<void> | null = null;

  private ensureWorker(): Worker {
    if (!this.worker) {
      this.worker = new Worker(new URL('./encoderWorker.ts', import.meta.url), {
        type: 'module',
      });
    }
    return this.worker;
  }

  async init(): Promise<void> {
    if (this.readyPromise) return this.readyPromise;
    const worker = this.ensureWorker();
    this.readyPromise = new Promise<void>((resolve, reject) => {
      const onMessage = (event: MessageEvent<WorkerResponse>) => {
        if (event.data.type === 'ready') {
          worker.removeEventListener('message', onMessage);
          worker.removeEventListener('error', onError);
          resolve();
        } else if (event.data.type === 'error' && event.data.jobId === null) {
          worker.removeEventListener('message', onMessage);
          worker.removeEventListener('error', onError);
          reject(new Error(event.data.message));
        }
      };
      const onError = (event: ErrorEvent) => {
        worker.removeEventListener('message', onMessage);
        worker.removeEventListener('error', onError);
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
  ): {
    jobId: number;
    sendGifFrame: (
      index: number,
      rgbaBuffer: ArrayBuffer,
      delayMs: number,
      dither: boolean,
    ) => void;
    sendWebpFrame: (index: number, webpBuffer: ArrayBuffer, durationMs: number) => void;
    sendWebmVideoChunk: (
      index: number,
      dataBuffer: ArrayBuffer,
      timestampUs: number,
      isKeyFrame: boolean,
    ) => void;
    sendWebmAudioChunk: (dataBuffer: ArrayBuffer, timestampUs: number) => void;
    finish: () => Promise<Uint8Array>;
    cancel: () => void;
  } {
    const worker = this.ensureWorker();
    const jobId = this.nextJobId++;
    let settled = false;
    let resolveResult: ((bytes: Uint8Array) => void) | null = null;
    let rejectResult: ((error: Error) => void) | null = null;

    const resultPromise = new Promise<Uint8Array>((resolve, reject) => {
      resolveResult = resolve;
      rejectResult = reject;
    });

    const cleanup = () => {
      worker.removeEventListener('message', onMessage);
      worker.removeEventListener('error', onError);
    };

    const onMessage = (event: MessageEvent<WorkerResponse>) => {
      const msg = event.data;
      if (msg.type === 'ready') return;
      if (msg.jobId !== jobId && msg.jobId !== null) return;
      if (msg.type === 'progress') {
        onProgress({
          currentFrame: msg.currentFrame,
          totalFrames: msg.totalFrames,
          fraction: msg.fraction,
          statusText: msg.statusText,
          estimatedRemainingMs: msg.estimatedRemainingMs,
        });
      } else if (msg.type === 'complete') {
        settled = true;
        cleanup();
        resolveResult?.(new Uint8Array(msg.resultBuffer));
      } else if (msg.type === 'error') {
        settled = true;
        cleanup();
        rejectResult?.(new Error(msg.message));
      }
    };

    const onError = (event: ErrorEvent) => {
      if (settled) return;
      settled = true;
      cleanup();
      rejectResult?.(new Error(event.message || 'Encoder worker crashed.'));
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

    return {
      jobId,
      sendGifFrame(index, rgbaBuffer, delayMs, dither) {
        worker.postMessage(
          { type: 'gif-frame', jobId, index, rgbaBuffer, delayMs, dither } satisfies WorkerRequest,
          [rgbaBuffer],
        );
      },
      sendWebpFrame(index, webpBuffer, durationMs) {
        worker.postMessage(
          { type: 'webp-frame', jobId, index, webpBuffer, durationMs } satisfies WorkerRequest,
          [webpBuffer],
        );
      },
      sendWebmVideoChunk(index, dataBuffer, timestampUs, isKeyFrame) {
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
        worker.postMessage(
          { type: 'webm-audio-chunk', jobId, dataBuffer, timestampUs } satisfies WorkerRequest,
          [dataBuffer],
        );
      },
      finish() {
        worker.postMessage({ type: 'finish', jobId } satisfies WorkerRequest);
        return resultPromise;
      },
      cancel() {
        if (!settled) {
          settled = true;
          cleanup();
          worker.postMessage({ type: 'cancel', jobId } satisfies WorkerRequest);
          rejectResult?.(new DOMException('Conversion cancelled', 'AbortError'));
        }
      },
    };
  }

  dispose(): void {
    this.worker?.terminate();
    this.worker = null;
    this.readyPromise = null;
  }
}
