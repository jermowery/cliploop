// SPDX-License-Identifier: GPL-3.0-or-later

import type { OutputFormat, WebmCodec } from '../types';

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
  | { type: 'frame-ack'; jobId: number; index: number }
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
