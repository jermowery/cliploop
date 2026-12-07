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
  options: { width: number; height: number; durationMs: number; withAudio?: boolean },
): Promise<Buffer> {
  const bytes = await page.evaluate(async ({ width, height, durationMs, withAudio }) => {
    const canvas = document.createElement('canvas');
    canvas.width = width;
    canvas.height = height;
    const ctx = canvas.getContext('2d');
    if (!ctx) throw new Error('2D context unavailable');

    const canvasStream = canvas.captureStream(15);
    const tracks: MediaStreamTrack[] = [...canvasStream.getVideoTracks()];

    let audioCtx: AudioContext | null = null;
    let osc: OscillatorNode | null = null;
    if (withAudio) {
      audioCtx = new AudioContext();
      const dest = audioCtx.createMediaStreamDestination();
      osc = audioCtx.createOscillator();
      const gain = audioCtx.createGain();
      gain.gain.value = 0.08;
      osc.frequency.value = 440;
      osc.connect(gain);
      gain.connect(dest);
      osc.start();
      tracks.push(...dest.stream.getAudioTracks());
    }

    const combinedStream = new MediaStream(tracks);
    const preferredMime = withAudio ? 'video/webm;codecs=vp8,opus' : 'video/webm;codecs=vp8';
    const mimeType = MediaRecorder.isTypeSupported(preferredMime) ? preferredMime : 'video/webm';
    const recorder = new MediaRecorder(combinedStream, { mimeType, videoBitsPerSecond: 1_200_000 });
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
    tracks.forEach((track) => track.stop());
    if (osc) osc.stop();
    if (audioCtx) await audioCtx.close();

    const blob = new Blob(chunks, { type: mimeType });
    return Array.from(new Uint8Array(await blob.arrayBuffer()));
  }, options);

  return Buffer.from(bytes);
}

async function uploadSyntheticVideo(
  page: Page,
  options: { width: number; height: number; durationMs: number; withAudio?: boolean } = {
    width: 800,
    height: 600,
    durationMs: 1_100,
  },
): Promise<void> {
  const buffer = await createSyntheticVideoBuffer(page, options);
  await page.getByTestId('video_file_input').setInputFiles({
    name: 'synthetic-clip.webm',
    mimeType: 'video/webm',
    buffer,
  });
  await expect(page.getByTestId('convert_button')).toBeVisible({ timeout: 15_000 });
}

async function readDownloadBytes(download: { path: () => Promise<string> }): Promise<Buffer> {
  const filePath = await download.path();
  return readFile(filePath);
}

function isObjectRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null;
}

function countByteOccurrences(haystack: Buffer, needle: Buffer): number {
  let count = 0;
  let offset = 0;
  while (true) {
    const idx = haystack.indexOf(needle, offset);
    if (idx === -1) break;
    count++;
    offset = idx + needle.length;
  }
  return count;
}

