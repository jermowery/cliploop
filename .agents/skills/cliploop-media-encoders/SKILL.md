---
name: cliploop-media-encoders
description: >-
  Technical guide and invariants for modifying ClipLoop's pure-Kotlin GIF,
  Animated WebP, and Android MediaCodec WebM conversion pipeline. Use when
  editing MedianCutQuantizer, LzwEncoder, GifEncoder, WebpAnimMuxer,
  WebmTranscoder, YuvConverter, or GeometryUtils.
---

# ClipLoop Media Encoders & Pipeline

ClipLoop deliberately avoids bundled custom native media libraries (no FFmpeg `.so`
files) to keep the `.aab` small (~2.8–3.0 MB), stay 16 KB page-size compliant by
design, and keep a minimal native supply-chain footprint (only AndroidX Compose's
16 KB-aligned `libandroidx.graphics.path.so` is permitted in `app-release.aab`).

## Key Files & Invariants

1. **Geometry & Sampling (`conversion/util/GeometryUtils.kt`)**
   - Always apply `rotationDegrees` before computing output size (`effectiveDimensions`).
   - Always align `width` and `height` to multiples of `2` (`alignment = 2`) because `MediaCodec` VP8/VP9 encoders and YUV 4:2:0 reject odd dimensions.
   - Never upscale beyond source dimensions.

2. **Animated GIF (`conversion/gif/`)**
   - `MedianCutQuantizer` & `YuvQuantizer`: uses an exact-palette fast path for `<= 256` colors, subsampled 5-5-5 RGB histogramming, optional ordered 4x4 Bayer dithering, and a fused 1-pass `YUV_420_888` quantizer (`quantizeYuv420Into`).
   - `LzwEncoder`: `minCodeSize = 8`, `clearCode = 256`, `eoiCode = 257`, max 12-bit code `4095`. Emit `clearCode` at `4096` and write 255-byte LSB-first sub-blocks terminated by `0x00`.
   - `GifEncoder`: clamp frame delay to `(delayMs / 10).coerceIn(2, 65535)` centiseconds (browsers/players treat `< 2` cs as 100 ms). Omit `NETSCAPE2.0` when `loopCount == 1`.
   - **Validation:** `GifEncoderTest` decodes multi-frame outputs via `javax.imageio.ImageIO`. Also check complex changes with `ffprobe`.

3. **Animated WebP (`conversion/webp/WebpAnimMuxer.kt`)**
   - Implements RFC 9649 (`RIFF` -> `WEBP` -> `VP8X` -> `ANIM` -> `ANMF`...).
   - **RIFF even-byte padding rule:** Every odd-length sub-chunk (`VP8 `, `VP8L`, `ALPH`, `ANMF`) must be followed by a single `0x00` pad byte; the chunk's own 4-byte size field holds the *unpadded* size, while parent container sizes (`ANMF`, `RIFF`) include child pad bytes.
   - API 29 (`Android 10`) compatibility: `Bitmap.CompressFormat.WEBP_LOSSY`/`WEBP_LOSSLESS` require API 30+; fall back to `Bitmap.CompressFormat.WEBP` on API 29 (`AndroidVideoConverter.resolveWebpCompressFormat`).

4. **WebM (`conversion/android/WebmTranscoder.kt`, `conversion/util/YuvConverter.kt`)**
   - Uses `COLOR_FormatYUV420Flexible` + `encoder.getInputImage(index)` + `YuvConverter.argbToYuv420` (supports both planar I420 `uvPixelStride == 1` and semi-planar NV12/NV21 `uvPixelStride == 2` with arbitrary `rowStride`).
   - Wait for `INFO_OUTPUT_FORMAT_CHANGED` before `muxer.addTrack()` and `muxer.start()`. Never pass `BUFFER_FLAG_CODEC_CONFIG` buffers to `muxer.writeSampleData()`.
   - Audio is encoded/passthrough-copied cleanly with automatic video-only fallback (`audioOmittedNotice`) if the device/track lacks compatible Opus/Vorbis support.
   - Always check `currentCoroutineContext().ensureActive()` per frame and clean up `MediaCodec`/`MediaMuxer`/`MediaExtractor` + partial output files in `finally`/`catch`.
