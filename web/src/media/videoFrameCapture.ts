// SPDX-License-Identifier: GPL-3.0-or-later

export const HARDWARE_READBACK_BLOCKED_MESSAGE =
  'This browser blocked reading video frames from the hardware decoder. Try Chrome or the ClipLoop Android app.';

export type CaptureBackend = '2d' | 'video-frame' | 'image-bitmap' | 'webgl';

export interface PixelReadbackStats {
  hasOpaquePixels: boolean;
  hasNonBlackPixels: boolean;
  hasColorVariance: boolean;
  isSuspectUniformMagenta: boolean;
}

export interface FrameBytesCapture extends PixelReadbackStats {
  buffer: ArrayBuffer;
}

export interface ThumbnailCapture extends PixelReadbackStats {
  dataUrl: string | null;
}

export interface VideoFramePlaneLayout {
  offset: number;
  stride: number;
}

export interface VideoFrameLike {
  readonly format?: string | null;
  readonly codedWidth?: number;
  readonly codedHeight?: number;
  readonly visibleRect?: { x: number; y: number; width: number; height: number } | null;
  readonly rotation?: number;
  readonly flip?: boolean;
  readonly colorSpace?: { matrix?: string | null; fullRange?: boolean | null } | null;
  allocationSize?(options?: VideoFrameCopyToOptions): number;
  copyTo?(
    destination: BufferSource,
    options?: VideoFrameCopyToOptions,
  ): Promise<VideoFramePlaneLayout[]>;
  close(): void;
}

export interface VideoFrameCapturer {
  captureRgba(video: HTMLVideoElement): Promise<FrameBytesCapture>;
  captureWebp(video: HTMLVideoElement, quality: number): Promise<FrameBytesCapture>;
  captureJpegDataUrl(video: HTMLVideoElement, quality: number): Promise<string | null>;
  captureThumbnail(video: HTMLVideoElement, quality: number): Promise<ThumbnailCapture>;
  drawToCanvas(
    video: HTMLVideoElement,
    targetCanvas: HTMLCanvasElement,
    targetCtx: Pick<CanvasRenderingContext2D, 'drawImage'> &
      Partial<Pick<CanvasRenderingContext2D, 'clearRect'>>,
  ): Promise<PixelReadbackStats>;
  getActiveBackend(): CaptureBackend | null;
  dispose(): void;
}

export interface VideoFrameCapturerOptions {
  createCanvas?: () => HTMLCanvasElement;
  createImageBitmapFn?:
    | ((source: HTMLVideoElement) => Promise<CanvasImageSource & { close(): void }>)
    | null;
  createVideoFrameFn?: ((source: HTMLVideoElement) => CanvasImageSource & VideoFrameLike) | null;
}

const VERTEX_SHADER_SOURCE = `
attribute vec2 a_pos;
varying vec2 v_uv;
uniform float u_flipY;
void main() {
  gl_Position = vec4(a_pos, 0.0, 1.0);
  vec2 uv = a_pos * 0.5 + 0.5;
  v_uv = vec2(uv.x, u_flipY > 0.5 ? 1.0 - uv.y : uv.y);
}
`;

const FRAGMENT_SHADER_SOURCE = `
precision mediump float;
varying vec2 v_uv;
uniform sampler2D u_tex;
void main() {
  gl_FragColor = texture2D(u_tex, v_uv);
}
`;

const BACKEND_ORDER: ReadonlyArray<CaptureBackend> = ['2d', 'video-frame', 'image-bitmap', 'webgl'];

function toTransferableUint8Buffer(bytes: Uint8Array): ArrayBuffer {
  if (
    bytes.byteOffset === 0 &&
    bytes.byteLength === bytes.buffer.byteLength &&
    bytes.buffer instanceof ArrayBuffer
  ) {
    return bytes.buffer;
  }
  return bytes.slice().buffer;
}

function clampByte(v: number): number {
  if (v < 0) return 0;
  if (v > 255) return 255;
  return v;
}

async function canvasToBlobBytes(
  canvas: HTMLCanvasElement,
  mimeType: string,
  quality: number,
  errorMessage: string,
): Promise<ArrayBuffer> {
  const blob = await new Promise<Blob | null>((resolve) => {
    canvas.toBlob((result) => resolve(result), mimeType, quality);
  });
  if (!blob || blob.type !== mimeType) {
    throw new Error(errorMessage);
  }
  return blob.arrayBuffer();
}

