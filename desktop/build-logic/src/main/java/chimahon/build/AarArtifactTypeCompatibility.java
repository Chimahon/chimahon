package chimahon.build;

import org.gradle.api.attributes.AttributeCompatibilityRule;
import org.gradle.api.attributes.CompatibilityCheckDetails;

/**
 * Allows the aar -> jar transform to be selected for a consumer that asks for
 * a jar artifact.
 */
public class AarArtifactTypeCompatibility implements AttributeCompatibilityRule<String> {
    @Override
    public void execute(CompatibilityCheckDetails<String> details) {
        if ("jar".equals(details.getConsumerValue()) && "aar".equals(details.getProducerValue())) {
            details.compatible();
        }
    }
}
