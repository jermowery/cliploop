// SPDX-License-Identifier: GPL-3.0-or-later

/// <reference lib="webworker" />

import type { OutputFormat } from '../types';
import { type ClipLoopCore, loadWasmCore } from '../wasm/wasmBridge';
import type { WorkerRequest, WorkerResponse } from './workerProtocol';

export type { WorkerRequest, WorkerResponse };

interface ActiveJob {
  jobId: number;
  format: OutputFormat;
  width: number;
  height: number;
  totalFrames: number;
  sessionId: number;
  etaTrackerId: number | null;
}

function toTransferableBuffer(bytes: Uint8Array): ArrayBuffer {
  if (
    bytes.byteOffset === 0 &&
    bytes.byteLength === bytes.buffer.byteLength &&
    bytes.buffer instanceof ArrayBuffer
  ) {
    return bytes.buffer;
  }
  return bytes.slice().buffer;
}

export function createWorkerDispatcher(
  loadCore: () => Promise<ClipLoopCore>,
  postResponse: (response: WorkerResponse, transfer?: Transferable[]) => void,
): (msg: WorkerRequest) => Promise<void> {
  let corePromise: Promise<ClipLoopCore> | null = null;
  let activeJob: ActiveJob | null = null;
  let messageQueue: Promise<void> = Promise.resolve();

  function ensureCore(): Promise<ClipLoopCore> {
    if (!corePromise) {
      corePromise = loadCore().catch((err: unknown) => {
        corePromise = null;
        throw err;
      });
    }
    return corePromise;
  }

  function cleanupActiveJob(core: ClipLoopCore): void {
    if (!activeJob) return;
    const job = activeJob;
    activeJob = null;
    try {
      core.disposeSession(job.sessionId);
    } catch {
      // Ignore cleanup errors on already-finished sessions.
    }
    if (job.etaTrackerId !== null) {
      try {
        core.disposeEtaTracker(job.etaTrackerId);
      } catch {
        // Ignore cleanup errors on disposed trackers.
      }
    }
  }

  function postFrameProgress(
    core: ClipLoopCore,
    job: ActiveJob,
    frameIndex: number,
    statusText: string,
  ): void {
    const currentFrame = frameIndex + 1;
    const remainingMs =
      job.etaTrackerId !== null
        ? core.updateEta(job.etaTrackerId, currentFrame, job.totalFrames, performance.now())
        : null;
    postResponse({
      type: 'progress',
      jobId: job.jobId,
      currentFrame,
      totalFrames: job.totalFrames,
      fraction: job.totalFrames > 0 ? Math.min(1, currentFrame / job.totalFrames) : 0,
      statusText,
      estimatedRemainingMs: remainingMs,
    });
  }

  async function processMessage(msg: WorkerRequest): Promise<void> {
    let resolvedCore: ClipLoopCore | null = null;
    try {
      const core = await ensureCore();
      resolvedCore = core;

      if (msg.type === 'init') {
        postResponse({ type: 'ready' });
        return;
      }

      if (msg.type === 'cancel') {
        if (activeJob && activeJob.jobId === msg.jobId) {
          cleanupActiveJob(core);
        }
        return;
      }

      if (msg.type === 'begin') {
        cleanupActiveJob(core);
        let sessionId: number;
        switch (msg.format) {
          case 'GIF':
            sessionId = core.beginGifSession(msg.width, msg.height, msg.loopCount);
            break;
          case 'WEBP':
            sessionId = core.beginWebpSession(msg.width, msg.height, msg.loopCount);
            break;
          case 'WEBM':
            sessionId = core.beginWebmSession(
              msg.width,
              msg.height,
              msg.webmCodec ?? 'VP8',
              Boolean(msg.hasAudio),
              msg.audioSampleRate ?? 48_000,
              msg.audioChannels ?? 2,
              msg.opusCodecPrivate ? new Uint8Array(msg.opusCodecPrivate) : undefined,
            );
            break;
        }
        // WebM computes unified ETA during the 0..85% WebCodecs encode loop on the main thread.
        const etaTrackerId = msg.format === 'WEBM' ? null : core.beginEtaTracker();
        activeJob = {
          jobId: msg.jobId,
          format: msg.format,
          width: msg.width,
          height: msg.height,
          totalFrames: msg.totalFrames,
          sessionId,
          etaTrackerId,
        };
        return;
      }

      if (!activeJob || activeJob.jobId !== msg.jobId) {
        return;
      }

      switch (msg.type) {
        case 'gif-frame': {
          core.addGifFrameRgba(
            activeJob.sessionId,
            new Uint8Array(msg.rgbaBuffer),
            msg.delayMs,
            msg.dither,
          );
          postResponse({ type: 'frame-ack', jobId: activeJob.jobId, index: msg.index });
          postFrameProgress(
            core,
            activeJob,
            msg.index,
            `Encoding GIF frame ${msg.index + 1} of ${activeJob.totalFrames}`,
          );
          break;
        }
        case 'webp-frame': {
          core.addWebpFrame(activeJob.sessionId, new Uint8Array(msg.webpBuffer), msg.durationMs);
          postResponse({ type: 'frame-ack', jobId: activeJob.jobId, index: msg.index });
          postFrameProgress(
            core,
            activeJob,
            msg.index,
            `Encoding WebP frame ${msg.index + 1} of ${activeJob.totalFrames}`,
          );
          break;
        }
        case 'webm-video-chunk': {
          core.addWebmVideoChunk(
            activeJob.sessionId,
            new Uint8Array(msg.dataBuffer),
            msg.timestampUs,
            msg.isKeyFrame,
          );
          postFrameProgress(core, activeJob, msg.index, 'Muxing WebM…');
          break;
        }
        case 'webm-audio-chunk': {
          core.addWebmAudioChunk(
            activeJob.sessionId,
            new Uint8Array(msg.dataBuffer),
            msg.timestampUs,
          );
          break;
        }
        case 'finish': {
          const finishedJob = activeJob;
          activeJob = null;
          try {
            let bytes: Uint8Array;
            switch (finishedJob.format) {
              case 'GIF':
                bytes = core.finishGifSession(finishedJob.sessionId);
                break;
              case 'WEBP':
                postResponse({
                  type: 'progress',
                  jobId: finishedJob.jobId,
                  currentFrame: finishedJob.totalFrames,
                  totalFrames: finishedJob.totalFrames,
                  fraction: 0.98,
                  statusText: 'Muxing Animated WebP…',
                  estimatedRemainingMs: null,
                });
                bytes = core.finishWebpSession(finishedJob.sessionId);
                break;
              case 'WEBM':
                bytes = core.finishWebmSession(finishedJob.sessionId);
                break;
            }
            const resultBuffer = toTransferableBuffer(bytes);
            postResponse({ type: 'complete', jobId: finishedJob.jobId, resultBuffer }, [
              resultBuffer,
            ]);
          } finally {
            try {
              core.disposeSession(finishedJob.sessionId);
            } catch {
              // Ignore if finish already removed the session.
            }
            if (finishedJob.etaTrackerId !== null) {
              try {
                core.disposeEtaTracker(finishedJob.etaTrackerId);
              } catch {
                // Ignore cleanup errors.
              }
            }
          }
          break;
        }
      }
    } catch (err: unknown) {
      if (resolvedCore) {
        cleanupActiveJob(resolvedCore);
      }
      const message = err instanceof Error ? err.message : 'Worker encoding error.';
      const jobId = 'jobId' in msg ? msg.jobId : null;
      postResponse({ type: 'error', jobId, message });
    }
  }

  return (msg: WorkerRequest): Promise<void> => {
    const next = messageQueue.then(() => processMessage(msg));
    messageQueue = next.catch(() => undefined);
    return next;
  };
}

if (
  typeof DedicatedWorkerGlobalScope !== 'undefined' &&
  self instanceof DedicatedWorkerGlobalScope
) {
  const workerSelf = self;
  const dispatch = createWorkerDispatcher(loadWasmCore, (response, transfer) => {
    if (transfer && transfer.length > 0) {
      workerSelf.postMessage(response, transfer);
    } else {
      workerSelf.postMessage(response);
    }
  });
  workerSelf.addEventListener('message', (event: MessageEvent<WorkerRequest>) => {
    void dispatch(event.data);
  });
}