/** Samples an evenly distributed grid of RGBA pixels to detect black, opaque, varied, and flat magenta frames. */
export function inspectRgbaPixels(
  rgba: Uint8Array | Uint8ClampedArray,
  width: number,
  height: number,
): PixelReadbackStats {
  if (width <= 0 || height <= 0 || rgba.length < width * height * 4) {
    return {
      hasOpaquePixels: false,
      hasNonBlackPixels: false,
      hasColorVariance: false,
      isSuspectUniformMagenta: false,
    };
  }

  const sampleCols = Math.min(12, width);
  const sampleRows = Math.min(12, height);
  let opaqueCount = 0;
  let hasNonBlackPixels = false;
  let minR = 255;
  let maxR = 0;
  let minG = 255;
  let maxG = 0;
  let minB = 255;
  let maxB = 0;
  let firstR = 0;
  let firstG = 0;
  let firstB = 0;

  for (let row = 0; row < sampleRows; row++) {
    const y = Math.min(height - 1, Math.floor(((row + 0.5) * height) / sampleRows));
    for (let col = 0; col < sampleCols; col++) {
      const x = Math.min(width - 1, Math.floor(((col + 0.5) * width) / sampleCols));
      const idx = (y * width + x) * 4;
      const r = rgba[idx] ?? 0;
      const g = rgba[idx + 1] ?? 0;
      const b = rgba[idx + 2] ?? 0;
      const a = rgba[idx + 3] ?? 0;
      if (a > 0) {
        if (opaqueCount === 0) {
          firstR = r;
          firstG = g;
          firstB = b;
        }
        opaqueCount++;
        if (r > 0 || g > 0 || b > 0) {
          hasNonBlackPixels = true;
        }
        if (r < minR) minR = r;
        if (r > maxR) maxR = r;
        if (g < minG) minG = g;
        if (g > maxG) maxG = g;
        if (b < minB) minB = b;
        if (b > maxB) maxB = b;
      }
    }
  }

  const hasOpaquePixels = opaqueCount > 0;
  const hasColorVariance =
    opaqueCount > 1 && (maxR - minR > 4 || maxG - minG > 4 || maxB - minB > 4);
  const isSuspectUniformMagenta =
    hasOpaquePixels &&
    !hasColorVariance &&
    firstR >= 64 &&
    firstB >= 64 &&
    firstG <= Math.min(firstR, firstB) * 0.45;

  return {
    hasOpaquePixels,
    hasNonBlackPixels,
    hasColorVariance,
    isSuspectUniformMagenta,
  };
}

function isPlaneInBounds(
  layout: VideoFramePlaneLayout | undefined,
  minStride: number,
  rowBytes: number,
  rowCount: number,
  bufferLength: number,
): layout is VideoFramePlaneLayout {
  if (!layout || rowCount <= 0) return false;
  if (layout.offset < 0 || layout.stride < minStride) return false;
  const maxByteOffset = layout.offset + (rowCount - 1) * layout.stride + rowBytes;
  return maxByteOffset <= bufferLength;
}

function writeYuvPixelRgba(
  out: Uint8ClampedArray,
  dst: number,
  yVal: number,
  uVal: number,
  vVal: number,
  alpha: number,
  isBt709: boolean,
  isFullRange: boolean,
): void {
  const d = uVal - 128;
  const e = vVal - 128;
  if (isFullRange) {
    const yScaled = 256 * yVal;
    if (isBt709) {
      out[dst] = clampByte((yScaled + 403 * e + 128) >> 8);
      out[dst + 1] = clampByte((yScaled - 48 * d - 120 * e + 128) >> 8);
      out[dst + 2] = clampByte((yScaled + 475 * d + 128) >> 8);
    } else {
      out[dst] = clampByte((yScaled + 359 * e + 128) >> 8);
      out[dst + 1] = clampByte((yScaled - 88 * d - 183 * e + 128) >> 8);
      out[dst + 2] = clampByte((yScaled + 454 * d + 128) >> 8);
    }
  } else {
    const yScaled = 298 * (yVal - 16);
    if (isBt709) {
      out[dst] = clampByte((yScaled + 459 * e + 128) >> 8);
      out[dst + 1] = clampByte((yScaled - 55 * d - 136 * e + 128) >> 8);
      out[dst + 2] = clampByte((yScaled + 541 * d + 128) >> 8);
    } else {
      out[dst] = clampByte((yScaled + 409 * e + 128) >> 8);
      out[dst + 1] = clampByte((yScaled - 100 * d - 208 * e + 128) >> 8);
      out[dst + 2] = clampByte((yScaled + 516 * d + 128) >> 8);
    }
  }
  out[dst + 3] = alpha;
}

function decodePackedRgbPlane(
  raw: Uint8Array,
  layout: VideoFramePlaneLayout | undefined,
  visW: number,
  visH: number,
  isBgr: boolean,
  forceOpaqueAlpha: boolean,
): Uint8ClampedArray | null {
  const rowBytes = visW * 4;
  if (!isPlaneInBounds(layout, rowBytes, rowBytes, visH, raw.length)) {
    return null;
  }

  const out = new Uint8ClampedArray(visW * visH * 4);
  for (let y = 0; y < visH; y++) {
    const srcRow = layout.offset + y * layout.stride;
    const dstRow = y * visW * 4;
    for (let x = 0; x < visW; x++) {
      const s = srcRow + x * 4;
      const d = dstRow + x * 4;
      const c0 = raw[s] ?? 0;
      const c1 = raw[s + 1] ?? 0;
      const c2 = raw[s + 2] ?? 0;
      const a = forceOpaqueAlpha ? 255 : (raw[s + 3] ?? 255);
      out[d] = isBgr ? c2 : c0;
      out[d + 1] = c1;
      out[d + 2] = isBgr ? c0 : c2;
      out[d + 3] = a;
    }
  }
  return out;
}

