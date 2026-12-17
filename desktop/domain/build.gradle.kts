import chimahon.build.desktopJarCompileOnly
import chimahon.build.desktopJarImpl
import chimahon.build.mihonDir

// Desktop build of the shared domain module (sources read directly from mihonDir()).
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
        )
    }

    sourceSets {
        val commonMain by getting {
            kotlin.setSrcDirs(listOf(
                "src/overlay/kotlin",
                mihonDir().resolve("domain/src/main/java"),
            ))
            dependencies {
                implementation(kotlinx.coroutines.core)
                implementation(kotlinx.bundles.serialization)
                implementation(project.dependencies.platform(candroidx.bom))
                implementation(candroidx.runtime.annotation)
                desktopJarImpl(desktopLibs.comGithubKomikkuAppUniFile, "aar")
            }
        }
        val desktopMain by getting {
            dependencies {
                implementation(projects.sourceApi)
                implementation(projects.core.common)
                implementation(projects.i18n)
                implementation(projects.i18nSy)
                implementation(desktopLibs.injektApi)
                implementation(desktopLibs.injektCore)
                implementation(desktopLibs.okhttpJvm)
                // Android framework leaves live in :desktopand.
                compileOnly(project(":desktopand", configuration = "bridgeApiElements"))
                desktopJarImpl(desktopLibs.androidxCoreCore, "aar")
                desktopJarImpl(desktopLibs.androidxActivityActivity, "aar")
                desktopJarImpl(desktopLibs.androidxActivityActivityKtx, "aar")
                desktopJarImpl(desktopLibs.androidxCoreCoreKtx, "aar")
                implementation(desktopLibs.pagingCommon)
                implementation(kotlinx.immutables)
                desktopJarImpl(desktopLibs.androidxComposeRuntimeRuntimeAndroid, "aar")
                desktopJarImpl(desktopLibs.comSquareupLogcatLogcatAndroid, "aar")
                implementation(libs.moko.core)
            }
        }
    }
}
