// SPDX-License-Identifier: GPL-3.0-or-later

export const HARDWARE_READBACK_BLOCKED_MESSAGE =
  'This browser blocked reading video frames from the hardware decoder. Try Chrome or the ClipLoop Android app.';

export type CaptureBackend = '2d' | 'webgl' | 'image-bitmap' | 'video-frame';

export interface PixelReadbackStats {
  hasOpaquePixels: boolean;
  hasNonBlackPixels: boolean;
}

export interface FrameBytesCapture extends PixelReadbackStats {
  buffer: ArrayBuffer;
}

export interface ThumbnailCapture extends PixelReadbackStats {
  dataUrl: string | null;
}

export interface VideoFrameCapturer {
  captureRgba(video: HTMLVideoElement): Promise<FrameBytesCapture>;
  captureWebp(video: HTMLVideoElement, quality: number): Promise<FrameBytesCapture>;
  captureJpegDataUrl(video: HTMLVideoElement, quality: number): Promise<string | null>;
  captureThumbnail(video: HTMLVideoElement, quality: number): Promise<ThumbnailCapture>;
  drawToCanvas(
    video: HTMLVideoElement,
    targetCanvas: HTMLCanvasElement,
    targetCtx: Pick<CanvasRenderingContext2D, 'drawImage'>,
  ): Promise<void>;
  getActiveBackend(): CaptureBackend | null;
  dispose(): void;
}

export interface VideoFrameCapturerOptions {
  totalFrames?: number;
  createCanvas?: () => HTMLCanvasElement;
  createImageBitmapFn?:
    | ((source: HTMLVideoElement) => Promise<CanvasImageSource & { close(): void }>)
    | null;
  createVideoFrameFn?: ((source: HTMLVideoElement) => CanvasImageSource & { close(): void }) | null;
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

const BACKEND_ORDER: ReadonlyArray<CaptureBackend> = ['2d', 'webgl', 'image-bitmap', 'video-frame'];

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

/** Samples an evenly distributed grid of RGBA pixels to distinguish transparent, black, and visible frames. */
export function inspectRgbaPixels(
  rgba: Uint8Array | Uint8ClampedArray,
  width: number,
  height: number,
): PixelReadbackStats {
  if (width <= 0 || height <= 0 || rgba.length < width * height * 4) {
    return { hasOpaquePixels: false, hasNonBlackPixels: false };
  }

  const sampleCols = Math.min(12, width);
  const sampleRows = Math.min(12, height);
  let hasOpaquePixels = false;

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
        hasOpaquePixels = true;
        if (r > 0 || g > 0 || b > 0) {
          return { hasOpaquePixels: true, hasNonBlackPixels: true };
        }
      }
    }
  }

  return { hasOpaquePixels, hasNonBlackPixels: false };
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
      gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, video);
      if (uTexLoc) gl.uniform1i(uTexLoc, 0);
      if (uFlipYLoc) gl.uniform1f(uFlipYLoc, flipY ? 1 : 0);

      gl.drawArrays(gl.TRIANGLES, 0, 6);
      return !gl.isContextLost();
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

