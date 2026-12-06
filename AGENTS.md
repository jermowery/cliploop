# ClipLoop Agent & Developer Guide

**ClipLoop** (`dev.mowery.cliploop`) is a 100% offline, GPLv3-licensed **Android app** (Kotlin + Jetpack Compose) and **Offline Web PWA** (`https://mowery.dev/cliploop/app/`, Vite + strict TypeScript + Kotlin/Wasm) backed by a shared Kotlin Multiplatform core (`:shared`, targeting `jvm` + `wasmJs`) that converts video files into **Animated GIF**, **Animated WebP**, or **WebM** without ads, tracking, telemetry, or custom native media binaries.

## Non-Negotiable Invariants

1. **License & Attribution (`GPL-3.0-or-later`):**
   - Every `.kt`, `.ts` (excluding `.d.ts`), `.sh`, and `.py` source file (plus `scripts/hooks/*`) must begin with `SPDX-License-Identifier: GPL-3.0-or-later`.
   - Do not add dependencies with GPLv3-incompatible licenses.
   - Whenever runtime dependencies change, update `OpenSourceCatalog` (`app/src/main/kotlin/dev/mowery/cliploop/model/OpenSourceLicense.kt`), the Web About/Licenses view, and `THIRD_PARTY_LICENSES.md` so attributions stay exact.
2. **Zero Tracking, Ads, Cookies, or Network/Storage Permissions:**
   - Never add `INTERNET`, `READ_MEDIA_VIDEO`, `WRITE_EXTERNAL_STORAGE`, cookies, analytics, crash reporting, or ad SDKs on either Android or Web.
   - **Android Foreground Service:** `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROCESSING`, and `FOREGROUND_SERVICE_DATA_SYNC` (API 34 fallback) are declared solely to keep user-initiated local conversions running across app switches. Call framework `Service.startForeground(id, notification, foregroundServiceType)` directly (native since `minSdk = 29`) — **do NOT** use `androidx.core`'s `ServiceCompat.startForeground` (`1.18.0` masks with `0x40000FFF`, stripping `FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING` (`0x2000`) to `0` and crashing Android 15/16).
   - `POST_NOTIFICATIONS` (Android 13+) must **never** be requested on app launch; only expose it via the explicit optional button on the Converting screen.
   - Video picking on Android uses Photo Picker (`PickVisualMedia`), Storage Access Framework (`OpenDocument`), Share Menu (`ACTION_SEND` `video/*`), and Open With (`ACTION_VIEW` / `ACTION_EDIT` `video/*`). Saving uses `MediaStore` (`IS_PENDING` on API 29+).
3. **16 KB Page-Size & Zero Custom Native Code:**
   - Do not bundle native C/C++/FFmpeg `.so` or Wasm libraries. Use pure Kotlin in `:shared` (`GifEncoder`, `WebpAnimMuxer`, `WebmMuxer`) alongside Android OS media APIs (`MediaMetadataRetriever`, `MediaExtractor`, `MediaCodec`, `MediaMuxer`) on Android and browser APIs (`<video>`, Canvas, WebCodecs) on Web.
   - Only `libandroidx.graphics.path.so` (from AndroidX Compose, 16 KB aligned) is permitted in `app-release.aab`.
   - `:shared` must remain pure KMP (`jvm` + `wasmJs`) with **no Android plugin** and zero third-party runtime dependencies.
4. **DRY Production Code / DAMP Tests:**
   - Keep production logic DRY: pure-Kotlin encoders, geometry, sampling, ETA estimation, and output size estimation live once in `:shared` and are reused by `:app` and `web/`.
   - Keep unit and E2E tests DAMP (explicit, self-contained, descriptive, free of branching or hidden shared test harnesses).
