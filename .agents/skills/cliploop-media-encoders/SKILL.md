---
name: cliploop-media-encoders
description: >-
  Technical guide and invariants for modifying ClipLoop's shared pure-Kotlin GIF,
  Animated WebP, and WebM muxing/encoding pipeline in :shared, plus Android
  MediaCodec and Web browser media integration. Use when editing
  MedianCutQuantizer, LzwEncoder, GifEncoder, WebpAnimMuxer, WebmMuxer,
  WebmTranscoder, YuvConverter, FrameSamplingPlanner, or GeometryUtils.
---

# ClipLoop Media Encoders & Pipeline

ClipLoop deliberately avoids bundled custom native media libraries (no FFmpeg `.so`
or Wasm binaries) to keep the Android `.aab` compact (~2.8–3.0 MB), 16 KB page-size
compliant by design (only AndroidX Compose's 16 KB-aligned
`libandroidx.graphics.path.so` is permitted in `app-release.aab`), and the Web PWA
fast and static-hostable without `SharedArrayBuffer` / COOP-COEP headers.

All pure-Kotlin encoders, muxers, geometry math, frame sampling, ETA estimation,
and size estimation live in `:shared` (`shared/src/commonMain/kotlin/dev/mowery/cliploop/`)
and target both `jvm` (`:app`) and `wasmJs` (`web/`).

## Key Files & Invariants

1. **Shared Geometry, Sampling & Streaming Sinks (`shared/src/commonMain/...`)**
   - `conversion/io/ByteSink.kt`: platform-neutral output abstraction (`ByteSink`, `ByteArraySink` with overflow-safe bounds and bounded capacity growth); `:app` adapts `OutputStream` via `JvmByteSink.kt` (`shared/src/jvmMain/...`), while `wasmJsMain` transfers directly from `ByteArraySink.backingBuffer()` via `WasmBulkTransfer.kt`.
   - `conversion/util/GeometryUtils.kt`: always apply `rotationDegrees` before computing output size (`effectiveDimensions`), always align `width` and `height` to multiples of `2` (`alignment = 2` for VP8/VP9 and YUV 4:2:0), and never upscale beyond source dimensions. Exposes `computeGifFrameDelaysMs(...)` (centisecond remainder distribution) and `computeWebpFrameDurationMs(fps)` (`(1000.0 / fps).roundToInt().coerceAtLeast(16)`, shared by Android and Web).
   - `conversion/util/FrameSamplingPlanner.kt`: pre-roll reference frames and skipped intermediate frames are decoded cleanly without pixel readback; VFR pauses (`repeatPreviousCount`) and trailing EOS slots (`onEndOfStream()`) hold the last rendered frame evenly.

2. **Animated GIF (`shared/src/commonMain/.../conversion/gif/`)**
   - `MedianCutQuantizer`: exact-palette fast path for `<= 256` colors, 5-5-5 RGB lookup cache, and Floyd-Steinberg error-diffusion dithering.
   - `LzwEncoder`: `minCodeSize = 8`, `clearCode = 256`, `eoiCode = 257`, max 12-bit code `4095`. Emit `clearCode` at `4096` and write 255-byte LSB-first sub-blocks terminated by `0x00`.
   - `GifEncoder`: accepts ARGB pixels (`rgbaToArgb` or `WasmBulkTransfer.copyJsRgbaToArgb` converts browser Canvas RGBA directly into `argbBuffer`); compute per-frame centisecond delays via `GeometryUtils.computeGifFrameDelaysMs(...)` and clamp each delay to `(delayMs / 10).coerceIn(2, 65535)` centiseconds (players treat `< 2` cs as 100 ms). Omit `NETSCAPE2.0` when `loopCount == 1`.

3. **Animated WebP (`shared/src/commonMain/.../conversion/webp/WebpAnimMuxer.kt`)**
   - Implements RFC 9649 (`RIFF` -> `WEBP` -> `VP8X` -> `ANIM` -> `ANMF`...), using `Long` bounds arithmetic when parsing sub-chunks.
   - **RIFF even-byte padding rule:** Every odd-length sub-chunk (`VP8 `, `VP8L`, `ALPH`, `ANMF`) must be followed by a single `0x00` pad byte; the chunk's own 4-byte size field holds the *unpadded* size, while parent container sizes (`ANMF`, `RIFF`) include child pad bytes.
   - **Android (`:app`):** `Bitmap.CompressFormat.WEBP_LOSSY`/`WEBP_LOSSLESS` require API 30+; fall back to `Bitmap.CompressFormat.WEBP` on API 29 (`VideoConverter`).
   - **Web (`web/`):** Uses `HTMLCanvasElement.toBlob('image/webp', quality)` for per-frame encoding (lossy WebP only — browsers do not expose lossless `toBlob`; capability detection checks `blob.type === 'image/webp'` to catch PNG fallback) and `computeWebpFrameDurationMs(fps)` for frame timing.

