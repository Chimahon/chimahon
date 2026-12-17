import chimahon.build.AarElementsCompatibility
import chimahon.build.AarToJar
import chimahon.build.AndroidJvmAttributeRule
import chimahon.build.AndroidJvmPlatformCompatibility
import org.gradle.api.artifacts.type.ArtifactTypeDefinition
import org.gradle.api.attributes.LibraryElements
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

buildscript {
    dependencies {
        classpath(sylibs.gradleversionsx)
    }
}

plugins {
    alias(kotlinx.plugins.serialization) apply false
    alias(libs.plugins.aboutLibraries) apply false
    alias(libs.plugins.firebase.crashlytics) apply false
    alias(libs.plugins.google.services) apply false
    alias(libs.plugins.moko) apply false
    alias(libs.plugins.sqldelight) apply false
}

// Desktop targets consume the same AndroidX/Kotlin libraries the Android app
// uses. Their Maven variants are AARs, so every desktop module asks for jars
// and the transform below extracts the classes payload. Android resources are
// intentionally ignored: the desktop UI is Compose and all android.* runtime
// leaves live in :desktopand.
val desktopAarProjects = setOf(
    ":apprun",
    ":domain",
    ":source-api",
    ":data",
    ":core:common",
    ":core:archive",
    ":core:metadata",
    ":source-local",
    ":i18n",
    ":i18n-sy",
    ":i18n-ank",
    ":i18n-kmk",
)

allprojects {
    if (path in desktopAarProjects) {
        plugins.withId("org.jetbrains.kotlin.multiplatform") {
            tasks.withType<KotlinCompile>().configureEach {
                compilerOptions.jvmTarget.set(JvmTarget.JVM_17)
            }
            dependencies.components.all(AndroidJvmAttributeRule::class.java)
            dependencies.registerTransform(AarToJar::class.java) {
                from.attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, "aar")
                to.attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, "jar")
            }
            dependencies.attributesSchema {
                attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE) {
                    compatibilityRules.add(AarElementsCompatibility::class.java)
                }
                attribute(KotlinPlatformType.attribute) {
                    compatibilityRules.add(AndroidJvmPlatformCompatibility::class.java)
                }
            }
            configurations.configureEach {
                if (isCanBeResolved &&
                    (name.endsWith("CompileClasspath") || name.endsWith("RuntimeClasspath"))
                ) {
                    attributes.attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, "jar")
                }
            }
        }
    }
}

tasks.register<Delete>("clean") {
    delete(rootProject.layout.buildDirectory)
}



