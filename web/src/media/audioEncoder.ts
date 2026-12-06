// SPDX-License-Identifier: GPL-3.0-or-later

import type { BrowserCapabilities } from '../types';
import { throwIfAborted } from './videoSeek';

const TARGET_AUDIO_SAMPLE_RATE = 48_000;
const MAX_AUDIO_CHANNELS = 2;

export const AUDIO_OMITTED_UNSUPPORTED =
  'Audio omitted (device lacks compatible WebM audio encoding for this track).';

export interface EncodedAudioResult {
  sampleRate: number;
  channels: number;
  codecPrivate: ArrayBuffer | null;
  chunks: Array<{ buffer: ArrayBuffer; timestampUs: number }>;
  omittedNotice: string | null;
}

export interface SlicedAudioBuffer {
  buffer: AudioBuffer;
  startSample: number;
  totalSamples: number;
}

export interface ResampleSourceNode {
  buffer: AudioBuffer | null;
  connectToDestination(): void;
  start(when?: number, offset?: number, duration?: number): void;
}

export interface OfflineAudioContextLike {
  createBufferSource(): ResampleSourceNode;
  startRendering(): Promise<AudioBuffer>;
}

function createBrowserOfflineAudioContext(
  channels: number,
  length: number,
  sampleRate: number,
): OfflineAudioContextLike {
  const ctx = new OfflineAudioContext(channels, length, sampleRate);
  return {
    createBufferSource: () => {
      const source = ctx.createBufferSource();
      return {
        get buffer() {
          return source.buffer;
        },
        set buffer(value: AudioBuffer | null) {
          source.buffer = value;
        },
        connectToDestination: () => {
          source.connect(ctx.destination);
        },
        start: (when?: number, offset?: number, duration?: number) => {
          source.start(when, offset, duration);
        },
      };
    },
    startRendering: () => ctx.startRendering(),
  };
}

export async function sliceAndResampleTo48kHz(
  decoded: AudioBuffer,
  startMs: number,
  endMs: number,
  signal: AbortSignal,
  createOfflineContext: (
    channels: number,
    length: number,
    sampleRate: number,
  ) => OfflineAudioContextLike = createBrowserOfflineAudioContext,
): Promise<SlicedAudioBuffer | null> {
  throwIfAborted(signal);
  if (endMs <= startMs) {
    return null;
  }
  const srcRate = decoded.sampleRate;
  const startSec = Math.max(0, startMs / 1_000);
  const endSec = Math.min(decoded.duration, Math.max(startSec, endMs / 1_000));
  const startSample = Math.max(0, Math.floor(startSec * srcRate));
  const endSample = Math.min(decoded.length, Math.ceil(endSec * srcRate));
  const totalSourceSamples = endSample - startSample;

  if (totalSourceSamples <= 0 || decoded.numberOfChannels <= 0) {
    return null;
  }

  // Short-circuit only when already 48 kHz AND mono/stereo (5.1+ surround needs downmixing).
  if (srcRate === TARGET_AUDIO_SAMPLE_RATE && decoded.numberOfChannels <= MAX_AUDIO_CHANNELS) {
    return {
      buffer: decoded,
      startSample,
      totalSamples: totalSourceSamples,
    };
  }

  const targetChannels = Math.min(MAX_AUDIO_CHANNELS, Math.max(1, decoded.numberOfChannels));
  const clipDurationSec = totalSourceSamples / srcRate;
  const targetFrames = Math.max(1, Math.ceil(clipDurationSec * TARGET_AUDIO_SAMPLE_RATE));
  const offline = createOfflineContext(targetChannels, targetFrames, TARGET_AUDIO_SAMPLE_RATE);
  const source = offline.createBufferSource();
  source.buffer = decoded;
  source.connectToDestination();
  source.start(0, startSample / srcRate, clipDurationSec);

  const rendered = await offline.startRendering();
  throwIfAborted(signal);
  return {
    buffer: rendered,
    startSample: 0,
    totalSamples: rendered.length,
  };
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
      sampleRate: TARGET_AUDIO_SAMPLE_RATE,
      channels: MAX_AUDIO_CHANNELS,
      codecPrivate: null,
      chunks: [],
      omittedNotice: AUDIO_OMITTED_UNSUPPORTED,
    };
  }

  let sliced: SlicedAudioBuffer | null;
  try {
    const rawBuffer = await file.arrayBuffer();
    throwIfAborted(signal);
    const decodeCtx = new OfflineAudioContext(1, 1, TARGET_AUDIO_SAMPLE_RATE);
    const decoded = await decodeCtx.decodeAudioData(rawBuffer);
    throwIfAborted(signal);
    sliced = await sliceAndResampleTo48kHz(decoded, startMs, endMs, signal);
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') {
      throw error;
    }
    const likelyNoTrack =
      !audioConfirmed && error instanceof DOMException && error.name === 'EncodingError';
    return {
      sampleRate: TARGET_AUDIO_SAMPLE_RATE,
      channels: MAX_AUDIO_CHANNELS,
      codecPrivate: null,
      chunks: [],
      omittedNotice: likelyNoTrack ? null : AUDIO_OMITTED_UNSUPPORTED,
    };
  }

  if (!sliced || sliced.totalSamples <= 0) {
    return {
      sampleRate: TARGET_AUDIO_SAMPLE_RATE,
      channels: MAX_AUDIO_CHANNELS,
      codecPrivate: null,
      chunks: [],
      omittedNotice: null,
    };
  }

  const { buffer: audioBuffer, startSample, totalSamples } = sliced;
  const sampleRate = audioBuffer.sampleRate;
  const channels = Math.min(MAX_AUDIO_CHANNELS, Math.max(1, audioBuffer.numberOfChannels));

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
        const channelData = audioBuffer.getChannelData(ch);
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
      sampleRate,
      channels,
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
