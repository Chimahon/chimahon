package chimahon.build;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.FileOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Enumeration;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

/**
 * Patches androidx.work.WorkManager$Companion so WorkManager.getInstance(...)
 * delegates to desktop.work.DesktopWorkManager on desktop instead of requiring
 * Android WorkManagerInitializer / Room / JobScheduler.
 */
public final class PatchWorkJvm {
    private PatchWorkJvm() { }

    public static void patch(Path in, Path out) throws Exception {
        Path tmp = Path.of(out.toString() + ".tmp");
        try (JarFile jar = new JarFile(in.toFile());
             JarOutputStream jos = new JarOutputStream(new FileOutputStream(tmp.toFile()))) {
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry e = entries.nextElement();
                byte[] data = jar.getInputStream(e).readAllBytes();
                if (e.getName().equals("androidx/work/WorkManager$Companion.class")) {
                    data = patchCompanion(data);
                } else if (e.getName().equals("androidx/work/CoroutineWorker.class")) {
                    data = patchCoroutineWorker(data);
                }
                JarEntry outEntry = new JarEntry(e.getName());
                jos.putNextEntry(outEntry);
                if (!e.isDirectory()) {
                    jos.write(data);
                }
                jos.closeEntry();
            }
        }
        Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING);
    }

    private static byte[] patchCompanion(byte[] clazz) {
        ClassReader reader = new ClassReader(clazz);
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                MethodVisitor mv = super.visitMethod(access, name, desc, sig, ex);
                if (name.equals("getInstance") && desc.equals("()Landroidx/work/WorkManager;")) {
                    mv.visitCode();
                    mv.visitInsn(Opcodes.ACONST_NULL);
                    mv.visitMethodInsn(
                            Opcodes.INVOKESTATIC,
                            "desktop/work/DesktopWorkManager",
                            "getInstance",
                            "(Landroid/content/Context;)Landroidx/work/WorkManager;",
                            false
                    );
                    mv.visitInsn(Opcodes.ARETURN);
                    mv.visitMaxs(0, 0);
                    mv.visitEnd();
                    return null;
                }
                if (name.equals("getInstance") && desc.equals("(Landroid/content/Context;)Landroidx/work/WorkManager;")) {
                    mv.visitCode();
                    mv.visitVarInsn(Opcodes.ALOAD, 1);
                    mv.visitMethodInsn(
                            Opcodes.INVOKESTATIC,
                            "desktop/work/DesktopWorkManager",
                            "getInstance",
                            "(Landroid/content/Context;)Landroidx/work/WorkManager;",
                            false
                    );
                    mv.visitInsn(Opcodes.ARETURN);
                    mv.visitMaxs(0, 0);
                    mv.visitEnd();
                    return null;
                }
                if (name.equals("isInitialized") && desc.equals("()Z")) {
                    mv.visitCode();
                    mv.visitInsn(Opcodes.ICONST_1);
                    mv.visitInsn(Opcodes.IRETURN);
                    mv.visitMaxs(0, 0);
                    mv.visitEnd();
                    return null;
                }
                if (name.equals("initialize") && desc.equals("(Landroid/content/Context;Landroidx/work/Configuration;)V")) {
                    mv.visitCode();
                    mv.visitInsn(Opcodes.RETURN);
                    mv.visitMaxs(0, 0);
                    mv.visitEnd();
                    return null;
                }
                return mv;
            }
        }, 0);
        return writer.toByteArray();
    }

    private static byte[] patchCoroutineWorker(byte[] clazz) {
        ClassReader reader = new ClassReader(clazz);
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                MethodVisitor mv = super.visitMethod(access, name, desc, sig, ex);
                if ((name.equals("setForeground")
                        && desc.equals("(Landroidx/work/ForegroundInfo;Lkotlin/coroutines/Continuation;)Ljava/lang/Object;"))
                        || (name.equals("setProgress")
                        && desc.equals("(Landroidx/work/Data;Lkotlin/coroutines/Continuation;)Ljava/lang/Object;"))) {
                    mv.visitCode();
                    mv.visitFieldInsn(Opcodes.GETSTATIC, "kotlin/Unit", "INSTANCE", "Lkotlin/Unit;");
                    mv.visitInsn(Opcodes.ARETURN);
                    mv.visitMaxs(0, 0);
                    mv.visitEnd();
                    return null;
                }
                return mv;
            }
        }, 0);
        return writer.toByteArray();
    }
}
