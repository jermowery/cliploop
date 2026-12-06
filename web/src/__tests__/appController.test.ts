// SPDX-License-Identifier: GPL-3.0-or-later

import { describe, expect, it } from 'bun:test';
import { consumePendingSharedVideo } from '../media/shareTarget';
import type {
  BrowserCapabilities,
  ConversionResult,
  ConversionSettings,
  OutputEstimate,
  OutputFormat,
  VideoInfo,
} from '../types';
import { AppController, type AppDependencies } from '../ui/appController';
import type { ClipLoopCore } from '../wasm/wasmBridge';

function createStubCore(): ClipLoopCore {
  return {
    defaultSettings: (
      format: OutputFormat,
      durationMs: number,
      hasAudio: boolean,
    ): ConversionSettings => ({
      format,
      fps: format === 'WEBM' ? 24 : format === 'WEBP' ? 15 : 12,
      maxDimensionPx: format === 'WEBM' ? 1080 : format === 'WEBP' ? 720 : 480,
      quality: format === 'GIF' ? 80 : 75,
      loopCount: 0,
      startMs: 0,
      endMs: durationMs,
      dither: true,
      losslessWebp: false,
      webmCodec: 'VP8',
      includeAudio: format === 'WEBM' && hasAudio,
    }),
    estimateOutput: (_video: VideoInfo, settings: ConversionSettings): OutputEstimate => ({
      width: 480,
      height: 270,
      frameCount: Math.max(
        1,
        Math.round(((settings.endMs - settings.startMs) * settings.fps) / 1000),
      ),
      durationMs: Math.max(100, settings.endMs - settings.startMs),
      estimatedBytes: 12_345,
      hasPlaybackPerformanceWarning: false,
    }),
    computeSampleTimestampsUs: () => new Float64Array([0]),
    computeGifFrameDelaysMs: () => new Int32Array([50]),
    computeWebpFrameDurationMs: () => 40,
    estimateWebmBitrateBps: () => 500_000,
    beginGifSession: () => 1,
    addGifFrameRgba: () => undefined,
    finishGifSession: () => new Uint8Array([0x47, 0x49, 0x46, 0x38, 0x39, 0x61, 0x3b]),
    beginWebpSession: () => 2,
    addWebpFrame: () => undefined,
    finishWebpSession: () => new Uint8Array([0x52, 0x49, 0x46, 0x46]),
    beginWebmSession: () => 3,
    addWebmVideoChunk: () => undefined,
    addWebmAudioChunk: () => undefined,
    finishWebmSession: () => new Uint8Array([0x1a, 0x45, 0xdf, 0xa3]),
    disposeSession: () => undefined,
    beginEtaTracker: () => 1,
    updateEta: () => null,
    disposeEtaTracker: () => undefined,
  };
}

function createController(overrides: Partial<AppDependencies> = {}) {
  const revokedUrls: string[] = [];
  let urlCounter = 1;
  const sampleVideoInfo: VideoInfo = {
    displayName: 'clip.mp4',
    durationMs: 2_000,
    width: 1280,
    height: 720,
    fileSizeBytes: 100_000,
    hasAudio: true,
    hasAudioConfirmed: true,
    mimeType: 'video/mp4',
  };
  const capabilities: BrowserCapabilities = {
    webpEncodeSupported: true,
    webmVp8Supported: true,
    webmVp9Supported: true,
    opusAudioSupported: true,
    webmSupported: true,
  };

  const controller = new AppController({
    core: createStubCore(),
    capabilities,
    inspectVideo: async () => ({ videoInfo: sampleVideoInfo, previewThumbnailUrl: null }),
    convertVideo: async ({ settings, estimate }): Promise<ConversionResult> => ({
      format: settings.format,
      blob: new Blob([new Uint8Array([1, 2, 3])], { type: 'image/gif' }),
      mimeType: 'image/gif',
      fileName: 'clip.gif',
      width: estimate.width,
      height: estimate.height,
      frameCount: estimate.frameCount,
      durationMs: estimate.durationMs,
      fileSizeBytes: 3,
      audioOmittedNotice: null,
    }),
    fetchText: async () => 'license text',
    downloadResult: () => undefined,
    shareResult: async () => true,
    createObjectUrl: () => `blob:test-${urlCounter++}`,
    revokeObjectUrl: (url) => revokedUrls.push(url),
    ...overrides,
  });

  return { controller, revokedUrls };
}