5. **Static Offline Web PWA & Native Play Store Manifest Invariants:**
   - **Zero `SharedArrayBuffer` / COOP-COEP requirements:** WasmGC runs single-threaded inside a Web Worker (`web/src/worker/`) so the built bundle deploys cleanly to static hosting (GitHub Pages at `/cliploop/app/`).
   - **Zero runtime JS UI frameworks:** Keep `web/` vanilla TypeScript + CSS (`dependencies` minimal/empty) with Bun-first dev tooling (`oxlint`, `oxfmt`, `stylelint`, `tsc --noEmit`, `bun test`, Playwright).
   - **Native Play Store Install Link:** Do **not** build custom Play Store promo buttons or banners inside the Web PWA. Declare `prefer_related_applications: true` and `related_applications` (`platform: "play"`, `id: "dev.mowery.cliploop"`) in the Web App Manifest (`web/vite.config.ts`). (If `navigator.getInstalledRelatedApps()` is ever added later, `.well-known/assetlinks.json` must be hosted at the origin root `https://mowery.dev/.well-known/assetlinks.json`.)
6. **Build Toolchain (AGP 9.x + KMP + Bun) & DevEx Quality Gates:**
   - Android: `compileSdk = 36`, `targetSdk = 36`, `minSdk = 29`, JDK 21 (`jvmToolchain(17)`). AGP 9 has built-in Kotlin support — **do NOT apply `org.jetbrains.kotlin.android`** in `:app`.
   - `settings.gradle.kts` uses `RepositoriesMode.PREFER_PROJECT` (required by Kotlin/Wasm toolchains) and includes `:shared` and `:app`.
   - **Formatting:** Spotless + `ktfmt` (`kotlinlangStyle()`) enforces Kotlin (`app/src`, `shared/src`), Gradle `.kts`, XML, YAML, and config formatting; Oxfmt enforces `web/` formatting (`./scripts/format.sh`).
   - **Static Analysis:** Detekt 2 + `io.nlopez.compose.rules:detekt` (`config/detekt/detekt.yml`) runs across `:app` and `:shared` (`./gradlew detekt`; `:shared:detekt` also wires `detektTestJvm` and `detektWasmJsTestSourceSet`, while `:app:detekt` stays non-type-resolved). Keep warnings at zero — fix root causes instead of suppressing rules.
   - **Web Linting & Typecheck:** `oxlint --type-aware --deny-warnings` (`oxlint-tsgolint`), `stylelint`, and `tsc` across isolated project configs (`tsconfig.app.json`, `tsconfig.sw.json`, `src/worker/tsconfig.json`, `src/__tests__/tsconfig.json`, `tsconfig.node.json`) run via `cd web && bun run lint && bun run typecheck`.
   - **Android Lint & UI Strings:** Strict mode (`warningsAsErrors = true`, `abortOnError = true`) runs via `./gradlew lintDebug`. All user-facing Android text lives in `app/src/main/res/values/strings.xml` and `UiText`, guarded by `scripts/check-hardcoded-strings.py`.
7. **Version Control (`jj`):**
   - Colocated Jujutsu + Git repository. Always mutate with `jj --no-pager` (e.g., `jj --no-pager commit -m "..."`, `jj --no-pager bookmark set main -r @-`, `jj --no-pager git push --bookmark main`). Keep `git` read-only (except tagging if needed).
8. **Accessibility:**
   - Keep Android `SwitchRow` merged as a single `Role.Switch` toggleable (`48dp+` touch target), keep section `heading()` and `LiveRegionMode` semantics, provide spoken `contentDescription`s and `±0.5s` discrete trim controls, and avoid fixed `height(...)` on text buttons. Keep Web PWA controls keyboard-accessible with proper ARIA labels, live regions, and `44px+` touch targets.

## Architecture Map

