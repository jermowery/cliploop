// SPDX-License-Identifier: GPL-3.0-or-later

import { describe, expect, it } from 'bun:test';
import {
  buildOutputFileName,
  formatBytes,
  formatDuration,
  formatFrameCount,
  formatRemainingTime,
} from '../ui/formatters';

describe('formatters', () => {
  it('formats durations with tenths', () => {
    expect(formatDuration(0)).toBe('0:00.0');
    expect(formatDuration(3_500)).toBe('0:03.5');
    expect(formatDuration(72_400)).toBe('1:12.4');
  });

  it('formats remaining ETA strings matching Android thresholds', () => {
    expect(formatRemainingTime(400)).toBe('< 1s remaining');
    expect(formatRemainingTime(15_200)).toBe('~15s remaining');
    expect(formatRemainingTime(120_000)).toBe('~2m remaining');
    expect(formatRemainingTime(85_000)).toBe('~1m 25s remaining');
  });

  it('formats byte sizes and frame counts cleanly', () => {
    expect(formatBytes(512)).toBe('512 B');
    expect(formatBytes(12_800)).toBe('12.5 KB');
    expect(formatBytes(1_572_864)).toBe('1.50 MB');

    expect(formatFrameCount(1)).toBe('1 frame');
    expect(formatFrameCount(36)).toBe('36 frames');
  });

  it('builds sanitized output filenames stripping directories and illegal characters', () => {
    expect(buildOutputFileName('holiday-clip.mp4', 'GIF')).toBe('holiday-clip.gif');
    expect(buildOutputFileName('holiday-clip.mov', 'WEBP')).toBe('holiday-clip.webp');
    expect(buildOutputFileName('holiday-clip.mkv', 'WEBM')).toBe('holiday-clip.webm');
    expect(buildOutputFileName('../../dir/clip:1?.mp4', 'GIF')).toBe('clip_1_.gif');
    expect(buildOutputFileName('   ', 'GIF')).toBe('video.gif');
  });
});
