import chimahon.build.desktopJarCompileOnly
import chimahon.build.desktopJarImpl
import chimahon.build.mihonDir

// Desktop build of core:archive. Shared sources come directly from mihonDir();
// desktop CbzCrypto leaf lives in src/desktopMain.
plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    jvm("desktop")
    sourceSets {
        val desktopMain by getting {
            kotlin {
                setSrcDirs(listOf("src/desktopMain/kotlin"))
                srcDir(mihonDir().resolve("core/archive/src/main/kotlin")).exclude(
                    "mihon/core/archive/CbzCrypto.kt",
                )
            }
            dependencies {
                implementation(libs.jsoup)
                desktopJarImpl(desktopLibs.meZhanghaiAndroidLibarchiveLibrary, "aar")
                desktopJarImpl(desktopLibs.comGithubKomikkuAppUniFile, "aar")
                implementation(projects.core.common)
                implementation(desktopLibs.injektApi)
                implementation(desktopLibs.injektCore)
                implementation(kotlinx.coroutines.core)
                compileOnly(project(":desktopand", configuration = "bridgeApiElements"))
            }
        }
    }
}

