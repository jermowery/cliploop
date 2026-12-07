// SPDX-License-Identifier: GPL-3.0-or-later

import type { ConversionProgress, ConversionSettings, OutputEstimate } from '../types';
import type { ClipLoopCore } from '../wasm/wasmBridge';
import type { WorkerJobHandle } from '../worker/encoderClient';
import type { EncodedAudioResult } from './audioEncoder';
import { selectVp9CodecString } from './capabilities';
import { HARDWARE_READBACK_BLOCKED_MESSAGE, type VideoFrameCapturer } from './videoFrameCapture';
import { seekVideo, throwIfAborted, type SeekableVideo } from './videoSeek';

export type MuxableChunk =
  | { kind: 'video'; index: number; buffer: ArrayBuffer; timestampUs: number; isKeyFrame: boolean }
  | { kind: 'audio'; buffer: ArrayBuffer; timestampUs: number };

export function interleaveWebmChunks(
  videoChunks: ReadonlyArray<Extract<MuxableChunk, { kind: 'video' }>>,
  audioChunks: ReadonlyArray<{ buffer: ArrayBuffer; timestampUs: number }>,
): MuxableChunk[] {
  const merged: MuxableChunk[] = [
    ...videoChunks,
    ...audioChunks.map(
      (chunk): MuxableChunk => ({
        kind: 'audio',
        buffer: chunk.buffer,
        timestampUs: chunk.timestampUs,
      }),
    ),
  ];
  merged.sort((a, b) => {
    if (a.timestampUs !== b.timestampUs) {
      return a.timestampUs - b.timestampUs;
    }
    if (a.kind === b.kind) return 0;
    return a.kind === 'video' ? -1 : 1;
  });
  return merged;
}

export async function resolveVp9CodecForConfig(
  width: number,
  height: number,
  fps: number,
  bitrate: number,
): Promise<string> {
  const preferred = selectVp9CodecString(width, height, fps);
  const candidates = [preferred, 'vp09.00.41.08', 'vp09.00.50.08'];
  for (const codec of candidates) {
    try {
      const support = await VideoEncoder.isConfigSupported({
        codec,
        width,
        height,
        bitrate,
        framerate: fps,
      });
      if (support.supported) {
        return codec;
      }
    } catch {
      // Try next fallback level.
    }
  }
  return preferred;
}

export async function waitForVideoEncoderDrain(
  encoder: VideoEncoder,
  signal: AbortSignal,
): Promise<void> {
  while (encoder.encodeQueueSize >= 4) {
    throwIfAborted(signal);
    await new Promise<void>((resolve) => {
      const onDequeue = () => {
        encoder.removeEventListener('dequeue', onDequeue);
        resolve();
      };
      encoder.addEventListener('dequeue', onDequeue, { once: true });
      window.setTimeout(() => {
        encoder.removeEventListener('dequeue', onDequeue);
        resolve();
      }, 20);
    });
  }
}

export interface EncodeWebmParams {
  video: SeekableVideo & CanvasImageSource;
  canvas: CanvasImageSource;
  ctx: Pick<CanvasRenderingContext2D, 'drawImage'>;
  capturer?: VideoFrameCapturer;
  timestampsUs: Float64Array;
  settings: ConversionSettings;
  estimate: OutputEstimate;
  audioResult: EncodedAudioResult | null;
  core: ClipLoopCore;
  job: WorkerJobHandle;
  signal: AbortSignal;
  onProgress: (progress: ConversionProgress) => void;
}

