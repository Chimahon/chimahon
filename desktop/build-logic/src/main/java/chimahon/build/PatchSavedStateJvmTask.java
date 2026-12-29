package chimahon.build;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.TaskAction;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Adds Android {@code android.os.Bundle} compatibility overloads
 * ({@code performSave(Bundle)} and {@code performRestore(Bundle)}) onto
 * KMP {@code savedstate-desktop}'s {@code SavedStateRegistryController}
 * so AndroidX {@code androidx.fragment} AAR callers never hit
 * {@code NoSuchMethodError} on desktop while preserving KMP {@code SavedState} overloads.
 */
public abstract class PatchSavedStateJvmTask extends DefaultTask {
    private static final String TARGET = "androidx/savedstate/SavedStateRegistryController.class";

    @InputFile
    public abstract RegularFileProperty getInputJar();

    @OutputFile
    public abstract RegularFileProperty getOutputJar();

    @TaskAction
    public void patch() throws IOException {
        Path in = getInputJar().get().getAsFile().toPath();
        Path out = getOutputJar().get().getAsFile().toPath();
        if (out.getParent() != null) Files.createDirectories(out.getParent());

        try (ZipFile zf = new ZipFile(in.toFile());
             ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(out)))) {
            Enumeration<? extends ZipEntry> entries = zf.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                ZipEntry copy = new ZipEntry(e.getName());
                zos.putNextEntry(copy);
                if (!e.isDirectory()) {
                    try (InputStream is = zf.getInputStream(e)) {
                        byte[] bytes = is.readAllBytes();
                        if (TARGET.equals(e.getName())) {
                            bytes = addBundleOverloads(bytes);
                        }
                        zos.write(bytes);
                    }
                }
                zos.closeEntry();
            }
        }
    }

    private static byte[] addBundleOverloads(byte[] bytes) {
        ClassReader cr = new ClassReader(bytes);
        ClassWriter cw = new ClassWriter(cr, 0);
        boolean[] hasSave = new boolean[] { false };
        boolean[] hasRestore = new boolean[] { false };
        cr.accept(new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                if ("performSave".equals(name) && "(Landroid/os/Bundle;)V".equals(descriptor)) {
                    hasSave[0] = true;
                } else if ("performRestore".equals(name) && "(Landroid/os/Bundle;)V".equals(descriptor)) {
                    hasRestore[0] = true;
                }
                return super.visitMethod(access, name, descriptor, signature, exceptions);
            }

            @Override
            public void visitEnd() {
                if (!hasSave[0]) {
                    MethodVisitor mv = cv.visitMethod(
                            Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL,
                            "performSave",
                            "(Landroid/os/Bundle;)V",
                            null,
                            null);
                    mv.visitCode();
                    mv.visitInsn(Opcodes.RETURN);
                    mv.visitMaxs(0, 2);
                    mv.visitEnd();
                }
                if (!hasRestore[0]) {
                    MethodVisitor mv = cv.visitMethod(
                            Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL,
                            "performRestore",
                            "(Landroid/os/Bundle;)V",
                            null,
                            null);
                    mv.visitCode();
                    mv.visitInsn(Opcodes.RETURN);
                    mv.visitMaxs(0, 2);
                    mv.visitEnd();
                }
                super.visitEnd();
            }
        }, 0);
        return cw.toByteArray();
    }
}