function decodePlanarYuv420ToRgba(
  raw: Uint8Array,
  layouts: ReadonlyArray<VideoFramePlaneLayout>,
  visW: number,
  visH: number,
  interleavedUv: boolean,
  hasAlpha: boolean,
  isBt709: boolean,
  isFullRange: boolean,
): Uint8ClampedArray | null {
  const yLayout = layouts[0];
  const uLayout = layouts[1];
  const vLayout = interleavedUv ? layouts[1] : layouts[2];
  const chromaW = Math.ceil(visW / 2);
  const chromaH = Math.ceil(visH / 2);

  if (!isPlaneInBounds(yLayout, visW, visW, visH, raw.length)) return null;
  if (interleavedUv) {
    if (!isPlaneInBounds(uLayout, chromaW * 2, chromaW * 2, chromaH, raw.length)) return null;
  } else {
    if (!isPlaneInBounds(uLayout, chromaW, chromaW, chromaH, raw.length)) return null;
    if (!isPlaneInBounds(vLayout, chromaW, chromaW, chromaH, raw.length)) return null;
  }

  const aLayout = hasAlpha ? layouts[3] : undefined;
  if (hasAlpha && !isPlaneInBounds(aLayout, visW, visW, visH, raw.length)) {
    return null;
  }

  // TypeScript narrows uLayout and vLayout via isPlaneInBounds above.
  const yStride = yLayout.stride;
  const uStride = uLayout.stride;
  const vStride = vLayout ? vLayout.stride : uStride;
  const uOffset = uLayout.offset;
  const vOffset = vLayout ? vLayout.offset : uOffset;

  const out = new Uint8ClampedArray(visW * visH * 4);
  for (let y = 0; y < visH; y++) {
    const cy = y >> 1;
    const yRow = yLayout.offset + y * yStride;
    const uRow = uOffset + cy * uStride;
    const vRow = vOffset + cy * vStride;
    const aRow = aLayout ? aLayout.offset + y * aLayout.stride : 0;
    const dstRow = y * visW * 4;

    for (let x = 0; x < visW; x++) {
      const cx = x >> 1;
      const yVal = raw[yRow + x] ?? 16;
      const uVal = interleavedUv ? (raw[uRow + cx * 2] ?? 128) : (raw[uRow + cx] ?? 128);
      const vVal = interleavedUv ? (raw[uRow + cx * 2 + 1] ?? 128) : (raw[vRow + cx] ?? 128);
      const alpha = aLayout ? (raw[aRow + x] ?? 255) : 255;
      writeYuvPixelRgba(out, dstRow + x * 4, yVal, uVal, vVal, alpha, isBt709, isFullRange);
    }
  }
  return out;
}

function normalizeRotation(rotation: number | undefined): 0 | 90 | 180 | 270 {
  if (!rotation) return 0;
  const normalized = (((Math.round(rotation / 90) * 90) % 360) + 360) % 360;
  if (normalized === 90 || normalized === 180 || normalized === 270) {
    return normalized;
  }
  return 0;
}

/**
 * Decodes a WebCodecs `VideoFrame` via `copyTo()` into packed RGBA pixels without GPU texture sampling.
 *
 * Per W3C WebCodecs (`Parse VideoFrameCopyToOptions`), calling `allocationSize()` / `copyTo()`
 * without `options.rect` already slices `visibleRect` so planes begin at `(0, 0)`.
 */
export async function extractRgbaFromVideoFrame(vf: VideoFrameLike): Promise<{
  width: number;
  height: number;
  rgba: Uint8ClampedArray;
  rotation: 0 | 90 | 180 | 270;
  flip: boolean;
} | null> {
  if (typeof vf.copyTo !== 'function' || typeof vf.allocationSize !== 'function') {
    return null;
  }

  const visW = Math.round(vf.visibleRect?.width ?? vf.codedWidth ?? 0);
  const visH = Math.round(vf.visibleRect?.height ?? vf.codedHeight ?? 0);
  if (visW <= 0 || visH <= 0) return null;

  const rotation = normalizeRotation(vf.rotation);
  const flip = Boolean(vf.flip);

  // Try Chromium's direct RGBA format conversion first when available.
  try {
    const rgbaByteLen = vf.allocationSize({ format: 'RGBA' });
    if (rgbaByteLen >= visW * visH * 4) {
      const direct = new Uint8Array(rgbaByteLen);
      const layouts = await vf.copyTo(direct, { format: 'RGBA' });
      const plane0 = layouts[0];
      if (!plane0 || (plane0.offset === 0 && plane0.stride === visW * 4)) {
        return {
          width: visW,
          height: visH,
          rgba: new Uint8ClampedArray(direct.buffer, direct.byteOffset, visW * visH * 4),
          rotation,
          flip,
        };
      }
      const packed = decodePackedRgbPlane(direct, plane0, visW, visH, false, false);
      if (packed) {
        return { width: visW, height: visH, rgba: packed, rotation, flip };
      }
    }
  } catch {
    // Firefox and some mobile decoders reject format conversion in copyTo(); read native planes below.
  }

  const fmt = vf.format;
  if (!fmt) return null;

  const isBt709 = vf.colorSpace?.matrix === 'bt709';
  const isFullRange = Boolean(vf.colorSpace?.fullRange);

  try {
    const nativeByteLen = vf.allocationSize();
    if (nativeByteLen <= 0) return null;
    const raw = new Uint8Array(nativeByteLen);
    const layouts = await vf.copyTo(raw);
    const plane0 = layouts[0];

    switch (fmt) {
      case 'RGBA':
      case 'RGBX': {
        const rgba = decodePackedRgbPlane(raw, plane0, visW, visH, false, fmt === 'RGBX');
        return rgba ? { width: visW, height: visH, rgba, rotation, flip } : null;
      }
      case 'BGRA':
      case 'BGRX': {
        const rgba = decodePackedRgbPlane(raw, plane0, visW, visH, true, fmt === 'BGRX');
        return rgba ? { width: visW, height: visH, rgba, rotation, flip } : null;
      }
      case 'I420':
      case 'I420A': {
        const rgba = decodePlanarYuv420ToRgba(
          raw,
          layouts,
          visW,
          visH,
          false,
          fmt === 'I420A',
          isBt709,
          isFullRange,
        );
        return rgba ? { width: visW, height: visH, rgba, rotation, flip } : null;
      }
      case 'NV12': {
        const rgba = decodePlanarYuv420ToRgba(
          raw,
          layouts,
          visW,
          visH,
          true,
          false,
          isBt709,
          isFullRange,
        );
        return rgba ? { width: visW, height: visH, rgba, rotation, flip } : null;
      }
      default:
        return null;
    }
  } catch {
    return null;
  }
}

