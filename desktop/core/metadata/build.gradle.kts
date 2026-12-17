import chimahon.build.mihonDir

// ComicInfo/Tachiyomi metadata models read directly from mihonDir().
plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    jvm("desktop")
    sourceSets {
        val commonMain by getting {
            kotlin.setSrcDirs(listOf(mihonDir().resolve("core-metadata/src/main/java")))
            dependencies {
                api(projects.sourceApi)
                implementation(kotlinx.bundles.serialization)
            }
        }
    }
}
