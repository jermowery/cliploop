// SPDX-License-Identifier: GPL-3.0-or-later

import type { VideoInfo } from '../types';
import { createVideoFrameCapturer } from './videoFrameCapture';

export interface InspectedVideo {
  videoInfo: VideoInfo;
  previewThumbnailUrl: string | null;
}

export interface SeekableVideo {
  duration: number;
  readyState: number;
  currentTime: number;
  seeking?: boolean;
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
  requestVideoFrameCallback?: (callback: () => void) => number;
  cancelVideoFrameCallback?: (handle: number) => void;
}

export interface VideoAudioHints {
  mozHasAudio?: boolean;
  webkitAudioDecodedByteCount?: number;
  audioTracks?: { length: number };
}

export type VideoElementWithAudioHints = HTMLVideoElement & VideoAudioHints;

export interface HiddenVideoHandle {
  readonly video: VideoElementWithAudioHints;
  cleanup(): void;
}

export function throwIfAborted(signal?: AbortSignal): void {
  if (signal?.aborted) {
    throw new DOMException('Conversion cancelled', 'AbortError');
  }
}

/**
 * Mounts an un-occluded composited 16×16 `<video>` element in `document.body` before assigning `src`.
 * Mobile browsers (notably Firefox for Android / GeckoView) suspend decoding on occluded (`z-index: -1`)
 * or 1×1 culled videos, causing solid black or uninitialized frame readbacks.
 */
