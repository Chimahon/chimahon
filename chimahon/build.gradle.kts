import org.gradle.api.tasks.testing.logging.TestExceptionFormat

plugins {
    id("mihon.library")
    id("mihon.library.compose")
    kotlin("android")
    kotlin("plugin.serialization")
}

android {
    namespace = "mihon.chimahon"
    ndkVersion = "29.0.14206865"
    buildFeatures { buildConfig = true }

    defaultConfig {
        externalNativeBuild {
            cmake { targets += listOf("dictionary_core", "word_audio_jni") }
        }
        buildConfigField("boolean", "NATIVE_DICTIONARY_CORE", "true")
        consumerProguardFiles("consumer-rules.pro")

        ndk {
            abiFilters += listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }

    buildTypes {
        getByName("debug") {
            externalNativeBuild {
                cmake {
                    // Default is arm64-v8a. Local emulator runs can select another ABI with
                    // -Pchimahon.debugAbi=x86_64 without changing release ABI filters.
                    abiFilters(
                        *(providers.gradleProperty("chimahon.debugAbi").orNull ?: "arm64-v8a")
                            .split(",").map(String::trim).toTypedArray(),
                    )
                    val keepNativeDebugSymbols = providers.gradleProperty("chimahon.nativeDebugSymbols").orNull.toBoolean()
                    if (!keepNativeDebugSymbols) {
                        cFlags("-g0")
                        cppFlags("-g0")
                    }
                }
            }
        }
    }

    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }

    if (providers.gradleProperty("includeLocalDictionaryHarness").orNull == "true") {
        sourceSets.getByName("test").java.srcDir("../tools/dictionary-harness/tests/renderer/java")
    }
}

kotlin {
    compilerOptions {
        freeCompilerArgs.addAll(
            "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
            "-opt-in=androidx.compose.foundation.layout.ExperimentalLayoutApi",
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3ExpressiveApi",
            "-opt-in=androidx.compose.ui.ExperimentalComposeUiApi",
            "-opt-in=coil3.annotation.ExperimentalCoilApi",
            "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi",
        )
    }
}

dependencies {
    implementation(libs.okhttp.core)
    implementation(libs.image.decoder)
    implementation(androidx.corektx)
    implementation(platform(kotlinx.coroutines.bom))
    implementation(kotlinx.coroutines.core)
    implementation(kotlinx.serialization.protobuf)
    implementation(kotlinx.serialization.json)
    
    // Compose
    implementation(compose.activity)
    implementation(compose.foundation)
    implementation(compose.material3.core)
    implementation(compose.material.icons)
    implementation(compose.animation)
    implementation(compose.ui.util)
    implementation(compose.ui.tooling.preview)

    // ChimaReader
    implementation(platform(libs.coil.bom))
    implementation(libs.bundles.coil)
    implementation(libs.preferencektx)
    implementation(libs.compose.webview)
    implementation(libs.jsoup)
    implementation(libs.datastore.preferences)

    // Zoomable image viewer for novel illustrations
    implementation(libs.subsamplingscaleimageview) {
        exclude(module = "image-decoder")
    }

    // Dependency injection
    implementation(libs.injekt)
    
    // Mihon core
    implementation(projects.core.common)
    implementation(libs.unifile)

    testImplementation(libs.bundles.test)
    testImplementation(kotlinx.coroutines.test)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.withType<Test>().configureEach {
    // The opt-in Korean tests read these; without them as inputs a second run would be skipped as up to date.
    val why = providers.environmentVariable("KO_WHY")
    inputs.property("KO_WHY", why).optional(true)
    inputs.property("KO_PERF", providers.environmentVariable("KO_PERF")).optional(true)
    for (name in listOf("KO_CORPUS", "KO_DICT", "KO_PROBE", "KO_AUDIT")) {
        inputs.files(providers.environmentVariable(name).map(::listOf).orElse(emptyList())).withPropertyName(name)
    }
    testLogging {
        // A mistake in the Korean endings is explained by the exception's message.
        exceptionFormat = TestExceptionFormat.FULL
        showStandardStreams = why.isPresent
    }
}

val cleanNative = providers.gradleProperty("chimahon.cleanNative").orNull.toBoolean() ||
    providers.environmentVariable("CI").isPresent
tasks.matching { it.name.startsWith("externalNativeBuildClean") }.configureEach {
    enabled = cleanNative
}
