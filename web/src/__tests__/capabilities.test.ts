// SPDX-License-Identifier: GPL-3.0-or-later

import { describe, expect, it } from 'bun:test';
import {
  detectBrowserCapabilities,
  getFormatCapabilityNote,
  isFormatSupported,
  isWebmCodecSupported,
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
      webCodecsSupported: true,
    });
    expect(isFormatSupported('GIF', caps)).toBe(true);
    expect(isFormatSupported('WEBP', caps)).toBe(true);
    expect(isFormatSupported('WEBM', caps)).toBe(true);
    expect(isWebmCodecSupported('VP8', caps)).toBe(true);
    expect(isWebmCodecSupported('VP9', caps)).toBe(true);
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

  it('disables WebM when neither VP8 nor VP9 WebCodecs encoder is supported', async () => {
    const caps = await detectBrowserCapabilities({
      probeWebpEncode: async () => true,
      probeWebCodecsVideo: async () => false,
      probeWebCodecsAudio: async () => false,
    });

    expect(caps.webmSupported).toBe(false);
    expect(caps.webCodecsSupported).toBe(false);
    expect(isFormatSupported('WEBM', caps)).toBe(false);
    expect(getFormatCapabilityNote('WEBM', caps)).toContain('WebCodecs');
  });
});
