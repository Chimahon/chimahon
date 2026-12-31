import chimahon.build.AarElementsCompatibility
import chimahon.build.AarToJar
import chimahon.build.AndroidJvmAttributeRule
import chimahon.build.AndroidJvmPlatformCompatibility
import org.gradle.api.artifacts.type.ArtifactTypeDefinition
import org.gradle.api.attributes.LibraryElements
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

// Shared convention for desktop KMP/JVM modules consuming AndroidX/Kotlin AARs:
// configures JVM 17 target and extracts AAR classes payloads into plain jars.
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
