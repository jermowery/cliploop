# ClipLoop Agent & Developer Guide

**ClipLoop** (`dev.mowery.cliploop`) is a 100% offline, GPLv3-licensed Kotlin + Jetpack Compose Android app that converts video files into **Animated GIF**, **Animated WebP**, or **WebM** without ads, tracking, telemetry, or native media binaries.

## Non-Negotiable Invariants

1. **License & Attribution (`GPL-3.0-or-later`):**
   - Every `.kt` and `.sh`/`.py` source file must begin with `SPDX-License-Identifier: GPL-3.0-or-later`.
   - Do not add dependencies with GPLv3-incompatible licenses.
   - Whenever runtime dependencies change, update `OpenSourceCatalog` (`app/src/main/kotlin/dev/mowery/cliploop/model/OpenSourceLicense.kt`) and `THIRD_PARTY_LICENSES.md` so the in-app **Open Source Licenses** screen stays exact.
2. **Zero Tracking, Ads, or Network/Storage Permissions:**
   - Never add `INTERNET`, `READ_MEDIA_VIDEO`, `WRITE_EXTERNAL_STORAGE`, analytics, crash reporting, or ad SDKs.
   - `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROCESSING`, and `FOREGROUND_SERVICE_DATA_SYNC` (API 34 fallback) are declared solely to keep user-initiated local conversions running across app switches. Call framework `Service.startForeground(id, notification, foregroundServiceType)` directly (native since `minSdk = 29`) — **do NOT** use `androidx.core`'s `ServiceCompat.startForeground` (`1.18.0` masks with `0x40000FFF`, stripping `FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING` (`0x2000`) to `0` and crashing Android 15/16).
   - `POST_NOTIFICATIONS` (Android 13+) must **never** be requested on app launch; only expose it via the explicit optional button on the Converting screen.
   - Video picking uses Android Photo Picker (`PickVisualMedia`), Storage Access Framework (`OpenDocument`), Share Menu (`ACTION_SEND` `video/*`), and Open With (`ACTION_VIEW` / `ACTION_EDIT` `video/*`). Saving uses `MediaStore` (`IS_PENDING` on API 29+).
3. **16 KB Page-Size & Zero Custom Native Code:**
   - Do not bundle native C/C++/FFmpeg `.so` libraries. Use pure Kotlin (`GifEncoder`, `WebpAnimMuxer`) and Android OS media APIs (`MediaMetadataRetriever`, `MediaExtractor`, `MediaCodec`, `MediaMuxer`).
   - Only `libandroidx.graphics.path.so` (from AndroidX Compose, 16 KB aligned) is permitted in `app-release.aab`.
4. **Build Toolchain (AGP 9.x) & DevEx Quality Gates:**
   - `compileSdk = 36`, `targetSdk = 36`, `minSdk = 29`, JDK 21 (`jvmToolchain(17)`).
   - AGP 9 has built-in Kotlin support — **do NOT apply `org.jetbrains.kotlin.android`**. Use `org.jetbrains.kotlin.plugin.compose` and top-level `kotlin { ... }`.
   - **Formatting:** Spotless + `ktfmt` (`kotlinlangStyle()`) enforces Kotlin, Gradle `.kts`, XML, YAML, and config formatting (`./scripts/format.sh` / `./gradlew spotlessCheck`).
   - **Static Analysis:** Detekt 2 + `io.nlopez.compose.rules:detekt` (`config/detekt/detekt.yml`) runs via `./gradlew detekt`. Keep warnings at zero — fix root causes instead of suppressing rules.
   - **Android Lint & UI Strings:** Strict mode (`warningsAsErrors = true`, `abortOnError = true`) runs via `./gradlew lintDebug`. All user-facing text lives in `app/src/main/res/values/strings.xml` and `UiText`, guarded by `scripts/check-hardcoded-strings.py`.
5. **Version Control (`jj`):**
   - Colocated Jujutsu + Git repository. Always mutate with `jj --no-pager` (e.g., `jj --no-pager commit -m "..."`, `jj --no-pager bookmark set main -r @-`, `jj --no-pager git push --bookmark main`). Keep `git` read-only (except tagging if needed).