- `shared/src/` (KMP module: `jvm` + `wasmJs`, zero third-party deps)
  - `commonMain/kotlin/dev/mowery/cliploop/`
    - `model/` — `OutputFormat`, `ConversionSettings` (consolidated `WebmCodec`), `VideoInfo` / `VideoDescriptor` (shared `orientedWidth`/`orientedHeight`), `ConversionProgress`.
    - `conversion/io/` — `ByteSink`, `ByteArraySink`.
    - `conversion/gif/` — `MedianCutQuantizer`, `LzwEncoder`, `GifEncoder` (including `rgbaToArgb`).
    - `conversion/webp/` — `WebpAnimMuxer` (RFC 9649).
    - `conversion/webm/` — `WebmMuxer` (pure-Kotlin EBML/Matroska WebM muxer with sorted A/V interleaving, finalized `Segment`/`Duration`/`SeekHead`, `OpusHead` pre-skip `CodecDelay`, and zero-copy `ByteArraySink.backingBuffer()` streaming in `finish()`/`buildClusters()`).
    - `conversion/util/` — `GeometryUtils` (including `computeWebpFrameDurationMs`), `FrameSamplingPlanner`, `ConversionEtaEstimator`, `OutputSizeEstimator`.
  - `jvmMain/kotlin/dev/mowery/cliploop/conversion/io/` — `JvmByteSink.kt` (`OutputStream.asByteSink()`).
  - `wasmJsMain/kotlin/dev/mowery/cliploop/wasm/` — `ClipLoopWasmApi.kt` (`@JsExport` facade compiled to `cliploop-shared.{mjs,wasm,d.mts}`) + `WasmBulkTransfer.kt` (chunked linear-memory TypedArray transfer).
  - `commonTest/`, `jvmTest/`, `wasmJsTest/` — pure-Kotlin & WasmJS DAMP tests (`GifEncoderTest`, `GifEncoderJvmTest`, `MedianCutQuantizerTest`, `LzwEncoderTest`, `WebpAnimMuxerTest`, `WebmMuxerTest`, `ByteSinkTest`, `GeometryUtilsTest`, `FrameSamplingPlannerTest`, `ConversionEtaEstimatorTest`, `OutputSizeEstimatorTest`, `ConversionSettingsTest`, `ClipLoopWasmApiTest`).
- `app/src/main/kotlin/dev/mowery/cliploop/`
  - `MainActivity.kt` — Edge-to-edge Activity, `PickVisualMedia`, `OpenDocument`, `ACTION_SEND`/`ACTION_VIEW`/`ACTION_EDIT` handling.
  - `model/` — `VideoMetadata` (implements `VideoDescriptor` directly), `ConversionResult`, `OpenSourceLicense`.
  - `conversion/util/` — `YuvConverter`.
  - `conversion/android/` — `VideoMetadataExtractor`, `VideoFrameExtractor`, `SurfaceFrameRenderer`, `WebmTranscoder`, `VideoConverter`, `ConversionSessionHost`, `ConversionForegroundService`, `StageErrorHandling`.
  - `storage/` & `intent/` — `MediaStoreSaver`, `ShareHelper`, `ShareIntentParser`.
  - `ui/` — `ClipLoopApp`, `HomeSection`, `EditorSection`, `ConvertingSection`, `ResultSection`, `ClipLoopDialogs`, `ClipLoopFormatting`, `OpenSourceLicensesScreen`, `MainViewModel`, `MainUiState`, `UiText`, `theme/`.
- `web/` (Static Offline Web PWA; Vite + strict TypeScript + Bun)
  - `src/sw.ts` — `injectManifest` Workbox Service Worker (`registerType: 'prompt'`, `NavigationRoute` denylist for `/licenses/*.txt` and `manifest.webmanifest`, offline `POST ./share-target` Cache Storage handoff).
  - `src/wasm/` — `@cliploop/shared` WasmGC loader & `ClipLoopCore` bridge (`wasmBridge.ts`).
  - `src/media/` — Browser capability probes (`capabilities.ts`), `shareTarget.ts` (`?shared=1` pickup), `videoSeek.ts` (`createHiddenVideoElement`, `primeVideoForDecode`, `waitForPresentedFrame`, `inspectVideoFile`, seeking/thumbnail), `videoFrameCapture.ts` (self-probing `'2d'` -> WebGL `texImage2D` -> `'image-bitmap'` -> `'video-frame'` capture for mobile GeckoView/Firefox Android compatibility), `audioEncoder.ts` (slice-before-resample + 5.1+ stereo downmix via 48 kHz `OfflineAudioContext`), `webmPipeline.ts` (WebCodecs WebM + unified shared `ConversionEtaEstimator`), and `videoExtractor.ts` (slim conversion orchestrator).
  - `src/worker/` — Dedicated ES-module Web Worker (`encoderWorker.ts` with FIFO promise-serialized `messageQueue`), `workerProtocol.ts`, and main-thread client (`encoderClient.ts`) with bounded 2-frame backpressure and immediate `terminate()` on cancel.
  - `src/ui/` — Formatting (`formatters.ts`), controller state machine (`appController.ts`), shared DOM helpers (`dom.ts`), shell orchestrator (`renderApp.ts`), and typed modular views (`views/{homeView,loadingView,editorView,convertingView,resultView,licensesView,dialogs}.ts` using typed direct element refs — never `querySelector('[data-testid=...]')`).
  - `src/__tests__/` — Bun + Happy DOM + `@testing-library/dom` DAMP unit tests (`test-setup.ts`, `*.test.ts`).
  - `e2e/` — Playwright Chromium E2E tests against `vite preview --base /cliploop/app/` (synthetic videos, WebM audio, cancel dialog, offline `POST ./share-target` + `/licenses/*.txt`).
