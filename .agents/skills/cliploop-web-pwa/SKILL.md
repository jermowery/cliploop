---
name: cliploop-web-pwa
description: >-
  Architecture and invariants for ClipLoop's static Offline Web PWA in web/
  backed by :shared Kotlin/Wasm (WasmGC). Use when editing web/src/wasm/,
  web/src/worker/, web/src/media/, web/src/ui/, web/vite.config.ts, or
  shared/src/wasmJsMain/.
---

# ClipLoop Offline Web PWA (`web/`)

ClipLoop's Web PWA (`https://mowery.dev/cliploop/app/`) runs 100% locally in
the browser with zero uploads, zero cookies, zero runtime JS UI frameworks, and
**zero `SharedArrayBuffer` or `COOP`/`COEP` header requirements** so it deploys
directly on static GitHub Pages (`build/pages/app/` via `.github/workflows/pages.yml`).

## Architecture & Module Boundaries

- **`:shared` Kotlin/Wasm (`shared/src/wasmJsMain/kotlin/dev/mowery/cliploop/wasm/`):**
  - `ClipLoopWasmApi.kt` + `WasmBulkTransfer.kt`, compiled via `./gradlew :shared:wasmJsBrowserProductionLibraryDistribution` to `shared/build/dist/wasmJs/productionLibrary/cliploop-shared.{mjs,wasm,d.mts}` (zero `not.exported.*` types in `.d.mts`).
  - Aliased in `web/vite.config.ts` and `web/tsconfig.app.json` (plus worker/test tsconfigs) as `@cliploop/shared`.
  - Uses `@JsExport` with chunked linear-memory bulk transfers (`withScopedMemoryAllocator` + `wasmExports.memory.buffer` -> `Uint8Array`, `Int32Array`, `Float64Array`) and JSON strings (avoiding `kotlinx.serialization` runtime bloat).
- **Bridge (`web/src/wasm/wasmBridge.ts`):**
  - Exposes `ClipLoopCore` interface, `createWasmCoreFromExports(...)`, and recoverable `loadWasmCore()` (resets cached promise on failure) with runtime JSON/TypedArray guards and zero `as unknown as` casts.
- **Worker WasmGC Lifecycle (`web/src/worker/encoderWorker.ts`, `encoderClient.ts`, `workerProtocol.ts`):**
  - Vite bundles workers as ES modules (`worker: { format: 'es' }`); `EncoderWorkerClient` spawns `new Worker(new URL('./encoderWorker.ts', import.meta.url), { type: 'module' })`.
  - `createWorkerDispatcher` serializes all incoming worker messages through a FIFO promise queue (`messageQueue`) so concurrent `dispatch()` calls never overlap `loadCore()` or mutate `activeJob` out of order.
  - WasmGC encoding (`GifEncoder`, `WebpAnimMuxer`, `WebmMuxer`) runs single-threaded inside `encoderWorker.ts` with bounded 2-frame `frame-ack` backpressure and zero-copy `Transferable` `ArrayBuffer` transfers so memory stays bounded and the main thread stays responsive.
  - `job.cancel()` calls `worker.terminate()` immediately to halt CPU work and resets the client for subsequent conversions; `cleanupActiveJob` disposes active session IDs (`disposeSession`) and ETA trackers (`disposeEtaTracker`) on completion or error.