export function createHiddenVideoElement(objectUrl: string): HiddenVideoHandle {
  const video = document.createElement('video') as VideoElementWithAudioHints;
  video.preload = 'auto';
  video.muted = true;
  video.playsInline = true;
  video.setAttribute('muted', '');
  video.setAttribute('playsinline', '');
  video.setAttribute('aria-hidden', 'true');
  video.tabIndex = -1;
  video.style.position = 'fixed';
  video.style.left = '0';
  video.style.top = '0';
  video.style.width = '16px';
  video.style.height = '16px';
  video.style.opacity = '0.01';
  video.style.pointerEvents = 'none';
  video.style.zIndex = '1';

  if (document.body) {
    document.body.append(video);
  }
  video.src = objectUrl;
  video.load();

  let cleaned = false;
  return {
    video,
    cleanup(): void {
      if (cleaned) return;
      cleaned = true;
      try {
        video.pause();
      } catch {
        // Ignore pause errors if the element was never loaded.
      }
      video.removeAttribute('src');
      try {
        video.load();
      } catch {
        // Ignore load reset errors during teardown.
      }
      video.remove();
      URL.revokeObjectURL(objectUrl);
    },
  };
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

/**
 * Waits for the browser to commit the decoded frame (`requestVideoFrameCallback` or
 * `requestAnimationFrame`, capped at 120 ms) before reading pixels from `<video>`.
 */
export function waitForPresentedFrame(video: SeekableVideo, signal?: AbortSignal): Promise<void> {
  return new Promise((resolve, reject) => {
    if (signal?.aborted) {
      reject(new DOMException('Conversion cancelled', 'AbortError'));
      return;
    }

    let settled = false;
    let rafId: number | null = null;
    let vfcId: number | null = null;

    const cleanup = () => {
      window.clearTimeout(fallbackTimer);
      if (vfcId !== null && typeof video.cancelVideoFrameCallback === 'function') {
        video.cancelVideoFrameCallback(vfcId);
      }
      if (rafId !== null && typeof cancelAnimationFrame === 'function') {
        cancelAnimationFrame(rafId);
      }
      signal?.removeEventListener('abort', onAbort);
    };

    const finish = () => {
      if (settled) return;
      settled = true;
      cleanup();
      resolve();
    };

    const onAbort = () => {
      if (settled) return;
      settled = true;
      cleanup();
      reject(new DOMException('Conversion cancelled', 'AbortError'));
    };

    const fallbackTimer = window.setTimeout(finish, 120);
    signal?.addEventListener('abort', onAbort, { once: true });
    if (!settled && typeof video.requestVideoFrameCallback === 'function') {
      vfcId = video.requestVideoFrameCallback(finish);
    }
    if (!settled && typeof requestAnimationFrame === 'function') {
      rafId = requestAnimationFrame(finish);
    }
  });
}

async function primeVideoForDecode(video: HTMLVideoElement, signal?: AbortSignal): Promise<void> {
  throwIfAborted(signal);
  let timeoutId: number | null = null;
  let onAbort: (() => void) | null = null;
  let vfcId: number | null = null;
  let vfcFired = false;
  let vfcResolver: (() => void) | null = null;

  if (typeof video.requestVideoFrameCallback === 'function') {
    vfcId = video.requestVideoFrameCallback(() => {
      vfcFired = true;
      vfcId = null;
      vfcResolver?.();
    });
  }

  const createWaitOrAbort = (ms: number): Promise<void> =>
    new Promise<void>((resolve, reject) => {
      if (signal?.aborted) {
        reject(new DOMException('Conversion cancelled', 'AbortError'));
        return;
      }
      timeoutId = window.setTimeout(resolve, ms);
      if (signal) {
        onAbort = () => reject(new DOMException('Conversion cancelled', 'AbortError'));
        signal.addEventListener('abort', onAbort, { once: true });
      }
    });

  const clearWait = (): void => {
    if (timeoutId !== null) {
      window.clearTimeout(timeoutId);
      timeoutId = null;
    }
    if (onAbort && signal) {
      signal.removeEventListener('abort', onAbort);
      onAbort = null;
    }
  };

  try {
    let playRejected = false;
    await Promise.race([
      Promise.resolve(video.play()).catch(() => {
        playRejected = true;
      }),
      createWaitOrAbort(350),
    ]);
    clearWait();

    if (!playRejected && !vfcFired && vfcId !== null) {
      // Wait for MediaCodec to deliver at least one decoded frame to its SurfaceTexture.
      await Promise.race([
        new Promise<void>((resolve) => {
          vfcResolver = resolve;
        }),
        createWaitOrAbort(350),
      ]);
    }
  } catch (err: unknown) {
    if (err instanceof DOMException && err.name === 'AbortError') {
      throw err;
    }
    // Ignore autoplay denials cleanly.
  } finally {
    clearWait();
    vfcResolver = null;
    if (vfcId !== null && typeof video.cancelVideoFrameCallback === 'function') {
      video.cancelVideoFrameCallback(vfcId);
    }
    try {
      video.pause();
    } catch {
      // Ignore pause failures.
    }
  }

  throwIfAborted(signal);
  if (video.currentTime > 0) {
    const settled = waitForVideoEvent(video, 'seeked', signal, 500).catch(() => undefined);
    video.currentTime = 0;
    await settled;
  }
}

export async function ensureVideoReadyForSeek(
  video: HTMLVideoElement,
  signal?: AbortSignal,
): Promise<void> {
  if (video.readyState === 0 && video.networkState === 0) {
    video.load();
  }
  if (video.readyState < 1) {
    await waitForVideoEvent(video, 'loadedmetadata', signal);
  }
  if (!Number.isFinite(video.duration)) {
    await seekVideo(video, 1e7, signal);
  }
  await primeVideoForDecode(video, signal);
  if (video.readyState < 2) {
    // Detached/idle <video preload="auto"> on mobile Safari can stay at readyState === 1 until seeked.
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
  await waitForPresentedFrame(video, signal);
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

  if (!video.seeking && Math.abs(video.currentTime - clamped) < 0.001 && video.readyState >= 2) {
    return;
  }

  const seekedPromise = waitForVideoEvent(video, 'seeked', signal, 10_000);
  video.currentTime = clamped;
  await seekedPromise;
  if (video.readyState < 2) {
    await waitForVideoEvent(video, 'canplay', signal, 2_000).catch(() => undefined);
  }
  await waitForPresentedFrame(video, signal);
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

export async function inspectVideoFile(file: File): Promise<InspectedVideo> {
  const objectUrl = URL.createObjectURL(file);
  const hidden = createHiddenVideoElement(objectUrl);
  const { video } = hidden;
  let capturer: ReturnType<typeof createVideoFrameCapturer> | null = null;

  try {
    await ensureVideoReadyForSeek(video);

    if (video.videoWidth <= 0 || video.videoHeight <= 0) {
      throw new Error('Could not read video dimensions from the selected file.');
    }

    const durationMs = Math.max(
      100,
      Math.round((Number.isFinite(video.duration) ? video.duration : 1) * 1_000),
    );
    const maxW = 640;
    const scale = video.videoWidth > maxW ? maxW / video.videoWidth : 1;
    const thumbWidth = Math.max(1, Math.round(video.videoWidth * scale));
    const thumbHeight = Math.max(1, Math.round(video.videoHeight * scale));
    capturer = createVideoFrameCapturer(thumbWidth, thumbHeight, false);

    let previewThumbnailUrl: string | null = null;
    try {
      await seekVideo(video, Math.min(0.05, durationMs / 2_000));
      let thumb = await capturer.captureThumbnail(video, 0.85);
      if (!thumb.hasNonBlackPixels) {
        const retrySec = Math.min(durationMs / 2_000, 1.0);
        await seekVideo(video, retrySec);
        const retryThumb = await capturer.captureThumbnail(video, 0.85);
        if (retryThumb.hasNonBlackPixels || (!thumb.dataUrl && retryThumb.dataUrl)) {
          thumb = retryThumb;
        }
      }
      previewThumbnailUrl = thumb.dataUrl;
    } catch {
      // Keep thumbnail optional so Editor still opens with the fallback placeholder.
    }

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
    capturer?.dispose();
    hidden.cleanup();
  }
}
