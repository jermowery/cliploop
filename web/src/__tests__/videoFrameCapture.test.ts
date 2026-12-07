// SPDX-License-Identifier: GPL-3.0-or-later

import { describe, expect, it } from 'bun:test';
import {
  HARDWARE_READBACK_BLOCKED_MESSAGE,
  type VideoFrameLike,
  type VideoFramePlaneLayout,
  createVideoFrameCapturer,
  extractRgbaFromVideoFrame,
  inspectRgbaPixels,
} from '../media/videoFrameCapture';
import {
  createHiddenVideoElement,
  ensureVideoReadyForSeek,
  waitForPresentedFrame,
} from '../media/videoSeek';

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
  transformOps: string[];
  lastToBlobPixels: () => Uint8ClampedArray | null;
}

function createMockCanvasFactory(options: {
  mode2d?: (source: unknown) => Uint8ClampedArray;
  modeGl?: (flipY: number, glIndex: number) => Uint8Array;
  glErrorAfterTexImage?: (glIndex: number) => number;
  glErrorAfterDrawArrays?: (glIndex: number) => number;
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
  const transformOps: string[] = [];

  let latest2dSource: unknown = null;
  let latest2dImageData: Uint8ClampedArray | null = null;
  let lastToBlobPixels: Uint8ClampedArray | null = null;
  let latestGlFlipY = 0;
  let deletedTextures = 0;
  let deletedBuffers = 0;
  let deletedPrograms = 0;

  const snapshot2dPixels = (): Uint8ClampedArray =>
    latest2dImageData ??
    (options.mode2d
      ? options.mode2d(latest2dSource)
      : new Uint8ClampedArray(options.width * options.height * 4));

  const createCanvas = (): HTMLCanvasElement => {
    canvasCount++;
    const canvas = document.createElement('canvas');

    Object.defineProperty(canvas, 'getContext', {
      configurable: true,
      value: (kind: string) => {
        if (kind === '2d') {
          return {
            clearRect: () => {
              latest2dSource = null;
              latest2dImageData = null;
            },
            save: () => {
              transformOps.push('save');
            },
            restore: () => {
              transformOps.push('restore');
            },
            translate: (x: number, y: number) => {
              transformOps.push(`translate(${x},${y})`);
            },
            scale: (x: number, y: number) => {
              transformOps.push(`scale(${x},${y})`);
            },
            rotate: (rad: number) => {
              transformOps.push(`rotate(${Math.round((rad * 180) / Math.PI)})`);
            },
            drawImage: (source: unknown) => {
              latest2dSource = source;
              latest2dImageData = null;
            },
            createImageData: (w: number, h: number) => ({
              width: w,
              height: h,
              data: new Uint8ClampedArray(w * h * 4),
              colorSpace: 'srgb',
            }),
            putImageData: (imageData: { data: Uint8ClampedArray }) => {
              latest2dImageData = new Uint8ClampedArray(imageData.data);
            },
            getImageData: () => ({
              width: options.width,
              height: options.height,
              data: snapshot2dPixels(),
            }),
          };
        }

        if (kind === 'webgl') {
          if (options.disableGl) return null;
          glCreateCount++;
          const glIndex = glCreateCount;
          let pendingGlError = 0;
          return {
            NO_ERROR: 0,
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
            getError: () => {
              const err = pendingGlError;
              pendingGlError = 0;
              return err;
            },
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
              pendingGlError = options.glErrorAfterTexImage?.(glIndex) ?? 0;
            },
            uniform1i: () => undefined,
            uniform1f: (loc: { name?: string } | null, value: number) => {
              if (loc?.name === 'u_flipY') {
                latestGlFlipY = value;
                uniformFlipYValues.push(value);
              }
            },
            drawArrays: () => {
              pendingGlError = options.glErrorAfterDrawArrays?.(glIndex) ?? 0;
            },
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
        lastToBlobPixels = snapshot2dPixels();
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
      transformOps,
      lastToBlobPixels: () => lastToBlobPixels,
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

/** Generates non-uniform two-tone pixels so `hasColorVariance` is true like real video content. */
function variedPixels(
  width: number,
  height: number,
  topRgba: [number, number, number, number] = [200, 90, 40, 255],
  bottomRgba: [number, number, number, number] = [40, 130, 220, 255],
): Uint8Array {
  const bytes = new Uint8Array(width * height * 4);
  const splitY = Math.floor(height / 2);
  for (let y = 0; y < height; y++) {
    const color = y < splitY ? topRgba : bottomRgba;
    for (let x = 0; x < width; x++) {
      const idx = (y * width + x) * 4;
      bytes[idx] = color[0];
      bytes[idx + 1] = color[1];
      bytes[idx + 2] = color[2];
      bytes[idx + 3] = color[3];
    }
  }
  return bytes;
}

describe('inspectRgbaPixels', () => {
  it('distinguishes transparent, opaque-black, uniform magenta, and varied non-black frames', () => {
    expect(inspectRgbaPixels(filledPixels(16, 16, [0, 0, 0, 0]), 16, 16)).toEqual({
      hasOpaquePixels: false,
      hasNonBlackPixels: false,
      hasColorVariance: false,
      isSuspectUniformMagenta: false,
    });
    expect(inspectRgbaPixels(filledPixels(16, 16, [0, 0, 0, 255]), 16, 16)).toEqual({
      hasOpaquePixels: true,
      hasNonBlackPixels: false,
      hasColorVariance: false,
      isSuspectUniformMagenta: false,
    });
    expect(inspectRgbaPixels(filledPixels(16, 16, [255, 0, 255, 255]), 16, 16)).toEqual({
      hasOpaquePixels: true,
      hasNonBlackPixels: true,
      hasColorVariance: false,
      isSuspectUniformMagenta: true,
    });
    expect(inspectRgbaPixels(filledPixels(16, 16, [128, 0, 128, 255]), 16, 16)).toEqual({
      hasOpaquePixels: true,
      hasNonBlackPixels: true,
      hasColorVariance: false,
      isSuspectUniformMagenta: true,
    });
    expect(inspectRgbaPixels(variedPixels(16, 16), 16, 16)).toEqual({
      hasOpaquePixels: true,
      hasNonBlackPixels: true,
      hasColorVariance: true,
      isSuspectUniformMagenta: false,
    });
  });
});

describe('extractRgbaFromVideoFrame', () => {
  it('supports Chromium direct { format: RGBA } copyTo conversion cleanly', async () => {
    const src = variedPixels(2, 2, [210, 50, 30, 255], [20, 110, 230, 255]);
    const vf: VideoFrameLike = {
      format: 'I420',
      codedWidth: 2,
      codedHeight: 2,
      visibleRect: { x: 0, y: 0, width: 2, height: 2 },
      allocationSize: (opts) => (opts?.format === 'RGBA' ? 16 : 6),
      copyTo: async (dest) => {
        const view = new Uint8Array(
          dest instanceof ArrayBuffer ? dest : dest.buffer,
          dest instanceof ArrayBuffer ? 0 : dest.byteOffset,
        );
        view.set(src);
        return [{ offset: 0, stride: 8 }];
      },
      close: () => undefined,
    };

    const decoded = await extractRgbaFromVideoFrame(vf);
    expect(decoded?.width).toBe(2);
    expect(decoded?.height).toBe(2);
    expect(decoded?.rgba).toEqual(new Uint8ClampedArray(src));
  });

  it('decodes native RGBX/BGRA/BGRX when direct format conversion throws and honors layout.offset and padded stride', async () => {
    // Per W3C WebCodecs, copyTo(raw) without options.rect already crops to visibleRect so planes start at (0, 0) of layout.offset.
    const vf: VideoFrameLike = {
      format: 'RGBX',
      codedWidth: 8,
      codedHeight: 4,
      visibleRect: { x: 2, y: 1, width: 2, height: 2 },
      allocationSize: (opts) => {
        if (opts?.format === 'RGBA') throw new DOMException('Unsupported', 'NotSupportedError');
        return 40; // header offset 8 + 2 rows * stride 16
      },
      copyTo: async (dest, opts) => {
        if (opts?.format === 'RGBA') throw new DOMException('Unsupported', 'NotSupportedError');
        const view = new Uint8Array(
          dest instanceof ArrayBuffer ? dest : dest.buffer,
          dest instanceof ArrayBuffer ? 0 : dest.byteOffset,
        );
        // Plane starts at offset=8, row 0 has visW=2 pixels (8 bytes) + padding; A=0 -> 255 for RGBX.
        view.set([10, 20, 30, 0, 40, 50, 60, 0], 8);
        view.set([70, 80, 90, 0, 100, 110, 120, 0], 24);
        return [{ offset: 8, stride: 16 }];
      },
      close: () => undefined,
    };

    const decoded = await extractRgbaFromVideoFrame(vf);
    expect(decoded?.width).toBe(2);
    expect(decoded?.height).toBe(2);
    expect(decoded?.rgba).toEqual(
      new Uint8ClampedArray([
        10, 20, 30, 255, 40, 50, 60, 255, 70, 80, 90, 255, 100, 110, 120, 255,
      ]),
    );

    // BGRA & BGRX channel swizzle (B<->R) and alpha handling:
    const bgraVf: VideoFrameLike = {
      format: 'BGRA',
      visibleRect: { x: 0, y: 0, width: 2, height: 1 },
      allocationSize: (opts) => {
        if (opts?.format === 'RGBA') throw new Error('unsupported');
        return 8;
      },
      copyTo: async (dest) => {
        const view = new Uint8Array(
          dest instanceof ArrayBuffer ? dest : dest.buffer,
          dest instanceof ArrayBuffer ? 0 : dest.byteOffset,
        );
        view.set([30, 20, 10, 128, 60, 50, 40, 200]);
        return [{ offset: 0, stride: 8 }];
      },
      close: () => undefined,
    };
    const bgraDecoded = await extractRgbaFromVideoFrame(bgraVf);
    expect(bgraDecoded?.rgba).toEqual(new Uint8ClampedArray([10, 20, 30, 128, 40, 50, 60, 200]));

    const bgrxVf: VideoFrameLike = {
      ...bgraVf,
      format: 'BGRX',
    };
    const bgrxDecoded = await extractRgbaFromVideoFrame(bgrxVf);
    expect(bgrxDecoded?.rgba).toEqual(new Uint8ClampedArray([10, 20, 30, 255, 40, 50, 60, 255]));
  });

  it('decodes padded I420, I420A, and Android MediaCodec NV12 planes with layout.offset & BT.709/fullRange', async () => {
    // I420A with stride padding & alpha plane:
    const i420aRaw = new Uint8Array(4 * 2 + 2 + 2 + 4 * 2);
    i420aRaw.set([235, 235, 0, 0], 0); // Y row 0
    i420aRaw.set([126, 126, 0, 0], 4); // Y row 1
    i420aRaw.set([128, 0], 8); // U
    i420aRaw.set([128, 0], 10); // V
    i420aRaw.set([200, 180, 0, 0], 12); // Alpha row 0
    i420aRaw.set([100, 50, 0, 0], 16); // Alpha row 1

    const i420aVf: VideoFrameLike = {
      format: 'I420A',
      codedWidth: 4,
      codedHeight: 2,
      visibleRect: { x: 0, y: 0, width: 2, height: 2 },
      allocationSize: (opts) => {
        if (opts?.format === 'RGBA') throw new Error('no convert');
        return i420aRaw.length;
      },
      copyTo: async (dest) => {
        const view = new Uint8Array(
          dest instanceof ArrayBuffer ? dest : dest.buffer,
          dest instanceof ArrayBuffer ? 0 : dest.byteOffset,
        );
        view.set(i420aRaw);
        return [
          { offset: 0, stride: 4 },
          { offset: 8, stride: 2 },
          { offset: 10, stride: 2 },
          { offset: 12, stride: 4 },
        ];
      },
      close: () => undefined,
    };

    const i420aDecoded = await extractRgbaFromVideoFrame(i420aVf);
    expect(i420aDecoded?.width).toBe(2);
    expect(i420aDecoded?.height).toBe(2);
    expect(i420aDecoded?.rgba[0]).toBeGreaterThanOrEqual(250);
    expect(i420aDecoded?.rgba[3]).toBe(200);
    expect(i420aDecoded?.rgba[15]).toBe(50);

    // NV12 with non-zero visibleRect (already cropped by copyTo per W3C spec!), non-zero layout offsets,
    // padded stride=8, and BT.709 full-range bright red (Y=54, Cb=99, Cr=255):
    const nv12Raw = new Uint8Array(64);
    const yOffset = 4;
    const yStride = 8;
    const uvOffset = 24;
    const uvStride = 8;
    nv12Raw.set([54, 54], yOffset);
    nv12Raw.set([54, 54], yOffset + yStride);
    nv12Raw.set([99, 255], uvOffset);

    const nv12Vf: VideoFrameLike = {
      format: 'NV12',
      codedWidth: 8,
      codedHeight: 4,
      visibleRect: { x: 2, y: 2, width: 2, height: 2 },
      rotation: 90,
      flip: true,
      colorSpace: { matrix: 'bt709', fullRange: true },
      allocationSize: (opts) => {
        if (opts?.format === 'RGBA') throw new Error('no convert');
        return nv12Raw.length;
      },
      copyTo: async (dest) => {
        const view = new Uint8Array(
          dest instanceof ArrayBuffer ? dest : dest.buffer,
          dest instanceof ArrayBuffer ? 0 : dest.byteOffset,
        );
        view.set(nv12Raw);
        return [
          { offset: yOffset, stride: yStride },
          { offset: uvOffset, stride: uvStride },
        ] satisfies VideoFramePlaneLayout[];
      },
      close: () => undefined,
    };

    const nv12Decoded = await extractRgbaFromVideoFrame(nv12Vf);
    expect(nv12Decoded?.width).toBe(2);
    expect(nv12Decoded?.height).toBe(2);
    expect(nv12Decoded?.rotation).toBe(90);
    expect(nv12Decoded?.flip).toBe(true);
    expect(nv12Decoded?.rgba[0]).toBeGreaterThanOrEqual(250);
    expect(nv12Decoded?.rgba[1]).toBeLessThanOrEqual(10);
    expect(nv12Decoded?.rgba[2]).toBeLessThanOrEqual(10);
    expect(nv12Decoded?.rgba[3]).toBe(255);
  });

  it('rejects out-of-bounds or undersized PlaneLayout offsets/strides instead of reading garbage', async () => {
    const shortStrideVf: VideoFrameLike = {
      format: 'RGBA',
      visibleRect: { x: 0, y: 0, width: 4, height: 2 },
      allocationSize: (opts) => {
        if (opts?.format === 'RGBA') throw new Error('no convert');
        return 32;
      },
      copyTo: async () => [{ offset: 0, stride: 8 }], // stride 8 < 4 * 4
      close: () => undefined,
    };
    expect(await extractRgbaFromVideoFrame(shortStrideVf)).toBeNull();

    const shortBufferNv12: VideoFrameLike = {
      format: 'NV12',
      visibleRect: { x: 0, y: 0, width: 4, height: 4 },
      allocationSize: (opts) => {
        if (opts?.format === 'RGBA') throw new Error('no convert');
        return 10; // far too small for 4x4 NV12
      },
      copyTo: async () => [
        { offset: 0, stride: 4 },
        { offset: 16, stride: 4 },
      ],
      close: () => undefined,
    };
    expect(await extractRgbaFromVideoFrame(shortBufferNv12)).toBeNull();
  });
});

describe('createVideoFrameCapturer', () => {
  it('fast-paths and locks Canvas 2D without initializing VideoFrame/ImageBitmap/WebGL when frames are non-black and varied', async () => {
    const mock = createMockCanvasFactory({
      width: 4,
      height: 4,
      mode2d: () => new Uint8ClampedArray(variedPixels(4, 4)),
    });
    const capturer = createVideoFrameCapturer(4, 4, true, {
      createCanvas: mock.createCanvas,
    });

    const video = document.createElement('video');
    const frame0 = await capturer.captureRgba(video);
    const frame1 = await capturer.captureRgba(video);

    expect(frame0.hasOpaquePixels).toBe(true);
    expect(frame0.hasNonBlackPixels).toBe(true);
    expect(frame0.hasColorVariance).toBe(true);
    expect(frame1.buffer.byteLength).toBe(64);
    expect(capturer.getActiveBackend()).toBe('2d');
    expect(mock.stats.glCreated()).toBe(false);

    capturer.dispose();
  });

  it('prefers video-frame (via copyTo) and image-bitmap BEFORE touching WebGL', async () => {
    // 1. VideoFrame.copyTo() wins BEFORE ImageBitmap and WebGL are touched.
    let vfClosed = false;
    let imageBitmapCalled = false;
    const vfPixels = variedPixels(4, 4, [240, 200, 10, 255], [10, 60, 200, 255]);
    const vfMock = createMockCanvasFactory({
      width: 4,
      height: 4,
      mode2d: () => new Uint8ClampedArray(filledPixels(4, 4, [0, 0, 0, 0])),
    });
    const vfCapturer = createVideoFrameCapturer(4, 4, true, {
      createCanvas: vfMock.createCanvas,
      createVideoFrameFn: () =>
        Object.assign(document.createElement('canvas'), {
          format: 'RGBA',
          codedWidth: 4,
          codedHeight: 4,
          visibleRect: { x: 0, y: 0, width: 4, height: 4 },
          allocationSize: () => vfPixels.length,
          copyTo: async (dest: BufferSource) => {
            const view = new Uint8Array(
              dest instanceof ArrayBuffer ? dest : dest.buffer,
              dest instanceof ArrayBuffer ? 0 : dest.byteOffset,
            );
            view.set(vfPixels);
            return [{ offset: 0, stride: 16 }];
          },
          close: () => {
            vfClosed = true;
          },
        }),
      createImageBitmapFn: async () => {
        imageBitmapCalled = true;
        throw new Error('Should not reach ImageBitmap');
      },
    });

    const video = document.createElement('video');
    const vfRes = await vfCapturer.captureRgba(video);
    expect(vfRes.hasNonBlackPixels).toBe(true);
    expect(vfCapturer.getActiveBackend()).toBe('video-frame');
    expect(vfClosed).toBe(true);
    expect(imageBitmapCalled).toBe(false);
    expect(vfMock.stats.glCreated()).toBe(false);
    vfCapturer.dispose();

    // 2. When video-frame is unavailable/fails, ImageBitmap wins BEFORE WebGL is created.
    const bitmapSource = document.createElement('canvas');
    let bitmapClosed = false;
    const bitmapMock = createMockCanvasFactory({
      width: 4,
      height: 4,
      mode2d: (src) =>
        src === bitmapSource
          ? new Uint8ClampedArray(variedPixels(4, 4, [10, 220, 30, 255], [200, 30, 90, 255]))
          : new Uint8ClampedArray(filledPixels(4, 4, [0, 0, 0, 0])),
    });
    const bitmapCapturer = createVideoFrameCapturer(4, 4, true, {
      createCanvas: bitmapMock.createCanvas,
      createVideoFrameFn: null,
      createImageBitmapFn: async () =>
        Object.assign(bitmapSource, {
          close: () => {
            bitmapClosed = true;
          },
        }),
    });

    const bmpRes = await bitmapCapturer.captureRgba(video);
    expect(bmpRes.hasNonBlackPixels).toBe(true);
    expect(bitmapCapturer.getActiveBackend()).toBe('image-bitmap');
    expect(bitmapClosed).toBe(true);
    expect(bitmapMock.stats.glCreated()).toBe(false);
    bitmapCapturer.dispose();
  });

  it('falls back to WebGL texImage2D when 2D, VideoFrame, and ImageBitmap yield black/transparent frames and releases GL on dispose', async () => {
    const glContent = variedPixels(4, 4, [200, 90, 40, 255], [40, 140, 210, 255]);
    const mock = createMockCanvasFactory({
      width: 4,
      height: 4,
      mode2d: () => new Uint8ClampedArray(filledPixels(4, 4, [0, 0, 0, 0])),
      modeGl: () => glContent,
    });

    const capturer = createVideoFrameCapturer(4, 4, true, {
      createCanvas: mock.createCanvas,
      createVideoFrameFn: null,
      createImageBitmapFn: null,
    });

    const video = document.createElement('video');

    const gifFrame = await capturer.captureRgba(video);
    expect(gifFrame.hasOpaquePixels).toBe(true);
    expect(gifFrame.hasNonBlackPixels).toBe(true);
    expect(new Uint8Array(gifFrame.buffer).slice(0, 4)).toEqual(new Uint8Array([200, 90, 40, 255]));
    expect(capturer.getActiveBackend()).toBe('webgl');
    expect(mock.stats.texImage2dVideos).toEqual([video]);
    expect(mock.stats.uniformFlipYValues).toEqual([0]);

    const webpFrame = await capturer.captureWebp(video, 0.8);
    expect(webpFrame.hasOpaquePixels).toBe(true);
    expect(mock.stats.uniformFlipYValues).toEqual([0, 1]);
    expect(mock.stats.toBlobCalls).toEqual([{ mime: 'image/webp', quality: 0.8 }]);

    const thumbUrl = await capturer.captureJpegDataUrl(video, 0.85);
    expect(thumbUrl).toBe('data:image/jpeg;base64,AAAA');
    expect(mock.stats.toDataUrlCalls).toEqual([{ mime: 'image/jpeg', quality: 0.85 }]);

    capturer.dispose();
    expect(mock.stats.glDisposed()).toBe(true);
    expect(mock.stats.glLostContext()).toBe(true);
  });

  it('rejects WebGL when gl.getError() fails or output is solid magenta/purple (Mozilla Bug 1884282)', async () => {
    const video = document.createElement('video');

    // Case A: gl.texImage2D sets GL_INVALID_VALUE (0x0501) -> WebGL is rejected cleanly.
    const errMock = createMockCanvasFactory({
      width: 4,
      height: 4,
      mode2d: () => new Uint8ClampedArray(filledPixels(4, 4, [0, 0, 0, 0])),
      glErrorAfterTexImage: () => 0x0501,
      modeGl: () => variedPixels(4, 4),
    });
    const errCapturer = createVideoFrameCapturer(4, 4, true, {
      createCanvas: errMock.createCanvas,
      createVideoFrameFn: null,
      createImageBitmapFn: null,
    });
    const errRes = await errCapturer.captureRgba(video);
    expect(errRes.hasOpaquePixels).toBe(false);
    expect(errCapturer.getActiveBackend()).toBeNull();
    errCapturer.dispose();

    // Case B: WebGL produces solid purple [128, 0, 128, 255] / [255, 0, 255, 255] -> REJECTED!
    const purpleMock = createMockCanvasFactory({
      width: 4,
      height: 4,
      mode2d: () => new Uint8ClampedArray(filledPixels(4, 4, [0, 0, 0, 0])),
      modeGl: () => filledPixels(4, 4, [255, 0, 255, 255]),
    });
    const purpleCapturer = createVideoFrameCapturer(4, 4, true, {
      createCanvas: purpleMock.createCanvas,
      createVideoFrameFn: null,
      createImageBitmapFn: null,
    });
    const purpleRes = await purpleCapturer.captureRgba(video);
    expect(purpleRes.hasOpaquePixels).toBe(false);
    expect(purpleRes.hasNonBlackPixels).toBe(false);
    expect(purpleCapturer.getActiveBackend()).toBeNull();
    expect(purpleMock.stats.glDisposed()).toBe(true);
    purpleCapturer.dispose();

    // Case C: Zero available backends -> throws HARDWARE_READBACK_BLOCKED_MESSAGE.
    const blockedMock = createMockCanvasFactory({
      width: 4,
      height: 4,
      disableGl: true,
      mode2d: undefined,
    });
    // Force 2D getContext to also return null.
    const noBackendsCapturer = createVideoFrameCapturer(4, 4, true, {
      createCanvas: () => {
        const c = blockedMock.createCanvas();
        Object.defineProperty(c, 'getContext', { value: () => null, configurable: true });
        return c;
      },
      createVideoFrameFn: null,
      createImageBitmapFn: null,
    });
    let blockedErr: unknown = null;
    try {
      await noBackendsCapturer.captureRgba(video);
    } catch (err) {
      blockedErr = err;
    }
    expect(blockedErr).toBeInstanceOf(Error);
    if (blockedErr instanceof Error) {
      expect(blockedErr.message).toBe(HARDWARE_READBACK_BLOCKED_MESSAGE);
    }
    noBackendsCapturer.dispose();
  });

  it('falls back from opaque-black [0,0,0,255] Canvas 2D readback to WebGL', async () => {
    const mock = createMockCanvasFactory({
      width: 4,
      height: 4,
      mode2d: () => new Uint8ClampedArray(filledPixels(4, 4, [0, 0, 0, 255])),
      modeGl: () => variedPixels(4, 4, [25, 180, 95, 255], [200, 120, 40, 255]),
    });

    const capturer = createVideoFrameCapturer(4, 4, true, {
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
          : variedPixels(4, 4, [180, 70, 220, 255], [40, 210, 90, 255]),
    });

    const capturer = createVideoFrameCapturer(4, 4, true, {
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
          ? variedPixels(4, 4, [40, 120, 200, 255], [200, 60, 40, 255])
          : variedPixels(4, 4, [60, 160, 240, 255], [220, 80, 30, 255]),
    });

    const capturer = createVideoFrameCapturer(4, 4, true, {
      createCanvas: mock.createCanvas,
      createImageBitmapFn: null,
      createVideoFrameFn: null,
    });
    const video = document.createElement('video');

    const f0 = await capturer.captureRgba(video);
    expect(capturer.getActiveBackend()).toBe('webgl');
    expect(new Uint8Array(f0.buffer).slice(0, 4)).toEqual(new Uint8Array([40, 120, 200, 255]));

    firstGlLost = true;
    const f1 = await capturer.captureRgba(video);
    expect(mock.stats.glCreateCount()).toBe(2);
    expect(capturer.getActiveBackend()).toBe('webgl');
    expect(new Uint8Array(f1.buffer).slice(0, 4)).toEqual(new Uint8Array([60, 160, 240, 255]));
    capturer.dispose();

    const errThumbMock = createMockCanvasFactory({
      width: 4,
      height: 4,
      throwOnToDataUrl: true,
      disableGl: true,
      mode2d: () =>
        new Uint8ClampedArray(variedPixels(4, 4, [90, 90, 90, 255], [200, 40, 40, 255])),
    });
    const errThumbCapturer = createVideoFrameCapturer(4, 4, false, {
      createCanvas: errThumbMock.createCanvas,
    });
    const thumb = await errThumbCapturer.captureThumbnail(video, 0.85);
    expect(thumb).toEqual({
      dataUrl: null,
      hasOpaquePixels: false,
      hasNonBlackPixels: false,
      hasColorVariance: false,
      isSuspectUniformMagenta: false,
    });
    errThumbCapturer.dispose();
  });

  it('rejects WebGL on gl.getError() after drawArrays, preserves uniform-color canvas2d across failed probes, applies rotation/flip, and reports blocked drawToCanvas stats', async () => {
    const video = document.createElement('video');

    // 1. gl.getError() after drawArrays rejects WebGL cleanly.
    const drawErrMock = createMockCanvasFactory({
      width: 4,
      height: 4,
      mode2d: () => new Uint8ClampedArray(filledPixels(4, 4, [0, 0, 0, 0])),
      glErrorAfterDrawArrays: () => 0x0502,
      modeGl: () => variedPixels(4, 4),
    });
    const drawErrCapturer = createVideoFrameCapturer(4, 4, false, {
      createCanvas: drawErrMock.createCanvas,
      createVideoFrameFn: null,
      createImageBitmapFn: null,
    });
    const drawTarget = document.createElement('canvas');
    const drawTargetCtx = {
      clearRect: () => undefined,
      drawImage: () => undefined,
    };
    const drawStats = await drawErrCapturer.drawToCanvas(video, drawTarget, drawTargetCtx);
    expect(drawStats.hasOpaquePixels).toBe(false);
    expect(drawErrCapturer.getActiveBackend()).toBeNull();
    drawErrCapturer.dispose();

    // 2. Major #1: Uniform flat yellow from '2d' must survive when later 'image-bitmap' overwrites canvas2d with black.
    const flatYellow = new Uint8ClampedArray(filledPixels(4, 4, [220, 200, 10, 255]));
    const flatMock = createMockCanvasFactory({
      width: 4,
      height: 4,
      disableGl: true,
      mode2d: (src) =>
        src === video ? flatYellow : new Uint8ClampedArray(filledPixels(4, 4, [0, 0, 0, 0])),
    });
    const flatCapturer = createVideoFrameCapturer(4, 4, false, {
      createCanvas: flatMock.createCanvas,
      createVideoFrameFn: null,
      createImageBitmapFn: async () =>
        Object.assign(document.createElement('canvas'), { close: () => undefined }),
    });
    const webpOut = await flatCapturer.captureWebp(video, 0.8);
    expect(webpOut.hasOpaquePixels).toBe(true);
    expect(webpOut.hasNonBlackPixels).toBe(true);
    expect(flatMock.stats.lastToBlobPixels()?.slice(0, 4)).toEqual(
      new Uint8ClampedArray([220, 200, 10, 255]),
    );
    flatCapturer.dispose();

    // 3. Rotation=90 & flip=true on VideoFrame.copyTo applies canvas transform before capture.
    const rotMock = createMockCanvasFactory({
      width: 4,
      height: 4,
      disableGl: true,
      mode2d: () => new Uint8ClampedArray(filledPixels(4, 4, [0, 0, 0, 0])),
    });
    const rotPixels = variedPixels(4, 4);
    const rotCapturer = createVideoFrameCapturer(4, 4, false, {
      createCanvas: rotMock.createCanvas,
      createImageBitmapFn: null,
      createVideoFrameFn: () =>
        Object.assign(document.createElement('canvas'), {
          format: 'RGBA',
          codedWidth: 4,
          codedHeight: 4,
          visibleRect: { x: 0, y: 0, width: 4, height: 4 },
          rotation: 90,
          flip: true,
          allocationSize: () => rotPixels.length,
          copyTo: async (dest: BufferSource) => {
            const view = new Uint8Array(
              dest instanceof ArrayBuffer ? dest : dest.buffer,
              dest instanceof ArrayBuffer ? 0 : dest.byteOffset,
            );
            view.set(rotPixels);
            return [{ offset: 0, stride: 16 }];
          },
          close: () => undefined,
        }),
    });
    await rotCapturer.captureWebp(video, 0.85);
    expect(rotMock.stats.transformOps).toEqual([
      'save',
      'translate(2,2)',
      'scale(-1,1)',
      'rotate(90)',
      'restore',
    ]);
    rotCapturer.dispose();
  });
});

describe('videoSeek requestVideoFrameCallback & AbortSignal lifecycle', () => {
  it('cancels requestVideoFrameCallback on abort in waitForPresentedFrame and primeVideoForDecode', async () => {
    let canceledVfcId = 0;
    const controller = new AbortController();
    const fakeVideo = {
      duration: 2,
      readyState: 2,
      currentTime: 0,
      addEventListener: () => undefined,
      removeEventListener: () => undefined,
      requestVideoFrameCallback: () => 42,
      cancelVideoFrameCallback: (id: number) => {
        canceledVfcId = id;
      },
    };

    const waitPromise = waitForPresentedFrame(fakeVideo, controller.signal);
    controller.abort();
    let aborted = false;
    try {
      await waitPromise;
    } catch (err) {
      if (err instanceof DOMException && err.name === 'AbortError') {
        aborted = true;
      }
    }
    expect(aborted).toBe(true);
    expect(canceledVfcId).toBe(42);

    // Also test ensureVideoReadyForSeek priming with rVFC and pause() + AbortSignal abort race.
    const videoEl = document.createElement('video');
    Object.defineProperty(videoEl, 'readyState', { value: 2, configurable: true });
    Object.defineProperty(videoEl, 'duration', { value: 2, configurable: true });
    let paused = false;
    let cancelledPrimeVfc = 0;
    Object.defineProperty(videoEl, 'play', {
      value: () => Promise.resolve(),
      configurable: true,
    });
    Object.defineProperty(videoEl, 'pause', {
      value: () => {
        paused = true;
      },
      configurable: true,
    });
    Object.defineProperty(videoEl, 'requestVideoFrameCallback', {
      value: () => 99,
      configurable: true,
    });
    Object.defineProperty(videoEl, 'cancelVideoFrameCallback', {
      value: (id: number) => {
        cancelledPrimeVfc = id;
      },
      configurable: true,
    });

    const primeAbort = new AbortController();
    const readyPromise = ensureVideoReadyForSeek(videoEl, primeAbort.signal);
    await Promise.resolve();
    primeAbort.abort();
    let primeAborted = false;
    try {
      await readyPromise;
    } catch (err) {
      if (err instanceof DOMException && err.name === 'AbortError') {
        primeAborted = true;
      }
    }
    expect(primeAborted).toBe(true);
    expect(paused).toBe(true);
    expect(cancelledPrimeVfc).toBe(99);
  });
});

describe('createHiddenVideoElement', () => {
  it('mounts an un-occluded 16x16 hidden video element in document.body and cleans up DOM & ObjectURL', () => {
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
      expect(handle.video.style.width).toBe('16px');
      expect(handle.video.style.height).toBe('16px');
      expect(handle.video.style.opacity).toBe('0.01');
      expect(handle.video.style.zIndex).toBe('1');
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