/**
 * Creates a self-probing multi-backend video frame capturer.
 *
 * Fast-paths Canvas 2D on desktop browsers, and automatically bypasses Canvas 2D via WebGL
 * `texImage2D` (or `createImageBitmap` / `VideoFrame`) on browsers such as Firefox for Android
 * where `CanvasRenderingContext2D.drawImage(HTMLVideoElement)` outputs solid black/transparent frames.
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
  let webglCopier: WebGlCopier | null = null;
  let webglUnavailable = false;
  let webglRecoveryAttempted = false;

  let lockedBackend: CaptureBackend | null = null;
  let disposed = false;

  function dispose2dCanvas(): void {
    if (!canvas2d) return;
    canvas2d.width = 0;
    canvas2d.height = 0;
    canvas2d = null;
    ctx2d = null;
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

  function read2dSurfaceResult(
    backend: Extract<CaptureBackend, '2d' | 'image-bitmap' | 'video-frame'>,
    pair: { canvas: HTMLCanvasElement; ctx: CanvasRenderingContext2D },
    optionsRender: { needRgba: boolean; needPixelStats: boolean },
  ): RenderedSurface {
    if (!optionsRender.needRgba && !optionsRender.needPixelStats) {
      return {
        backend,
        canvas: pair.canvas,
        rgbaBytes: null,
        stats: { hasOpaquePixels: true, hasNonBlackPixels: true },
      };
    }
    const imageData = pair.ctx.getImageData(0, 0, width, height);
    const stats = inspectRgbaPixels(imageData.data, width, height);
    const rgbaBytes = optionsRender.needRgba
      ? new Uint8Array(imageData.data.buffer, imageData.data.byteOffset, imageData.data.byteLength)
      : null;
    return { backend, canvas: pair.canvas, rgbaBytes, stats };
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
            : { hasOpaquePixels: true, hasNonBlackPixels: true };
          return { backend: 'webgl', canvas: gl.canvas, rgbaBytes, stats };
        }
        const stats = optionsRender.needPixelStats
          ? gl.inspectCurrentFrame()
          : { hasOpaquePixels: true, hasNonBlackPixels: true };
        return { backend: 'webgl', canvas: gl.canvas, rgbaBytes: null, stats };
      }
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
      case 'video-frame': {
        if (!createVideoFrameFn) return null;
        const pair = ensure2d();
        if (!pair) return null;
        const vf = createVideoFrameFn(video);
        try {
          pair.ctx.clearRect(0, 0, width, height);
          pair.ctx.drawImage(vf, 0, 0, width, height);
        } finally {
          vf.close();
        }
        return read2dSurfaceResult('video-frame', pair, optionsRender);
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
        // Allow one clean WebGL re-creation on transient context loss before falling back.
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
      // Free the unused 2D backing store on mobile GPUs once WebGL takes over.
      dispose2dCanvas();
    } else if (backend === '2d') {
      // Free any WebGL context probed during an earlier black fade-in frame.
      disposeWebGl();
    }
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

    let firstOpaque: RenderedSurface | null = null;
    let firstAny: RenderedSurface | null = null;

    // While unlocked (e.g. during a black intro fade-in), probe all backends so the very first
    // visible frame immediately locks onto whichever decoder path outputs non-black pixels.
    for (const backend of BACKEND_ORDER) {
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

      if (!firstAny) firstAny = attempt;
      if (attempt.stats.hasOpaquePixels && !firstOpaque) {
        firstOpaque = attempt;
      }
      if (attempt.stats.hasNonBlackPixels) {
        lockWinningBackend(backend);
        return attempt;
      }
    }

    if (firstOpaque) {
      return firstOpaque;
    }
    if (firstAny) {
      return firstAny;
    }
    throw new Error('No video frame capture backend is available in this browser.');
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
          };
        }
        const dataUrl = surface.canvas.toDataURL('image/jpeg', quality);
        return {
          dataUrl,
          hasNonBlackPixels: surface.stats.hasNonBlackPixels,
          hasOpaquePixels: surface.stats.hasOpaquePixels,
        };
      } catch {
        return {
          dataUrl: null,
          hasNonBlackPixels: false,
          hasOpaquePixels: false,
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
      targetCtx: Pick<CanvasRenderingContext2D, 'drawImage'>,
    ): Promise<void> {
      if (lockedBackend === '2d') {
        targetCtx.drawImage(video, 0, 0, width, height);
        return;
      }
      const surface = await renderFrame(video, {
        needRgba: false,
        flipYForCanvasRead: true,
      });
      targetCtx.drawImage(surface.canvas, 0, 0, width, height);
    },

    getActiveBackend(): CaptureBackend | null {
      return lockedBackend;
    },

    dispose(): void {
      if (disposed) return;
      disposed = true;
      disposeWebGl();
      dispose2dCanvas();
    },
  };
}
