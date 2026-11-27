# Third-Party Licenses

ClipLoop is free software licensed under the **GNU General Public License v3.0 or later (GPL-3.0-or-later)** (`LICENSE`).

ClipLoop bundles no native C/C++ binaries or proprietary SDKs. All video decoding and WebM encoding rely on the Android OS framework (`MediaMetadataRetriever`, `MediaExtractor`, `MediaCodec`, `MediaMuxer`), while Animated GIF quantization/LZW encoding and Animated WebP RIFF muxing are implemented in pure Kotlin within this repository.

The following open-source libraries are linked via Gradle (all licensed under the Apache License 2.0, which is compatible with GPLv3):

- **Kotlin Standard Library & Coroutines** (`org.jetbrains.kotlin`, `org.jetbrains.kotlinx:kotlinx-coroutines-android`) — Apache-2.0
- **AndroidX Core KTX** (`androidx.core:core-ktx`) — Apache-2.0
- **AndroidX Activity Compose** (`androidx.activity:activity-compose`) — Apache-2.0
- **AndroidX Lifecycle** (`androidx.lifecycle:lifecycle-runtime-ktx`, `lifecycle-runtime-compose`, `lifecycle-viewmodel-compose`) — Apache-2.0
- **Jetpack Compose & Material 3** (`androidx.compose.*`) — Apache-2.0

Test-only dependencies (not shipped in release builds):

- **JUnit 4** (`junit:junit`) — Eclipse Public License 1.0
- **Robolectric** (`org.robolectric:robolectric`) — MIT License
- **KotlinX Coroutines Test** (`org.jetbrains.kotlinx:kotlinx-coroutines-test`) — Apache-2.0
- **AndroidX Test / Espresso** (`androidx.test.*`) — Apache-2.0