- `docs/` — GitHub Pages landing page (`index.html`), Privacy Policy (`privacy-policy.html`), screenshots, and `fgs-demo.mp4` (`pages.yml` verifies and stages `docs/` + `web/dist/` -> `build/pages/app/`).
- `config/detekt/detekt.yml` — Detekt + Compose rules configuration.
- `fastlane/metadata/android/en-US/` & `distribution/whatsnew/` — Play Store listing text, graphics, and release notes.
- `.vscode/` — `extensions.json`, `settings.json`, `tasks.json` (Kotlin/Gradle + Oxc/Bun/Stylelint/Playwright).
- `scripts/` — `format.sh`, `verify.sh`, `verify-web.sh`, `toolchain-env.sh`, `install-hooks.sh`, `hooks/pre-commit`, `check-spdx-headers.py`, `check-aab-compliance.py`, `check-hardcoded-strings.py`, `sync-play-listing.py`, `generate-keystore.sh`.
- `.github/workflows/` — `ci.yml`, `release.yml`, `pages.yml`.

## Verification & Testing Notes

- Install pre-commit hooks once after cloning: `./scripts/install-hooks.sh`
- Format before committing and run full local verification:
  ```bash
  ./scripts/format.sh
  ./scripts/verify.sh --e2e
  ```
  (Or run Web + `:shared` Wasm verification alone via `./scripts/verify-web.sh --e2e`.)
- Robolectric tests (`ClipLoopUiTest`, `ClipLoopAccessibilityTest`, `ShareIntentParserTest`, `MainViewModelTest`, `ConversionForegroundServiceTest`) must keep `@Config(sdk = [35])` (or `[34]`/`[35]`) until Robolectric supports SDK 36 shadow resources. `:shared:jvmTest` covers all pure-Kotlin encoders/muxers/planners, and `:shared:wasmJsBrowserTest` tests the compiled Wasm target in a browser.
- `ConversionPipelineE2ETest` + `TestVideoGenerator` (`app/src/androidTest/`) exercise real hardware `MediaCodec` + EGL `SurfaceFrameRenderer` decoding (sparse GOP + 90° rotation) and `ConversionForegroundService` end-to-end on a device or emulator (`./gradlew connectedDebugAndroidTest`), and run automatically on API 35 in GitHub Actions `CI` (`instrumented-e2e`).
- Web unit tests (`cd web && bun test`) run under Happy DOM; Playwright E2E (`cd web && bun run test:e2e`) runs against `vite preview` in `web-test-and-e2e`.
- Never commit `*.jks`, `keystore.properties`, or `*-service-account.json`.

## Installed Maintainer Skills (`.agents/skills/`)

- `cliploop-release` — Version bumping, changelog updates, `jj` push, and GitHub/Play Store releases.
- `cliploop-media-encoders` — `:shared` GIF, Animated WebP, WebM muxer, and Android/Web media pipeline invariants.
- `cliploop-web-pwa` — Static Offline Web PWA architecture, `@JsExport` WasmGC worker lifecycle, capability detection, manifest Play Store API, and Workbox caching.
- `web-typescript-devex` — Strict TypeScript, Oxlint/Oxfmt/Stylelint, and Bun + Happy DOM DAMP unit testing.
- `playwright-pwa-e2e` — Playwright Chromium E2E patterns against `vite preview`, synthetic videos, downloads, and offline Service Worker checks.
- Official Android skills: `play-policy-insights`, `jetpack-compose-performance`, `adaptive`, `edge-to-edge`, `testing-setup`, `android-intent-security`, `r8-analyzer`, `anr-audit-and-fix`, `navigation-event`.
