import chimahon.build.desktopJarCompileOnly
import chimahon.build.desktopJarImpl
import chimahon.build.mihonDir

// Desktop build of data (sources + SQLDelight schemas read directly from mihonDir()).
plugins {
    kotlin("multiplatform")
    kotlin("plugin.serialization")
    alias(libs.plugins.sqldelight)
}

sqldelight {
    databases {
        create("Database") {
            packageName.set("tachiyomi.data")
            dialect(libs.sqldelight.dialects.sql)
            schemaOutputDirectory.set(mihonDir().resolve("data/src/main/sqldelight"))
            srcDirs.from(mihonDir().resolve("data/src/main/sqldelight"))
        }
        create("AnimeDatabase") {
            packageName.set("tachiyomi.mi.data")
            dialect(libs.sqldelight.dialects.sql)
            schemaOutputDirectory.set(mihonDir().resolve("data/src/main/sqldelightanime"))
            srcDirs.from(mihonDir().resolve("data/src/main/sqldelightanime"))
        }
    }
}

kotlin {
    jvm("desktop")

    compilerOptions {
        optIn.add("kotlinx.serialization.ExperimentalSerializationApi")
        freeCompilerArgs.add("-jvm-target=17")
    }

    sourceSets {
        val commonMain by getting {
            kotlin.setSrcDirs(listOf(mihonDir().resolve("data/src/main/java")))
            dependencies {
                implementation(projects.sourceApi)
                implementation(projects.domain)
                implementation(projects.core.common)

                implementation(kotlinx.serialization.json)
                implementation(kotlinx.serialization.json.okio)
                implementation(kotlinx.serialization.protobuf)

                api("app.cash.sqldelight:runtime:2.2.1")
                api("app.cash.sqldelight:coroutines-extensions-jvm:2.2.1")
            }
        }
        val desktopMain by getting {
            dependencies {
                // Android framework leaves live in :desktopand.
                compileOnly(project(":desktopand", configuration = "bridgeApiElements"))
                // JDBC driver substitution for desktop (compile + runtime).
                implementation("app.cash.sqldelight:jdbc-driver:2.2.1")
                implementation(desktopLibs.sqliteJdbc)
                desktopJarImpl(desktopLibs.comGoogleAiEdgeLitertLitert, "aar")
                desktopJarImpl(desktopLibs.comGoogleAiEdgeLitertLitertApi, "aar")
                implementation(desktopLibs.okhttpJvm)
                implementation(libs.okio)
                implementation(desktopLibs.injektApi)
                implementation(desktopLibs.injektCore)
                desktopJarImpl(desktopLibs.comSquareupLogcatLogcatAndroid, "aar")
                implementation(desktopLibs.jspecify)
                implementation(kotlinx.coroutines.core)
                desktopJarImpl(desktopLibs.androidxCoreCoreKtx, "aar")
                implementation(desktopLibs.pagingCommon)
            }
        }
    }
}
