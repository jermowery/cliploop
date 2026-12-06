plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.detekt) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.spotless)
}

spotless {
    kotlin {
        target("app/src/**/*.kt", "shared/src/**/*.kt")
        targetExclude("**/build/**")
        ktfmt(libs.versions.ktfmt.get()).kotlinlangStyle()
    }

    kotlinGradle {
        target("*.gradle.kts", "app/*.gradle.kts", "shared/*.gradle.kts")
        targetExclude("**/build/**")
        ktfmt(libs.versions.ktfmt.get()).kotlinlangStyle()
    }

    format("misc") {
        target(
            ".gitignore",
            ".editorconfig",
            ".vscode/*.json",
            "config/**/*.yml",
            ".github/workflows/*.yml",
            "gradle/libs.versions.toml",
            "app/src/main/res/**/*.xml",
            "app/src/main/AndroidManifest.xml",
        )
        trimTrailingWhitespace()
        endWithNewline()
    }
}
