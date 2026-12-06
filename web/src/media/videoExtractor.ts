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
import { selectVp9CodecString } from './capabilities';

export interface InspectedVideo {
  videoInfo: VideoInfo;
  previewThumbnailUrl: string | null;
}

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

export interface SeekableVideo {
  duration: number;
  readyState: number;
  currentTime: number;
  addEventListener(
    type: string,
    listener: EventListenerOrEventListenerObject,
    options?: boolean | AddEventListenerOptions,
  ): void;
  removeEventListener(
    type: string,
    listener: EventListenerOrEventListenerObject,
    options?: boolean | EventListenerOptions,
  ): void;
}

export interface VideoAudioHints {
  mozHasAudio?: boolean;
  webkitAudioDecodedByteCount?: number;
  audioTracks?: { length: number };
}

export type VideoElementWithAudioHints = HTMLVideoElement & VideoAudioHints;

export type MuxableChunk =
  | { kind: 'video'; index: number; buffer: ArrayBuffer; timestampUs: number; isKeyFrame: boolean }
  | { kind: 'audio'; buffer: ArrayBuffer; timestampUs: number };

const AUDIO_OMITTED_UNSUPPORTED =
  'Audio omitted (device lacks compatible WebM audio encoding for this track).';

export function throwIfAborted(signal?: AbortSignal): void {
  if (signal?.aborted) {
    throw new DOMException('Conversion cancelled', 'AbortError');
  }
}

function waitForVideoEvent(
  video: SeekableVideo,
  eventName: string,
  signal?: AbortSignal,
  timeoutMs = 10_000,
): Promise<void> {
  return new Promise((resolve, reject) => {
    if (signal?.aborted) {
      reject(new DOMException('Conversion cancelled', 'AbortError'));
      return;
    }

    const timer = window.setTimeout(() => {
      cleanup();
      reject(new Error(`Timed out waiting for video ${eventName}.`));
    }, timeoutMs);

    const onEvent = () => {
      cleanup();
      resolve();
    };
    const onError = () => {
      cleanup();
      reject(new Error('Unable to read the selected video.'));
    };
    const onAbort = () => {
      cleanup();
      reject(new DOMException('Conversion cancelled', 'AbortError'));
    };

    const cleanup = () => {
      window.clearTimeout(timer);
      video.removeEventListener(eventName, onEvent);
      video.removeEventListener('error', onError);
      signal?.removeEventListener('abort', onAbort);
    };

    video.addEventListener(eventName, onEvent, { once: true });
    video.addEventListener('error', onError, { once: true });
    signal?.addEventListener('abort', onAbort, { once: true });
  });
}

export async function ensureVideoReadyForSeek(
  video: HTMLVideoElement,
  signal?: AbortSignal,
): Promise<void> {
  video.load();
  if (video.readyState < 1) {
    await waitForVideoEvent(video, 'loadedmetadata', signal);
  }
  if (!Number.isFinite(video.duration)) {
    await seekVideo(video, 1e7, signal);
  }
  if (video.readyState < 2) {
    // Detached <video preload="auto"> on iOS Safari can stay at readyState === 1 until seeked.
    const kickTimer = window.setTimeout(() => {
      if (video.readyState < 2) {
        video.currentTime = 0.001;
      }
    }, 300);
    try {
      await waitForVideoEvent(video, 'loadeddata', signal);
    } finally {
      window.clearTimeout(kickTimer);
    }
  }
}

export async function seekVideo(
  video: SeekableVideo,
  targetSec: number,
  signal?: AbortSignal,
): Promise<void> {
  throwIfAborted(signal);
  const maxSeekSec =
    Number.isFinite(video.duration) && video.duration > 0.001 ? video.duration - 0.001 : targetSec;
  const clamped = Number.isFinite(video.duration)
    ? Math.max(0, Math.min(targetSec, maxSeekSec))
    : Math.max(0, targetSec);

  if (Math.abs(video.currentTime - clamped) < 0.001 && video.readyState >= 2) {
    return;
  }

  const seekedPromise = waitForVideoEvent(video, 'seeked', signal, 10_000);
  video.currentTime = clamped;
  await seekedPromise;
  if (video.readyState < 2) {
    await waitForVideoEvent(video, 'canplay', signal, 2_000).catch(() => undefined);
  }
}

