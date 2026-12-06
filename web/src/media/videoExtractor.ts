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

interface VideoElementWithAudioHints extends HTMLVideoElement {
  mozHasAudio?: boolean;
  webkitAudioDecodedByteCount?: number;
  audioTracks?: { length: number };
}

function throwIfAborted(signal: AbortSignal): void {
  if (signal.aborted) {
    throw new DOMException('Conversion cancelled', 'AbortError');
  }
}

function waitForVideoEvent(
  video: HTMLVideoElement,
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

async function seekVideo(
  video: HTMLVideoElement,
  targetSec: number,
  signal?: AbortSignal,
): Promise<void> {
  const clamped = Math.max(
    0,
    Number.isFinite(video.duration) ? Math.min(targetSec, video.duration) : targetSec,
  );
  if (Math.abs(video.currentTime - clamped) < 0.0005 && video.readyState >= 2) {
    return;
  }
  const seekedPromise = waitForVideoEvent(video, 'seeked', signal, 10_000);
  video.currentTime = clamped;
  await seekedPromise;
}

async function probeHasAudio(video: VideoElementWithAudioHints, file: File): Promise<boolean> {
  if (typeof video.mozHasAudio === 'boolean') {
    return video.mozHasAudio;
  }
  if (video.audioTracks && typeof video.audioTracks.length === 'number') {
    return video.audioTracks.length > 0;
  }
  if (
    typeof video.webkitAudioDecodedByteCount === 'number' &&
    video.webkitAudioDecodedByteCount > 0
  ) {
    return true;
  }
  if (typeof AudioContext === 'undefined' || file.size > 48 * 1024 * 1024) {
    return false;
  }
  const ctx = new AudioContext();
  try {
    const buffer = await file.arrayBuffer();
    const audioBuffer = await ctx.decodeAudioData(buffer);
    return audioBuffer.numberOfChannels > 0 && audioBuffer.length > 0;
  } catch {
    return false;
  } finally {
    await ctx.close().catch(() => undefined);
  }
}

function captureThumbnail(video: HTMLVideoElement): string | null {
  try {
    const maxW = 640;
    const scale = video.videoWidth > maxW ? maxW / video.videoWidth : 1;
    const width = Math.max(1, Math.round(video.videoWidth * scale));
    const height = Math.max(1, Math.round(video.videoHeight * scale));
    const canvas = document.createElement('canvas');
    canvas.width = width;
    canvas.height = height;
    const ctx = canvas.getContext('2d');
    if (!ctx) return null;
    ctx.drawImage(video, 0, 0, width, height);
    return canvas.toDataURL('image/jpeg', 0.85);
  } catch {
    return null;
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
    await waitForVideoEvent(video, 'loadedmetadata');

    // Chromium MediaRecorder WebM files can report Infinity duration until seeked once.
    if (!Number.isFinite(video.duration)) {
      await seekVideo(video, 1e7);
    }

    if (video.videoWidth <= 0 || video.videoHeight <= 0) {
      throw new Error('Could not read video dimensions from the selected file.');
    }

    const durationMs = Math.max(
      100,
      Math.round((Number.isFinite(video.duration) ? video.duration : 1) * 1_000),
    );
    await seekVideo(video, Math.min(0.05, durationMs / 2_000));
    if (video.readyState < 2) {
      await waitForVideoEvent(video, 'loadeddata');
    }

    const previewThumbnailUrl = captureThumbnail(video);
    const hasAudio = await probeHasAudio(video, file);

    return {
      videoInfo: {
        displayName: file.name || 'video',
        durationMs,
        width: video.videoWidth,
        height: video.videoHeight,
        fileSizeBytes: file.size || null,
        hasAudio,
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

interface EncodedAudioResult {
  sampleRate: number;
  channels: number;
  codecPrivate: ArrayBuffer | null;
  chunks: Array<{ buffer: ArrayBuffer; timestampUs: number }>;
  omittedNotice: string | null;
}

async function prepareWebmAudio(
  file: File,
  startMs: number,
  endMs: number,
  capabilities: BrowserCapabilities,
): Promise<EncodedAudioResult> {
  if (!capabilities.opusAudioSupported || typeof AudioContext === 'undefined') {
    return {
      sampleRate: 48_000,
      channels: 2,
      codecPrivate: null,
      chunks: [],
      omittedNotice: 'Audio omitted (device lacks compatible WebM audio encoding for this track).',
    };
  }

  const audioCtx = new AudioContext({ sampleRate: 48_000 });
  try {
    const rawBuffer = await file.arrayBuffer();
    const decoded = await audioCtx.decodeAudioData(rawBuffer);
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

    const support = await AudioEncoder.isConfigSupported({
      codec: 'opus',
      sampleRate,
      numberOfChannels: channels,
      bitrate: 96_000,
    });
    if (!support.supported) {
      return {
        sampleRate,
        channels,
        codecPrivate: null,
        chunks: [],
        omittedNotice:
          'Audio omitted (device lacks compatible WebM audio encoding for this track).',
      };
    }

    let codecPrivate: ArrayBuffer | null = null;
    const chunks: Array<{ buffer: ArrayBuffer; timestampUs: number }> = [];
    let encodeError: Error | null = null;

    const encoder = new AudioEncoder({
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
      encoder.encode(audioData);
      audioData.close();
    }

    await encoder.flush();
    encoder.close();

    if (encodeError) {
      throw encodeError;
    }

    return {
      sampleRate,
      channels,
      codecPrivate,
      chunks,
      omittedNotice: null,
    };
  } catch {
    return {
      sampleRate: 48_000,
      channels: 2,
      codecPrivate: null,
      chunks: [],
      omittedNotice: 'Audio omitted (device lacks compatible WebM audio encoding for this track).',
    };
  } finally {
    await audioCtx.close().catch(() => undefined);
  }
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
  const frameDelaysMs = core.computeGifFrameDelaysMs(clipDurationMs, totalFrames);

  let audioResult: EncodedAudioResult | null = null;
  if (settings.format === 'WEBM' && settings.includeAudio && videoInfo.hasAudio) {
    onProgress({
      currentFrame: 0,
      totalFrames,
      fraction: 0,
      statusText: 'Preparing audio track…',
      estimatedRemainingMs: null,
    });
    audioResult = await prepareWebmAudio(file, settings.startMs, settings.endMs, capabilities);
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
    onProgress,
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
  if (!ctx) {
    job.cancel();
    URL.revokeObjectURL(objectUrl);
    throw new Error('Canvas 2D context is unavailable.');
  }

  let videoEncoder: VideoEncoder | null = null;

  try {
    await waitForVideoEvent(video, 'loadedmetadata', signal);
    if (!Number.isFinite(video.duration)) {
      await seekVideo(video, 1e7, signal);
    }

    if (settings.format === 'WEBM') {
      const codecString = settings.webmCodec === 'VP9' ? 'vp09.00.10.08' : 'vp8';
      const bitrate = core.estimateWebmBitrateBps(
        estimate.width,
        estimate.height,
        settings.fps,
        settings.quality,
      );
      let emittedIndex = 0;
      let encoderError: Error | null = null;
      videoEncoder = new VideoEncoder({
        output(chunk) {
          const out = new Uint8Array(chunk.byteLength);
          chunk.copyTo(out);
          job.sendWebmVideoChunk(emittedIndex++, out.buffer, chunk.timestamp, chunk.type === 'key');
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

      for (let i = 0; i < totalFrames; i++) {
        throwIfAborted(signal);
        if (encoderError) throw encoderError;
        const tsUs = timestampsUs[i] ?? 0;
        await seekVideo(video, tsUs / 1_000_000, signal);
        ctx.drawImage(video, 0, 0, estimate.width, estimate.height);

        const relativeUs = Math.max(0, Math.round(tsUs - startUs));
        const videoFrame = new VideoFrame(canvas, {
          timestamp: relativeUs,
          duration: frameDurationUs,
        });
        videoEncoder.encode(videoFrame, { keyFrame: i % Math.max(1, settings.fps) === 0 });
        videoFrame.close();
      }

      await videoEncoder.flush();
      if (encoderError) throw encoderError;

      if (audioResult && hasWebmAudio) {
        for (const chunk of audioResult.chunks) {
          job.sendWebmAudioChunk(chunk.buffer, chunk.timestampUs);
        }
      }
    } else {
      for (let i = 0; i < totalFrames; i++) {
        throwIfAborted(signal);
        const tsUs = timestampsUs[i] ?? 0;
        await seekVideo(video, tsUs / 1_000_000, signal);
        ctx.drawImage(video, 0, 0, estimate.width, estimate.height);

        const delayMs = frameDelaysMs[i] ?? 40;
        if (settings.format === 'GIF') {
          const imageData = ctx.getImageData(0, 0, estimate.width, estimate.height);
          const rgbaCopy = new Uint8Array(imageData.data);
          job.sendGifFrame(i, rgbaCopy.buffer, delayMs, settings.dither);
        } else {
          const webpQuality = settings.losslessWebp ? 1.0 : settings.quality / 100;
          const webpBuffer = await canvasToWebpBytes(canvas, webpQuality);
          job.sendWebpFrame(i, webpBuffer, delayMs);
        }
      }
    }

    throwIfAborted(signal);
    const bytes = await job.finish();
    const meta = FORMAT_META[settings.format];

    return {
      format: settings.format,
      bytes,
      mimeType: meta.mimeType,
      fileName: buildOutputFileName(videoInfo.displayName, settings.format),
      width: estimate.width,
      height: estimate.height,
      frameCount: totalFrames,
      durationMs: clipDurationMs,
      fileSizeBytes: bytes.byteLength,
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
    video.removeAttribute('src');
    video.load();
    URL.revokeObjectURL(objectUrl);
  }
}
