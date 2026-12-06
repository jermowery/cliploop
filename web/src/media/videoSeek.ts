// SPDX-License-Identifier: GPL-3.0-or-later

import type { VideoInfo } from '../types';

export interface InspectedVideo {
  videoInfo: VideoInfo;
  previewThumbnailUrl: string | null;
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

export function throwIfAborted(signal?: AbortSignal): void {
  if (signal?.aborted) {
    throw new DOMException('Conversion cancelled', 'AbortError');
  }
}

export function waitForVideoEvent(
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
