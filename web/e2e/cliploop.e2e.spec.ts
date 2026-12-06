// SPDX-License-Identifier: GPL-3.0-or-later

import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { expect, type Page, test } from '@playwright/test';

const SCREENSHOT_DIR = process.env.CLIPLOOP_E2E_SCREENSHOT_DIR;

async function maybeCaptureScreenshot(page: Page, fileName: string): Promise<void> {
  if (!SCREENSHOT_DIR) return;
  await page.screenshot({ path: join(SCREENSHOT_DIR, fileName), fullPage: true });
}

async function createSyntheticVideoBuffer(
  page: Page,
  options: { width: number; height: number; durationMs: number },
): Promise<Buffer> {
  const bytes = await page.evaluate(async ({ width, height, durationMs }) => {
    const canvas = document.createElement('canvas');
    canvas.width = width;
    canvas.height = height;
    const ctx = canvas.getContext('2d');
    if (!ctx) throw new Error('2D context unavailable');

    const stream = canvas.captureStream(15);
    const mimeType = MediaRecorder.isTypeSupported('video/webm;codecs=vp8')
      ? 'video/webm;codecs=vp8'
      : 'video/webm';
    const recorder = new MediaRecorder(stream, { mimeType, videoBitsPerSecond: 1_200_000 });
    const chunks: BlobPart[] = [];
    recorder.ondataavailable = (event) => {
      if (event.data.size > 0) chunks.push(event.data);
    };

    const stopped = new Promise<void>((resolve) => {
      recorder.onstop = () => resolve();
    });

    recorder.start(100);

    const start = performance.now();
    let frame = 0;
    while (performance.now() - start < durationMs) {
      const hue = (frame * 24) % 360;
      ctx.fillStyle = `hsl(${hue}, 70%, 45%)`;
      ctx.fillRect(0, 0, width, height);

      const x = Math.round((frame * 37) % Math.max(40, width - 80));
      const y = Math.round(height / 3);
      ctx.fillStyle = '#ffffff';
      ctx.fillRect(x, y, 80, 80);

      ctx.fillStyle = '#00506e';
      ctx.fillRect(Math.max(0, width - x - 60), Math.round((height * 2) / 3), 60, 60);

      frame++;
      await new Promise((r) => setTimeout(r, 50));
    }

    recorder.stop();
    await stopped;
    stream.getTracks().forEach((track) => track.stop());

    const blob = new Blob(chunks, { type: mimeType });
    return Array.from(new Uint8Array(await blob.arrayBuffer()));
  }, options);

  return Buffer.from(bytes);
}

async function uploadSyntheticVideo(
  page: Page,
  options = { width: 800, height: 600, durationMs: 1_100 },
): Promise<void> {
  const buffer = await createSyntheticVideoBuffer(page, options);
  await page.getByTestId('video_file_input').setInputFiles({
    name: 'synthetic-clip.webm',
    mimeType: 'video/webm',
    buffer,
  });
  await expect(page.getByTestId('convert_button')).toBeVisible({ timeout: 15_000 });
}

