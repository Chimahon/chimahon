plugins {
    `kotlin-dsl`
}

dependencies {
    // Only what the remaining buildSrc code uses: ASM for the Coil/Moko/Work
    // patchers and the Android linkage check, the Kotlin Gradle plugin API
    // for DesktopDeps helpers, and the Gradle API itself. The upstream
    // mihon.* convention plugins (and their AGP/Spotless dependencies) were
    // deleted during cleanup — desktop modules apply plain Kotlin plugins.
    implementation("org.ow2.asm:asm:9.8")
    implementation(kotlinx.gradle)
    // Provides the org.jetbrains.kotlin.plugin.compose plugin id that
    // :apprun applies without a version (via the buildSrc classpath).
    implementation(kotlinx.compose.compiler.gradle)
    implementation(gradleApi())
}

repositories {
    gradlePluginPortal()
    mavenCentral()
    google()
}
