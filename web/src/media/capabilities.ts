// SPDX-License-Identifier: GPL-3.0-or-later

import type { BrowserCapabilities, OutputFormat, WebmCodec } from '../types';

export interface CapabilityProbes {
  probeWebpEncode?: () => Promise<boolean>;
  probeWebCodecsVideo?: (codec: string) => Promise<boolean>;
  probeWebCodecsAudio?: (codec: string) => Promise<boolean>;
}

async function defaultProbeWebpEncode(): Promise<boolean> {
  try {
    if (typeof OffscreenCanvas !== 'undefined') {
      const canvas = new OffscreenCanvas(1, 1);
      const ctx = canvas.getContext('2d');
      if (!ctx) return false;
      ctx.fillRect(0, 0, 1, 1);
      const blob = await canvas.convertToBlob({ type: 'image/webp', quality: 0.8 });
      return blob.type === 'image/webp';
    }
    if (typeof document !== 'undefined') {
      const canvas = document.createElement('canvas');
      canvas.width = 1;
      canvas.height = 1;
      const blob = await new Promise<Blob | null>((resolve) => {
        canvas.toBlob((result) => resolve(result), 'image/webp', 0.8);
      });
      return blob !== null && blob.type === 'image/webp';
    }
    return false;
  } catch {
    return false;
  }
}

async function defaultProbeWebCodecsVideo(codec: string): Promise<boolean> {
  try {
    if (typeof VideoEncoder === 'undefined' || typeof VideoFrame === 'undefined') {
      return false;
    }
    const support = await VideoEncoder.isConfigSupported({
      codec,
      width: 640,
      height: 360,
      bitrate: 500_000,
      framerate: 24,
    });
    return Boolean(support.supported);
  } catch {
    return false;
  }
}

async function defaultProbeWebCodecsAudio(codec: string): Promise<boolean> {
  try {
    if (typeof AudioEncoder === 'undefined' || typeof AudioData === 'undefined') {
      return false;
    }
    const support = await AudioEncoder.isConfigSupported({
      codec,
      sampleRate: 48_000,
      numberOfChannels: 2,
      bitrate: 96_000,
    });
    return Boolean(support.supported);
  } catch {
    return false;
  }
}

export async function detectBrowserCapabilities(
  probes: CapabilityProbes = {},
): Promise<BrowserCapabilities> {
  const probeWebp = probes.probeWebpEncode ?? defaultProbeWebpEncode;
  const probeVideo = probes.probeWebCodecsVideo ?? defaultProbeWebCodecsVideo;
  const probeAudio = probes.probeWebCodecsAudio ?? defaultProbeWebCodecsAudio;

  const [webpEncodeSupported, webmVp8Supported, webmVp9Supported, opusAudioSupported] =
    await Promise.all([
      probeWebp(),
      probeVideo('vp8'),
      probeVideo('vp09.00.10.08'),
      probeAudio('opus'),
    ]);

  const webCodecsSupported = webmVp8Supported || webmVp9Supported;
  return {
    webpEncodeSupported,
    webmVp8Supported,
    webmVp9Supported,
    opusAudioSupported,
    webmSupported: webCodecsSupported,
    webCodecsSupported,
  };
}

export function isFormatSupported(
  format: OutputFormat,
  capabilities: BrowserCapabilities,
): boolean {
  switch (format) {
    case 'GIF':
      return true;
    case 'WEBP':
      return capabilities.webpEncodeSupported;
    case 'WEBM':
      return capabilities.webmSupported;
  }
}

export function isWebmCodecSupported(codec: WebmCodec, capabilities: BrowserCapabilities): boolean {
  return codec === 'VP9' ? capabilities.webmVp9Supported : capabilities.webmVp8Supported;
}

export function getFormatCapabilityNote(
  format: OutputFormat,
  capabilities: BrowserCapabilities,
): string | null {
  if (format === 'WEBP' && !capabilities.webpEncodeSupported) {
    return 'Animated WebP canvas encoding is unavailable in this browser. Use GIF or try Chromium/Firefox.';
  }
  if (format === 'WEBM' && !capabilities.webmSupported) {
    return 'WebM encoding requires WebCodecs VideoEncoder support in this browser. GIF remains available offline.';
  }
  return null;
}