4. **WebM (`shared/src/commonMain/.../conversion/webm/WebmMuxer.kt` & Platform Encoders)**
   - **`WebmMuxer` (`:shared`):** Pure-Kotlin EBML/Matroska WebM muxer used by the Web PWA. Buffers frames (defensive `data.copyOf()`) and sorts by `(timestampMs, trackNumber, sequence)` on `finish()` so even non-interleaved callers interleave cleanly into strictly ascending Clusters (`MAX_CLUSTER_DURATION_MS = 30_000L`, exact keyframe Cluster timestamps and `CueTime`). Uses `writeMasterElement` / `ByteArraySink.backingBuffer()` for zero-copy streaming in `finish()` and `buildClusters()`. Finalizes exact `Segment` size, writes `Info.Duration` (float64 ms, omitted on empty muxes) + `SeekHead` (`Info`, `Tracks`, `Cues`), sets Opus `SamplingFrequency = 48_000.0`, computes `CodecDelay` from `OpusHead` `pre-skip` (1..8 channel mapping family 0/1 per RFC 7845), and sets `SeekPreRoll = 80_000_000L`.
   - **Web (`web/src/media/webmPipeline.ts` & `audioEncoder.ts`):** Browser WebCodecs `VideoEncoder` (`vp8` or resolution-aware `vp09.*`) and optional `AudioEncoder` (`opus`, sliced `[startMs, endMs]` first and downmixed/resampled via 48 kHz `OfflineAudioContext`) encode compressed chunks interleaved in ascending timestamp order into Kotlin/Wasm `WebmMuxer` while tracking unified ETA via `ConversionEtaEstimator`; falls back cleanly to video-only WebM with an `audioOmittedNotice` when audio decoding/encoding is unsupported.
   - **Android (`app/src/main/.../conversion/android/WebmTranscoder.kt` + `conversion/util/YuvConverter.kt`):** Uses `MediaCodec` (`COLOR_FormatYUV420Flexible` + `encoder.getInputImage(index)` + `YuvConverter.argbToYuv420` supporting planar I420 and semi-planar NV12/NV21) and `MediaMuxer` (`MUXER_OUTPUT_WEBM`). Wait for `INFO_OUTPUT_FORMAT_CHANGED` before `muxer.addTrack()`/`muxer.start()`, never pass `BUFFER_FLAG_CODEC_CONFIG` to `writeSampleData()`, and fall back to video-only (`audioOmittedNotice`) if Opus/Vorbis audio fails.

5. **Android Frame Extraction (`app/src/main/.../conversion/android/`)**
   - `VideoFrameExtractor.kt` + `SurfaceFrameRenderer.kt` decode sequentially via `MediaExtractor` + `MediaCodec` -> off-screen EGL14 / OpenGL ES 2.0 `SurfaceTexture` on a dedicated single-thread decode dispatcher (preserving EGL context affinity), falling back to `MediaMetadataRetriever` for pre-API-33 HDR or unsupported decoders.
   - **No double rotation:** Pass `KEY_ROTATION` to `MediaCodec` and apply `SurfaceTexture.getTransformMatrix(stMatrix)` in the vertex shader; only flip Y in the quad (`QUAD_VERTICES`) so `glReadPixels` bottom-up maps cleanly to `Bitmap` top-down row order.
   - **Frame sync ordering:** Call `renderer.prepareForFrame()` *before* `decoder.releaseOutputBuffer(outIdx, true)` so `onFrameAvailable` cannot race ahead.
   - Check `currentCoroutineContext().ensureActive()` per frame and clean up `MediaCodec`/`MediaMuxer`/`MediaExtractor` + partial output files in `finally`/`catch`.

6. **Validation**
   - `:shared:jvmTest` runs all pure-Kotlin encoder, quantizer, muxer (`WebmMuxerTest`, `WebpAnimMuxerTest`, `GifEncoderTest`), geometry, estimator, and `FrameSamplingPlannerTest` tests on JVM.
   - `:shared:wasmJsBrowserTest` and `web/` Playwright E2E tests verify the compiled Kotlin/Wasm encoders end-to-end in a real browser.
