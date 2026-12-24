import chimahon.build.desktopJarImpl
import chimahon.build.mihonDir
import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi

// Merged desktop JVM bridge for core:common, core:archive, core:metadata,
// source-api, source-local, and domain (shared sources read directly from mihonDir()).
plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("chimahon.desktop.aar-bridge")
}

kotlin {
    jvm("desktop")

    @OptIn(ExperimentalKotlinGradlePluginApi::class)
    compilerOptions {
        freeCompilerArgs.addAll(
            "-jvm-target=17",
            "-Xexpect-actual-classes",
            "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi",
            "-opt-in=kotlinx.serialization.ExperimentalSerializationApi",
        )
    }

    sourceSets {
        val commonMain by getting {
            kotlin.setSrcDirs(
                listOf(
                    "src/overlay/kotlin",
                    mihonDir().resolve("core/common/src/main/java"),
                    mihonDir().resolve("core/common/src/main/kotlin"),
                    mihonDir().resolve("core-metadata/src/main/java"),
                    mihonDir().resolve("source-api/src/commonMain/kotlin"),
                    mihonDir().resolve("source-api/src/main/java"),
                    mihonDir().resolve("source-local/src/commonMain/kotlin"),
                    mihonDir().resolve("domain/src/main/java"),
                ),
            )
            dependencies {
                api(kotlinx.coroutines.core)
                api(kotlinx.bundles.serialization)
                api(libs.rxjava)
                api(libs.jsoup)
                api(libs.nanohttpd)
                api(kotlinx.reflect)
                implementation(project.dependencies.platform(compose.bom))
                implementation(compose.runtime.annotation)
                desktopJarImpl(desktopLibs.comGithubKomikkuAppUniFile, "aar")
            }
        }
        val desktopMain by getting {
            kotlin {
                setSrcDirs(
                    listOf(
                        "src/desktopMain/kotlin",
                        "src/desktopMain/java",
                        mihonDir().resolve("source-local/src/androidMain/kotlin"),
                    ),
                )
                srcDir(mihonDir().resolve("core/archive/src/main/kotlin")).exclude(
                    "mihon/core/archive/ArchiveInputStream.kt",
                    "mihon/core/archive/ArchiveReader.kt",
                    "mihon/core/archive/CbzCrypto.kt",
                    "mihon/core/archive/ZipWriter.kt",
                )
            }
            dependencies {
                implementation(project(":desktop:bridges:i18n"))
                implementation(project(":desktop:bridges:i18n-sy"))
                compileOnly(project(":desktop:android-shims", configuration = "bridgeApiElements"))

                implementation(desktopLibs.injektApi)
                implementation(desktopLibs.injektCore)
                implementation(desktopLibs.okhttpJvm)
                implementation(libs.okio)
                implementation(libs.natural.comparator)
                implementation(libs.okhttp.logging)
                implementation(libs.okhttp.brotli)
                implementation(libs.okhttp.dnsoverhttps)
                implementation(libs.quickjs.kt)
                implementation(androidx.annotation)
                implementation(libs.moko.core)
                implementation(desktopLibs.jspecify)
                implementation(desktopLibs.zip4j)
                implementation(desktopLibs.junrar)
                implementation(desktopLibs.commonsCompress)
                implementation(desktopLibs.xz)
                implementation(desktopLibs.pagingCommon)
                implementation(kotlinx.immutables)

                desktopJarImpl(desktopLibs.androidxExifinterfaceExifinterface, "aar")
                desktopJarImpl(desktopLibs.comGithubYomihonImageDecoder, "aar")
                desktopJarImpl(desktopLibs.comSquareupLogcatLogcatAndroid, "aar")
                desktopJarImpl(desktopLibs.androidxPreferencePreference, "aar")
                desktopJarImpl(desktopLibs.androidxPreferencePreferenceKtx, "aar")
                desktopJarImpl(desktopLibs.comGithubDiegopyl1209TorrentserverAniyomi, "aar")
                desktopJarImpl(desktopLibs.comElvishewXlog, "aar")
                desktopJarImpl(desktopLibs.androidxCoreCore, "aar")
                desktopJarImpl(desktopLibs.androidxCoreCoreKtx, "aar")
                desktopJarImpl(desktopLibs.androidxActivityActivity, "aar")
                desktopJarImpl(desktopLibs.androidxActivityActivityKtx, "aar")
                desktopJarImpl(desktopLibs.androidxComposeRuntimeRuntimeAndroid, "aar")
            }
        }
    }
}
