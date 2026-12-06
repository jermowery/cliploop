// SPDX-License-Identifier: GPL-3.0-or-later

import { describe, expect, it } from 'bun:test';
import {
  interleaveWebmChunks,
  prepareWebmAudio,
  probeHasAudio,
  seekVideo,
  type SeekableVideo,
} from '../media/videoExtractor';
import type { BrowserCapabilities } from '../types';

describe('interleaveWebmChunks', () => {
  it('merges video and audio chunks in ascending timestamp order with video first on ties', () => {
    const video = [
      {
        kind: 'video' as const,
        index: 0,
        buffer: new ArrayBuffer(4),
        timestampUs: 0,
        isKeyFrame: true,
      },
      {
        kind: 'video' as const,
        index: 1,
        buffer: new ArrayBuffer(4),
        timestampUs: 40_000,
        isKeyFrame: false,
      },
      {
        kind: 'video' as const,
        index: 2,
        buffer: new ArrayBuffer(4),
        timestampUs: 35_000_000,
        isKeyFrame: true,
      },
    ];
    const audio = [
      { buffer: new ArrayBuffer(2), timestampUs: 0 },
      { buffer: new ArrayBuffer(2), timestampUs: 20_000 },
      { buffer: new ArrayBuffer(2), timestampUs: 34_980_000 },
    ];

    const merged = interleaveWebmChunks(video, audio);
    expect(merged.map((c) => [c.kind, c.timestampUs])).toEqual([
      ['video', 0],
      ['audio', 0],
      ['audio', 20_000],
      ['video', 40_000],
      ['audio', 34_980_000],
      ['video', 35_000_000],
    ]);
  });
});

describe('seekVideo', () => {
  it('skips redundant seek when video is already at target time and readyState >= 2', async () => {
    let seekSetCount = 0;
    let currentTime = 0;
    const fakeVideo: SeekableVideo = {
      duration: 2.0,
      readyState: 2,
      get currentTime() {
        return currentTime;
      },
      set currentTime(val: number) {
        seekSetCount++;
        currentTime = val;
      },
      addEventListener: () => undefined,
      removeEventListener: () => undefined,
    };

    await seekVideo(fakeVideo, 0);
    expect(seekSetCount).toBe(0);
  });

  it('clamps seek target slightly before duration and rejects immediately when aborted', async () => {
    const assignedTimes: number[] = [];
    const listeners = new Map<string, EventListenerOrEventListenerObject>();
    const fakeVideo: SeekableVideo = {
      duration: 2.0,
      readyState: 2,
      get currentTime() {
        return 0;
      },
      set currentTime(value: number) {
        assignedTimes.push(value);
        queueMicrotask(() => {
          const listener = listeners.get('seeked');
          if (typeof listener === 'function') {
            listener(new Event('seeked'));
          }
        });
      },
      addEventListener: (name, fn) => {
        listeners.set(name, fn);
      },
      removeEventListener: (name) => {
        listeners.delete(name);
      },
    };

    await seekVideo(fakeVideo, 2.5);
    expect(assignedTimes).toEqual([1.999]);

    const abortController = new AbortController();
    abortController.abort();
    let seekAbortError: unknown = null;
    try {
      await seekVideo(fakeVideo, 0.5, abortController.signal);
    } catch (err) {
      seekAbortError = err;
    }
    expect(seekAbortError).toMatchObject({ name: 'AbortError' });
  });
});

describe('probeHasAudio', () => {
  it('uses explicit browser hints when available and defaults to uncertain true otherwise', () => {
    expect(probeHasAudio({ mozHasAudio: false })).toEqual({
      hasAudio: false,
      uncertain: false,
    });
    expect(probeHasAudio({ audioTracks: { length: 1 } })).toEqual({
      hasAudio: true,
      uncertain: false,
    });
    expect(probeHasAudio({ webkitAudioDecodedByteCount: 1024 })).toEqual({
      hasAudio: true,
      uncertain: false,
    });
    expect(probeHasAudio({})).toEqual({
      hasAudio: true,
      uncertain: true,
    });
  });
});

describe('prepareWebmAudio', () => {
  it('aborts promptly when signal is already aborted', async () => {
    const controller = new AbortController();
    controller.abort();
    const caps: BrowserCapabilities = {
      webpEncodeSupported: true,
      webmVp8Supported: true,
      webmVp9Supported: true,
      opusAudioSupported: true,
      webmSupported: true,
    };
    const file = new File([new Uint8Array([1, 2, 3])], 'big-clip.mp4', { type: 'video/mp4' });

    let audioAbortError: unknown = null;
    try {
      await prepareWebmAudio(file, 0, 1_000, caps, controller.signal);
    } catch (err) {
      audioAbortError = err;
    }
    expect(audioAbortError).toMatchObject({ name: 'AbortError' });
  });
});