export function probeHasAudio(video: VideoAudioHints): {
  hasAudio: boolean;
  uncertain: boolean;
} {
  if (typeof video.mozHasAudio === 'boolean') {
    return { hasAudio: video.mozHasAudio, uncertain: false };
  }
  if (video.audioTracks && typeof video.audioTracks.length === 'number') {
    return { hasAudio: video.audioTracks.length > 0, uncertain: false };
  }
  if (
    typeof video.webkitAudioDecodedByteCount === 'number' &&
    video.webkitAudioDecodedByteCount > 0
  ) {
    return { hasAudio: true, uncertain: false };
  }
  // Browsers like Chromium without experimental audioTracks cannot confirm audio before playback.
  return { hasAudio: true, uncertain: true };
}

function captureThumbnail(video: HTMLVideoElement): string | null {
  const canvas = document.createElement('canvas');
  try {
    const maxW = 640;
    const scale = video.videoWidth > maxW ? maxW / video.videoWidth : 1;
    const width = Math.max(1, Math.round(video.videoWidth * scale));
    const height = Math.max(1, Math.round(video.videoHeight * scale));
    canvas.width = width;
    canvas.height = height;
    const ctx = canvas.getContext('2d');
    if (!ctx) return null;
    ctx.drawImage(video, 0, 0, width, height);
    return canvas.toDataURL('image/jpeg', 0.85);
  } catch {
    return null;
  } finally {
    canvas.width = 0;
    canvas.height = 0;
  }
}

