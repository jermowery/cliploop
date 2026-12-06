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
import { HARDWARE_READBACK_BLOCKED_MESSAGE, createVideoFrameCapturer } from './videoFrameCapture';
import {
  type HiddenVideoHandle,
  type InspectedVideo,
  type SeekableVideo,
  type VideoAudioHints,
  type VideoElementWithAudioHints,
  createHiddenVideoElement,
  ensureVideoReadyForSeek,
  inspectVideoFile,
  probeHasAudio,
  seekVideo,
  throwIfAborted,
} from './videoSeek';
import { type MuxableChunk, encodeAndMuxWebm, interleaveWebmChunks } from './webmPipeline';

export { type EncodedAudioResult, prepareWebmAudio, sliceAndResampleTo48kHz } from './audioEncoder';
export {
  type HiddenVideoHandle,
  type InspectedVideo,
  type SeekableVideo,
  type VideoAudioHints,
  type VideoElementWithAudioHints,
  createHiddenVideoElement,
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
  const hidden = createHiddenVideoElement(objectUrl);
  const { video } = hidden;

  const capturer = createVideoFrameCapturer(
    estimate.width,
    estimate.height,
    settings.format === 'GIF',
    { totalFrames },
  );

  let webmCanvas: HTMLCanvasElement | null = null;

  try {
    await ensureVideoReadyForSeek(video, signal);

    if (settings.format === 'WEBM') {
      webmCanvas = document.createElement('canvas');
      webmCanvas.width = estimate.width;
      webmCanvas.height = estimate.height;
      const ctx = webmCanvas.getContext('2d');
      if (!ctx) {
        throw new Error('Canvas 2D context is unavailable.');
      }
      await encodeAndMuxWebm({
        video,
        canvas: webmCanvas,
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
      });
    } else {
      let anyOpaqueFrame = false;
      const webpQuality = settings.quality / 100;

      for (let i = 0; i < totalFrames; i++) {
        throwIfAborted(signal);
        const tsUs = timestampsUs[i] ?? 0;
        await seekVideo(video, tsUs / 1_000_000, signal);

        if (settings.format === 'GIF') {
          const captured = await capturer.captureRgba(video);
          if (captured.hasOpaquePixels) anyOpaqueFrame = true;
          const delayMs = gifFrameDelaysMs?.[i] ?? 40;
          await job.sendGifFrame(i, captured.buffer, delayMs, settings.dither);
        } else {
          const captured = await capturer.captureWebp(video, webpQuality);
          if (captured.hasOpaquePixels) anyOpaqueFrame = true;
          await job.sendWebpFrame(i, captured.buffer, webpFrameDurationMs);
        }
      }

      if (totalFrames > 0 && !anyOpaqueFrame) {
        throw new Error(HARDWARE_READBACK_BLOCKED_MESSAGE);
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
    capturer.dispose();
    if (webmCanvas) {
      webmCanvas.width = 0;
      webmCanvas.height = 0;
    }
    hidden.cleanup();
  }
}