interface WebGlCopier {
  readonly canvas: HTMLCanvasElement;
  render(video: HTMLVideoElement, flipY: boolean): boolean;
  readPixelsRgba(): Uint8Array;
  inspectCurrentFrame(): PixelReadbackStats;
  dispose(): void;
}

function releaseUnusedWebGl(gl: WebGLRenderingContext, glCanvas: HTMLCanvasElement): void {
  try {
    gl.getExtension('WEBGL_lose_context')?.loseContext();
  } catch {
    // Ignore errors when cleaning up failed GL initialization.
  }
  glCanvas.width = 0;
  glCanvas.height = 0;
}

function compileShader(
  gl: WebGLRenderingContext,
  type: number,
  source: string,
): WebGLShader | null {
  const shader = gl.createShader(type);
  if (!shader) return null;
  gl.shaderSource(shader, source);
  gl.compileShader(shader);
  if (!gl.getShaderParameter(shader, gl.COMPILE_STATUS)) {
    gl.deleteShader(shader);
    return null;
  }
  return shader;
}

function createWebGlCopier(
  width: number,
  height: number,
  createCanvas: () => HTMLCanvasElement,
): WebGlCopier | null {
  const glCanvas = createCanvas();
  glCanvas.width = width;
  glCanvas.height = height;

  const gl = glCanvas.getContext('webgl', {
    alpha: true,
    antialias: false,
    depth: false,
    stencil: false,
    preserveDrawingBuffer: true,
  });
  if (!gl) {
    glCanvas.width = 0;
    glCanvas.height = 0;
    return null;
  }

  const vert = compileShader(gl, gl.VERTEX_SHADER, VERTEX_SHADER_SOURCE);
  const frag = compileShader(gl, gl.FRAGMENT_SHADER, FRAGMENT_SHADER_SOURCE);
  const program = vert && frag ? gl.createProgram() : null;
  if (!vert || !frag || !program) {
    if (vert) gl.deleteShader(vert);
    if (frag) gl.deleteShader(frag);
    if (program) gl.deleteProgram(program);
    releaseUnusedWebGl(gl, glCanvas);
    return null;
  }

  gl.attachShader(program, vert);
  gl.attachShader(program, frag);
  gl.linkProgram(program);
  gl.deleteShader(vert);
  gl.deleteShader(frag);

  if (!gl.getProgramParameter(program, gl.LINK_STATUS)) {
    gl.deleteProgram(program);
    releaseUnusedWebGl(gl, glCanvas);
    return null;
  }

  const posBuffer = gl.createBuffer();
  const texture = gl.createTexture();
  const aPosLoc = gl.getAttribLocation(program, 'a_pos');
  const uFlipYLoc = gl.getUniformLocation(program, 'u_flipY');
  const uTexLoc = gl.getUniformLocation(program, 'u_tex');

  if (!posBuffer || !texture || aPosLoc < 0) {
    if (posBuffer) gl.deleteBuffer(posBuffer);
    if (texture) gl.deleteTexture(texture);
    gl.deleteProgram(program);
    releaseUnusedWebGl(gl, glCanvas);
    return null;
  }

  gl.bindBuffer(gl.ARRAY_BUFFER, posBuffer);
  gl.bufferData(
    gl.ARRAY_BUFFER,
    new Float32Array([-1, -1, 1, -1, -1, 1, -1, 1, 1, -1, 1, 1]),
    gl.STATIC_DRAW,
  );

  gl.bindTexture(gl.TEXTURE_2D, texture);
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE);
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR);
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR);

  let disposed = false;

  const drainGlErrors = (): void => {
    if (typeof gl.getError !== 'function') return;
    for (let guard = 0; guard < 16; guard++) {
      if (gl.getError() === gl.NO_ERROR) break;
    }
  };

  const hasGlError = (): boolean =>
    typeof gl.getError === 'function' && gl.getError() !== gl.NO_ERROR;

  return {
    canvas: glCanvas,
    render(video: HTMLVideoElement, flipY: boolean): boolean {
      if (disposed || gl.isContextLost()) return false;
      gl.viewport(0, 0, width, height);
      gl.clearColor(0, 0, 0, 0);
      gl.clear(gl.COLOR_BUFFER_BIT);
      gl.useProgram(program);

      gl.bindBuffer(gl.ARRAY_BUFFER, posBuffer);
      gl.enableVertexAttribArray(aPosLoc);
      gl.vertexAttribPointer(aPosLoc, 2, gl.FLOAT, false, 0, 0);

      gl.activeTexture(gl.TEXTURE0);
      gl.bindTexture(gl.TEXTURE_2D, texture);
      gl.pixelStorei(gl.UNPACK_FLIP_Y_WEBGL, 0);

      drainGlErrors();
      gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, video);
      if (hasGlError()) return false;

      if (uTexLoc) gl.uniform1i(uTexLoc, 0);
      if (uFlipYLoc) gl.uniform1f(uFlipYLoc, flipY ? 1 : 0);

      gl.drawArrays(gl.TRIANGLES, 0, 6);
      return !hasGlError() && !gl.isContextLost();
    },
    readPixelsRgba(): Uint8Array {
      const out = new Uint8Array(width * height * 4);
      gl.readPixels(0, 0, width, height, gl.RGBA, gl.UNSIGNED_BYTE, out);
      return out;
    },
    inspectCurrentFrame(): PixelReadbackStats {
      const probe = new Uint8Array(width * height * 4);
      gl.readPixels(0, 0, width, height, gl.RGBA, gl.UNSIGNED_BYTE, probe);
      return inspectRgbaPixels(probe, width, height);
    },
    dispose(): void {
      if (disposed) return;
      disposed = true;
      try {
        gl.deleteTexture(texture);
        gl.deleteBuffer(posBuffer);
        gl.deleteProgram(program);
        gl.getExtension('WEBGL_lose_context')?.loseContext();
      } catch {
        // Ignore teardown errors if the GPU context was already lost.
      }
      glCanvas.width = 0;
      glCanvas.height = 0;
    },
  };
}

