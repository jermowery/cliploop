// SPDX-License-Identifier: GPL-3.0-or-later

import {
  FORMAT_META,
  type BrowserCapabilities,
  type ConversionProgress,
  type ConversionResult,
  type ConversionSettings,
  type OutputEstimate,
  type VideoInfo,
} from '../types';
import { buildOutputFileName } from '../ui/formatters';
import type { ClipLoopCore } from '../wasm/wasmBridge';
import type { EncoderWorkerClient } from '../worker/encoderClient';
import { type EncodedAudioResult, prepareWebmAudio } from './audioEncoder';
import {
  type InspectedVideo,
  type SeekableVideo,
  type VideoAudioHints,
  type VideoElementWithAudioHints,
  ensureVideoReadyForSeek,
  inspectVideoFile,
  probeHasAudio,
  seekVideo,
  throwIfAborted,
} from './videoSeek';
import { type MuxableChunk, encodeAndMuxWebm, interleaveWebmChunks } from './webmPipeline';

export { type EncodedAudioResult, prepareWebmAudio, sliceAndResampleTo48kHz } from './audioEncoder';
export {
  type InspectedVideo,
  type SeekableVideo,
  type VideoAudioHints,
  type VideoElementWithAudioHints,
  ensureVideoReadyForSeek,
  inspectVideoFile,
  probeHasAudio,
  seekVideo,
  throwIfAborted,
};
export { type MuxableChunk, interleaveWebmChunks };

export interface ConvertVideoParams {
  file: File;
  videoInfo: VideoInfo;
  settings: ConversionSettings;
  estimate: OutputEstimate;
  capabilities: BrowserCapabilities;
  core: ClipLoopCore;
  workerClient: EncoderWorkerClient;
  signal: AbortSignal;
  onProgress: (progress: ConversionProgress) => void;
}

async function canvasToWebpBytes(canvas: HTMLCanvasElement, quality: number): Promise<ArrayBuffer> {
  const blob = await new Promise<Blob | null>((resolve) => {
    canvas.toBlob((result) => resolve(result), 'image/webp', quality);
  });
  if (!blob || blob.type !== 'image/webp') {
    throw new Error('Browser failed to encode a WebP frame.');
  }
  return blob.arrayBuffer();
}

function getTransferableRgbaBuffer(imageData: ImageData): ArrayBuffer {
  const data = imageData.data;
  if (
    data.byteOffset === 0 &&
    data.byteLength === data.buffer.byteLength &&
    data.buffer instanceof ArrayBuffer
  ) {
    return data.buffer;
  }
  return new Uint8Array(data.buffer, data.byteOffset, data.byteLength).slice().buffer;
}

