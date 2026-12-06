// SPDX-License-Identifier: GPL-3.0-or-later

import { describe, expect, it } from 'bun:test';
import {
  HARDWARE_READBACK_BLOCKED_MESSAGE,
  createVideoFrameCapturer,
  inspectRgbaPixels,
} from '../media/videoFrameCapture';
import { createHiddenVideoElement } from '../media/videoSeek';

interface FakeCanvasControls {
  canvasCallCount: () => number;
  glCreated: () => boolean;
  glCreateCount: () => number;
  glDisposed: () => boolean;
  glLostContext: () => boolean;
  texImage2dVideos: HTMLVideoElement[];
  uniformFlipYValues: number[];
  readPixelsCalls: number;
  toBlobCalls: Array<{ mime: string; quality: number }>;
  toDataUrlCalls: Array<{ mime: string; quality: number }>;
}

function createMockCanvasFactory(options: {
  mode2d?: (source: unknown) => Uint8ClampedArray;
  modeGl?: (flipY: number, glIndex: number) => Uint8Array;
  isGlContextLost?: (glIndex: number) => boolean;
  throwOnToDataUrl?: boolean;
  disableGl?: boolean;
  width: number;
  height: number;
}): { createCanvas: () => HTMLCanvasElement; stats: FakeCanvasControls } {
  let canvasCount = 0;
  let glCreateCount = 0;
  let glDisposed = false;
  let glLostContext = false;
  const texImage2dVideos: HTMLVideoElement[] = [];
  const uniformFlipYValues: number[] = [];
  let readPixelsCalls = 0;
  const toBlobCalls: Array<{ mime: string; quality: number }> = [];
  const toDataUrlCalls: Array<{ mime: string; quality: number }> = [];

  let latest2dSource: unknown = null;
  let latestGlFlipY = 0;
  let deletedTextures = 0;
  let deletedBuffers = 0;
  let deletedPrograms = 0;

  const createCanvas = (): HTMLCanvasElement => {
    canvasCount++;
    const canvas = document.createElement('canvas');

    Object.defineProperty(canvas, 'getContext', {
      configurable: true,
      value: (kind: string) => {
        if (kind === '2d') {
          return {
            clearRect: () => undefined,
            drawImage: (source: unknown) => {
              latest2dSource = source;
            },
            getImageData: () => {
              const data = options.mode2d
                ? options.mode2d(latest2dSource)
                : new Uint8ClampedArray(options.width * options.height * 4);
              return {
                width: options.width,
                height: options.height,
                data,
              };
            },
          };
        }

        if (kind === 'webgl') {
          if (options.disableGl) return null;
          glCreateCount++;
          const glIndex = glCreateCount;
          return {
            VERTEX_SHADER: 0x8b31,
            FRAGMENT_SHADER: 0x8b30,
            COMPILE_STATUS: 0x8b81,
            LINK_STATUS: 0x8b82,
            ARRAY_BUFFER: 0x8892,
            STATIC_DRAW: 0x88e4,
            TEXTURE_2D: 0x0de1,
            TEXTURE_WRAP_S: 0x2802,
            TEXTURE_WRAP_T: 0x2803,
            TEXTURE_MIN_FILTER: 0x2801,
            TEXTURE_MAG_FILTER: 0x2800,
            CLAMP_TO_EDGE: 0x812f,
            LINEAR: 0x2601,
            COLOR_BUFFER_BIT: 0x4000,
            FLOAT: 0x1406,
            TEXTURE0: 0x84c0,
            UNPACK_FLIP_Y_WEBGL: 0x9240,
            RGBA: 0x1908,
            UNSIGNED_BYTE: 0x1401,
            TRIANGLES: 0x0004,
            createShader: () => ({}),
            shaderSource: () => undefined,
            compileShader: () => undefined,
            getShaderParameter: () => true,
            deleteShader: () => undefined,
            createProgram: () => ({}),
            attachShader: () => undefined,
            linkProgram: () => undefined,
            getProgramParameter: () => true,
            deleteProgram: () => {
              deletedPrograms++;
              glDisposed = deletedTextures > 0 && deletedBuffers > 0 && deletedPrograms > 0;
            },
            createBuffer: () => ({}),
            bindBuffer: () => undefined,
            bufferData: () => undefined,
            deleteBuffer: () => {
              deletedBuffers++;
              glDisposed = deletedTextures > 0 && deletedBuffers > 0 && deletedPrograms > 0;
            },
            createTexture: () => ({}),
            bindTexture: () => undefined,
            texParameteri: () => undefined,
            deleteTexture: () => {
              deletedTextures++;
              glDisposed = deletedTextures > 0 && deletedBuffers > 0 && deletedPrograms > 0;
            },
            getAttribLocation: () => 0,
            getUniformLocation: (_prog: unknown, name: string) => ({ name }),
            isContextLost: () => options.isGlContextLost?.(glIndex) ?? false,
            viewport: () => undefined,
            clearColor: () => undefined,
            clear: () => undefined,
            useProgram: () => undefined,
            enableVertexAttribArray: () => undefined,
            vertexAttribPointer: () => undefined,
            activeTexture: () => undefined,
            pixelStorei: () => undefined,
            texImage2D: (
              _target: number,
              _level: number,
              _internalformat: number,
              _format: number,
              _type: number,
              source: HTMLVideoElement,
            ) => {
              texImage2dVideos.push(source);
            },
            uniform1i: () => undefined,
            uniform1f: (loc: { name?: string } | null, value: number) => {
              if (loc?.name === 'u_flipY') {
                latestGlFlipY = value;
                uniformFlipYValues.push(value);
              }
            },
            drawArrays: () => undefined,
            readPixels: (
              _x: number,
              _y: number,
              _w: number,
              _h: number,
              _fmt: number,
              _type: number,
              out: Uint8Array,
            ) => {
              readPixelsCalls++;
              if (options.modeGl) {
                out.set(options.modeGl(latestGlFlipY, glIndex));
              }
            },
            getExtension: (name: string) =>
              name === 'WEBGL_lose_context'
                ? {
                    loseContext: () => {
                      glLostContext = true;
                    },
                  }
                : null,
          };
        }

        return null;
      },
    });

    Object.defineProperty(canvas, 'toBlob', {
      configurable: true,
      value: (cb: (blob: Blob | null) => void, mime = 'image/png', quality = 0.8) => {
        toBlobCalls.push({ mime, quality });
        cb(new Blob([new Uint8Array([0x52, 0x49, 0x46, 0x46])], { type: mime }));
      },
    });

    Object.defineProperty(canvas, 'toDataURL', {
      configurable: true,
      value: (mime = 'image/png', quality = 0.8) => {
        if (options.throwOnToDataUrl) {
          throw new DOMException('Canvas tainted', 'SecurityError');
        }
        toDataUrlCalls.push({ mime, quality });
        return `data:${mime};base64,AAAA`;
      },
    });

    return canvas;
  };

  return {
    createCanvas,
    stats: {
      canvasCallCount: () => canvasCount,
      glCreated: () => glCreateCount > 0,
      glCreateCount: () => glCreateCount,
      glDisposed: () => glDisposed,
      glLostContext: () => glLostContext,
      texImage2dVideos,
      uniformFlipYValues,
      get readPixelsCalls() {
        return readPixelsCalls;
      },
      get toBlobCalls() {
        return toBlobCalls;
      },
      get toDataUrlCalls() {
        return toDataUrlCalls;
      },
    },
  };
}

