// SPDX-License-Identifier: GPL-3.0-or-later

import type { BrowserCapabilities, OutputFormat, WebmCodec } from '../types';

export interface CapabilityProbes {
  probeWebpEncode?: () => Promise<boolean>;
  probeWebCodecsVideo?: (codec: string) => Promise<boolean>;
  probeWebCodecsAudio?: (codec: string) => Promise<boolean>;
}

const VP9_LEVELS: ReadonlyArray<{
  code: string;
  maxPixels: number;
  maxPixelsPerSec: number;
}> = [
  { code: '20', maxPixels: 122_880, maxPixelsPerSec: 2_764_800 },
  { code: '30', maxPixels: 552_960, maxPixelsPerSec: 12_441_600 },
  { code: '31', maxPixels: 983_040, maxPixelsPerSec: 24_576_000 },
  { code: '40', maxPixels: 2_228_224, maxPixelsPerSec: 62_914_560 },
  { code: '41', maxPixels: 2_228_224, maxPixelsPerSec: 125_829_120 },
  { code: '50', maxPixels: 8_912_896, maxPixelsPerSec: 251_658_240 },
  { code: '51', maxPixels: Number.MAX_SAFE_INTEGER, maxPixelsPerSec: Number.MAX_SAFE_INTEGER },
];

export function selectVp9CodecString(width: number, height: number, fps: number): string {
  const pixels = Math.max(1, width) * Math.max(1, height);
  const pixelsPerSec = pixels * Math.max(1, fps);
  const match =
    VP9_LEVELS.find(
      (level) => pixels <= level.maxPixels && pixelsPerSec <= level.maxPixelsPerSec,
    ) ?? VP9_LEVELS[VP9_LEVELS.length - 1]!;
  return `vp09.00.${match.code}.08`;
}

async function defaultProbeWebpEncode(): Promise<boolean> {
  try {
    if (typeof document !== 'undefined') {
      const canvas = document.createElement('canvas');
      canvas.width = 1;
      canvas.height = 1;
      const ctx = canvas.getContext('2d');
      if (!ctx) return false;
      ctx.fillRect(0, 0, 1, 1);
      const blob = await new Promise<Blob | null>((resolve) => {
        canvas.toBlob((result) => resolve(result), 'image/webp', 0.8);
      });
      return blob !== null && blob.type === 'image/webp';
    }
    if (typeof OffscreenCanvas !== 'undefined') {
      const canvas = new OffscreenCanvas(1, 1);
      const ctx = canvas.getContext('2d');
      if (!ctx) return false;
      ctx.fillRect(0, 0, 1, 1);
      const blob = await canvas.convertToBlob({ type: 'image/webp', quality: 0.8 });
      return blob.type === 'image/webp';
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
      probeVideo(selectVp9CodecString(1280, 720, 30)),
      probeAudio('opus'),
    ]);

  return {
    webpEncodeSupported,
    webmVp8Supported,
    webmVp9Supported,
    opusAudioSupported,
    webmSupported: webmVp8Supported || webmVp9Supported,
  };
}

export function isFormatSupported(
  format: OutputFormat,
  capabilities: BrowserCapabilities,
): boolean {
  if (format === 'GIF') return true;
  if (format === 'WEBP') return capabilities.webpEncodeSupported;
  return capabilities.webmSupported;
}

export function isWebmCodecSupported(codec: WebmCodec, capabilities: BrowserCapabilities): boolean {
  return codec === 'VP9' ? capabilities.webmVp9Supported : capabilities.webmVp8Supported;
}

export function resolveSupportedWebmCodec(
  preferred: WebmCodec,
  capabilities: BrowserCapabilities,
): WebmCodec {
  if (isWebmCodecSupported(preferred, capabilities)) {
    return preferred;
  }
  if (capabilities.webmVp8Supported) return 'VP8';
  if (capabilities.webmVp9Supported) return 'VP9';
  return preferred;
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
