import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.detekt)
}

kotlin {
    jvmToolchain(17)

    jvm()

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        outputModuleName.set("cliploop-shared")
        browser {
            testTask {
                useKarma {
                    useChromeHeadlessNoSandbox()
                }
            }
        }
        binaries.library()
        generateTypeScriptDefinitions()
    }

    sourceSets {
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
    parallel = true
}

tasks.named("detekt") {
    dependsOn(
        "detektCommonMainSourceSet",
        "detektJvmMainSourceSet",
        "detektWasmJsMainSourceSet",
        "detektCommonTestSourceSet",
        "detektJvmTestSourceSet",
        "detektWasmJsTestSourceSet",
        "detektMainJvm",
        "detektTestJvm",
    )
}
