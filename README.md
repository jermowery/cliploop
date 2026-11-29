# ClipLoop

**ClipLoop** (`dev.mowery.cliploop`) is a free, open-source, 100% offline Android app written in Kotlin and Jetpack Compose that converts video files into **Animated GIF**, **Animated WebP**, or **WebM** files.

Licensed under **GNU GPL v3.0 or later (`GPL-3.0-or-later`)**.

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

- **Three Output Formats (Pure Kotlin + Android Media APIs — No Custom Native Media Libraries):**
  - **Animated GIF:** Pure-Kotlin GIF89a encoder with Median Cut 256-color quantization, optional Floyd-Steinberg dithering, and `NETSCAPE2.0` looping.
  - **Animated WebP:** Uses Android's built-in WebP frame encoder muxed via a pure-Kotlin RFC 9649 `VP8X`/`ANIM`/`ANMF` RIFF muxer (supports both lossy and lossless WebP).
  - **WebM:** Uses Android `MediaCodec` (`VP8` or `VP9`) + `MediaMuxer` (`MUXER_OUTPUT_WEBM`) with optional Vorbis/Opus audio.
- **Two Easy Ways to Pick a Video:**
  - Select manually inside ClipLoop via **Photos & Videos** (Android Photo Picker) or **Browse Files** (Storage Access Framework).
  - Send a video directly from Gallery, Files, or any app using the **Android Share Menu** (`ACTION_SEND` for `video/*`).
- **Editing Controls:** Trim start/end range, scale resolution (`Original`, `1080p`, `720p`, `480p`, `360p`), adjust frame rate & quality, toggle looping/dithering/codec/audio.
- **Privacy by Design:**
  - **Zero ads, zero analytics, zero tracking, zero telemetry.**
  - **Zero network or storage permissions** in `AndroidManifest.xml` — no `INTERNET`, no `READ_MEDIA_VIDEO`, no `WRITE_EXTERNAL_STORAGE` (only foreground service permissions to keep active encoding running across app switches, plus an optional `POST_NOTIFICATIONS` button shown only during encoding on Android 13+).
  - Verified 16 KB memory page-size and 64-bit Play Store compliance (no custom native binaries; AndroidX Compose's transitive `libandroidx.graphics.path.so` is 16 KB aligned and verified in CI).

## Building, Formatting & Testing Locally

Requires JDK 21 and Android SDK (API 36).

```bash
./scripts/format.sh   # Format Kotlin, Gradle, and config files (Spotless + ktfmt)
./scripts/verify.sh   # SPDX check, spotlessCheck, detekt (with Compose rules), tests, strict lint, APK/AAB & Play compliance
```

Direct Gradle task equivalent:

```bash
./gradlew spotlessCheck detekt testDebugUnitTest lintDebug assembleDebug bundleRelease
```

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

See [docs/PLAY_STORE_PUBLISHING.md](docs/PLAY_STORE_PUBLISHING.md) for the one-time Play Console setup and GitHub Secrets configuration. Once set up, tagging `vX.Y.Z` triggers `.github/workflows/release.yml` to test, build, sign, publish a GitHub Release, and upload the `.aab` + store metadata to Google Play automatically.

## License

ClipLoop is licensed under the **GNU General Public License v3.0 or later**. See [LICENSE](LICENSE) and [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md).
