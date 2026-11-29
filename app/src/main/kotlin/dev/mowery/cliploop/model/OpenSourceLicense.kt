// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.model

/** Supported open-source license texts bundled in ClipLoop. */
enum class LicenseType(
    val displayName: String,
    val spdxId: String,
) {
    GPL_3_0(
        displayName = "GNU General Public License v3.0",
        spdxId = "GPL-3.0-or-later",
    ),
    APACHE_2_0(
        displayName = "Apache License, Version 2.0",
        spdxId = "Apache-2.0",
    ),
}

/** Attribution metadata for an open-source library shipped in release builds. */
data class OpenSourceLibrary(
    val name: String,
    val coordinates: String,
    val copyrightHolder: String,
    val license: LicenseType,
    val url: String,
)

/**
 * Complete catalog of open-source software and third-party libraries included in ClipLoop's release
 * runtime classpath.
 */
object OpenSourceCatalog {

    val appEntry =
        OpenSourceLibrary(
            name = "ClipLoop",
            coordinates = "dev.mowery.cliploop",
            copyrightHolder = "Copyright (C) 2026 Jeremy Mowery",
            license = LicenseType.GPL_3_0,
            url = "https://github.com/jermowery/cliploop",
        )

    val thirdPartyLibraries: List<OpenSourceLibrary> =
        listOf(
            OpenSourceLibrary(
                name = "AndroidX & Jetpack Libraries",
                coordinates =
                    "androidx.activity, androidx.annotation, androidx.arch.core, androidx.autofill, androidx.collection, androidx.core, androidx.emoji2, androidx.graphics, androidx.lifecycle, androidx.loader, androidx.localbroadcastmanager, androidx.navigationevent, androidx.print, androidx.profileinstaller, androidx.savedstate, androidx.startup, androidx.tracing, androidx.transition, androidx.versionedparcelable, androidx.window",
                copyrightHolder = "Copyright The Android Open Source Project",
                license = LicenseType.APACHE_2_0,
                url = "https://developer.android.com/jetpack/androidx",
            ),
            OpenSourceLibrary(
                name = "Jetpack Compose & Material 3",
                coordinates =
                    "androidx.compose.animation, androidx.compose.foundation, androidx.compose.material, androidx.compose.material3, androidx.compose.runtime, androidx.compose.ui",
                copyrightHolder = "Copyright The Android Open Source Project",
                license = LicenseType.APACHE_2_0,
                url = "https://developer.android.com/compose",
            ),
            OpenSourceLibrary(
                name = "Kotlin Standard Library",
                coordinates = "org.jetbrains.kotlin:kotlin-stdlib",
                copyrightHolder =
                    "Copyright JetBrains s.r.o. and Kotlin Programming Language contributors",
                license = LicenseType.APACHE_2_0,
                url = "https://kotlinlang.org",
            ),
            OpenSourceLibrary(
                name = "Kotlinx Coroutines",
                coordinates =
                    "org.jetbrains.kotlinx:kotlinx-coroutines-core, org.jetbrains.kotlinx:kotlinx-coroutines-android",
                copyrightHolder = "Copyright JetBrains s.r.o.",
                license = LicenseType.APACHE_2_0,
                url = "https://github.com/Kotlin/kotlinx.coroutines",
            ),
            OpenSourceLibrary(
                name = "Kotlinx Serialization Core",
                coordinates = "org.jetbrains.kotlinx:kotlinx-serialization-core",
                copyrightHolder = "Copyright JetBrains s.r.o.",
                license = LicenseType.APACHE_2_0,
                url = "https://github.com/Kotlin/kotlinx.serialization",
            ),
            OpenSourceLibrary(
                name = "JetBrains Java Annotations",
                coordinates = "org.jetbrains:annotations",
                copyrightHolder = "Copyright JetBrains s.r.o.",
                license = LicenseType.APACHE_2_0,
                url = "https://github.com/JetBrains/java-annotations",
            ),
            OpenSourceLibrary(
                name = "Guava ListenableFuture",
                coordinates = "com.google.guava:listenablefuture",
                copyrightHolder = "Copyright The Guava Authors",
                license = LicenseType.APACHE_2_0,
                url = "https://github.com/google/guava",
            ),
            OpenSourceLibrary(
                name = "JSpecify Annotations",
                coordinates = "org.jspecify:jspecify",
                copyrightHolder = "Copyright The JSpecify Authors",
                license = LicenseType.APACHE_2_0,
                url = "https://jspecify.dev",
            ),
        )
}
