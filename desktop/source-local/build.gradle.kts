import chimahon.build.desktopJarCompileOnly
import chimahon.build.desktopJarImpl
import chimahon.build.mihonDir

// Desktop build of source-local (sources read directly from mihonDir()).
plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    jvm("desktop")

    compilerOptions {
        freeCompilerArgs.addAll(
            "-jvm-target=17",
            "-Xexpect-actual-classes",
            "-opt-in=kotlinx.serialization.ExperimentalSerializationApi",
        )
    }

    sourceSets {
        val commonMain by getting {
            kotlin.setSrcDirs(listOf(mihonDir().resolve("source-local/src/commonMain/kotlin")))
            dependencies {
                implementation(projects.sourceApi)
                implementation(projects.i18n)
                implementation(projects.i18nSy)
                implementation(projects.core.common)
                desktopJarImpl(desktopLibs.comGithubKomikkuAppUniFile, "aar")
            }
        }
        val desktopMain by getting {
            kotlin.setSrcDirs(listOf(mihonDir().resolve("source-local/src/androidMain/kotlin")))
            dependencies {
                implementation(projects.core.archive)
                implementation(projects.core.metadata)
                implementation(projects.domain)
                implementation(kotlinx.bundles.serialization)
                implementation(kotlinx.coroutines.core)
                implementation(desktopLibs.injektApi)
                implementation(desktopLibs.injektCore)
                desktopJarImpl(desktopLibs.comSquareupLogcatLogcatAndroid, "aar")
                compileOnly(project(":desktopand", configuration = "bridgeApiElements"))
            }
        }
    }
}
