plugins {
    id("mihon.library")
    kotlin("android")
}

android {
    namespace = "chimahon.local.ocr"
    ndkVersion = "29.0.14206865"

    defaultConfig {
        externalNativeBuild {
            cmake {
                cppFlags("-std=c++17")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildTypes {
        getByName("debug") {
            externalNativeBuild {
                cmake {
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
}

dependencies {
    implementation(project(":chimahon"))
    implementation(project(":presentation-core"))
    implementation(project(":domain"))

    implementation(platform(kotlinx.coroutines.bom))
    implementation(kotlinx.coroutines.core)

    implementation(compose.foundation)
    implementation(compose.material3.core)

    testImplementation(libs.bundles.test)
    testRuntimeOnly(libs.junit.platform.launcher)
}

val cleanNative = providers.gradleProperty("chimahon.cleanNative").orNull.toBoolean() ||
    providers.environmentVariable("CI").isPresent
tasks.matching { it.name.startsWith("externalNativeBuildClean") }.configureEach {
    enabled = cleanNative
}