test.describe('ClipLoop PWA E2E', () => {
  const pageErrors: string[] = [];

  test.beforeEach(({ page }) => {
    pageErrors.length = 0;
    page.on('pageerror', (err) => {
      pageErrors.push(err.message || String(err));
    });
  });

  test.afterEach(() => {
    expect(pageErrors).toEqual([]);
  });
  test('editor_loadsVideoUpdatesEstimateAndShowsPlaybackWarning', async ({ page }) => {
    await page.emulateMedia({ colorScheme: 'light' });
    await page.goto('./');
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
    await page.goto('./');
    await uploadSyntheticVideo(page, { width: 640, height: 480, durationMs: 900 });

    await page.getByTestId('convert_button').click();
    await expect(page.getByRole('heading', { name: 'GIF Ready' })).toBeVisible({ timeout: 30_000 });

    const img = page.getByTestId('result_image_preview');
    await expect(img).toBeVisible();
    const dims = await page.evaluate(async () => {
      const el = document.querySelector<HTMLImageElement>('[data-testid="result_image_preview"]');
      if (!el) return null;
      if (!el.complete) {
        await new Promise<void>((resolve) => {
          el.addEventListener('load', () => resolve(), { once: true });
        });
      }
      const c = document.createElement('canvas');
      c.width = el.naturalWidth;
      c.height = el.naturalHeight;
      const ctx = c.getContext('2d');
      let hasNonBlackPixels = false;
      if (ctx) {
        ctx.drawImage(el, 0, 0);
        const data = ctx.getImageData(0, 0, c.width, c.height).data;
        for (let i = 0; i < data.length; i += 64) {
          if (
            (data[i + 3] ?? 0) > 0 &&
            ((data[i] ?? 0) > 0 || (data[i + 1] ?? 0) > 0 || (data[i + 2] ?? 0) > 0)
          ) {
            hasNonBlackPixels = true;
            break;
          }
        }
      }
      return { width: el.naturalWidth, height: el.naturalHeight, hasNonBlackPixels };
    });
    expect(dims).toEqual({ width: 480, height: 360, hasNonBlackPixels: true });

    await maybeCaptureScreenshot(page, 'result-light.png');

    const downloadPromise = page.waitForEvent('download');
    await page.getByTestId('save_button').click();
    const download = await downloadPromise;
    expect(download.suggestedFilename()).toBe('synthetic-clip.gif');

    const downloadedBytes = await readDownloadBytes(download);
    expect(downloadedBytes.subarray(0, 6).toString('ascii')).toBe('GIF89a');
    expect(downloadedBytes.includes(Buffer.from('NETSCAPE2.0'))).toBe(true);
    // Graphic Control Extension (0x21 0xF9 0x04) precedes each GIF frame.
    expect(countByteOccurrences(downloadedBytes, Buffer.from([0x21, 0xf9, 0x04]))).toBeGreaterThan(
      1,
    );
    expect(downloadedBytes[downloadedBytes.length - 1]).toBe(0x3b);
  });

  test('convertToWebp_producesValidAnimatedWebpDownloadAndPreview', async ({ page }) => {
    await page.goto('./');
    await uploadSyntheticVideo(page, { width: 640, height: 480, durationMs: 900 });

    await page.getByTestId('format_WEBP').click();
    await expect(page.getByTestId('resolution_readout')).toHaveText('640×480');
    await expect(page.getByTestId('fps_readout')).toHaveText('15 fps');
    await expect(page.getByTestId('lossless_webp_switch')).toHaveCount(0);

    await page.getByTestId('convert_button').click();
    await expect(page.getByRole('heading', { name: 'WebP Ready' })).toBeVisible({
      timeout: 30_000,
    });

    const dims = await page.evaluate(async () => {
      const el = document.querySelector<HTMLImageElement>('[data-testid="result_image_preview"]');
      if (!el) return null;
      if (!el.complete) {
        await new Promise<void>((resolve) => {
          el.addEventListener('load', () => resolve(), { once: true });
        });
      }
      const c = document.createElement('canvas');
      c.width = el.naturalWidth;
      c.height = el.naturalHeight;
      const ctx = c.getContext('2d');
      let hasNonBlackPixels = false;
      if (ctx) {
        ctx.drawImage(el, 0, 0);
        const data = ctx.getImageData(0, 0, c.width, c.height).data;
        for (let i = 0; i < data.length; i += 64) {
          if (
            (data[i + 3] ?? 0) > 0 &&
            ((data[i] ?? 0) > 0 || (data[i + 1] ?? 0) > 0 || (data[i + 2] ?? 0) > 0)
          ) {
            hasNonBlackPixels = true;
            break;
          }
        }
      }
      return { width: el.naturalWidth, height: el.naturalHeight, hasNonBlackPixels };
    });
    expect(dims).toEqual({ width: 640, height: 480, hasNonBlackPixels: true });

    const downloadPromise = page.waitForEvent('download');
    await page.getByTestId('save_button').click();
    const download = await downloadPromise;
    expect(download.suggestedFilename()).toBe('synthetic-clip.webp');

    const downloadedBytes = await readDownloadBytes(download);
    expect(downloadedBytes.subarray(0, 4).toString('ascii')).toBe('RIFF');
    expect(downloadedBytes.subarray(8, 12).toString('ascii')).toBe('WEBP');
    expect(downloadedBytes.includes(Buffer.from('ANIM'))).toBe(true);
    expect(countByteOccurrences(downloadedBytes, Buffer.from('ANMF'))).toBeGreaterThan(1);
  });

  test('convertToWebmWithAudio_producesFiniteDurationPlayableVideoAndAudio', async ({ page }) => {
    await page.goto('./');
    await uploadSyntheticVideo(page, {
      width: 640,
      height: 480,
      durationMs: 1_000,
      withAudio: true,
    });

    await page.getByTestId('format_WEBM').click();
    await expect(page.getByTestId('resolution_readout')).toHaveText('640×480');
    await expect(page.getByTestId('fps_readout')).toHaveText('24 fps');
    await expect(page.getByTestId('include_audio_switch')).toBeChecked();

    await page.getByTestId('convert_button').click();
    await expect(page.getByRole('heading', { name: 'WebM Ready' })).toBeVisible({
      timeout: 30_000,
    });

    const videoEl = page.getByTestId('result_video_preview');
    await expect(videoEl).toBeVisible();
    const videoMeta = await page.evaluate(async () => {
      const el = document.querySelector<HTMLVideoElement>('[data-testid="result_video_preview"]');
      if (!el) return null;
      if (el.readyState < 1) {
        await new Promise<void>((resolve) => {
          el.addEventListener('loadedmetadata', () => resolve(), { once: true });
        });
      }
      return {
        width: el.videoWidth,
        height: el.videoHeight,
        finiteDuration: Number.isFinite(el.duration),
        duration: el.duration,
      };
    });
    expect(videoMeta).not.toBeNull();
    expect(videoMeta?.width).toBe(640);
    expect(videoMeta?.height).toBe(480);
    expect(videoMeta?.finiteDuration).toBe(true);
    expect(videoMeta?.duration ?? 0).toBeGreaterThan(0.3);

    const downloadPromise = page.waitForEvent('download');
    await page.getByTestId('save_button').click();
    const download = await downloadPromise;
    expect(download.suggestedFilename()).toBe('synthetic-clip.webm');

    const downloadedBytes = await readDownloadBytes(download);
    expect(Array.from(downloadedBytes.subarray(0, 4))).toEqual([0x1a, 0x45, 0xdf, 0xa3]);
    expect(downloadedBytes.includes(Buffer.from('webm'))).toBe(true);
    expect(downloadedBytes.includes(Buffer.from('V_VP8'))).toBe(true);
    expect(downloadedBytes.includes(Buffer.from('A_OPUS'))).toBe(true);
  });

  test('convertCancel_abortsMidConversionAndReturnsToEditor', async ({ page }) => {
    await page.goto('./');
    await uploadSyntheticVideo(page, { width: 800, height: 600, durationMs: 1_800 });

    await page.getByTestId('preset_720').click();
    await page.getByTestId('fps_slider').fill('30');
    await page.getByTestId('fps_slider').dispatchEvent('input');

    await page.getByTestId('convert_button').click();
    await expect(page.getByTestId('cancel_button')).toBeVisible();

    await page.getByTestId('cancel_button').click();
    await expect(page.getByTestId('discard_confirmation_dialog')).toHaveAttribute('open', '');
    await page.getByTestId('confirm_discard_button').click();

    await expect(page.getByTestId('convert_button')).toBeVisible();
    await expect(page.getByTestId('snackbar')).toHaveText(/Conversion cancelled/);
  });

  test('pwa_shareTargetPostLicenseRoutesAndOfflineConversion', async ({ page, context }) => {
    await page.goto('./');

    // Wait for Service Worker to activate and verify zero duplicate precache entries.
    const swResponse = await page.request.get('./sw.js');
    expect(swResponse.ok()).toBe(true);
    const swBody = await swResponse.text();
    const precacheUrls = Array.from(swBody.matchAll(/"url":"([^"]+)"/g), (match) => match[1]);
    expect(precacheUrls.length).toBeGreaterThan(0);
    expect(new Set(precacheUrls).size).toBe(precacheUrls.length);

    await page.waitForFunction(async () => {
      if (!('serviceWorker' in navigator)) return false;
      const reg = await navigator.serviceWorker.ready;
      return Boolean(reg.active);
    });

    // Verify manifest Play Store association, split icons, and share_target config.
    const manifestResponse = await page.request.get('./manifest.webmanifest');
    expect(manifestResponse.ok()).toBe(true);
    const manifestRaw: unknown = await manifestResponse.json();
    expect(isObjectRecord(manifestRaw)).toBe(true);
    if (isObjectRecord(manifestRaw)) {
      expect(manifestRaw.display).toBe('standalone');
      expect(manifestRaw.prefer_related_applications).toBe(true);
      expect(manifestRaw.related_applications).toContainEqual({
        platform: 'play',
        url: 'https://play.google.com/store/apps/details?id=dev.mowery.cliploop',
        id: 'dev.mowery.cliploop',
      });
      expect(manifestRaw.icons).toEqual([
        { src: 'icons/icon-192.png', sizes: '192x192', type: 'image/png', purpose: 'any' },
        { src: 'icons/icon-512.png', sizes: '512x512', type: 'image/png', purpose: 'any' },
        { src: 'icons/icon-512.png', sizes: '512x512', type: 'image/png', purpose: 'maskable' },
      ]);
      expect(isObjectRecord(manifestRaw.share_target)).toBe(true);
      if (isObjectRecord(manifestRaw.share_target)) {
        expect(manifestRaw.share_target.action).toBe('./share-target');
        expect(manifestRaw.share_target.method).toBe('POST');
      }
    }
    await expect(page.getByText(/Google Play/i)).toHaveCount(0);

    // Verify direct navigation to license .txt files returns real text, not index.html.
    const gplResp = await page.goto('./licenses/gpl_v3.txt');
    expect(gplResp?.ok()).toBe(true);
    expect(await gplResp?.text()).toContain('GNU GENERAL PUBLIC LICENSE');

    const workboxResp = await page.goto('./licenses/WORKBOX-MIT.txt');
    expect(workboxResp?.ok()).toBe(true);
    expect(await workboxResp?.text()).toContain('Google LLC');

    // Navigate back to app root and verify POST share_target handoff (online & offline).
    await page.goto('./');
    const sharedVideoBytes = await createSyntheticVideoBuffer(page, {
      width: 480,
      height: 360,
      durationMs: 700,
    });

    await context.setOffline(true);
    await page.reload();
    await expect(page.getByTestId('offline_badge')).toHaveText('Offline Mode');

    // Submit a multipart/form-data POST to ./share-target while completely offline!
    await page.evaluate((rawBytes) => {
      const form = document.createElement('form');
      form.method = 'POST';
      form.action = './share-target';
      form.enctype = 'multipart/form-data';

      const input = document.createElement('input');
      input.type = 'file';
      input.name = 'video';
      const dt = new DataTransfer();
      dt.items.add(
        new File([new Uint8Array(rawBytes)], 'shared-from-android.webm', { type: 'video/webm' }),
      );
      input.files = dt.files;

      form.append(input);
      document.body.append(form);
      form.submit();
    }, Array.from(sharedVideoBytes));

    await expect(page.getByTestId('convert_button')).toBeVisible({ timeout: 15_000 });
    await expect(page.getByText('shared-from-android.webm')).toBeVisible();

    await page.getByTestId('convert_button').click();
    await expect(page.getByRole('heading', { name: 'GIF Ready' })).toBeVisible({ timeout: 30_000 });

    const downloadPromise = page.waitForEvent('download');
    await page.getByTestId('save_button').click();
    const download = await downloadPromise;
    const downloadedBytes = await readDownloadBytes(download);
    expect(downloadedBytes.subarray(0, 6).toString('ascii')).toBe('GIF89a');

    await context.setOffline(false);
  });

  test('videoFrameCopyToFallback_capturesUprightWhenCanvas2dAndWebGlFail', async ({ page }) => {
    // Force VideoFrame.copyTo() readback by blocking Canvas2D.drawImage(video OR VideoFrame)
    // and disabling createImageBitmap, while spying on VideoFrame.prototype.copyTo.
    await page.addInitScript(() => {
      const drawDesc = Object.getOwnPropertyDescriptor(
        CanvasRenderingContext2D.prototype,
        'drawImage',
      );
      const origDraw = drawDesc?.value;
      if (typeof origDraw === 'function') {
        Object.defineProperty(CanvasRenderingContext2D.prototype, 'drawImage', {
          configurable: true,
          writable: true,
          value: function drawImageShim(
            this: CanvasRenderingContext2D,
            source: CanvasImageSource,
            ...rest: number[]
          ): void {
            if (
              source instanceof HTMLVideoElement ||
              (typeof VideoFrame !== 'undefined' && source instanceof VideoFrame)
            ) {
              return;
            }
            Reflect.apply(origDraw, this, [source, ...rest]);
          },
        });
      }

      if (typeof VideoFrame !== 'undefined') {
        const copyDesc = Object.getOwnPropertyDescriptor(VideoFrame.prototype, 'copyTo');
        const origCopyTo = copyDesc?.value;
        if (typeof origCopyTo === 'function') {
          Reflect.set(globalThis, '__vfCopyToCalls', 0);
          Object.defineProperty(VideoFrame.prototype, 'copyTo', {
            configurable: true,
            writable: true,
            value: function copyToSpy(this: VideoFrame, ...args: unknown[]): unknown {
              const prev = Reflect.get(globalThis, '__vfCopyToCalls');
              Reflect.set(globalThis, '__vfCopyToCalls', typeof prev === 'number' ? prev + 1 : 1);
              return Reflect.apply(origCopyTo, this, args);
            },
          });
        }
      }

      Object.defineProperty(globalThis, 'createImageBitmap', {
        configurable: true,
        writable: true,
        value: async () => {
          throw new Error('ImageBitmap disabled');
        },
      });
    });

    await verifySplitVideoOrientation(page);
    const copyToCalls = await page.evaluate(() => Reflect.get(globalThis, '__vfCopyToCalls'));
    expect(typeof copyToCalls === 'number' ? copyToCalls : 0).toBeGreaterThan(0);
  });

  test('webglSolidPurpleRejection_surfacesHardwareBlockedErrorInsteadOfPurpleOutput', async ({
    page,
  }) => {
    // Simulate broken Android hardware readback where 2D paints [0,0,0,0], VideoFrame & ImageBitmap
    // are unavailable, and WebGL texImage2D paints solid purple (Mozilla Bug 1884282).
    await page.addInitScript(() => {
      let purpleCalls = 0;

      const drawDesc = Object.getOwnPropertyDescriptor(
        CanvasRenderingContext2D.prototype,
        'drawImage',
      );
      const origDraw = drawDesc?.value;
      if (typeof origDraw === 'function') {
        Object.defineProperty(CanvasRenderingContext2D.prototype, 'drawImage', {
          configurable: true,
          writable: true,
          value: function drawImageShim(
            this: CanvasRenderingContext2D,
            source: CanvasImageSource,
            ...rest: number[]
          ): void {
            if (source instanceof HTMLVideoElement) return;
            Reflect.apply(origDraw, this, [source, ...rest]);
          },
        });
      }

      Reflect.deleteProperty(globalThis, 'VideoFrame');
      Object.defineProperty(globalThis, 'createImageBitmap', {
        configurable: true,
        writable: true,
        value: async () => {
          throw new Error('ImageBitmap disabled');
        },
      });

      const drawArraysDesc = Object.getOwnPropertyDescriptor(
        WebGLRenderingContext.prototype,
        'drawArrays',
      );
      if (drawArraysDesc) {
        Object.defineProperty(WebGLRenderingContext.prototype, 'drawArrays', {
          configurable: true,
          writable: true,
          value: function drawSolidPurple(this: WebGLRenderingContext): void {
            purpleCalls++;
            Reflect.set(globalThis, '__webglPurpleCalls', purpleCalls);
            this.clearColor(1, 0, 1, 1);
            this.clear(this.COLOR_BUFFER_BIT);
          },
        });
      }
    });

    await page.goto('./');
    const splitVideoBytes = await synthesizeSplitVideo(page);
    await page.getByTestId('video_file_input').setInputFiles({
      name: 'blocked-purple.webm',
      mimeType: 'video/webm',
      buffer: Buffer.from(splitVideoBytes),
    });
    await expect(page.getByTestId('convert_button')).toBeVisible({ timeout: 15_000 });
    // Solid-purple thumbnail must be suppressed in favor of placeholder rather than shown to the user.
    await expect(page.locator('.thumb-img')).toHaveCount(0);

    await page.getByTestId('convert_button').click();
    await expect(page.getByTestId('error_banner')).toContainText(
      'This browser blocked reading video frames from the hardware decoder.',
      { timeout: 20_000 },
    );
    const purpleCalls = await page.evaluate(() => Reflect.get(globalThis, '__webglPurpleCalls'));
    expect(typeof purpleCalls === 'number' ? purpleCalls : 0).toBeGreaterThan(0);
  });

  test('webglFallback_capturesUprightNonBlackGifAndWebpWhenCanvas2dVideoReadbackFails', async ({
    page,
  }) => {
    // Verify WebGL texImage2D fallback directly when 2D/VideoFrame/ImageBitmap are unavailable.
    await page.addInitScript(() => {
      const desc = Object.getOwnPropertyDescriptor(CanvasRenderingContext2D.prototype, 'drawImage');
      const origFn = desc?.value;
      if (typeof origFn === 'function') {
        Object.defineProperty(CanvasRenderingContext2D.prototype, 'drawImage', {
          configurable: true,
          writable: true,
          value: function drawImageShim(
            this: CanvasRenderingContext2D,
            source: CanvasImageSource,
            ...rest: number[]
          ): void {
            if (source instanceof HTMLVideoElement) {
              return;
            }
            Reflect.apply(origFn, this, [source, ...rest]);
          },
        });
      }
      Reflect.deleteProperty(globalThis, 'VideoFrame');
      Object.defineProperty(globalThis, 'createImageBitmap', {
        configurable: true,
        writable: true,
        value: async () => {
          throw new Error('ImageBitmap disabled');
        },
      });
    });

    await verifySplitVideoOrientation(page);
  });
});