- **Modular Media Pipeline (`web/src/media/`):**
  - `capabilities.ts`: `detectBrowserCapabilities()` probes WebP frame encoding via `HTMLCanvasElement.toBlob('image/webp', 0.8)` checking `blob.type === 'image/webp'` (catching Safari PNG fallback), `VideoEncoder.isConfigSupported` for `'vp8'` and resolution-aware `'vp09.*'`, and `AudioEncoder.isConfigSupported` for `'opus'`.
  - `videoSeek.ts`: `createHiddenVideoElement` (mounts a composited 1×1 hidden `<video>` into `document.body` before setting `src` and revokes/removes on `cleanup()`), `primeVideoForDecode` (`play()`/`pause()` priming for mobile decoders), `waitForPresentedFrame`, `inspectVideoFile`, Safari/Firefox-safe `ensureVideoReadyForSeek` / `seekVideo`, and metadata audio hint probing.
  - `videoFrameCapture.ts`: `createVideoFrameCapturer` self-probing multi-backend frame capture (`'2d'` fast path -> WebGL `texImage2D` bypass -> `'image-bitmap'` -> `'video-frame'`) for mobile GeckoView/Firefox Android compatibility, with multi-checkpoint probing (`{0, mid, last}`), `HARDWARE_READBACK_BLOCKED_MESSAGE` when all frames are unreadable/transparent, and `WEBGL_lose_context` cleanup on `dispose()`.
  - `audioEncoder.ts`: `sliceAndResampleTo48kHz` slices `[startMs, endMs]` first and uses 48 kHz `OfflineAudioContext` (`AbortSignal`-aware) whenever resampling or 5.1+ surround-to-stereo downmix is needed.
  - `webmPipeline.ts`: WebCodecs `VideoEncoder` (`VP8`/`VP9` auto-fallback) + interleaved Opus chunks, tracking unified ETA via `:shared` `ConversionEtaEstimator` (`beginEtaTracker`/`updateEta`/`disposeEtaTracker`) across `0..85%` before muxing (`85..100%`, `estimatedRemainingMs: null`).
  - `videoExtractor.ts`: slim conversion orchestrator (`convertVideoInBrowser`, `canvasToWebpBytes`, `getTransferableRgbaBuffer`).
  - `shareTarget.ts`: consumes `?shared=1` video blobs from Cache Storage (`cliploop-share-target-v1`), draining `response.blob()` before `cache.delete()`.
- **Modular UI & Native `<dialog>` Modals (`web/src/ui/`):**
  - `appController.ts` (exports `MIN_CLIP_MS`), `formatters.ts`, `dom.ts` (`ViewHandle`, shared DOM helpers), `renderApp.ts` (slim shell orchestrator), and `views/{homeView,loadingView,editorView,convertingView,resultView,licensesView,dialogs}.ts`.
  - Production views **must** hold typed direct element references — **never** use `querySelector('[data-testid=...]')` in `web/src/ui/`.
  - Matches Android defaults (`480p` GIF, `720p` WebP, `1080p` WebM), playback performance warning thresholds, live output estimation, ETA display, and Home -> Editor -> Converting -> Result stages.
  - Uses native `<dialog>` (`showModal()`/`close()`, `Escape` `cancel` + `'close'` sync, focus restoration) without tearing down open dialogs during progress ticks or async license loads.
  - Guard against stale `AbortError` races (`activeAbortController !== abortController` first), preserve Editor state if "Change Video" fails, and display `WORKBOX-MIT.txt` in the Open Source Licenses view.

## Native Play Store Manifest API & Service Worker (`web/vite.config.ts`, `web/src/sw.ts`)

- **No Custom Play Store Promo UI:** Never render a custom "Get it on Google Play" banner or button inside the PWA. Use the standard Web App Manifest API instead:
  - `prefer_related_applications: true`
  - `related_applications: [{ platform: 'play', url: 'https://play.google.com/store/apps/details?id=dev.mowery.cliploop', id: 'dev.mowery.cliploop' }]`
  - Optional future enhancement for `navigator.getInstalledRelatedApps()`: host `.well-known/assetlinks.json` at the origin root (`https://mowery.dev/.well-known/assetlinks.json`), outside this project subpath.
- **Offline Caching, `POST ./share-target` & Safe Updates (`vite-plugin-pwa` `injectManifest`):**
  - `base: './'`, `start_url: './'`, `scope: './'`, `strategies: 'injectManifest'`, `srcDir: 'src'`, `filename: 'sw.ts'`, `registerType: 'prompt'` (prompts user with a Reload banner when a new SW waits — never during active conversions, avoiding broken lazy `encoderWorker-*.js` chunk loads).
  - `injectManifest.globPatterns: ['**/*.{html,js,css,wasm,svg,txt}']` precaches the full app shell with zero duplicate entries (`NavigationRoute` includes `denylist` for `/licenses/*.txt` and `manifest.webmanifest` so direct visits serve raw files).
  - `share_target` (`action: './share-target'`, `method: 'POST'`, `multipart/form-data`, `video/*`) is intercepted in `web/src/sw.ts` (stored in `cliploop-share-target-v1` Cache Storage -> `303` redirect to `./?shared=1` -> consumed by `shareTarget.ts`).