function createImageDataFromRgba(
  ctx: CanvasRenderingContext2D,
  rgba: Uint8ClampedArray,
  w: number,
  h: number,
): ImageData {
  if (typeof ImageData === 'function') {
    if (rgba.buffer instanceof ArrayBuffer) {
      return new ImageData(
        new Uint8ClampedArray(rgba.buffer, rgba.byteOffset, rgba.byteLength),
        w,
        h,
      );
    }
    return new ImageData(new Uint8ClampedArray(rgba), w, h);
  }
  const imgData = ctx.createImageData(w, h);
  imgData.data.set(rgba);
  return imgData;
}

/**
 * Creates a self-probing multi-backend video frame capturer.
 *
 * Order: `'2d'` -> `'video-frame'` (prefers direct `VideoFrame.copyTo()` CPU pixel readback) ->
 * `'image-bitmap'` -> `'webgl'` (with GL error checking and solid-magenta failure rejection).
 */
export function createVideoFrameCapturer(
  width: number,
  height: number,
  preferWillReadFrequently = false,
  options: VideoFrameCapturerOptions = {},
): VideoFrameCapturer {
  const createCanvas = options.createCanvas ?? (() => document.createElement('canvas'));
  const createImageBitmapFn =
    options.createImageBitmapFn !== undefined
      ? options.createImageBitmapFn
      : typeof createImageBitmap === 'function'
        ? (source: HTMLVideoElement) => createImageBitmap(source)
        : null;
  const createVideoFrameFn =
    options.createVideoFrameFn !== undefined
      ? options.createVideoFrameFn
      : typeof VideoFrame !== 'undefined'
        ? (source: HTMLVideoElement) => new VideoFrame(source, { timestamp: 0 })
        : null;

  let canvas2d: HTMLCanvasElement | null = null;
  let ctx2d: CanvasRenderingContext2D | null = null;
  let cpuSrcCanvas: HTMLCanvasElement | null = null;
  let cpuSrcCtx: CanvasRenderingContext2D | null = null;
  let webglCopier: WebGlCopier | null = null;
  let webglUnavailable = false;
  let webglRecoveryAttempted = false;

  let lockedBackend: CaptureBackend | null = null;
  let disposed = false;

  function dispose2dCanvas(): void {
    if (canvas2d) {
      canvas2d.width = 0;
      canvas2d.height = 0;
      canvas2d = null;
    }
    ctx2d = null;
  }

  function disposeCpuSrcCanvas(): void {
    if (cpuSrcCanvas) {
      cpuSrcCanvas.width = 0;
      cpuSrcCanvas.height = 0;
      cpuSrcCanvas = null;
    }
    cpuSrcCtx = null;
  }

  function disposeWebGl(): void {
    webglCopier?.dispose();
    webglCopier = null;
  }

  function ensure2d(): { canvas: HTMLCanvasElement; ctx: CanvasRenderingContext2D } | null {
    if (ctx2d && canvas2d) return { canvas: canvas2d, ctx: ctx2d };
    canvas2d = createCanvas();
    canvas2d.width = width;
    canvas2d.height = height;
    ctx2d = canvas2d.getContext('2d', { willReadFrequently: preferWillReadFrequently });
    if (!ctx2d) {
      dispose2dCanvas();
      return null;
    }
    return { canvas: canvas2d, ctx: ctx2d };
  }

  function ensureCpuSrc(
    srcW: number,
    srcH: number,
  ): { canvas: HTMLCanvasElement; ctx: CanvasRenderingContext2D } | null {
    if (!cpuSrcCanvas || !cpuSrcCtx) {
      cpuSrcCanvas = createCanvas();
      cpuSrcCanvas.width = srcW;
      cpuSrcCanvas.height = srcH;
      cpuSrcCtx = cpuSrcCanvas.getContext('2d');
      if (!cpuSrcCtx) {
        disposeCpuSrcCanvas();
        return null;
      }
      return { canvas: cpuSrcCanvas, ctx: cpuSrcCtx };
    }
    if (cpuSrcCanvas.width !== srcW || cpuSrcCanvas.height !== srcH) {
      cpuSrcCanvas.width = srcW;
      cpuSrcCanvas.height = srcH;
    }
    return { canvas: cpuSrcCanvas, ctx: cpuSrcCtx };
  }

  function ensureWebGl(): WebGlCopier | null {
    if (webglUnavailable) return null;
    if (!webglCopier) {
      webglCopier = createWebGlCopier(width, height, createCanvas);
      if (!webglCopier) {
        webglUnavailable = true;
      }
    }
    return webglCopier;
  }

  interface RenderedSurface {
    backend: CaptureBackend;
    canvas: HTMLCanvasElement;
    rgbaBytes: Uint8Array | null;
    stats: PixelReadbackStats;
  }

  const PROBE_SKIPPED_STATS: PixelReadbackStats = {
    hasOpaquePixels: true,
    hasNonBlackPixels: true,
    hasColorVariance: true,
    isSuspectUniformMagenta: false,
  };

  function read2dSurfaceResult(
    backend: Extract<CaptureBackend, '2d' | 'video-frame' | 'image-bitmap'>,
    pair: { canvas: HTMLCanvasElement; ctx: CanvasRenderingContext2D },
    optionsRender: { needRgba: boolean; needPixelStats: boolean },
  ): RenderedSurface {
    if (!optionsRender.needRgba && !optionsRender.needPixelStats) {
      return {
        backend,
        canvas: pair.canvas,
        rgbaBytes: null,
        stats: PROBE_SKIPPED_STATS,
      };
    }
    const imageData = pair.ctx.getImageData(0, 0, width, height);
    const stats = inspectRgbaPixels(imageData.data, width, height);
    const rgbaBytes = optionsRender.needRgba
      ? new Uint8Array(imageData.data.buffer, imageData.data.byteOffset, imageData.data.byteLength)
      : null;
    return { backend, canvas: pair.canvas, rgbaBytes, stats };
  }

  function drawTransformedSource(
    ctx: CanvasRenderingContext2D,
    srcCanvas: HTMLCanvasElement,
    rotation: 0 | 90 | 180 | 270,
    flip: boolean,
  ): void {
    ctx.clearRect(0, 0, width, height);
    if (rotation === 0 && !flip) {
      ctx.drawImage(srcCanvas, 0, 0, width, height);
      return;
    }
    const drawW = rotation === 90 || rotation === 270 ? height : width;
    const drawH = rotation === 90 || rotation === 270 ? width : height;
    ctx.save();
    ctx.translate(width / 2, height / 2);
    if (flip) ctx.scale(-1, 1);
    if (rotation !== 0) ctx.rotate((rotation * Math.PI) / 180);
    ctx.drawImage(srcCanvas, -drawW / 2, -drawH / 2, drawW, drawH);
    ctx.restore();
  }

  async function renderViaVideoFrame(
    video: HTMLVideoElement,
    optionsRender: { needRgba: boolean; needPixelStats: boolean },
  ): Promise<RenderedSurface | null> {
    if (!createVideoFrameFn) return null;
    const pair = ensure2d();
    if (!pair) return null;

    const vf = createVideoFrameFn(video);
    try {
      const decoded = await extractRgbaFromVideoFrame(vf);
      if (decoded) {
        if (
          decoded.width === width &&
          decoded.height === height &&
          decoded.rotation === 0 &&
          !decoded.flip &&
          optionsRender.needRgba
        ) {
          const stats = optionsRender.needPixelStats
            ? inspectRgbaPixels(decoded.rgba, width, height)
            : PROBE_SKIPPED_STATS;
          const rgbaBytes = new Uint8Array(
            decoded.rgba.buffer,
            decoded.rgba.byteOffset,
            decoded.rgba.byteLength,
          );
          return { backend: 'video-frame', canvas: pair.canvas, rgbaBytes, stats };
        }

        if (
          decoded.width === width &&
          decoded.height === height &&
          decoded.rotation === 0 &&
          !decoded.flip &&
          typeof pair.ctx.putImageData === 'function'
        ) {
          pair.ctx.putImageData(
            createImageDataFromRgba(pair.ctx, decoded.rgba, decoded.width, decoded.height),
            0,
            0,
          );
          return read2dSurfaceResult('video-frame', pair, optionsRender);
        }

        const src = ensureCpuSrc(decoded.width, decoded.height);
        if (src && typeof src.ctx.putImageData === 'function') {
          src.ctx.putImageData(
            createImageDataFromRgba(src.ctx, decoded.rgba, decoded.width, decoded.height),
            0,
            0,
          );
          drawTransformedSource(pair.ctx, src.canvas, decoded.rotation, decoded.flip);
          return read2dSurfaceResult('video-frame', pair, optionsRender);
        }
      }

      // Fallback only when copyTo() is unavailable or uses an unsupported pixel format.
      pair.ctx.clearRect(0, 0, width, height);
      pair.ctx.drawImage(vf, 0, 0, width, height);
      return read2dSurfaceResult('video-frame', pair, optionsRender);
    } finally {
      vf.close();
    }
  }

  async function renderWithBackend(
    backend: CaptureBackend,
    video: HTMLVideoElement,
    optionsRender: { needRgba: boolean; flipYForCanvasRead: boolean; needPixelStats: boolean },
  ): Promise<RenderedSurface | null> {
    switch (backend) {
      case '2d': {
        const pair = ensure2d();
        if (!pair) return null;
        pair.ctx.clearRect(0, 0, width, height);
        pair.ctx.drawImage(video, 0, 0, width, height);
        return read2dSurfaceResult('2d', pair, optionsRender);
      }
      case 'video-frame':
        return renderViaVideoFrame(video, optionsRender);
      case 'image-bitmap': {
        if (!createImageBitmapFn) return null;
        const pair = ensure2d();
        if (!pair) return null;
        const bitmap = await createImageBitmapFn(video);
        try {
          pair.ctx.clearRect(0, 0, width, height);
          pair.ctx.drawImage(bitmap, 0, 0, width, height);
        } finally {
          bitmap.close();
        }
        return read2dSurfaceResult('image-bitmap', pair, optionsRender);
      }
      case 'webgl': {
        const gl = ensureWebGl();
        if (!gl) return null;
        // Flip when outputting via canvas.toBlob/toDataURL/drawImage; keep unflipped for gl.readPixels.
        const drawn = gl.render(video, optionsRender.flipYForCanvasRead && !optionsRender.needRgba);
        if (!drawn) return null;
        if (optionsRender.needRgba) {
          const rgbaBytes = gl.readPixelsRgba();
          const stats = optionsRender.needPixelStats
            ? inspectRgbaPixels(rgbaBytes, width, height)
            : PROBE_SKIPPED_STATS;
          return { backend: 'webgl', canvas: gl.canvas, rgbaBytes, stats };
        }
        const stats = optionsRender.needPixelStats ? gl.inspectCurrentFrame() : PROBE_SKIPPED_STATS;
        return { backend: 'webgl', canvas: gl.canvas, rgbaBytes: null, stats };
      }
      default: {
        const exhaustive: never = backend;
        return exhaustive;
      }
    }
  }

  function handleLockedBackendFailure(failedBackend: CaptureBackend): void {
    lockedBackend = null;
    if (failedBackend === 'webgl') {
      disposeWebGl();
      if (!webglRecoveryAttempted) {
        webglRecoveryAttempted = true;
        webglUnavailable = false;
      } else {
        webglUnavailable = true;
      }
    }
  }

  function lockWinningBackend(backend: CaptureBackend): void {
    lockedBackend = backend;
    if (backend === 'webgl') {
      dispose2dCanvas();
    } else {
      disposeWebGl();
    }
    if (backend !== 'video-frame') {
      disposeCpuSrcCanvas();
    }
  }

  async function finalizeFallbackSurface(
    chosen: RenderedSurface,
    lastCanvas2dMutator: CaptureBackend | null,
    video: HTMLVideoElement,
    optionsRender: { needRgba: boolean; flipYForCanvasRead: boolean },
  ): Promise<RenderedSurface> {
    if (
      !optionsRender.needRgba &&
      chosen.canvas === canvas2d &&
      lastCanvas2dMutator !== null &&
      lastCanvas2dMutator !== chosen.backend
    ) {
      // Later 2D-sharing probes overwrote shared canvas2d; re-render the winning fallback cleanly.
      const reRendered = await renderWithBackend(chosen.backend, video, {
        ...optionsRender,
        needPixelStats: false,
      });
      if (reRendered) {
        return { ...reRendered, stats: chosen.stats };
      }
    }
    return chosen;
  }

  async function renderFrame(
    video: HTMLVideoElement,
    optionsRender: { needRgba: boolean; flipYForCanvasRead: boolean },
  ): Promise<RenderedSurface> {
    if (disposed) {
      throw new Error('Video frame capturer has already been disposed.');
    }

    if (lockedBackend) {
      let lockedSurface: RenderedSurface | null = null;
      try {
        lockedSurface = await renderWithBackend(lockedBackend, video, {
          ...optionsRender,
          needPixelStats: false,
        });
      } catch {
        lockedSurface = null;
      }
      if (lockedSurface) return lockedSurface;
      handleLockedBackendFailure(lockedBackend);
    }

    let firstUniformNonBlack: RenderedSurface | null = null;
    let firstOpaque: RenderedSurface | null = null;
    let firstAny: RenderedSurface | null = null;
    let lastCanvas2dMutator: CaptureBackend | null = null;

    for (const backend of BACKEND_ORDER) {
      if (backend !== 'webgl') {
        lastCanvas2dMutator = backend;
      }
      let attempt: RenderedSurface | null = null;
      try {
        attempt = await renderWithBackend(backend, video, {
          ...optionsRender,
          needPixelStats: true,
        });
      } catch {
        attempt = null;
      }
      if (!attempt) continue;

      if (backend === 'webgl' && attempt.stats.isSuspectUniformMagenta) {
        // Firefox for Android SurfaceTexture failures paint uniform purple/magenta into texImage2D.
        webglUnavailable = true;
        disposeWebGl();
        continue;
      }

      if (!firstAny) firstAny = attempt;
      if (attempt.stats.hasOpaquePixels && !firstOpaque) {
        firstOpaque = attempt;
      }
      if (attempt.stats.hasNonBlackPixels && attempt.stats.hasColorVariance) {
        lockWinningBackend(backend);
        return attempt;
      }
      if (attempt.stats.hasNonBlackPixels && !firstUniformNonBlack) {
        firstUniformNonBlack = attempt;
      }
    }

    const fallback = firstUniformNonBlack ?? firstOpaque ?? firstAny;
    if (fallback) {
      return finalizeFallbackSurface(fallback, lastCanvas2dMutator, video, optionsRender);
    }
    throw new Error(HARDWARE_READBACK_BLOCKED_MESSAGE);
  }

  return {
    async captureRgba(video: HTMLVideoElement): Promise<FrameBytesCapture> {
      const surface = await renderFrame(video, {
        needRgba: true,
        flipYForCanvasRead: false,
      });
      const bytes = surface.rgbaBytes ?? new Uint8Array(width * height * 4);
      return {
        buffer: toTransferableUint8Buffer(bytes),
        hasNonBlackPixels: surface.stats.hasNonBlackPixels,
        hasOpaquePixels: surface.stats.hasOpaquePixels,
        hasColorVariance: surface.stats.hasColorVariance,
        isSuspectUniformMagenta: surface.stats.isSuspectUniformMagenta,
      };
    },

    async captureWebp(video: HTMLVideoElement, quality: number): Promise<FrameBytesCapture> {
      const surface = await renderFrame(video, {
        needRgba: false,
        flipYForCanvasRead: true,
      });
      const buffer = await canvasToBlobBytes(
        surface.canvas,
        'image/webp',
        quality,
        'Browser failed to encode a WebP frame.',
      );
      return {
        buffer,
        hasNonBlackPixels: surface.stats.hasNonBlackPixels,
        hasOpaquePixels: surface.stats.hasOpaquePixels,
        hasColorVariance: surface.stats.hasColorVariance,
        isSuspectUniformMagenta: surface.stats.isSuspectUniformMagenta,
      };
    },

    async captureThumbnail(video: HTMLVideoElement, quality: number): Promise<ThumbnailCapture> {
      try {
        const surface = await renderFrame(video, {
          needRgba: false,
          flipYForCanvasRead: true,
        });
        if (!surface.stats.hasOpaquePixels) {
          return {
            dataUrl: null,
            hasNonBlackPixels: false,
            hasOpaquePixels: false,
            hasColorVariance: false,
            isSuspectUniformMagenta: false,
          };
        }
        const dataUrl = surface.canvas.toDataURL('image/jpeg', quality);
        return {
          dataUrl,
          hasNonBlackPixels: surface.stats.hasNonBlackPixels,
          hasOpaquePixels: surface.stats.hasOpaquePixels,
          hasColorVariance: surface.stats.hasColorVariance,
          isSuspectUniformMagenta: surface.stats.isSuspectUniformMagenta,
        };
      } catch {
        return {
          dataUrl: null,
          hasNonBlackPixels: false,
          hasOpaquePixels: false,
          hasColorVariance: false,
          isSuspectUniformMagenta: false,
        };
      }
    },

    async captureJpegDataUrl(video: HTMLVideoElement, quality: number): Promise<string | null> {
      const res = await this.captureThumbnail(video, quality);
      return res.dataUrl;
    },

    async drawToCanvas(
      video: HTMLVideoElement,
      _targetCanvas: HTMLCanvasElement,
      targetCtx: Pick<CanvasRenderingContext2D, 'drawImage'> &
        Partial<Pick<CanvasRenderingContext2D, 'clearRect'>>,
    ): Promise<PixelReadbackStats> {
      if (lockedBackend === '2d') {
        try {
          targetCtx.clearRect?.(0, 0, width, height);
          targetCtx.drawImage(video, 0, 0, width, height);
          return PROBE_SKIPPED_STATS;
        } catch {
          handleLockedBackendFailure('2d');
        }
      }
      const surface = await renderFrame(video, {
        needRgba: false,
        flipYForCanvasRead: true,
      });
      targetCtx.clearRect?.(0, 0, width, height);
      targetCtx.drawImage(surface.canvas, 0, 0, width, height);
      return surface.stats;
    },

    getActiveBackend(): CaptureBackend | null {
      return lockedBackend;
    },

    dispose(): void {
      if (disposed) return;
      disposed = true;
      disposeWebGl();
      disposeCpuSrcCanvas();
      dispose2dCanvas();
    },
  };
}
