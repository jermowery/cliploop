# Third-Party Licenses

ClipLoop is free software licensed under the **GNU General Public License v3.0 or later (`GPL-3.0-or-later`)** (`LICENSE`).

ClipLoop bundles no custom native C/C++ libraries or proprietary SDKs. On Android, video decoding and WebM encoding rely on the Android OS framework (`MediaMetadataRetriever`, `MediaExtractor`, `MediaCodec`, `MediaMuxer`), while Animated GIF quantization/LZW encoding, Animated WebP RIFF muxing, and WebM EBML/Matroska muxing (used by the Web PWA) are implemented in pure Kotlin within this repository (`:shared`). The only `.so` library included in Android release builds is AndroidX's Apache-2.0 `libandroidx.graphics.path.so`, pulled in transitively by Jetpack Compose.

The following open-source libraries are included in release builds (all licensed under the **Apache License 2.0**, which is compatible with GPLv3):

- **AndroidX & Jetpack Libraries** (`androidx.activity`, `androidx.annotation`, `androidx.arch.core`, `androidx.autofill`, `androidx.collection`, `androidx.core`, `androidx.emoji2`, `androidx.graphics`, `androidx.lifecycle`, `androidx.loader`, `androidx.localbroadcastmanager`, `androidx.navigationevent`, `androidx.print`, `androidx.profileinstaller`, `androidx.savedstate`, `androidx.startup`, `androidx.tracing`, `androidx.transition`, `androidx.versionedparcelable`, `androidx.window`) — Copyright The Android Open Source Project — Apache-2.0
- **Jetpack Compose & Material 3** (`androidx.compose.animation`, `androidx.compose.foundation`, `androidx.compose.material`, `androidx.compose.material3`, `androidx.compose.runtime`, `androidx.compose.ui`) — Copyright The Android Open Source Project — Apache-2.0
- **Kotlin Standard Library** (`org.jetbrains.kotlin:kotlin-stdlib`) — Copyright JetBrains s.r.o. and Kotlin Programming Language contributors — Apache-2.0
- **Kotlinx Coroutines** (`org.jetbrains.kotlinx:kotlinx-coroutines-core`, `org.jetbrains.kotlinx:kotlinx-coroutines-android`) — Copyright JetBrains s.r.o. — Apache-2.0
- **Kotlinx Serialization Core** (`org.jetbrains.kotlinx:kotlinx-serialization-core`) — Copyright JetBrains s.r.o. — Apache-2.0
- **JetBrains Java Annotations** (`org.jetbrains:annotations`) — Copyright JetBrains s.r.o. — Apache-2.0
- **Guava ListenableFuture** (`com.google.guava:listenablefuture`) — Copyright The Guava Authors — Apache-2.0
- **JSpecify Annotations** (`org.jspecify:jspecify`) — Copyright The JSpecify Authors — Apache-2.0

Test-only dependencies (not shipped in release builds):

- **JUnit 4** (`junit:junit`) — Eclipse Public License 1.0
- **Kotlin Test** (`org.jetbrains.kotlin:kotlin-test`) — Apache-2.0
- **Robolectric** (`org.robolectric:robolectric`) — MIT License
- **KotlinX Coroutines Test** (`org.jetbrains.kotlinx:kotlinx-coroutines-test`) — Apache-2.0
- **AndroidX Test / Espresso** (`androidx.test.*`) — Apache-2.0

## Web PWA Runtime & Build Tooling

The Offline Web PWA (`web/`) shares ClipLoop's pure-Kotlin encoders compiled to WebAssembly (WasmGC) with no custom native C/C++ libraries and no runtime JavaScript UI frameworks.

Runtime libraries included in the built Web PWA bundle (`web/dist/`):

- **Kotlin/Wasm Standard Library** (`org.jetbrains.kotlin:kotlin-stdlib-wasm-js` via `:shared` WasmGC output) — Copyright JetBrains s.r.o. and Kotlin Programming Language contributors — Apache-2.0
- **Workbox Service Worker Runtime** (`workbox-precaching@7.4.1`, `workbox-routing@7.4.1`, `workbox-window`) — Copyright Google LLC — MIT License (bundled verbatim in `web/public/licenses/WORKBOX-MIT.txt` and displayed in the Web PWA's Open Source Licenses modal)

Build, linting, and test tooling (dev-only, not shipped in the runtime bundle):

- **Vite** (`vite`) — MIT License
- **vite-plugin-pwa** (`vite-plugin-pwa`) — MIT License
- **TypeScript** (`typescript`) — Apache-2.0
- **Oxc (`oxlint`, `oxlint-tsgolint@7.0.2009`, `oxfmt`)** — MIT License
- **Stylelint & `stylelint-config-standard`** (`stylelint`, `stylelint-config-standard`) — MIT License
- **Happy DOM** (`happy-dom`, `@happy-dom/global-registrator`) — MIT License
- **Testing Library** (`@testing-library/dom`, `@testing-library/jest-dom`) — MIT License
- **Playwright** (`@playwright/test`) — Apache-2.0
- **Bun Type Definitions** (`@types/bun`) — MIT License
