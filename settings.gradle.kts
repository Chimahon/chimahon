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
    if (providers.gradleProperty("chimahon.desktop").orNull == "true") {
        includeBuild("desktop/build-logic")
    }
}

dependencyResolutionManagement {
    versionCatalogs {
        create("kotlinx") {
            from(files("gradle/kotlinx.versions.toml"))
        }
        create("androidx") {
            from(files("gradle/androidx.versions.toml"))
        }
        create("compose") {
            from(files("gradle/compose.versions.toml"))
        }
        create("sylibs") {
            from(files("gradle/sy.versions.toml"))
        }
        if (providers.gradleProperty("chimahon.desktop").orNull == "true") {
            create("desktopLibs") {
                from(files("desktop/gradle/desktop.versions.toml"))
            }
        }
    }
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
        google()
        maven(url = "https://www.jitpack.io")
        if (providers.gradleProperty("chimahon.desktop").orNull == "true") {
            ivy(url = "https://github.com/Chimahon/aniyomi-mpv-lib/releases/download") {
                name = "mpvDesktopReleases"
                patternLayout {
                    artifact("[revision]/mpv-desktop-[classifier].[ext]")
                }
                metadataSources { artifact() }
                content { includeModule("io.github.chimahon", "mpv-desktop") }
            }
        }
    }
}

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

rootProject.name = "Komikku"
val desktopBuild = providers.gradleProperty("chimahon.desktop").orNull == "true"
if (desktopBuild) {
    include(
        ":desktop:app",
        ":desktop:android-shims",
        ":desktop:dex2jvm",
        ":desktop:bridges:core",
        ":desktop:bridges:data",
        ":desktop:bridges:i18n",
        ":desktop:bridges:i18n-sy",
        ":desktop:bridges:i18n-ank",
        ":desktop:bridges:i18n-kmk",
    )
} else {
    include(":chimahon")
    project(":chimahon").projectDir = file("chimahon")
    if (providers.gradleProperty("includeLocalDictionaryHarness").orNull == "true") {
        include(":dictionary-fidelity")
        project(":dictionary-fidelity").projectDir = file("tools/dictionary-harness/fidelity")
    }
    include(":app")
    include(":core-metadata")
    include(":core:archive")
    include(":core:common")
    include(":data")
    include(":domain")
    include(":i18n")
    // ANK -->
    include(":i18n-ank")
    // ANK <--
    // KMK -->
    include(":i18n-kmk")
    include(":flagkit")
    // KMK <--
    // SY -->
    include(":i18n-sy")
    // SY <--
    include(":macrobenchmark")
    include(":presentation-core")
    include(":presentation-widget")
    include(":source-api")


    include(":source-local")
    val hasLocalOcr = file("chimahon-local-ocr/build.gradle.kts").exists()
    if (hasLocalOcr) {
        include(":chimahon-local-ocr")
    }
}

val localProperties = java.util.Properties().apply {
    val f = file("local.properties")
    if (f.isFile) {
        f.inputStream().use(::load)
    }
}
val appBuildDirOverride = providers.gradleProperty("chimahon.appBuildDir").orNull
    ?: localProperties.getProperty("chimahon.appBuildDir")
appBuildDirOverride?.trim()?.takeIf(String::isNotEmpty)?.let { customDir ->
    gradle.beforeProject {
        if (path == ":app") {
            layout.buildDirectory.set(java.io.File(customDir))
        }
    }
}
val cachePush = (providers.gradleProperty("chimahon.cachePush").orNull
    ?: localProperties.getProperty("chimahon.cachePush"))
    ?.trim()
    ?.takeIf(String::isNotEmpty)
    ?.toBoolean()
    ?: true
buildCache {
    local {
        isPush = cachePush
    }
}