test.describe('ClipLoop PWA E2E', () => {
  test('editor_loadsVideoUpdatesEstimateAndShowsPlaybackWarning', async ({ page }) => {
    await page.emulateMedia({ colorScheme: 'light' });
    await page.goto('/');
    await expect(page.getByRole('heading', { name: 'Convert Videos Offline' })).toBeVisible();
    await maybeCaptureScreenshot(page, 'home-light.png');

    await uploadSyntheticVideo(page, { width: 800, height: 600, durationMs: 1_100 });

    await expect(page.getByTestId('resolution_readout')).toHaveText('480×360');
    await expect(page.getByTestId('fps_readout')).toHaveText('12 fps');
    await expect(page.getByTestId('estimated_size_bar')).toBeVisible();
    await expect(page.getByTestId('estimated_size_value')).toContainText('~');
    await expect(page.getByTestId('playback_performance_warning')).toBeHidden();

    await maybeCaptureScreenshot(page, 'editor-light.png');

    // Exceeding GIF 480px threshold reveals the Playback Performance Warning card.
    await page.getByTestId('preset_720').click();
    await expect(page.getByTestId('resolution_readout')).toHaveText('720×540');
    await expect(page.getByTestId('playback_performance_warning')).toBeVisible();
  });

  test('convertToGif_producesValidGif89aDownloadAndAnimatedPreview', async ({ page }) => {
    await page.emulateMedia({ colorScheme: 'light' });
    await page.goto('/');
    await uploadSyntheticVideo(page, { width: 640, height: 480, durationMs: 900 });

    await page.getByTestId('convert_button').click();
    await expect(page.getByRole('heading', { name: 'GIF Ready' })).toBeVisible({ timeout: 30_000 });

    const img = page.getByTestId('result_image_preview');
    await expect(img).toBeVisible();
    await page.waitForFunction(() => {
      const el = document.querySelector<HTMLImageElement>('[data-testid="result_image_preview"]');
      return Boolean(el && el.complete && el.naturalWidth > 0);
    });

    await maybeCaptureScreenshot(page, 'result-light.png');

    const downloadPromise = page.waitForEvent('download');
    await page.getByTestId('save_button').click();
    const download = await downloadPromise;
    expect(download.suggestedFilename()).toBe('synthetic-clip.gif');

    const filePath = await download.path();
    expect(filePath).toBeTruthy();
    const downloadedBytes = await readFile(filePath!);
    expect(downloadedBytes.subarray(0, 6).toString('ascii')).toBe('GIF89a');
    expect(downloadedBytes[downloadedBytes.length - 1]).toBe(0x3b);
  });

  test('convertToWebp_producesValidAnimatedWebpDownloadAndPreview', async ({ page }) => {
    await page.goto('/');
    await uploadSyntheticVideo(page, { width: 640, height: 480, durationMs: 900 });

    await page.getByTestId('format_WEBP').click();
    await expect(page.getByTestId('resolution_readout')).toHaveText('640×480');
    await expect(page.getByTestId('fps_readout')).toHaveText('15 fps');

    await page.getByTestId('convert_button').click();
    await expect(page.getByRole('heading', { name: 'WebP Ready' })).toBeVisible({
      timeout: 30_000,
    });

    await page.waitForFunction(() => {
      const el = document.querySelector<HTMLImageElement>('[data-testid="result_image_preview"]');
      return Boolean(el && el.complete && el.naturalWidth > 0);
    });

    const downloadPromise = page.waitForEvent('download');
    await page.getByTestId('save_button').click();
    const download = await downloadPromise;
    expect(download.suggestedFilename()).toBe('synthetic-clip.webp');

    const filePath = await download.path();
    expect(filePath).toBeTruthy();
    const downloadedBytes = await readFile(filePath!);
    expect(downloadedBytes.subarray(0, 4).toString('ascii')).toBe('RIFF');
    expect(downloadedBytes.subarray(8, 12).toString('ascii')).toBe('WEBP');
    expect(downloadedBytes.includes(Buffer.from('ANIM'))).toBe(true);
    expect(downloadedBytes.includes(Buffer.from('ANMF'))).toBe(true);
  });

  test('convertToWebm_producesValidWebmDownloadAndPlayableVideoPreview', async ({ page }) => {
    await page.goto('/');
    await uploadSyntheticVideo(page, { width: 640, height: 480, durationMs: 900 });

    await page.getByTestId('format_WEBM').click();
    await expect(page.getByTestId('resolution_readout')).toHaveText('640×480');
    await expect(page.getByTestId('fps_readout')).toHaveText('24 fps');

    await page.getByTestId('convert_button').click();
    await expect(page.getByRole('heading', { name: 'WebM Ready' })).toBeVisible({
      timeout: 30_000,
    });

    const videoEl = page.getByTestId('result_video_preview');
    await expect(videoEl).toBeVisible();
    await page.waitForFunction(() => {
      const el = document.querySelector<HTMLVideoElement>('[data-testid="result_video_preview"]');
      return Boolean(el && el.readyState >= 1 && el.videoWidth > 0);
    });

    const downloadPromise = page.waitForEvent('download');
    await page.getByTestId('save_button').click();
    const download = await downloadPromise;
    expect(download.suggestedFilename()).toBe('synthetic-clip.webm');

    const filePath = await download.path();
    expect(filePath).toBeTruthy();
    const downloadedBytes = await readFile(filePath!);
    expect(Array.from(downloadedBytes.subarray(0, 4))).toEqual([0x1a, 0x45, 0xdf, 0xa3]);
    expect(downloadedBytes.includes(Buffer.from('webm'))).toBe(true);
  });

  test('pwa_declaresAndroidPlayStoreRelatedAppAndConvertsOffline', async ({ page, context }) => {
    await page.goto('/');

    // Wait for Service Worker to activate and precache static assets.
    await page.waitForFunction(async () => {
      if (!('serviceWorker' in navigator)) return false;
      const reg = await navigator.serviceWorker.ready;
      return Boolean(reg.active);
    });

    const manifestResponse = await page.request.get('/manifest.webmanifest');
    expect(manifestResponse.ok()).toBe(true);
    const manifest = (await manifestResponse.json()) as {
      display: string;
      prefer_related_applications: boolean;
      related_applications: Array<{ platform: string; url: string; id: string }>;
      icons: Array<{ sizes: string }>;
      share_target?: { params?: { files?: Array<{ accept: string[] }> } };
    };

    expect(manifest.display).toBe('standalone');
    expect(manifest.prefer_related_applications).toBe(true);
    expect(manifest.related_applications).toContainEqual({
      platform: 'play',
      url: 'https://play.google.com/store/apps/details?id=dev.mowery.cliploop',
      id: 'dev.mowery.cliploop',
    });
    expect(manifest.icons.map((icon) => icon.sizes)).toEqual(
      expect.arrayContaining(['192x192', '512x512']),
    );
    expect(manifest.share_target?.params?.files?.[0]?.accept).toContain('video/*');
    await expect(page.getByText(/Google Play/i)).toHaveCount(0);

    // Go completely offline, reload from Service Worker cache, and convert a clip to GIF.
    await context.setOffline(true);
    await page.reload();
    await expect(page.getByTestId('offline_badge')).toHaveText('Offline Mode');

    await uploadSyntheticVideo(page, { width: 480, height: 360, durationMs: 700 });
    await page.getByTestId('convert_button').click();
    await expect(page.getByRole('heading', { name: 'GIF Ready' })).toBeVisible({ timeout: 30_000 });

    const downloadPromise = page.waitForEvent('download');
    await page.getByTestId('save_button').click();
    const download = await downloadPromise;
    const filePath = await download.path();
    const downloadedBytes = await readFile(filePath!);
    expect(downloadedBytes.subarray(0, 6).toString('ascii')).toBe('GIF89a');

    await context.setOffline(false);
  });
});
