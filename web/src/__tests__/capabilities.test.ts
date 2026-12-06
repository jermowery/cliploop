// SPDX-License-Identifier: GPL-3.0-or-later

import { describe, expect, it } from 'bun:test';
import {
  detectBrowserCapabilities,
  getFormatCapabilityNote,
  isFormatSupported,
  isWebmCodecSupported,
  resolveSupportedWebmCodec,
  selectVp9CodecString,
} from '../media/capabilities';

describe('detectBrowserCapabilities', () => {
  it('reports all formats supported when WebP canvas and WebCodecs VP8/VP9/Opus succeed', async () => {
    const caps = await detectBrowserCapabilities({
      probeWebpEncode: async () => true,
      probeWebCodecsVideo: async () => true,
      probeWebCodecsAudio: async () => true,
    });

    expect(caps).toEqual({
      webpEncodeSupported: true,
      webmVp8Supported: true,
      webmVp9Supported: true,
      opusAudioSupported: true,
      webmSupported: true,
    });
    expect(isFormatSupported('GIF', caps)).toBe(true);
    expect(isFormatSupported('WEBP', caps)).toBe(true);
    expect(isFormatSupported('WEBM', caps)).toBe(true);
    expect(isWebmCodecSupported('VP8', caps)).toBe(true);
    expect(isWebmCodecSupported('VP9', caps)).toBe(true);
    expect(resolveSupportedWebmCodec('VP8', caps)).toBe('VP8');
    expect(getFormatCapabilityNote('WEBP', caps)).toBeNull();
    expect(getFormatCapabilityNote('WEBM', caps)).toBeNull();
  });

  it('keeps GIF supported and explains missing WebP/WebM when browser probes fail', async () => {
    const caps = await detectBrowserCapabilities({
      probeWebpEncode: async () => false,
      probeWebCodecsVideo: async (codec) => codec === 'vp8',
      probeWebCodecsAudio: async () => false,
    });

    expect(caps.webpEncodeSupported).toBe(false);
    expect(caps.webmVp8Supported).toBe(true);
    expect(caps.webmVp9Supported).toBe(false);
    expect(caps.opusAudioSupported).toBe(false);
    expect(caps.webmSupported).toBe(true);

    expect(isFormatSupported('GIF', caps)).toBe(true);
    expect(isFormatSupported('WEBP', caps)).toBe(false);
    expect(isFormatSupported('WEBM', caps)).toBe(true);
    expect(isWebmCodecSupported('VP8', caps)).toBe(true);
    expect(isWebmCodecSupported('VP9', caps)).toBe(false);
    expect(getFormatCapabilityNote('WEBP', caps)).toContain('WebP');
    expect(getFormatCapabilityNote('WEBM', caps)).toBeNull();
  });

  it('falls back to VP9 when VP8 is unsupported and VP9 is supported', async () => {
    const caps = await detectBrowserCapabilities({
      probeWebpEncode: async () => true,
      probeWebCodecsVideo: async (codec) => codec.startsWith('vp09'),
      probeWebCodecsAudio: async () => true,
    });

    expect(caps.webmVp8Supported).toBe(false);
    expect(caps.webmVp9Supported).toBe(true);
    expect(caps.webmSupported).toBe(true);
    expect(resolveSupportedWebmCodec('VP8', caps)).toBe('VP9');
  });

  it('disables WebM when neither VP8 nor VP9 WebCodecs encoder is supported', async () => {
    const caps = await detectBrowserCapabilities({
      probeWebpEncode: async () => true,
      probeWebCodecsVideo: async () => false,
      probeWebCodecsAudio: async () => false,
    });

    expect(caps.webmSupported).toBe(false);
    expect(isFormatSupported('WEBM', caps)).toBe(false);
    expect(getFormatCapabilityNote('WEBM', caps)).toContain('WebCodecs');
  });

  it('returns false safely from default probes when Happy DOM lacks WebCodecs and canvas WebP', async () => {
    const caps = await detectBrowserCapabilities();
    expect(caps.webpEncodeSupported).toBe(false);
    expect(caps.webmVp8Supported).toBe(false);
    expect(caps.webmVp9Supported).toBe(false);
    expect(caps.opusAudioSupported).toBe(false);
    expect(caps.webmSupported).toBe(false);
  });

  it('selects VP9 codec level strings matching resolution and frame rate', () => {
    expect(selectVp9CodecString(320, 240, 15)).toBe('vp09.00.20.08');
    expect(selectVp9CodecString(1280, 720, 24)).toBe('vp09.00.31.08');
    expect(selectVp9CodecString(1920, 1080, 30)).toBe('vp09.00.40.08');
    expect(selectVp9CodecString(1920, 1080, 60)).toBe('vp09.00.41.08');
    expect(selectVp9CodecString(3840, 2160, 30)).toBe('vp09.00.50.08');
  });
});
