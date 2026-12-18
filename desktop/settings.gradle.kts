pluginManagement {
    buildscript {
        repositories {
            google()
            mavenCentral()
            maven("https://storage.googleapis.com/r8-releases/raw") {
                content { includeModule("com.android.tools", "r8") }
            }
        }
        dependencies {
            // Kotlin 2.4 requires D8/R8 9.1.29 or newer.
            classpath("com.android.tools:r8:9.1.29")
        }
    }
    resolutionStrategy {
        eachPlugin {
            val regex = "com.android.(library|application)".toRegex()
            if (regex matches requested.id.id) {
                useModule("com.android.tools.build:gradle:${requested.version}")
            }
        }
    }
    repositories {
        gradlePluginPortal()
        google()
        mavenCentral()
        maven(url = "https://www.jitpack.io")
    }
}

dependencyResolutionManagement {
    versionCatalogs {
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
        create("kotlinx") {
            from(files("../gradle/kotlinx.versions.toml"))
        }
        create("androidx") {
            from(files("../gradle/androidx.versions.toml"))
        }
        create("candroidx") {
            from(files("../gradle/compose.versions.toml"))
        }
        create("sylibs") {
            from(files("../gradle/sy.versions.toml"))
        }
        create("desktopLibs") {
            from(files("gradle/desktop.versions.toml"))
        }
    }
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
        google()
        maven(url = "https://www.jitpack.io")
    }
}

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

rootProject.name = "Komikku"
include(":domain")
include(":source-api")
include(":core:common")
include(":core:archive")
include(":core:metadata")
include(":i18n")
include(":i18n-sy")
include(":i18n-ank")
include(":i18n-kmk")
include(":data")
include(":source-local")
// :appdesktop is a shared source directory consumed by :apprun via srcDir
// (not an independent Gradle module).
include(":apprun")
include(":desktopand")
include(":dex2jvm")


