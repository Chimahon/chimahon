package chimahon.build;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.TaskAction;

import java.nio.file.Path;

/** Generates a JVM Coil jar with Android-signature bridges (see PatchCoilJvm). */
public abstract class PatchCoilJvmTask extends DefaultTask {

    @InputFile
    public abstract RegularFileProperty getInputJar();

    @OutputFile
    public abstract RegularFileProperty getOutputJar();

    @TaskAction
    public void patch() throws Exception {
        Path in = getInputJar().get().getAsFile().toPath();
        Path out = getOutputJar().get().getAsFile().toPath();
        out.getParent().toFile().mkdirs();
        PatchCoilJvm.patch(in, out);
    }
}