async function synthesizeSplitVideo(page: Page): Promise<number[]> {
  return page.evaluate(async () => {
    const width = 320;
    const height = 240;
    const canvas = document.createElement('canvas');
    canvas.width = width;
    canvas.height = height;
    const ctx = canvas.getContext('2d');
    if (!ctx) throw new Error('2D context unavailable');

    const stream = canvas.captureStream(15);
    const recorder = new MediaRecorder(stream, { mimeType: 'video/webm' });
    const chunks: BlobPart[] = [];
    recorder.ondataavailable = (ev) => {
      if (ev.data.size > 0) chunks.push(ev.data);
    };
    const stopped = new Promise<void>((resolve) => {
      recorder.onstop = () => resolve();
    });

    recorder.start(100);
    for (let f = 0; f < 10; f++) {
      ctx.fillStyle = '#ff2020';
      ctx.fillRect(0, 0, width, height / 2);
      ctx.fillStyle = '#2040ff';
      ctx.fillRect(0, height / 2, width, height / 2);
      ctx.fillStyle = '#ffffff';
      ctx.fillRect((f * 24) % 240, 20, 40, 40);
      await new Promise((r) => setTimeout(r, 50));
    }
    recorder.stop();
    await stopped;
    stream.getTracks().forEach((t) => t.stop());

    const blob = new Blob(chunks, { type: 'video/webm' });
    return Array.from(new Uint8Array(await blob.arrayBuffer()));
  });
}

