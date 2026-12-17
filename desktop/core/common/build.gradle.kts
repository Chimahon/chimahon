import chimahon.build.desktopJarCompileOnly
import chimahon.build.desktopJarImpl
import chimahon.build.mihonDir

// Desktop build of core:common (sources read directly from mihonDir()).
plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    jvm("desktop")

    compilerOptions {
        freeCompilerArgs.addAll(
            "-jvm-target=17",
            "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi",
            "-opt-in=kotlinx.serialization.ExperimentalSerializationApi",
        )
    }

    sourceSets {
        val commonMain by getting {
            kotlin.setSrcDirs(listOf(
                "src/overlay/kotlin",
                mihonDir().resolve("core/common/src/main/java"),
                mihonDir().resolve("core/common/src/main/kotlin"),
            ))
            dependencies {
                implementation(kotlinx.coroutines.core)
                implementation(kotlinx.bundles.serialization)
                implementation(libs.jsoup)
            }
        }
        val desktopMain by getting {
            dependencies {
                implementation(projects.i18n)
                implementation(projects.i18nSy)
                compileOnly(project(":desktopand", configuration = "bridgeApiElements"))
                implementation(desktopLibs.injektApi)
                implementation(desktopLibs.injektCore)
                implementation(desktopLibs.okhttpJvm)
                implementation(libs.okio)
                desktopJarImpl(desktopLibs.androidxExifinterfaceExifinterface, "aar")
                desktopJarImpl(desktopLibs.comGithubYomihonImageDecoder, "aar")
                implementation(libs.natural.comparator)
                desktopJarImpl(desktopLibs.meZhanghaiAndroidLibarchiveLibrary, "aar")
                desktopJarImpl(desktopLibs.comSquareupLogcatLogcatAndroid, "aar")
                implementation(libs.okhttp.logging)
                implementation(libs.okhttp.brotli)
                implementation(libs.okhttp.dnsoverhttps)
                desktopJarImpl(desktopLibs.androidxPreferencePreference, "aar")
                desktopJarImpl(desktopLibs.androidxPreferencePreferenceKtx, "aar")
                desktopJarImpl(desktopLibs.ioGithubDokar3QuickjsKtAndroid, "aar")
                implementation(libs.rxjava)
                desktopJarImpl(desktopLibs.comGithubDiegopyl1209TorrentserverAniyomi, "aar")
                desktopJarImpl(desktopLibs.comGithubKomikkuAppUniFile, "aar")
                desktopJarImpl(desktopLibs.comElvishewXlog, "aar")
                desktopJarImpl(desktopLibs.androidxCoreCore, "aar")
                desktopJarImpl(desktopLibs.androidxCoreCoreKtx, "aar")
                implementation(androidx.annotation)
                implementation(libs.moko.core)
                implementation(desktopLibs.jspecify)
            }
        }
    }
}