describe('AppController edge cases', () => {
  it('auto-selects VP9 when VP8 is unsupported and VP9 is supported', async () => {
    const { controller } = createController({
      capabilities: {
        webpEncodeSupported: true,
        webmVp8Supported: false,
        webmVp9Supported: true,
        opusAudioSupported: true,
        webmSupported: true,
      },
    });

    await controller.selectVideoFile(
      new File([new Uint8Array([1])], 'clip.mp4', { type: 'video/mp4' }),
    );
    controller.selectFormat('WEBM');

    expect(controller.getState().settings?.webmCodec).toBe('VP9');
  });

  it('preserves existing Editor video and settings when Change Video inspection fails', async () => {
    let call = 0;
    const { controller } = createController({
      inspectVideo: async () => {
        call++;
        if (call === 2) {
          throw new Error('Corrupt replacement file');
        }
        return {
          videoInfo: {
            displayName: 'first.mp4',
            durationMs: 2_000,
            width: 1280,
            height: 720,
            fileSizeBytes: 1000,
            hasAudio: false,
            hasAudioConfirmed: false,
            mimeType: 'video/mp4',
          },
          previewThumbnailUrl: null,
        };
      },
    });

    await controller.selectVideoFile(
      new File([new Uint8Array([1])], 'first.mp4', { type: 'video/mp4' }),
    );
    controller.updateSettings({ fps: 20 });

    await controller.selectVideoFile(
      new File([new Uint8Array([2])], 'bad.mp4', { type: 'video/mp4' }),
    );

    expect(controller.getState().stage).toBe('EDITOR');
    expect(controller.getState().videoInfo?.displayName).toBe('first.mp4');
    expect(controller.getState().settings?.fps).toBe(20);
    expect(controller.getState().errorMessage).toBe('Corrupt replacement file');
  });

  it('ignores stale AbortError when clearVideo runs mid-conversion and never lands on blank EDITOR', async () => {
    const deferred: { reject?: (err: unknown) => void } = {};
    const { controller } = createController({
      convertVideo: () =>
        new Promise((_resolve, reject) => {
          deferred.reject = reject;
        }),
    });

    await controller.selectVideoFile(
      new File([new Uint8Array([1])], 'clip.mp4', { type: 'video/mp4' }),
    );
    const conversionPromise = controller.startConversion();
    expect(controller.getState().stage).toBe('CONVERTING');

    controller.newVideo();
    expect(controller.getState().stage).toBe('HOME');
    expect(controller.getState().videoInfo).toBeNull();

    // Even if the older conversion rejects asynchronously later, stage stays HOME.
    deferred.reject?.(new DOMException('Aborted', 'AbortError'));
    await conversionPromise;
    expect(controller.getState().stage).toBe('HOME');
  });

  it('steps through navigateBack and revokes result ObjectURLs on edit/clear', async () => {
    const { controller, revokedUrls } = createController();
    await controller.selectVideoFile(
      new File([new Uint8Array([1])], 'clip.mp4', { type: 'video/mp4' }),
    );
    await controller.startConversion();
    expect(controller.getState().stage).toBe('RESULT');

    controller.saveResult();
    controller.navigateBack();
    expect(controller.getState().stage).toBe('EDITOR');
    expect(revokedUrls).toEqual(['blob:test-1']);

    controller.navigateBack();
    expect(controller.getState().stage).toBe('HOME');
  });

  it('reads and deletes shared video from Cache Storage on ?shared=1 pickup', async () => {
    const store = new Map<string, Response>();
    const fakeCaches = {
      open: async () => ({
        match: async (key: string) => store.get(key),
        delete: async (key: string) => store.delete(key),
      }),
    };

    const targetUrl = 'https://mowery.dev/cliploop/app/__shared-video__';
    store.set(
      targetUrl,
      new Response(new Uint8Array([9, 8, 7]), {
        headers: {
          'Content-Type': 'video/webm',
          'X-Share-Filename': encodeURIComponent('shared-clip.webm'),
        },
      }),
    );

    const file = await consumePendingSharedVideo(
      fakeCaches,
      'https://mowery.dev/cliploop/app/?shared=1',
    );
    expect(file).not.toBeNull();
    expect(file?.name).toBe('shared-clip.webm');
    expect(file?.type).toBe('video/webm');
    expect(file?.size).toBe(3);
    expect(store.has(targetUrl)).toBe(false);
  });
});
