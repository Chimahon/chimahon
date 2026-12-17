package chimahon.build;

import org.gradle.api.artifacts.transform.InputArtifact;
import org.gradle.api.artifacts.transform.TransformAction;
import org.gradle.api.artifacts.transform.TransformOutputs;
import org.gradle.api.artifacts.transform.TransformParameters;
import org.gradle.api.file.FileSystemLocation;
import org.gradle.api.provider.Provider;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Turns an Android AAR into the plain classes jar consumed by the desktop
 * JVM targets. Android resources are irrelevant to the desktop host: UI is
 * Compose, and every android.* drawable needed at runtime is backed by the
 * desktopand leaves.
 */
public abstract class AarToJar implements TransformAction<TransformParameters.None> {
    @InputArtifact
    public abstract Provider<FileSystemLocation> getInputArtifact();

    @Override
    public void transform(TransformOutputs outputs) {
        File aar = getInputArtifact().get().getAsFile();
        String name = aar.getName();
        File output = outputs.file((name.endsWith(".aar") ? name.substring(0, name.length() - 4) : name) + ".jar");
        try (ZipFile zip = new ZipFile(aar)) {
            ZipEntry classes = zip.getEntry("classes.jar");
            if (classes == null) {
                // Some AARs only carry resources; an empty jar keeps the
                // dependency resolvable without inventing classes.
                try (OutputStream ignored = new FileOutputStream(output)) {
                    return;
                }
            }
            try (InputStream input = zip.getInputStream(classes);
                 OutputStream out = new FileOutputStream(output)) {
                input.transferTo(out);
            }
        } catch (IOException e) {
            throw new RuntimeException("Failed to extract classes.jar from " + aar, e);
        }
    }
}
