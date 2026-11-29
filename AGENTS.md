# ClipLoop Agent & Developer Guide

**ClipLoop** (`dev.mowery.cliploop`) is a 100% offline, GPLv3-licensed Kotlin + Jetpack Compose Android app that converts video files into **Animated GIF**, **Animated WebP**, or **WebM** without ads, tracking, telemetry, or native media binaries.

## Non-Negotiable Invariants

1. **License & Attribution (`GPL-3.0-or-later`):**
   - Every `.kt` and `.sh`/`.py` source file must begin with `SPDX-License-Identifier: GPL-3.0-or-later`.
   - Do not add dependencies with GPLv3-incompatible licenses.
   - Whenever runtime dependencies change, update `OpenSourceCatalog` (`app/src/main/kotlin/dev/mowery/cliploop/model/OpenSourceLicense.kt`) and `THIRD_PARTY_LICENSES.md` so the in-app **Open Source Licenses** screen stays exact.
2. **Zero Tracking, Ads, or Network/Storage Permissions:**
   - Never add `INTERNET`, `READ_MEDIA_VIDEO`, `WRITE_EXTERNAL_STORAGE`, analytics, crash reporting, or ad SDKs.
   - Video picking uses Android Photo Picker (`PickVisualMedia`), Storage Access Framework (`OpenDocument`), Share Menu (`ACTION_SEND` `video/*`), and Open With (`ACTION_VIEW` / `ACTION_EDIT` `video/*`). Saving uses `MediaStore` (`IS_PENDING` on API 29+).
3. **16 KB Page-Size & Zero Custom Native Code:**
   - Do not bundle native C/C++/FFmpeg `.so` libraries. Use pure Kotlin (`GifEncoder`, `WebpAnimMuxer`) and Android OS media APIs (`MediaMetadataRetriever`, `MediaExtractor`, `MediaCodec`, `MediaMuxer`).
   - Only `libandroidx.graphics.path.so` (from AndroidX Compose, 16 KB aligned) is permitted in `app-release.aab`.
4. **Build Toolchain (AGP 9.x) & DevEx Quality Gates:**
   - `compileSdk = 36`, `targetSdk = 36`, `minSdk = 29`, JDK 21 (`jvmToolchain(17)`).
   - AGP 9 has built-in Kotlin support — **do NOT apply `org.jetbrains.kotlin.android`**. Use `org.jetbrains.kotlin.plugin.compose` and top-level `kotlin { ... }`.
   - **Formatting:** Spotless + `ktfmt` (`kotlinlangStyle()`) enforces Kotlin, Gradle `.kts`, XML, YAML, and config formatting (`./scripts/format.sh` / `./gradlew spotlessCheck`).
   - **Static Analysis:** Detekt 2 + `io.nlopez.compose.rules:detekt` (`config/detekt/detekt.yml`) runs via `./gradlew detekt`. Keep warnings at zero — fix root causes instead of suppressing rules.
   - **Android Lint:** Strict mode (`warningsAsErrors = true`, `abortOnError = true`) runs via `./gradlew lintDebug`.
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
  - `conversion/util/` — `GeometryUtils`, `YuvConverter`.
  - `conversion/android/` — `VideoMetadataExtractor`, `VideoFrameExtractor`, `WebmTranscoder`, `VideoConverter`.
  - `storage/` & `intent/` — `MediaStoreSaver`, `ShareHelper`, `ShareIntentParser`.
  - `ui/` — `ClipLoopApp`, `EditorSection`, `OpenSourceLicensesScreen`, `MainViewModel`, `MainUiState`, `theme/`.
- `config/detekt/detekt.yml` — Detekt + Compose rules configuration.
- `fastlane/metadata/android/en-US/` & `distribution/whatsnew/` — Play Store listing text, graphics, and release notes.
- `scripts/` — `format.sh`, `verify.sh`, `sync-play-listing.py`, `generate-keystore.sh`.
- `.github/workflows/` — `ci.yml`, `release.yml`, `pages.yml`.

## Verification & Testing Notes

- Format before committing and run full local verification:
  ```bash
  ./scripts/format.sh
  ./scripts/verify.sh
  ```
- Robolectric tests (`ClipLoopUiTest`, `ClipLoopAccessibilityTest`, `ShareIntentParserTest`, `MainViewModelTest`) must keep `@Config(sdk = [35])` until Robolectric supports SDK 36 shadow resources.
- Never commit `*.jks`, `keystore.properties`, or `*-service-account.json`.

## Installed Maintainer Skills (`.agents/skills/`)

- `cliploop-release` — Version bumping, changelog updates, `jj` push, and GitHub/Play Store releases.
- `cliploop-media-encoders` — GIF, Animated WebP, and WebM encoder invariants and validation.
- Official Android skills: `play-policy-insights`, `jetpack-compose-performance`, `adaptive`, `edge-to-edge`, `testing-setup`, `android-intent-security`, `r8-analyzer`, `anr-audit-and-fix`, `navigation-event`.