export async function encodeAndMuxWebm(params: EncodeWebmParams): Promise<void> {
  const {
    video,
    canvas,
    ctx,
    capturer,
    timestampsUs,
    settings,
    estimate,
    audioResult,
    core,
    job,
    signal,
    onProgress,
  } = params;

  const totalFrames = timestampsUs.length;
  const bitrate = core.estimateWebmBitrateBps(
    estimate.width,
    estimate.height,
    settings.fps,
    settings.quality,
  );
  const codecString =
    settings.webmCodec === 'VP9'
      ? await resolveVp9CodecForConfig(estimate.width, estimate.height, settings.fps, bitrate)
      : 'vp8';

  let emittedIndex = 0;
  let encoderError: Error | null = null;
  const encodedVideoChunks: Array<Extract<MuxableChunk, { kind: 'video' }>> = [];

  const videoEncoder = new VideoEncoder({
    output(chunk) {
      const out = new Uint8Array(chunk.byteLength);
      chunk.copyTo(out);
      encodedVideoChunks.push({
        kind: 'video',
        index: emittedIndex++,
        buffer: out.buffer,
        timestampUs: chunk.timestamp,
        isKeyFrame: chunk.type === 'key',
      });
    },
    error(err) {
      encoderError = err instanceof Error ? err : new Error(String(err));
    },
  });

  const closeEncoderOnAbort = () => {
    if (videoEncoder.state !== 'closed') {
      try {
        videoEncoder.close();
      } catch {
        // Ignore close errors during abort.
      }
    }
  };
  signal.addEventListener('abort', closeEncoderOnAbort, { once: true });

  const etaTrackerId = core.beginEtaTracker();
  try {
    videoEncoder.configure({
      codec: codecString,
      width: estimate.width,
      height: estimate.height,
      bitrate,
      framerate: settings.fps,
    });

    const startUs = timestampsUs[0] ?? 0;
    const frameDurationUs = Math.round(1_000_000 / Math.max(1, settings.fps));
    let anyOpaqueFrame = totalFrames === 0;

    for (let i = 0; i < totalFrames; i++) {
      throwIfAborted(signal);
      if (encoderError) throw encoderError;
      await waitForVideoEncoderDrain(videoEncoder, signal);
      const tsUs = timestampsUs[i] ?? 0;
      await seekVideo(video, tsUs / 1_000_000, signal);
      if (capturer && video instanceof HTMLVideoElement && canvas instanceof HTMLCanvasElement) {
        const stats = await capturer.drawToCanvas(video, canvas, ctx);
        if (stats.hasOpaquePixels) anyOpaqueFrame = true;
      } else {
        ctx.drawImage(video, 0, 0, estimate.width, estimate.height);
        anyOpaqueFrame = true;
      }

      const relativeUs = Math.max(0, Math.round(tsUs - startUs));
      const videoFrame = new VideoFrame(canvas, {
        timestamp: relativeUs,
        duration: frameDurationUs,
      });
      try {
        videoEncoder.encode(videoFrame, { keyFrame: i % Math.max(1, settings.fps) === 0 });
      } finally {
        videoFrame.close();
      }

      const encodedFrames = i + 1;
      const estimatedRemainingMs = core.updateEta(
        etaTrackerId,
        encodedFrames,
        totalFrames,
        performance.now(),
      );
      onProgress({
        currentFrame: encodedFrames,
        totalFrames,
        fraction: totalFrames > 0 ? (encodedFrames / totalFrames) * 0.85 : 0.85,
        statusText: `Encoding WebM frame ${encodedFrames} of ${totalFrames}`,
        estimatedRemainingMs,
      });
    }

    throwIfAborted(signal);
    if (!anyOpaqueFrame) {
      throw new Error(HARDWARE_READBACK_BLOCKED_MESSAGE);
    }
    await videoEncoder.flush();
    throwIfAborted(signal);
    if (encoderError) throw encoderError;

    const interleaved = interleaveWebmChunks(encodedVideoChunks, audioResult?.chunks ?? []);
    for (const chunk of interleaved) {
      throwIfAborted(signal);
      if (chunk.kind === 'video') {
        job.sendWebmVideoChunk(chunk.index, chunk.buffer, chunk.timestampUs, chunk.isKeyFrame);
      } else {
        job.sendWebmAudioChunk(chunk.buffer, chunk.timestampUs);
      }
    }
  } finally {
    signal.removeEventListener('abort', closeEncoderOnAbort);
    try {
      core.disposeEtaTracker(etaTrackerId);
    } catch {
      // Ignore cleanup errors on disposed trackers.
    }
    if (videoEncoder.state !== 'closed') {
      try {
        videoEncoder.close();
      } catch {
        // Ignore close errors.
      }
    }
  }
}
