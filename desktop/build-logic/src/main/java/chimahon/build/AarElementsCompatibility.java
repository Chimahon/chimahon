package chimahon.build;

import org.gradle.api.attributes.AttributeCompatibilityRule;
import org.gradle.api.attributes.CompatibilityCheckDetails;
import org.gradle.api.attributes.LibraryElements;

/**
 * A JVM consumer asking for class files can consume the classes payload of an
 * Android AAR. The serialized form differs, but the descriptor and runtime
 * attributes match.
 */
public class AarElementsCompatibility implements AttributeCompatibilityRule<LibraryElements> {
    @Override
    public void execute(CompatibilityCheckDetails<LibraryElements> details) {
        LibraryElements consumer = details.getConsumerValue();
        LibraryElements producer = details.getProducerValue();
        if (consumer == null || producer == null) return;
        String c = consumer.getName();
        String p = producer.getName();
        if (("jar".equals(c) || "classes".equals(c) || "resources".equals(c)) && "aar".equals(p)) {
            details.compatible();
        }
    }
}