function filledPixels(
  width: number,
  height: number,
  rgba: [number, number, number, number],
): Uint8Array {
  const bytes = new Uint8Array(width * height * 4);
  for (let i = 0; i < bytes.length; i += 4) {
    bytes[i] = rgba[0];
    bytes[i + 1] = rgba[1];
    bytes[i + 2] = rgba[2];
    bytes[i + 3] = rgba[3];
  }
  return bytes;
}

describe('inspectRgbaPixels', () => {
  it('distinguishes transparent, opaque-black, and non-black pixels', () => {
    expect(inspectRgbaPixels(filledPixels(16, 16, [0, 0, 0, 0]), 16, 16)).toEqual({
      hasOpaquePixels: false,
      hasNonBlackPixels: false,
    });
    expect(inspectRgbaPixels(filledPixels(16, 16, [0, 0, 0, 255]), 16, 16)).toEqual({
      hasOpaquePixels: true,
      hasNonBlackPixels: false,
    });
    expect(inspectRgbaPixels(filledPixels(16, 16, [24, 120, 200, 255]), 16, 16)).toEqual({
      hasOpaquePixels: true,
      hasNonBlackPixels: true,
    });
  });
});

describe('createVideoFrameCapturer', () => {
  it('fast-paths and locks Canvas 2D without initializing WebGL when frames are non-black', async () => {
    const mock = createMockCanvasFactory({
      width: 4,
      height: 4,
      mode2d: () => new Uint8ClampedArray(filledPixels(4, 4, [12, 80, 140, 255])),
    });
    const capturer = createVideoFrameCapturer(4, 4, true, {
      totalFrames: 3,
      createCanvas: mock.createCanvas,
    });

    const video = document.createElement('video');
    const frame0 = await capturer.captureRgba(video);
    const frame1 = await capturer.captureRgba(video);

    expect(frame0.hasOpaquePixels).toBe(true);
    expect(frame0.hasNonBlackPixels).toBe(true);
    expect(frame1.buffer.byteLength).toBe(64);
    expect(capturer.getActiveBackend()).toBe('2d');
    expect(mock.stats.glCreated()).toBe(false);

    capturer.dispose();
  });

  it('falls back to WebGL texImage2D when Canvas 2D yields black/transparent frames and releases GL resources on dispose', async () => {
    const mock = createMockCanvasFactory({
      width: 4,
      height: 4,
      // Simulate Firefox Android SurfaceTextureImage::GetAsSourceSurface zeroed 2D readback.
      mode2d: () => new Uint8ClampedArray(filledPixels(4, 4, [0, 0, 0, 0])),
      modeGl: () => filledPixels(4, 4, [200, 90, 40, 255]),
    });

    const capturer = createVideoFrameCapturer(4, 4, true, {
      totalFrames: 4,
      createCanvas: mock.createCanvas,
    });

    const video = document.createElement('video');

    // Frame 0: GIF RGBA capture locks WebGL and reads unflipped (u_flipY = 0).
    const gifFrame = await capturer.captureRgba(video);
    expect(gifFrame.hasOpaquePixels).toBe(true);
    expect(gifFrame.hasNonBlackPixels).toBe(true);
    expect(new Uint8Array(gifFrame.buffer).slice(0, 4)).toEqual(new Uint8Array([200, 90, 40, 255]));
    expect(capturer.getActiveBackend()).toBe('webgl');
    expect(mock.stats.texImage2dVideos).toEqual([video]);
    expect(mock.stats.uniformFlipYValues).toEqual([0]);

    // Frame 1: WebP uses WebGL canvas directly with u_flipY = 1 and toBlob('image/webp').
    const webpFrame = await capturer.captureWebp(video, 0.8);
    expect(webpFrame.hasOpaquePixels).toBe(true);
    expect(mock.stats.uniformFlipYValues).toEqual([0, 1]);
    expect(mock.stats.toBlobCalls).toEqual([{ mime: 'image/webp', quality: 0.8 }]);

    // Frame 2: JPEG thumbnail also uses WebGL canvas directly with u_flipY = 1.
    const thumbUrl = await capturer.captureJpegDataUrl(video, 0.85);
    expect(thumbUrl).toBe('data:image/jpeg;base64,AAAA');
    expect(mock.stats.toDataUrlCalls).toEqual([{ mime: 'image/jpeg', quality: 0.85 }]);

    capturer.dispose();
    expect(mock.stats.glDisposed()).toBe(true);
    expect(mock.stats.glLostContext()).toBe(true);
  });

  it('falls back through image-bitmap and video-frame when 2D and WebGL cannot read non-black frames', async () => {
    const bitmapSource = document.createElement('canvas');
    const videoFrameSource = document.createElement('canvas');
    let bitmapClosed = false;
    let videoFrameClosed = false;

    const bitmapMock = createMockCanvasFactory({
      width: 4,
      height: 4,
      disableGl: true,
      mode2d: (src) =>
        src === bitmapSource
          ? new Uint8ClampedArray(filledPixels(4, 4, [10, 220, 30, 255]))
          : new Uint8ClampedArray(filledPixels(4, 4, [0, 0, 0, 0])),
    });
    const bitmapCapturer = createVideoFrameCapturer(4, 4, true, {
      totalFrames: 2,
      createCanvas: bitmapMock.createCanvas,
      createImageBitmapFn: async () =>
        Object.assign(bitmapSource, {
          close: () => {
            bitmapClosed = true;
          },
        }),
      createVideoFrameFn: () => {
        throw new Error('VideoFrame should not be needed when ImageBitmap succeeds');
      },
    });

    const video = document.createElement('video');
    const bmpRes = await bitmapCapturer.captureRgba(video);
    expect(bmpRes.hasNonBlackPixels).toBe(true);
    expect(bitmapCapturer.getActiveBackend()).toBe('image-bitmap');
    expect(bitmapClosed).toBe(true);
    bitmapCapturer.dispose();

    const vfMock = createMockCanvasFactory({
      width: 4,
      height: 4,
      disableGl: true,
      mode2d: (src) =>
        src === videoFrameSource
          ? new Uint8ClampedArray(filledPixels(4, 4, [240, 200, 10, 255]))
          : new Uint8ClampedArray(filledPixels(4, 4, [0, 0, 0, 0])),
    });
    const vfCapturer = createVideoFrameCapturer(4, 4, true, {
      totalFrames: 2,
      createCanvas: vfMock.createCanvas,
      createImageBitmapFn: async () => {
        throw new Error('ImageBitmap blocked');
      },
      createVideoFrameFn: () =>
        Object.assign(videoFrameSource, {
          close: () => {
            videoFrameClosed = true;
          },
        }),
    });

    const vfRes = await vfCapturer.captureRgba(video);
    expect(vfRes.hasNonBlackPixels).toBe(true);
    expect(vfCapturer.getActiveBackend()).toBe('video-frame');
    expect(videoFrameClosed).toBe(true);
    vfCapturer.dispose();
  });

  it('distinguishes legitimate opaque-black frames across fade-in checkpoints from 100% transparent hardware block', async () => {
    let frameNum = 0;
    const blackIntroMock = createMockCanvasFactory({
      width: 4,
      height: 4,
      disableGl: true,
      // Frames 0..1 are legitimately opaque black; frame 2 reveals video content.
      mode2d: () =>
        frameNum < 2
          ? new Uint8ClampedArray(filledPixels(4, 4, [0, 0, 0, 255]))
          : new Uint8ClampedArray(filledPixels(4, 4, [50, 90, 140, 255])),
    });

    const capturer = createVideoFrameCapturer(4, 4, true, {
      totalFrames: 4,
      createCanvas: blackIntroMock.createCanvas,
      createImageBitmapFn: null,
      createVideoFrameFn: null,
    });
    const video = document.createElement('video');

    const f0 = await capturer.captureRgba(video);
    expect(f0.hasOpaquePixels).toBe(true);
    expect(f0.hasNonBlackPixels).toBe(false);
    expect(capturer.getActiveBackend()).toBeNull();

    frameNum = 1;
    const f1 = await capturer.captureRgba(video);
    expect(f1.hasOpaquePixels).toBe(true);
    expect(f1.hasNonBlackPixels).toBe(false);

    frameNum = 2; // Frame 2 discovers visible content and locks '2d'.
    const f2 = await capturer.captureRgba(video);
    expect(f2.hasOpaquePixels).toBe(true);
    expect(f2.hasNonBlackPixels).toBe(true);
    expect(capturer.getActiveBackend()).toBe('2d');
    capturer.dispose();

    // Verify 100% transparent frames report hasOpaquePixels === false consistently.
    const blockedMock = createMockCanvasFactory({
      width: 4,
      height: 4,
      disableGl: true,
      mode2d: () => new Uint8ClampedArray(filledPixels(4, 4, [0, 0, 0, 0])),
    });
    const blockedCapturer = createVideoFrameCapturer(4, 4, true, {
      totalFrames: 2,
      createCanvas: blockedMock.createCanvas,
      createImageBitmapFn: null,
      createVideoFrameFn: null,
    });
    const blockedThumb = await blockedCapturer.captureThumbnail(video, 0.85);
    expect(blockedThumb).toEqual({
      dataUrl: null,
      hasOpaquePixels: false,
      hasNonBlackPixels: false,
    });
    expect(HARDWARE_READBACK_BLOCKED_MESSAGE).toContain('hardware decoder');
    blockedCapturer.dispose();
  });

  it('falls back from opaque-black [0,0,0,255] Canvas 2D readback to WebGL', async () => {
    const mock = createMockCanvasFactory({
      width: 4,
      height: 4,
      // Broken driver paints solid opaque black via 2D instead of transparent zeros.
      mode2d: () => new Uint8ClampedArray(filledPixels(4, 4, [0, 0, 0, 255])),
      modeGl: () => filledPixels(4, 4, [25, 180, 95, 255]),
    });

    const capturer = createVideoFrameCapturer(4, 4, true, {
      totalFrames: 3,
      createCanvas: mock.createCanvas,
      createImageBitmapFn: null,
      createVideoFrameFn: null,
    });
    const video = document.createElement('video');
    const res = await capturer.captureRgba(video);

    expect(res.hasOpaquePixels).toBe(true);
    expect(res.hasNonBlackPixels).toBe(true);
    expect(capturer.getActiveBackend()).toBe('webgl');
    expect(new Uint8Array(res.buffer).slice(0, 4)).toEqual(new Uint8Array([25, 180, 95, 255]));
    capturer.dispose();
  });

  it('immediately locks WebGL on frame 1 after a black fade-in frame 0 when Canvas 2D always outputs black', async () => {
    let frameNum = 0;
    const mock = createMockCanvasFactory({
      width: 4,
      height: 4,
      mode2d: () => new Uint8ClampedArray(filledPixels(4, 4, [0, 0, 0, 255])),
      modeGl: () =>
        frameNum === 0
          ? filledPixels(4, 4, [0, 0, 0, 255])
          : filledPixels(4, 4, [180, 70, 220, 255]),
    });

    // Simulate a 20-frame clip; checkpoint mid would be frame 10, yet frame 1 must already recover!
    const capturer = createVideoFrameCapturer(4, 4, true, {
      totalFrames: 20,
      createCanvas: mock.createCanvas,
      createImageBitmapFn: null,
      createVideoFrameFn: null,
    });
    const video = document.createElement('video');

    const f0 = await capturer.captureRgba(video);
    expect(f0.hasOpaquePixels).toBe(true);
    expect(f0.hasNonBlackPixels).toBe(false);
    expect(capturer.getActiveBackend()).toBeNull();

    frameNum = 1;
    const f1 = await capturer.captureRgba(video);
    expect(f1.hasOpaquePixels).toBe(true);
    expect(f1.hasNonBlackPixels).toBe(true);
    expect(capturer.getActiveBackend()).toBe('webgl');
    expect(new Uint8Array(f1.buffer).slice(0, 4)).toEqual(new Uint8Array([180, 70, 220, 255]));
    capturer.dispose();
  });

  it('recovers from mid-conversion WebGL context loss and keeps captureThumbnail non-fatal on errors', async () => {
    let firstGlLost = false;
    const mock = createMockCanvasFactory({
      width: 4,
      height: 4,
      mode2d: () => new Uint8ClampedArray(filledPixels(4, 4, [0, 0, 0, 0])),
      isGlContextLost: (glIndex) => glIndex === 1 && firstGlLost,
      modeGl: (_flipY, glIndex) =>
        glIndex === 1
          ? filledPixels(4, 4, [40, 120, 200, 255])
          : filledPixels(4, 4, [60, 160, 240, 255]),
    });

    const capturer = createVideoFrameCapturer(4, 4, true, {
      totalFrames: 4,
      createCanvas: mock.createCanvas,
      createImageBitmapFn: null,
      createVideoFrameFn: null,
    });
    const video = document.createElement('video');

    // Frame 0 locks GL context #1.
    const f0 = await capturer.captureRgba(video);
    expect(capturer.getActiveBackend()).toBe('webgl');
    expect(new Uint8Array(f0.buffer).slice(0, 4)).toEqual(new Uint8Array([40, 120, 200, 255]));

    // Simulate OS killing GL context #1 mid-conversion; frame 1 recovers cleanly onto GL context #2.
    firstGlLost = true;
    const f1 = await capturer.captureRgba(video);
    expect(mock.stats.glCreateCount()).toBe(2);
    expect(capturer.getActiveBackend()).toBe('webgl');
    expect(new Uint8Array(f1.buffer).slice(0, 4)).toEqual(new Uint8Array([60, 160, 240, 255]));
    capturer.dispose();

    // Thumbnail capture errors (e.g. tainted canvas SecurityError) must return null gracefully.
    const errThumbMock = createMockCanvasFactory({
      width: 4,
      height: 4,
      throwOnToDataUrl: true,
      disableGl: true,
      mode2d: () => new Uint8ClampedArray(filledPixels(4, 4, [90, 90, 90, 255])),
    });
    const errThumbCapturer = createVideoFrameCapturer(4, 4, false, {
      createCanvas: errThumbMock.createCanvas,
    });
    const thumb = await errThumbCapturer.captureThumbnail(video, 0.85);
    expect(thumb).toEqual({
      dataUrl: null,
      hasOpaquePixels: false,
      hasNonBlackPixels: false,
    });
    errThumbCapturer.dispose();
  });
});

