import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

kotlin {
    // Same JVM target as the Android app, which consumes this module's jvm artifact.
    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        browser()
    }

    sourceSets {
        commonMain.dependencies {
            // api: the public types of the domain use kotlinx.datetime.LocalDate.
            api(libs.kotlinx.datetime)
            // JSON tree API (no compiler plugin needed) for the sync files; records carry JsonObject fields.
            api(libs.kotlinx.serialization.json)
        }
        wasmJsMain.dependencies {
            // Promise.await() for the WebCrypto calls.
            implementation(libs.kotlinx.coroutines.core)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}
