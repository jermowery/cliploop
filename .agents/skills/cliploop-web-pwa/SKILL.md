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
directly on static GitHub Pages (`./app/` under `docs/`).

## Architecture & Module Boundaries

- **`:shared` Kotlin/Wasm (`shared/src/wasmJsMain/kotlin/dev/mowery/cliploop/wasm/ClipLoopWasmApi.kt`):**
  - Compiled via `./gradlew :shared:wasmJsBrowserProductionLibraryDistribution` to `shared/build/dist/wasmJs/productionLibrary/cliploop-shared.{mjs,wasm,d.ts}`.
  - Aliased in `web/vite.config.ts` and `web/tsconfig.json` as `@cliploop/shared`.
  - Uses `@JsExport` with `Uint8Array`, `Int32Array`, `Float64Array`, and JSON strings (avoiding `kotlinx.serialization` runtime bloat).
- **Bridge (`web/src/wasm/wasmBridge.ts`):**
  - Exposes `ClipLoopCore` interface, `createWasmCoreFromExports(...)`, and memoized `loadWasmCore()` so UI/controller unit tests can inject fake implementations without loading Wasm.
- **Worker WasmGC Lifecycle (`web/src/worker/encoderWorker.ts`, `encoderClient.ts`):**
  - Vite bundles workers as ES modules (`worker: { format: 'es' }`); `EncoderWorkerClient` spawns `new Worker(new URL('./encoderWorker.ts', import.meta.url), { type: 'module' })`.
  - WasmGC encoding (`GifEncoder`, `WebpAnimMuxer`, `WebmMuxer`) runs single-threaded inside `encoderWorker.ts` (transferring `ArrayBuffer` frames/chunks with zero-copy `Transferable` lists) so the main thread stays responsive during conversion.
  - `cleanupActiveJob` disposes active session IDs (`disposeSession`) and ETA trackers (`disposeEtaTracker`) on cancellation, job restart, or completion.
- **Browser Capability Detection (`web/src/media/capabilities.ts`):**
  - `detectBrowserCapabilities()` probes:
    - WebP frame encoding: 1x1 `OffscreenCanvas` (or `<canvas>`) `convertToBlob({ type: 'image/webp', quality: 0.8 })`, explicitly checking `blob.type === 'image/webp'` (catches browsers that silently fall back to PNG).
    - WebCodecs video: `VideoEncoder.isConfigSupported` for `'vp8'` and `'vp09.00.10.08'`.
    - WebCodecs audio: `AudioEncoder.isConfigSupported` for `'opus'`.
  - GIF (`GifEncoder` over Canvas RGBA) works offline in all modern browsers even when WebP/WebCodecs are unavailable. WebM audio gracefully falls back to video-only with an `audioOmittedNotice` when audio encoding/decoding is unavailable.
- **UI & Defaults (`web/src/ui/`):**
  - Matches Android defaults (`480p` GIF, `720p` WebP, `1080p` WebM), playback performance warning thresholds, live output estimation, ETA display, and Home -> Editor -> Converting -> Result stages.

## Native Play Store Manifest API & Service Worker (`web/vite.config.ts`)

- **No Custom Play Store Promo UI:** Never render a custom "Get it on Google Play" banner or button inside the PWA. Use the standard Web App Manifest API instead:
  - `prefer_related_applications: true`
  - `related_applications: [{ platform: 'play', url: 'https://play.google.com/store/apps/details?id=dev.mowery.cliploop', id: 'dev.mowery.cliploop' }]`
  - Optional future enhancement for `navigator.getInstalledRelatedApps()`: host `.well-known/assetlinks.json` at the origin root (`https://mowery.dev/.well-known/assetlinks.json`), outside this project subpath.
- **Offline Caching & Paths (`vite-plugin-pwa`):**
  - `base: './'`, `start_url: './'`, `scope: './'`, `registerType: 'autoUpdate'` (relative paths work cleanly under `/cliploop/app/`).
  - Workbox `globPatterns: ['**/*.{html,js,css,wasm,png,svg,webmanifest,txt}']` precaches the full app shell including `cliploop-shared.wasm` (`maximumFileSizeToCacheInBytes: 10 * 1024 * 1024`).
  - Declares `share_target` (`POST`, `multipart/form-data`, `video/*`) for installed PWA share-sheet integration.