describe('createHiddenVideoElement', () => {
  it('mounts a composited 1x1 hidden video element in document.body and cleans up DOM & ObjectURL', () => {
    const revokedUrls: string[] = [];
    const prevDesc = Object.getOwnPropertyDescriptor(URL, 'revokeObjectURL');
    Object.defineProperty(URL, 'revokeObjectURL', {
      configurable: true,
      writable: true,
      value: (url: string) => {
        revokedUrls.push(url);
      },
    });

    try {
      const handle = createHiddenVideoElement('blob:cliploop-test-video');
      expect(handle.video.isConnected).toBe(true);
      expect(handle.video.parentElement).toBe(document.body);
      expect(handle.video.muted).toBe(true);
      expect(handle.video.playsInline).toBe(true);
      expect(handle.video.getAttribute('aria-hidden')).toBe('true');
      expect(handle.video.style.width).toBe('1px');
      expect(handle.video.style.height).toBe('1px');
      expect(handle.video.src).toContain('blob:cliploop-test-video');

      handle.cleanup();
      expect(handle.video.isConnected).toBe(false);
      expect(handle.video.hasAttribute('src')).toBe(false);
      expect(revokedUrls).toEqual(['blob:cliploop-test-video']);
    } finally {
      if (prevDesc) {
        Object.defineProperty(URL, 'revokeObjectURL', prevDesc);
      } else {
        Reflect.deleteProperty(URL, 'revokeObjectURL');
      }
    }
  });
});