export async function convertVideoInBrowser(params: ConvertVideoParams): Promise<ConversionResult> {
  const {
    file,
    videoInfo,
    settings,
    estimate,
    capabilities,
    core,
    workerClient,
    signal,
    onProgress,
  } = params;

  throwIfAborted(signal);
  await workerClient.init();
  throwIfAborted(signal);

  const timestampsUs = core.computeSampleTimestampsUs(
    settings.startMs,
    settings.endMs,
    settings.fps,
  );
  const totalFrames = timestampsUs.length;
  const clipDurationMs = Math.max(100, settings.endMs - settings.startMs);
  const gifFrameDelaysMs =
    settings.format === 'GIF' ? core.computeGifFrameDelaysMs(clipDurationMs, totalFrames) : null;
  const webpFrameDurationMs =
    settings.format === 'WEBP' ? core.computeWebpFrameDurationMs(settings.fps) : 0;

  let audioResult: EncodedAudioResult | null = null;
  if (settings.format === 'WEBM' && settings.includeAudio && videoInfo.hasAudio) {
    onProgress({
      currentFrame: 0,
      totalFrames,
      fraction: 0,
      statusText: 'Preparing audio track…',
      estimatedRemainingMs: null,
    });
    audioResult = await prepareWebmAudio(
      file,
      settings.startMs,
      settings.endMs,
      capabilities,
      signal,
      videoInfo.hasAudioConfirmed,
    );
    throwIfAborted(signal);
  }

  const hasWebmAudio = Boolean(audioResult && audioResult.chunks.length > 0);
  const job = workerClient.startJob(
    {
      format: settings.format,
      width: estimate.width,
      height: estimate.height,
      loopCount: settings.loopCount,
      totalFrames,
      webmCodec: settings.webmCodec,
      hasAudio: hasWebmAudio,
      audioSampleRate: audioResult?.sampleRate,
      audioChannels: audioResult?.channels,
      opusCodecPrivate: audioResult?.codecPrivate ?? null,
    },
    (progress) => {
      if (settings.format === 'WEBM') {
        onProgress({
          ...progress,
          currentFrame: totalFrames,
          fraction: 0.85 + 0.15 * progress.fraction,
          statusText: 'Muxing WebM…',
          estimatedRemainingMs: null,
        });
      } else {
        onProgress(progress);
      }
    },
  );

  const onAbort = () => {
    job.cancel();
  };
  signal.addEventListener('abort', onAbort, { once: true });

  const objectUrl = URL.createObjectURL(file);
  const video = document.createElement('video');
  video.preload = 'auto';
  video.muted = true;
  video.playsInline = true;
  video.src = objectUrl;

  const canvas = document.createElement('canvas');
  canvas.width = estimate.width;
  canvas.height = estimate.height;
  const ctx = canvas.getContext('2d', { willReadFrequently: settings.format === 'GIF' });

  try {
    if (!ctx) {
      throw new Error('Canvas 2D context is unavailable.');
    }

    await ensureVideoReadyForSeek(video, signal);

    if (settings.format === 'WEBM') {
      await encodeAndMuxWebm({
        video,
        canvas,
        ctx,
        timestampsUs,
        settings,
        estimate,
        audioResult,
        core,
        job,
        signal,
        onProgress,
      });
    } else {
      for (let i = 0; i < totalFrames; i++) {
        throwIfAborted(signal);
        const tsUs = timestampsUs[i] ?? 0;
        await seekVideo(video, tsUs / 1_000_000, signal);
        ctx.drawImage(video, 0, 0, estimate.width, estimate.height);

        if (settings.format === 'GIF') {
          const delayMs = gifFrameDelaysMs?.[i] ?? 40;
          const imageData = ctx.getImageData(0, 0, estimate.width, estimate.height);
          await job.sendGifFrame(i, getTransferableRgbaBuffer(imageData), delayMs, settings.dither);
        } else {
          const webpQuality = settings.quality / 100;
          const webpBuffer = await canvasToWebpBytes(canvas, webpQuality);
          await job.sendWebpFrame(i, webpBuffer, webpFrameDurationMs);
        }
      }
    }

    throwIfAborted(signal);
    const bytes = await job.finish();
    const meta = FORMAT_META[settings.format];
    const safeBytes =
      bytes.buffer instanceof ArrayBuffer
        ? new Uint8Array(bytes.buffer, bytes.byteOffset, bytes.byteLength)
        : bytes.slice();
    const outputBlob = new Blob([safeBytes], { type: meta.mimeType });

    return {
      format: settings.format,
      blob: outputBlob,
      mimeType: meta.mimeType,
      fileName: buildOutputFileName(videoInfo.displayName, settings.format),
      width: estimate.width,
      height: estimate.height,
      frameCount: totalFrames,
      durationMs: clipDurationMs,
      fileSizeBytes: outputBlob.size,
      audioOmittedNotice: audioResult?.omittedNotice ?? null,
    };
  } catch (err) {
    job.cancel();
    throw err;
  } finally {
    signal.removeEventListener('abort', onAbort);
    canvas.width = 0;
    canvas.height = 0;
    video.removeAttribute('src');
    video.load();
    URL.revokeObjectURL(objectUrl);
  }
}
