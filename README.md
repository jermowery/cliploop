# ClipLoop

**ClipLoop** (`dev.mowery.cliploop`) is a free, open-source, 100% offline **Android app** and **Offline Web PWA** ([mowery.dev/cliploop/app/](https://mowery.dev/cliploop/app/)) that converts video files into **Animated GIF**, **Animated WebP**, or **WebM** files.

Licensed under **GNU GPL v3.0 or later (`GPL-3.0-or-later`)**.

## Architecture at a Glance

ClipLoop shares its pure-Kotlin encoders, geometry math, frame sampling planner, ETA estimator, and output size estimator in a Kotlin Multiplatform module (`:shared`, targeting `jvm` + `wasmJs`) with zero third-party runtime dependencies:

- **Android (`:app`):** Kotlin + Jetpack Compose + Android OS media APIs (`MediaExtractor`, `MediaCodec`, `MediaMuxer`, `Bitmap`).
- **Offline Web PWA (`web/`):** Built with Vite + strict TypeScript + `:shared` compiled to **Kotlin/Wasm (WasmGC)** running single-threaded inside a dedicated Web Worker alongside built-in browser media APIs (`<video>`, Canvas, and WebCodecs) and an `injectManifest` Workbox Service Worker (`web/src/sw.ts` with offline `POST ./share-target` support). No `SharedArrayBuffer` or `COOP`/`COEP` headers are needed, so the app runs cleanly on static hosting like GitHub Pages.

## Screenshots

### Light Mode

| Home | Editor | Result |
| :---: | :---: | :---: |
| <img src="docs/screenshots/home-light.png" alt="ClipLoop Home screen in Light Mode" width="240" /> | <img src="docs/screenshots/editor-light.png" alt="ClipLoop Editor screen in Light Mode" width="240" /> | <img src="docs/screenshots/result-light.png" alt="ClipLoop Result screen in Light Mode" width="240" /> |

### Dark Mode

| Home | Editor | Result |
| :---: | :---: | :---: |
| <img src="docs/screenshots/home-dark.png" alt="ClipLoop Home screen in Dark Mode" width="240" /> | <img src="docs/screenshots/editor-dark.png" alt="ClipLoop Editor screen in Dark Mode" width="240" /> | <img src="docs/screenshots/result-dark.png" alt="ClipLoop Result screen in Dark Mode" width="240" /> |

## Features

- **Three Output Formats (Shared Pure-Kotlin Core + Platform Media APIs — No Custom Native Binaries):**
  - **Animated GIF:** Pure-Kotlin GIF89a encoder with Median Cut 256-color quantization, optional Floyd-Steinberg dithering, and `NETSCAPE2.0` looping.
  - **Animated WebP:** Platform WebP frame encoding (`Bitmap` on Android; `HTMLCanvasElement.toBlob('image/webp')` on Web) muxed via a pure-Kotlin RFC 9649 `VP8X`/`ANIM`/`ANMF` RIFF muxer (lossy and lossless on Android; lossy on Web).
  - **WebM:** `VP8` or `VP9` video with optional audio — encoded via Android `MediaCodec` + `MediaMuxer` on Android, or WebCodecs `VideoEncoder`/`AudioEncoder` + ClipLoop's pure-Kotlin EBML/Matroska `WebmMuxer` on Web.
- **Two Easy Ways to Pick a Video:**
  - **Android:** Pick inside ClipLoop via **Photos & Videos** (Android Photo Picker) or **Browse Files** (Storage Access Framework), share via the **Android Share Menu** (`ACTION_SEND` for `video/*`), or open directly via **Open With** (`ACTION_VIEW` / `ACTION_EDIT`).
  - **Web PWA:** Drag-and-drop or file picker in any modern browser, plus PWA `share_target` (`POST ./share-target` handled offline by the Service Worker) when installed.
- **Editing Controls:** Trim start/end range, scale resolution (`Original`, `1080p`, `720p`, `480p`, `360p`), adjust frame rate & quality, toggle looping/dithering/codec/audio, and see live output size & playback warnings.
- **Privacy by Design:**
  - **Zero ads, zero analytics, zero tracking, zero telemetry, zero cookies.**
  - **Android:** Zero network or storage permissions in `AndroidManifest.xml` — no `INTERNET`, no `READ_MEDIA_VIDEO`, no `WRITE_EXTERNAL_STORAGE` (only foreground service permissions to keep active encoding running across app switches, plus an optional `POST_NOTIFICATIONS` button shown only during encoding on Android 13+). Verified 16 KB memory page-size and 64-bit Play Store compliance (only AndroidX Compose's transitive 16 KB-aligned `libandroidx.graphics.path.so` is in release builds).
  - **Web PWA:** 100% client-side processing in browser memory and a Web Worker; a Workbox Service Worker caches only static assets so the app works offline at [mowery.dev/cliploop/app/](https://mowery.dev/cliploop/app/).

## Building, Formatting & Testing Locally

Prerequisites: **JDK 21**, **Android SDK (API 36)**, and **Bun 1.4+** (`bun`).

Install the repository's pre-commit hooks once after cloning:

```bash
./scripts/install-hooks.sh
```

Run formatting and verification across `:shared`, `:app`, and `web/`:

```bash
./scripts/format.sh            # Spotless (ktfmt) for Kotlin/Gradle + Oxfmt for web/
./scripts/verify.sh --e2e      # Full Android + :shared + Web + Playwright E2E verification gate
./scripts/verify-web.sh --e2e  # Build :shared Wasm, run Wasm browser tests, lint/typecheck/unit test web/, build PWA & run Playwright E2E
```

Direct Gradle / Bun equivalents:

```bash
./gradlew spotlessCheck detekt :shared:jvmTest testDebugUnitTest lintDebug assembleDebug bundleRelease
./gradlew :shared:wasmJsBrowserTest :shared:wasmJsBrowserProductionLibraryDistribution
cd web && bun install --frozen-lockfile && bun run format:check && bun run lint && bun run typecheck && bun test && bun run build && bun run test:e2e
```

## VS Code DevEx

- **Web:**
  - `web/` uses strict isolated TypeScript configs (`tsconfig.app.json`, `tsconfig.sw.json`, `src/worker/tsconfig.json`, `src/__tests__/tsconfig.json`, `tsconfig.node.json`), `oxlint --type-aware --deny-warnings` (`oxlint-tsgolint`), `oxfmt`, and `stylelint`.
  - Shared repository scripts under `scripts/` include `check-spdx-headers.py`, `check-aab-compliance.py`, `check-hardcoded-strings.py`, and `toolchain-env.sh`.
- Recommended workspace extensions in [`.vscode/extensions.json`](.vscode/extensions.json) include:

  - `jetbrains.kotlin-server` & `vscjava.vscode-gradle` (Kotlin / KMP / Android Gradle)
  - `oxc.oxc-vscode` (Oxlint + type-aware linting & Oxfmt formatting for `web/`)
  - `oven.bun-vscode` (Bun test runner & debugging)
  - `stylelint.vscode-stylelint` & `ms-playwright.playwright` (CSS linting & Playwright E2E)

Workspace tasks in [`.vscode/tasks.json`](.vscode/tasks.json) expose Gradle, Vite dev server, Oxfmt/Oxlint/Stylelint/`tsc`, Bun unit tests, and Playwright E2E commands directly in VS Code.

## Version Control (`jj`)

This repository is managed with [Jujutsu (`jj`)](https://jj-vcs.github.io/jj/) in colocated mode (`.jj` + `.git`).

```bash
jj status
jj log -n 10
jj commit -m "Describe change"
jj bookmark set main -r @-
jj git push --bookmark main
```

## Google Play Publishing & Automated Releases

See [docs/PLAY_STORE_PUBLISHING.md](docs/PLAY_STORE_PUBLISHING.md) for the one-time Play Console setup and GitHub Secrets configuration. Once set up, tagging `vX.Y.Z` triggers `.github/workflows/release.yml` to test, build, sign, publish a GitHub Release, and upload the `.aab` + store metadata to Google Play automatically. GitHub Pages automatically verifies and deploys `docs/` alongside `web/dist/` (staged at `/app/` -> `https://mowery.dev/cliploop/app/`) via `.github/workflows/pages.yml`.

## License

ClipLoop is licensed under the **GNU General Public License v3.0 or later**. See [LICENSE](LICENSE) and [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md).