export async function inspectVideoFile(file: File): Promise<InspectedVideo> {
  const objectUrl = URL.createObjectURL(file);
  const video = document.createElement('video') as VideoElementWithAudioHints;
  video.preload = 'auto';
  video.muted = true;
  video.playsInline = true;
  video.src = objectUrl;

  try {
    await ensureVideoReadyForSeek(video);

    if (video.videoWidth <= 0 || video.videoHeight <= 0) {
      throw new Error('Could not read video dimensions from the selected file.');
    }

    const durationMs = Math.max(
      100,
      Math.round((Number.isFinite(video.duration) ? video.duration : 1) * 1_000),
    );
    await seekVideo(video, Math.min(0.05, durationMs / 2_000));

    const previewThumbnailUrl = captureThumbnail(video);
    const audioProbe = probeHasAudio(video);

    return {
      videoInfo: {
        displayName: file.name || 'video',
        durationMs,
        width: video.videoWidth,
        height: video.videoHeight,
        fileSizeBytes: file.size || null,
        hasAudio: audioProbe.hasAudio,
        hasAudioConfirmed: audioProbe.hasAudio && !audioProbe.uncertain,
        mimeType: file.type || 'video/mp4',
      },
      previewThumbnailUrl,
    };
  } finally {
    video.removeAttribute('src');
    video.load();
    URL.revokeObjectURL(objectUrl);
  }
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

export interface EncodedAudioResult {
  sampleRate: number;
  channels: number;
  codecPrivate: ArrayBuffer | null;
  chunks: Array<{ buffer: ArrayBuffer; timestampUs: number }>;
  omittedNotice: string | null;
}

async function resampleTo48kHz(decoded: AudioBuffer): Promise<AudioBuffer> {
  const targetRate = 48_000;
  if (decoded.sampleRate === targetRate) {
    return decoded;
  }
  const channels = Math.min(2, Math.max(1, decoded.numberOfChannels));
  const targetFrames = Math.max(1, Math.ceil(decoded.duration * targetRate));
  const offline = new OfflineAudioContext(channels, targetFrames, targetRate);
  const source = offline.createBufferSource();
  source.buffer = decoded;
  source.connect(offline.destination);
  source.start(0);
  return offline.startRendering();
}

export async function prepareWebmAudio(
  file: File,
  startMs: number,
  endMs: number,
  capabilities: BrowserCapabilities,
  signal: AbortSignal,
  audioConfirmed = false,
): Promise<EncodedAudioResult> {
  throwIfAborted(signal);
  if (!capabilities.opusAudioSupported || typeof OfflineAudioContext === 'undefined') {
    return {
      sampleRate: 48_000,
      channels: 2,
      codecPrivate: null,
      chunks: [],
      omittedNotice: AUDIO_OMITTED_UNSUPPORTED,
    };
  }

  let decoded: AudioBuffer;
  try {
    const rawBuffer = await file.arrayBuffer();
    throwIfAborted(signal);
    const decodeCtx = new OfflineAudioContext(1, 1, 48_000);
    decoded = await decodeCtx.decodeAudioData(rawBuffer);
    throwIfAborted(signal);
    decoded = await resampleTo48kHz(decoded);
    throwIfAborted(signal);
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') {
      throw error;
    }
    const likelyNoTrack =
      !audioConfirmed && error instanceof DOMException && error.name === 'EncodingError';
    return {
      sampleRate: 48_000,
      channels: 2,
      codecPrivate: null,
      chunks: [],
      omittedNotice: likelyNoTrack ? null : AUDIO_OMITTED_UNSUPPORTED,
    };
  }

  const sampleRate = decoded.sampleRate;
  const channels = Math.min(2, Math.max(1, decoded.numberOfChannels));
  const startSample = Math.max(0, Math.floor((startMs / 1_000) * sampleRate));
  const endSample = Math.min(decoded.length, Math.ceil((endMs / 1_000) * sampleRate));
  const totalSamples = endSample - startSample;

  if (totalSamples <= 0) {
    return {
      sampleRate,
      channels,
      codecPrivate: null,
      chunks: [],
      omittedNotice: null,
    };
  }

  let encoder: AudioEncoder | null = null;
  try {
    const support = await AudioEncoder.isConfigSupported({
      codec: 'opus',
      sampleRate,
      numberOfChannels: channels,
      bitrate: 96_000,
    });
    throwIfAborted(signal);
    if (!support.supported) {
      return {
        sampleRate,
        channels,
        codecPrivate: null,
        chunks: [],
        omittedNotice: AUDIO_OMITTED_UNSUPPORTED,
      };
    }

    let codecPrivate: ArrayBuffer | null = null;
    const chunks: Array<{ buffer: ArrayBuffer; timestampUs: number }> = [];
    let encodeError: Error | null = null;

    encoder = new AudioEncoder({
      output(chunk, metadata) {
        if (!codecPrivate && metadata?.decoderConfig?.description) {
          const desc = metadata.decoderConfig.description;
          if (desc instanceof ArrayBuffer) {
            codecPrivate = desc.slice(0);
          } else if (ArrayBuffer.isView(desc)) {
            codecPrivate = new Uint8Array(desc.buffer, desc.byteOffset, desc.byteLength).slice()
              .buffer;
          }
        }
        const out = new Uint8Array(chunk.byteLength);
        chunk.copyTo(out);
        chunks.push({ buffer: out.buffer, timestampUs: chunk.timestamp });
      },
      error(err) {
        encodeError = err instanceof Error ? err : new Error(String(err));
      },
    });

    encoder.configure({
      codec: 'opus',
      sampleRate,
      numberOfChannels: channels,
      bitrate: 96_000,
    });

    const chunkFrames = Math.min(sampleRate, 4_096);
    for (let offset = 0; offset < totalSamples; offset += chunkFrames) {
      throwIfAborted(signal);
      if (encodeError) throw encodeError;
      const frameCount = Math.min(chunkFrames, totalSamples - offset);
      const planar = new Float32Array(frameCount * channels);
      for (let ch = 0; ch < channels; ch++) {
        const channelData = decoded.getChannelData(ch);
        planar.set(
          channelData.subarray(startSample + offset, startSample + offset + frameCount),
          ch * frameCount,
        );
      }
      const audioData = new AudioData({
        format: 'f32-planar',
        sampleRate,
        numberOfFrames: frameCount,
        numberOfChannels: channels,
        timestamp: Math.round((offset / sampleRate) * 1_000_000),
        data: planar,
      });
      try {
        encoder.encode(audioData);
      } finally {
        audioData.close();
      }
    }

    throwIfAborted(signal);
    await encoder.flush();
    if (encodeError) throw encodeError;

    return {
      sampleRate,
      channels,
      codecPrivate,
      chunks,
      omittedNotice: null,
    };
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') {
      throw error;
    }
    return {
      sampleRate: 48_000,
      channels: 2,
      codecPrivate: null,
      chunks: [],
      omittedNotice: AUDIO_OMITTED_UNSUPPORTED,
    };
  } finally {
    if (encoder && encoder.state !== 'closed') {
      try {
        encoder.close();
      } catch {
        // Ignore close errors on aborted encoders.
      }
    }
  }
}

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

