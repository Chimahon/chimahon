import chimahon.build.desktopJarCompileOnly
import chimahon.build.desktopJarImpl
import chimahon.build.mihonDir
import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi

// Desktop build of source-api (sources read directly from mihonDir()).
plugins {
    kotlin("multiplatform")
    kotlin("plugin.serialization")
    id("com.github.ben-manes.versions")
}

kotlin {
    jvm("desktop")

    sourceSets {
        val commonMain by getting {
            kotlin.setSrcDirs(listOf(
                mihonDir().resolve("source-api/src/commonMain/kotlin"),
                mihonDir().resolve("source-api/src/main/java"),
            ))
            dependencies {
                api(kotlinx.serialization.json)
                api(libs.rxjava)
                api(libs.jsoup)
                api(libs.nanohttpd)
                api(kotlinx.reflect)
                implementation(project.dependencies.platform(candroidx.bom))
                implementation(candroidx.runtime.annotation)
            }
        }
        val desktopMain by getting {
            dependencies {
                // Android framework leaves live in :desktopand.
                compileOnly(project(":desktopand", configuration = "bridgeApiElements"))
                implementation(projects.i18n)
                implementation(projects.i18nSy)
                implementation(desktopLibs.injektApi)
                implementation(desktopLibs.injektCore)
                implementation(projects.core.common)
                desktopJarImpl(desktopLibs.androidxComposeRuntimeRuntimeAndroid, "aar")
                implementation(kotlinx.coroutines.core)
                implementation(desktopLibs.okhttpJvm)
                implementation(libs.okio)
                implementation(libs.moko.core)
                desktopJarImpl(desktopLibs.comSquareupLogcatLogcatAndroid, "aar")
                implementation(desktopLibs.jspecify)
                desktopJarImpl(desktopLibs.androidxCoreCoreKtx, "aar")
                desktopJarImpl(desktopLibs.androidxCoreCore, "aar")
                desktopJarImpl(desktopLibs.androidxPreferencePreference, "aar")
                desktopJarImpl(desktopLibs.androidxPreferencePreferenceKtx, "aar")
            }
        }
    }

    @OptIn(ExperimentalKotlinGradlePluginApi::class)
    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
        freeCompilerArgs.add("-jvm-target=17")
    }
}

