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
  - WasmGC encoding (`GifEncoder`, `WebpAnimMuxer`, `WebmMuxer`) runs single-threaded inside `encoderWorker.ts` with bounded 2-frame `frame-ack` backpressure and zero-copy `Transferable` `ArrayBuffer` transfers so memory stays bounded and the main thread stays responsive.
  - `job.cancel()` calls `worker.terminate()` immediately to halt CPU work and resets the client for subsequent conversions; `cleanupActiveJob` disposes active session IDs (`disposeSession`) and ETA trackers (`disposeEtaTracker`) on completion or error.
- **Browser Capability Detection & Media (`web/src/media/capabilities.ts`, `videoExtractor.ts`, `shareTarget.ts`):**
  - `detectBrowserCapabilities()` probes WebP frame encoding via `HTMLCanvasElement.toBlob('image/webp', 0.8)` checking `blob.type === 'image/webp'` (same path `videoExtractor.ts` uses, catching Safari PNG fallback), `VideoEncoder.isConfigSupported` for `'vp8'` and resolution-aware `'vp09.*'`, and `AudioEncoder.isConfigSupported` for `'opus'`.
  - WebM extraction resamples audio with 48 kHz `OfflineAudioContext` (`AbortSignal`-aware), interleaves video + Opus chunks in ascending timestamp order, and auto-falls back from `VP8` to `VP9` when needed; GIF works offline in all modern browsers; WebP on Web uses lossy encoding only (no lossless WebP toggle).
- **UI & Native `<dialog>` Modals (`web/src/ui/renderApp.ts`, `appController.ts`, `formatters.ts`):**
  - Matches Android defaults (`480p` GIF, `720p` WebP, `1080p` WebM), playback performance warning thresholds, live output estimation, ETA display, and Home -> Editor -> Converting -> Result stages.
  - Uses native `<dialog>` (`showModal()`/`close()`, `Escape` `cancel` handling, focus restoration) without tearing down open dialogs during progress ticks or async license loads.
  - Guard against stale `AbortError` races (`activeAbortController !== abortController` first), preserve Editor state if "Change Video" fails, and display `WORKBOX-MIT.txt` in the Open Source Licenses view.

## Native Play Store Manifest API & Service Worker (`web/vite.config.ts`, `web/src/sw.ts`)

- **No Custom Play Store Promo UI:** Never render a custom "Get it on Google Play" banner or button inside the PWA. Use the standard Web App Manifest API instead:
  - `prefer_related_applications: true`
  - `related_applications: [{ platform: 'play', url: 'https://play.google.com/store/apps/details?id=dev.mowery.cliploop', id: 'dev.mowery.cliploop' }]`
  - Optional future enhancement for `navigator.getInstalledRelatedApps()`: host `.well-known/assetlinks.json` at the origin root (`https://mowery.dev/.well-known/assetlinks.json`), outside this project subpath.
- **Offline Caching, `POST ./share-target` & Safe Updates (`vite-plugin-pwa` `injectManifest`):**
  - `base: './'`, `start_url: './'`, `scope: './'`, `strategies: 'injectManifest'`, `srcDir: 'src'`, `filename: 'sw.ts'`, `registerType: 'prompt'` (prompts user with a Reload banner when a new SW waits — never during active conversions, avoiding broken lazy `encoderWorker-*.js` chunk loads).
  - `injectManifest.globPatterns: ['**/*.{html,js,css,wasm,svg,txt}']` precaches the full app shell with zero duplicate entries (`NavigationRoute` includes `denylist: [/\/licenses\/.*\.txt$/]` so direct visits to `./licenses/*.txt` serve raw license files).
  - `share_target` (`action: './share-target'`, `method: 'POST'`, `multipart/form-data`, `video/*`) is intercepted in `web/src/sw.ts` (stored in `cliploop-share-target-v1` Cache Storage -> `303` redirect to `./?shared=1` -> consumed by `shareTarget.ts`).