async function resolveVp9CodecForConfig(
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

async function waitForVideoEncoderDrain(encoder: VideoEncoder, signal: AbortSignal): Promise<void> {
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
          fraction: 0.85 + 0.15 * progress.fraction,
          statusText: 'Muxing WebM…',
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

  let videoEncoder: VideoEncoder | null = null;

  try {
    if (!ctx) {
      throw new Error('Canvas 2D context is unavailable.');
    }

    await ensureVideoReadyForSeek(video, signal);

    if (settings.format === 'WEBM') {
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

      videoEncoder = new VideoEncoder({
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
      videoEncoder.configure({
        codec: codecString,
        width: estimate.width,
        height: estimate.height,
        bitrate,
        framerate: settings.fps,
      });

      const startUs = timestampsUs[0] ?? 0;
      const frameDurationUs = Math.round(1_000_000 / Math.max(1, settings.fps));
      const etaStartMs = performance.now();
      const closeEncoderOnAbort = () => {
        if (videoEncoder && videoEncoder.state !== 'closed') {
          try {
            videoEncoder.close();
          } catch {
            // Ignore close errors during abort.
          }
        }
      };
      signal.addEventListener('abort', closeEncoderOnAbort, { once: true });

      try {
        for (let i = 0; i < totalFrames; i++) {
          throwIfAborted(signal);
          if (encoderError) throw encoderError;
          await waitForVideoEncoderDrain(videoEncoder, signal);
          const tsUs = timestampsUs[i] ?? 0;
          await seekVideo(video, tsUs / 1_000_000, signal);
          ctx.drawImage(video, 0, 0, estimate.width, estimate.height);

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
          const elapsedMs = performance.now() - etaStartMs;
          const remainingMs =
            encodedFrames >= 2 && elapsedMs > 0
              ? Math.round((elapsedMs / encodedFrames) * (totalFrames - encodedFrames))
              : null;
          onProgress({
            currentFrame: encodedFrames,
            totalFrames,
            fraction: totalFrames > 0 ? (encodedFrames / totalFrames) * 0.85 : 0.85,
            statusText: `Encoding WebM frame ${encodedFrames} of ${totalFrames}`,
            estimatedRemainingMs: remainingMs,
          });
        }

        throwIfAborted(signal);
        await videoEncoder.flush();
        throwIfAborted(signal);
        if (encoderError) throw encoderError;
      } finally {
        signal.removeEventListener('abort', closeEncoderOnAbort);
      }

      const interleaved = interleaveWebmChunks(encodedVideoChunks, audioResult?.chunks ?? []);
      for (const chunk of interleaved) {
        throwIfAborted(signal);
        if (chunk.kind === 'video') {
          job.sendWebmVideoChunk(chunk.index, chunk.buffer, chunk.timestampUs, chunk.isKeyFrame);
        } else {
          job.sendWebmAudioChunk(chunk.buffer, chunk.timestampUs);
        }
      }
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
    try {
      if (videoEncoder && videoEncoder.state !== 'closed') {
        videoEncoder.close();
      }
    } catch {
      // Ignore encoder close errors.
    }
    canvas.width = 0;
    canvas.height = 0;
    video.removeAttribute('src');
    video.load();
    URL.revokeObjectURL(objectUrl);
  }
}
