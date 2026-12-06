// SPDX-License-Identifier: GPL-3.0-or-later

import { FORMAT_META, type OutputFormat } from '../types';

interface DurationParts {
  minutes: number;
  seconds: number;
  tenths: number;
}

interface RemainingParts {
  minutes: number;
  seconds: number;
}

function decomposeDuration(ms: number): DurationParts {
  const totalTenths = Math.floor(Math.max(0, ms) / 100);
  const tenths = totalTenths % 10;
  const totalSeconds = Math.floor(totalTenths / 10);
  const seconds = totalSeconds % 60;
  const minutes = Math.floor(totalSeconds / 60);
  return { minutes, seconds, tenths };
}

function decomposeRemainingSeconds(remainingMs: number): RemainingParts {
  const totalSeconds = Math.floor((Math.max(0, remainingMs) + 500) / 1_000);
  return {
    minutes: Math.floor(totalSeconds / 60),
    seconds: totalSeconds % 60,
  };
}

export function formatDuration(ms: number): string {
  const { minutes, seconds, tenths } = decomposeDuration(ms);
  const secPadded = String(seconds).padStart(2, '0');
  return `${minutes}:${secPadded}.${tenths}`;
}

export function formatSpokenDuration(ms: number): string {
  const { minutes, seconds, tenths } = decomposeDuration(ms);
  const secondsText = `${seconds}.${tenths} seconds`;
  if (minutes > 0) {
    const minutesUnit = minutes === 1 ? 'minute' : 'minutes';
    return `${minutes} ${minutesUnit} ${secondsText}`;
  }
  return secondsText;
}

export function formatRemainingTime(remainingMs: number): string {
  if (remainingMs < 1_000) {
    return '< 1s remaining';
  }
  const { minutes, seconds } = decomposeRemainingSeconds(remainingMs);
  if (minutes === 0) {
    return `~${seconds}s remaining`;
  }
  if (seconds === 0) {
    return `~${minutes}m remaining`;
  }
  return `~${minutes}m ${seconds}s remaining`;
}

export function formatBytes(bytes: number): string {
  const safeBytes = Math.max(0, bytes);
  if (safeBytes < 1024) {
    return `${Math.round(safeBytes)} B`;
  }
  if (safeBytes < 1024 * 1024) {
    return `${(safeBytes / 1024).toFixed(1)} KB`;
  }
  return `${(safeBytes / (1024 * 1024)).toFixed(2)} MB`;
}

export function formatFrameCount(count: number): string {
  return count === 1 ? '1 frame' : `${count} frames`;
}

export function buildOutputFileName(sourceName: string, format: OutputFormat): string {
  const baseName = sourceName.replace(/\.[^./\\]+$/, '').trim() || 'video';
  return `${baseName}.${FORMAT_META[format].fileExtension}`;
}
