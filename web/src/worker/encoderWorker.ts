// SPDX-License-Identifier: GPL-3.0-or-later

import type { OutputFormat, WebmCodec } from '../types';
import { type ClipLoopCore, loadWasmCore } from '../wasm/wasmBridge';

export type WorkerRequest =
  | { type: 'init' }
  | {
      type: 'begin';
      jobId: number;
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
  | {
      type: 'gif-frame';
      jobId: number;
      index: number;
      rgbaBuffer: ArrayBuffer;
      delayMs: number;
      dither: boolean;
    }
  | {
      type: 'webp-frame';
      jobId: number;
      index: number;
      webpBuffer: ArrayBuffer;
      durationMs: number;
    }
  | {
      type: 'webm-video-chunk';
      jobId: number;
      index: number;
      dataBuffer: ArrayBuffer;
      timestampUs: number;
      isKeyFrame: boolean;
    }
  | {
      type: 'webm-audio-chunk';
      jobId: number;
      dataBuffer: ArrayBuffer;
      timestampUs: number;
    }
  | { type: 'finish'; jobId: number }
  | { type: 'cancel'; jobId: number };

export type WorkerResponse =
  | { type: 'ready' }
  | {
      type: 'progress';
      jobId: number;
      currentFrame: number;
      totalFrames: number;
      fraction: number;
      statusText: string;
      estimatedRemainingMs: number | null;
    }
  | { type: 'complete'; jobId: number; resultBuffer: ArrayBuffer }
  | { type: 'error'; jobId: number | null; message: string };

interface ActiveJob {
  jobId: number;
  format: OutputFormat;
  width: number;
  height: number;
  totalFrames: number;
  sessionId: number;
  etaTrackerId: number;
}

interface WorkerScope {
  postMessage(message: WorkerResponse, transfer?: Transferable[]): void;
  addEventListener(type: 'message', listener: (event: MessageEvent<WorkerRequest>) => void): void;
}

const workerScope = globalThis as unknown as WorkerScope;

let corePromise: Promise<ClipLoopCore> | null = null;
let activeJob: ActiveJob | null = null;

function ensureCore(): Promise<ClipLoopCore> {
  if (!corePromise) {
    corePromise = loadWasmCore();
  }
  return corePromise;
}

function toTransferableBuffer(bytes: Uint8Array): ArrayBuffer {
  if (bytes.byteOffset === 0 && bytes.byteLength === bytes.buffer.byteLength) {
    if (bytes.buffer instanceof ArrayBuffer) {
      return bytes.buffer;
    }
  }
  return bytes.slice().buffer;
}

function cleanupActiveJob(core: ClipLoopCore): void {
  if (!activeJob) return;
  try {
    core.disposeSession(activeJob.sessionId);
  } catch {
    // Ignore cleanup errors on disposed sessions.
  }
  try {
    core.disposeEtaTracker(activeJob.etaTrackerId);
  } catch {
    // Ignore cleanup errors on disposed trackers.
  }
  activeJob = null;
}

function postFrameProgress(
  core: ClipLoopCore,
  job: ActiveJob,
  frameIndex: number,
  statusText: string,
): void {
  const currentFrame = frameIndex + 1;
  const remainingMs = core.updateEta(
    job.etaTrackerId,
    currentFrame,
    job.totalFrames,
    performance.now(),
  );
  workerScope.postMessage({
    type: 'progress',
    jobId: job.jobId,
    currentFrame,
    totalFrames: job.totalFrames,
    fraction: job.totalFrames > 0 ? Math.min(1, currentFrame / job.totalFrames) : 0,
    statusText,
    estimatedRemainingMs: remainingMs,
  });
}

async function handleMessage(msg: WorkerRequest): Promise<void> {
  const core = await ensureCore();

  if (msg.type === 'init') {
    workerScope.postMessage({ type: 'ready' });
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
    const etaTrackerId = core.beginEtaTracker();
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
      postFrameProgress(
        core,
        activeJob,
        msg.index,
        `Encoding WebM frame ${msg.index + 1} of ${activeJob.totalFrames}`,
      );
      break;
    }
    case 'webm-audio-chunk': {
      core.addWebmAudioChunk(activeJob.sessionId, new Uint8Array(msg.dataBuffer), msg.timestampUs);
      break;
    }
    case 'finish': {
      const finishedJob = activeJob;
      let bytes: Uint8Array;
      switch (finishedJob.format) {
        case 'GIF':
          bytes = core.finishGifSession(finishedJob.sessionId);
          break;
        case 'WEBP':
          workerScope.postMessage({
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
      core.disposeEtaTracker(finishedJob.etaTrackerId);
      activeJob = null;
      const resultBuffer = toTransferableBuffer(bytes);
      workerScope.postMessage({ type: 'complete', jobId: finishedJob.jobId, resultBuffer }, [
        resultBuffer,
      ]);
      break;
    }
  }
}

workerScope.addEventListener('message', (event) => {
  const msg = event.data;
  void handleMessage(msg).catch((err: unknown) => {
    const message = err instanceof Error ? err.message : 'Worker encoding error.';
    const jobId = 'jobId' in msg ? msg.jobId : null;
    workerScope.postMessage({ type: 'error', jobId, message });
  });
});
