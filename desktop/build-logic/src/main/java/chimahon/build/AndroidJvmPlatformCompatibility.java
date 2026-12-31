package chimahon.build;

import org.gradle.api.attributes.AttributeCompatibilityRule;
import org.gradle.api.attributes.CompatibilityCheckDetails;
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType;

/**
 * Allows JVM consumers to consume Kotlin libraries published only for the
 * Android JVM once their classes jar is selected.
 */
public class AndroidJvmPlatformCompatibility implements AttributeCompatibilityRule<KotlinPlatformType> {
    @Override
    public void execute(CompatibilityCheckDetails<KotlinPlatformType> details) {
        if (details.getConsumerValue() == KotlinPlatformType.jvm
            && details.getProducerValue() == KotlinPlatformType.androidJvm) {
            details.compatible();
        }
    }
}
