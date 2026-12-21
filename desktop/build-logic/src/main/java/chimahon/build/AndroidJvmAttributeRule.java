package chimahon.build;

import org.gradle.api.artifacts.ComponentMetadataContext;
import org.gradle.api.artifacts.ComponentMetadataRule;
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType;

/**
 * Catalog entries pinned to Android artifacts (the classes payloads the
 * desktop runtime consumes through the AAR transform) are published only for
 * the Android JVM platform. Re-tag them as plain JVM variants so a desktop
 * JVM target can select them. Only Android-JVM variants are touched.
 */
public class AndroidJvmAttributeRule implements ComponentMetadataRule {
    @Override
    public void execute(ComponentMetadataContext context) {
        context.getDetails().allVariants(variant ->
            variant.attributes(attributes -> {
                if (attributes.contains(KotlinPlatformType.Companion.getAttribute())
                    && attributes.getAttribute(KotlinPlatformType.Companion.getAttribute()) == KotlinPlatformType.androidJvm) {
                    attributes.attribute(KotlinPlatformType.Companion.getAttribute(), KotlinPlatformType.jvm);
                }
            })
        );
    }
}