async function verifySplitVideoOrientation(page: Page): Promise<void> {
  await page.goto('./');
  const splitVideoBytes = await synthesizeSplitVideo(page);

  await page.getByTestId('video_file_input').setInputFiles({
    name: 'split-orientation.webm',
    mimeType: 'video/webm',
    buffer: Buffer.from(splitVideoBytes),
  });
  await expect(page.getByTestId('convert_button')).toBeVisible({ timeout: 15_000 });

  const sampleSplitPreview = async (selector: string) =>
    page.evaluate(async (sel) => {
      const img = document.querySelector<HTMLImageElement>(sel);
      if (!img) return null;
      if (!img.complete) {
        await new Promise<void>((resolve) => {
          img.addEventListener('load', () => resolve(), { once: true });
        });
      }
      const c = document.createElement('canvas');
      c.width = img.naturalWidth;
      c.height = img.naturalHeight;
      const ctx = c.getContext('2d');
      if (!ctx) return null;
      ctx.drawImage(img, 0, 0);
      const topPixel = ctx.getImageData(
        Math.floor(c.width / 2),
        Math.floor(c.height * 0.25),
        1,
        1,
      ).data;
      const bottomPixel = ctx.getImageData(
        Math.floor(c.width / 2),
        Math.floor(c.height * 0.75),
        1,
        1,
      ).data;
      return {
        width: c.width,
        height: c.height,
        topRedDominant: (topPixel[0] ?? 0) > (topPixel[2] ?? 0) + 50,
        bottomBlueDominant: (bottomPixel[2] ?? 0) > (bottomPixel[0] ?? 0) + 50,
      };
    }, selector);

  const thumbOrientation = await sampleSplitPreview('.thumb-img');
  expect(thumbOrientation?.topRedDominant).toBe(true);
  expect(thumbOrientation?.bottomBlueDominant).toBe(true);

  await page.getByTestId('convert_button').click();
  await expect(page.getByRole('heading', { name: 'GIF Ready' })).toBeVisible({ timeout: 30_000 });
  const gifOrientation = await sampleSplitPreview('[data-testid="result_image_preview"]');
  expect(gifOrientation?.topRedDominant).toBe(true);
  expect(gifOrientation?.bottomBlueDominant).toBe(true);

  await page.getByTestId('edit_settings_button').click();
  await page.getByTestId('confirm_discard_button').click();
  await page.getByTestId('format_WEBP').click();
  await page.getByTestId('convert_button').click();
  await expect(page.getByRole('heading', { name: 'WebP Ready' })).toBeVisible({
    timeout: 30_000,
  });
  const webpOrientation = await sampleSplitPreview('[data-testid="result_image_preview"]');
  expect(webpOrientation?.topRedDominant).toBe(true);
  expect(webpOrientation?.bottomBlueDominant).toBe(true);
}