6. **Accessibility:**
   - Keep `SwitchRow` merged as a single `Role.Switch` toggleable (`48dp+` touch target), keep section `heading()` and `LiveRegionMode` semantics, provide spoken `contentDescription`s and `±0.5s` discrete trim controls, and avoid fixed `height(...)` on text buttons.

## Architecture Map

- `app/src/main/kotlin/dev/mowery/cliploop/`
  - `MainActivity.kt` — Edge-to-edge Activity, `PickVisualMedia`, `OpenDocument`, `ACTION_SEND`/`ACTION_VIEW`/`ACTION_EDIT` handling.
  - `model/` — `OutputFormat`, `ConversionSettings`, `VideoMetadata`, `ConversionProgress`, `ConversionResult`, `OpenSourceLicense`.
  - `conversion/gif/` — `MedianCutQuantizer`, `LzwEncoder`, `GifEncoder`.
  - `conversion/webp/` — `WebpAnimMuxer` (RFC 9649).
  - `conversion/util/` — `GeometryUtils`, `YuvConverter`, `OutputSizeEstimator`, `ConversionEtaEstimator`, `FrameSamplingPlanner`.
  - `conversion/android/` — `VideoMetadataExtractor`, `VideoFrameExtractor`, `SurfaceFrameRenderer`, `WebmTranscoder`, `VideoConverter`, `ConversionSessionHost`, `ConversionForegroundService`, `StageErrorHandling`.
  - `storage/` & `intent/` — `MediaStoreSaver`, `ShareHelper`, `ShareIntentParser`.
  - `ui/` — `ClipLoopApp`, `HomeSection`, `EditorSection`, `ConvertingSection`, `ResultSection`, `ClipLoopDialogs`, `ClipLoopFormatting`, `OpenSourceLicensesScreen`, `MainViewModel`, `MainUiState`, `UiText`, `theme/`.
- `config/detekt/detekt.yml` — Detekt + Compose rules configuration.
- `fastlane/metadata/android/en-US/` & `distribution/whatsnew/` — Play Store listing text, graphics, and release notes.
- `scripts/` — `format.sh`, `verify.sh`, `check-hardcoded-strings.py`, `sync-play-listing.py`, `generate-keystore.sh`.
- `.github/workflows/` — `ci.yml`, `release.yml`, `pages.yml`.

## Verification & Testing Notes

- Format before committing and run full local verification:
  ```bash
  ./scripts/format.sh
  ./scripts/verify.sh
  ```
- Robolectric tests (`ClipLoopUiTest`, `ClipLoopAccessibilityTest`, `ShareIntentParserTest`, `MainViewModelTest`, `ConversionForegroundServiceTest`) must keep `@Config(sdk = [35])` (or `[34]`/`[35]`) until Robolectric supports SDK 36 shadow resources. `FrameSamplingPlannerTest` covers pure JVM sample scheduling.
- `ConversionPipelineE2ETest` + `TestVideoGenerator` (`app/src/androidTest/`) exercise real hardware `MediaCodec` + EGL `SurfaceFrameRenderer` decoding (sparse GOP + 90° rotation) and `ConversionForegroundService` end-to-end on a device or emulator (`./gradlew connectedDebugAndroidTest`), and run automatically on API 35 in GitHub Actions `CI` (`instrumented-e2e`).
- Never commit `*.jks`, `keystore.properties`, or `*-service-account.json`.

## Installed Maintainer Skills (`.agents/skills/`)

- `cliploop-release` — Version bumping, changelog updates, `jj` push, and GitHub/Play Store releases.
- `cliploop-media-encoders` — GIF, Animated WebP, and WebM encoder invariants and validation.
- Official Android skills: `play-policy-insights`, `jetpack-compose-performance`, `adaptive`, `edge-to-edge`, `testing-setup`, `android-intent-security`, `r8-analyzer`, `anr-audit-and-fix`, `navigation-event`.
