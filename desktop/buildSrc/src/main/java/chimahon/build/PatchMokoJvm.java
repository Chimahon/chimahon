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
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

/**
 * Adds Android-signature bridges to MOKO resources-jvm so Chimahon UI code
 * compiled against resources-android links and runs against the real JVM
 * resource bundles at runtime.
 */
public final class PatchMokoJvm {
    private static final Set<String> CONCRETE_STRING_DESCS = Set.of(
        "dev/icerock/moko/resources/desc/CompositionStringDesc.class",
        "dev/icerock/moko/resources/desc/PluralFormattedStringDesc.class",
        "dev/icerock/moko/resources/desc/PluralStringDesc.class",
        "dev/icerock/moko/resources/desc/RawStringDesc.class",
        "dev/icerock/moko/resources/desc/ResourceFormattedStringDesc.class",
        "dev/icerock/moko/resources/desc/ResourceStringDesc.class"
    );

    private PatchMokoJvm() { }

    public static void patch(Path in, Path out) throws Exception {
        Path tmp = Path.of(out.toString() + ".tmp");
        try (JarFile jar = new JarFile(in.toFile());
             JarOutputStream jos = new JarOutputStream(new FileOutputStream(tmp.toFile()))) {
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry e = entries.nextElement();
                byte[] data = jar.getInputStream(e).readAllBytes();
                String name = e.getName();
                if (name.equals("dev/icerock/moko/resources/StringResource.class")) {
                    data = patchStringResource(data);
                } else if (name.equals("dev/icerock/moko/resources/PluralsResource.class")) {
                    data = patchPluralsResource(data);
                } else if (name.equals("dev/icerock/moko/resources/desc/StringDesc.class")
                        || CONCRETE_STRING_DESCS.contains(name)) {
                    data = addStringDescToString(data);
                }
                jos.putNextEntry(new JarEntry(name));
                jos.write(data);
                jos.closeEntry();
            }
        }
        Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING);
    }

    private static byte[] patchStringResource(byte[] clazz) {
        ClassReader reader = new ClassReader(clazz);
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public void visitEnd() {
                // StringResource(int id): resolves registered bundle entry or blank placeholder
                MethodVisitor init = super.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(I)V", null, null);
                init.visitCode();
                init.visitVarInsn(Opcodes.ALOAD, 0);
                init.visitVarInsn(Opcodes.ILOAD, 1);
                init.visitMethodInsn(Opcodes.INVOKESTATIC, "desktopand/MokoBridge", "resolveClassLoader",
                    "(I)Ljava/lang/ClassLoader;", false);
                init.visitVarInsn(Opcodes.ILOAD, 1);
                init.visitMethodInsn(Opcodes.INVOKESTATIC, "desktopand/MokoBridge", "resolveBundleName",
                    "(I)Ljava/lang/String;", false);
                init.visitVarInsn(Opcodes.ILOAD, 1);
                init.visitMethodInsn(Opcodes.INVOKESTATIC, "desktopand/MokoBridge", "resolveKey",
                    "(I)Ljava/lang/String;", false);
                init.visitMethodInsn(Opcodes.INVOKESPECIAL, "dev/icerock/moko/resources/StringResource",
                    "<init>", "(Ljava/lang/ClassLoader;Ljava/lang/String;Ljava/lang/String;)V", false);
                init.visitInsn(Opcodes.RETURN);
                init.visitMaxs(0, 0);
                init.visitEnd();

                // getResourceId() -> MokoBridge.registerId(this, cl, bundle, key)
                MethodVisitor resId = super.visitMethod(Opcodes.ACC_PUBLIC, "getResourceId", "()I", null, null);
                resId.visitCode();
                resId.visitVarInsn(Opcodes.ALOAD, 0);
                resId.visitVarInsn(Opcodes.ALOAD, 0);
                resId.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "dev/icerock/moko/resources/StringResource",
                    "getResourcesClassLoader", "()Ljava/lang/ClassLoader;", false);
                resId.visitVarInsn(Opcodes.ALOAD, 0);
                resId.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "dev/icerock/moko/resources/StringResource",
                    "getBundleName", "()Ljava/lang/String;", false);
                resId.visitVarInsn(Opcodes.ALOAD, 0);
                resId.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "dev/icerock/moko/resources/StringResource",
                    "getKey", "()Ljava/lang/String;", false);
                resId.visitMethodInsn(Opcodes.INVOKESTATIC, "desktopand/MokoBridge", "registerId",
                    "(Ljava/lang/Object;Ljava/lang/ClassLoader;Ljava/lang/String;Ljava/lang/String;)I", false);
                resId.visitInsn(Opcodes.IRETURN);
                resId.visitMaxs(0, 0);
                resId.visitEnd();

                // getString(Context) -> localized(Locale.getDefault())
                MethodVisitor getStr = super.visitMethod(Opcodes.ACC_PUBLIC, "getString",
                    "(Landroid/content/Context;)Ljava/lang/String;", null, null);
                getStr.visitCode();
                getStr.visitVarInsn(Opcodes.ALOAD, 0);
                getStr.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Locale", "getDefault",
                    "()Ljava/util/Locale;", false);
                getStr.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "dev/icerock/moko/resources/StringResource",
                    "localized", "(Ljava/util/Locale;)Ljava/lang/String;", false);
                getStr.visitInsn(Opcodes.ARETURN);
                getStr.visitMaxs(0, 0);
                getStr.visitEnd();

                super.visitEnd();
            }
        }, 0);
        return writer.toByteArray();
    }

    private static byte[] patchPluralsResource(byte[] clazz) {
        ClassReader reader = new ClassReader(clazz);
        // COMPUTE_FRAMES (not just MAXS): the rewritten getPluralMessage has a
        // branch target, and Java 8+ verification requires a StackMapTable.
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                // Replace MOKO's ICU-backed plural selection with the desktop
                // CLDR bridge. Upstream getPluralMessage is the ONLY call site
                // of ICU4J in the shipped app (Jar-wide slash/dotted/ServiceLoader
                // scans, docs/test-results.md §46/§49): it resolves
                // key + "." + PluralRules.select(quantity), falling back to
                // key + ".other". The replacement below keeps that exact bundle
                // logic and swaps only the keyword source
                // (desktopand.PluralKeyword, validated keyword-identical to
                // ICU4J 73.1 over the shipped-locale x quantity matrix).
                // icu4j-73.1.jar (13.89 MB) is therefore excluded at packaging.
                // FAILURE SIGNATURE if this patch ever stops applying (e.g. an
                // upstream MOKO rename of getPluralMessage): plurals crash with
                // NoClassDefFoundError: com/ibm/icu/text/PluralRules on first use.
                if (name.equals("getPluralMessage") && descriptor.equals("(Ljava/util/Locale;I)Ljava/lang/String;")) {
                    // Buffer: swallow the original body, emit the replacement
                    // into the writer-bound visitor at visitEnd. (Returning the
                    // writer visitor directly would let ClassReader append the
                    // original instructions after ours.)
                    MethodVisitor real = super.visitMethod(access, name, descriptor, signature, exceptions);
                    return new MethodVisitor(Opcodes.ASM9) {
                        @Override
                        public void visitEnd() {
                            emitPluralMessageReplacement(real);
                            real.visitEnd();
                        }
                    };
                }
                return super.visitMethod(access, name, descriptor, signature, exceptions);
            }

            private void emitPluralMessageReplacement(MethodVisitor mv) {
                    mv.visitCode();
                    // bundle = getResourceBundle(resourcesClassLoader, bundleName, locale)
                    mv.visitVarInsn(Opcodes.ALOAD, 0);
                    mv.visitFieldInsn(Opcodes.GETFIELD, "dev/icerock/moko/resources/PluralsResource", "resourcesClassLoader", "Ljava/lang/ClassLoader;");
                    mv.visitVarInsn(Opcodes.ALOAD, 0);
                    mv.visitFieldInsn(Opcodes.GETFIELD, "dev/icerock/moko/resources/PluralsResource", "bundleName", "Ljava/lang/String;");
                    mv.visitVarInsn(Opcodes.ALOAD, 1);
                    mv.visitMethodInsn(Opcodes.INVOKESTATIC, "dev/icerock/moko/resources/ClassLoaderExtKt", "getResourceBundle", "(Ljava/lang/ClassLoader;Ljava/lang/String;Ljava/util/Locale;)Ljava/util/ResourceBundle;", false);
                    mv.visitVarInsn(Opcodes.ASTORE, 3);
                    // keyword = PluralKeyword.select(locale, quantity)
                    mv.visitVarInsn(Opcodes.ALOAD, 1);
                    mv.visitVarInsn(Opcodes.ILOAD, 2);
                    mv.visitMethodInsn(Opcodes.INVOKESTATIC, "desktopand/PluralKeyword", "select", "(Ljava/util/Locale;I)Ljava/lang/String;", false);
                    mv.visitVarInsn(Opcodes.ASTORE, 4);
                    // keyWithKeyword = key + "." + keyword
                    appendKey(mv, false);
                    mv.visitVarInsn(Opcodes.ASTORE, 5);
                    // if (bundle.containsKey(keyWithKeyword)) return bundle.getString(keyWithKeyword)
                    org.objectweb.asm.Label fallback = new org.objectweb.asm.Label();
                    mv.visitVarInsn(Opcodes.ALOAD, 3);
                    mv.visitVarInsn(Opcodes.ALOAD, 5);
                    mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/util/ResourceBundle", "containsKey", "(Ljava/lang/String;)Z", false);
                    mv.visitJumpInsn(Opcodes.IFEQ, fallback);
                    mv.visitVarInsn(Opcodes.ALOAD, 3);
                    mv.visitVarInsn(Opcodes.ALOAD, 5);
                    mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/util/ResourceBundle", "getString", "(Ljava/lang/String;)Ljava/lang/String;", false);
                    mv.visitInsn(Opcodes.ARETURN);
                    // return bundle.getString(key + ".other")
                    mv.visitLabel(fallback);
                    mv.visitVarInsn(Opcodes.ALOAD, 3);
                    appendKey(mv, true);
                    mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/util/ResourceBundle", "getString", "(Ljava/lang/String;)Ljava/lang/String;", false);
                    mv.visitInsn(Opcodes.ARETURN);
                    mv.visitMaxs(0, 0);
                }

            private void appendKey(MethodVisitor mv, boolean other) {
                mv.visitTypeInsn(Opcodes.NEW, "java/lang/StringBuilder");
                mv.visitInsn(Opcodes.DUP);
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/StringBuilder", "<init>", "()V", false);
                mv.visitVarInsn(Opcodes.ALOAD, 0);
                mv.visitFieldInsn(Opcodes.GETFIELD, "dev/icerock/moko/resources/PluralsResource", "key", "Ljava/lang/String;");
                mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append", "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false);
                if (other) {
                    mv.visitLdcInsn(".other");
                } else {
                    mv.visitLdcInsn(".");
                    mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append", "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false);
                    mv.visitVarInsn(Opcodes.ALOAD, 4);
                }
                mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append", "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false);
                mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "toString", "()Ljava/lang/String;", false);
            }

            @Override
            public void visitEnd() {
                MethodVisitor init = super.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(I)V", null, null);
                init.visitCode();
                init.visitVarInsn(Opcodes.ALOAD, 0);
                init.visitVarInsn(Opcodes.ILOAD, 1);
                init.visitMethodInsn(Opcodes.INVOKESTATIC, "desktopand/MokoBridge", "resolveClassLoader",
                    "(I)Ljava/lang/ClassLoader;", false);
                init.visitVarInsn(Opcodes.ILOAD, 1);
                init.visitMethodInsn(Opcodes.INVOKESTATIC, "desktopand/MokoBridge", "resolveBundleName",
                    "(I)Ljava/lang/String;", false);
                init.visitVarInsn(Opcodes.ILOAD, 1);
                init.visitMethodInsn(Opcodes.INVOKESTATIC, "desktopand/MokoBridge", "resolveKey",
                    "(I)Ljava/lang/String;", false);
                init.visitMethodInsn(Opcodes.INVOKESPECIAL, "dev/icerock/moko/resources/PluralsResource",
                    "<init>", "(Ljava/lang/ClassLoader;Ljava/lang/String;Ljava/lang/String;)V", false);
                init.visitInsn(Opcodes.RETURN);
                init.visitMaxs(0, 0);
                init.visitEnd();

                MethodVisitor resId = super.visitMethod(Opcodes.ACC_PUBLIC, "getResourceId", "()I", null, null);
                resId.visitCode();
                resId.visitVarInsn(Opcodes.ALOAD, 0);
                resId.visitVarInsn(Opcodes.ALOAD, 0);
                resId.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "dev/icerock/moko/resources/PluralsResource",
                    "getResourcesClassLoader", "()Ljava/lang/ClassLoader;", false);
                resId.visitVarInsn(Opcodes.ALOAD, 0);
                resId.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "dev/icerock/moko/resources/PluralsResource",
                    "getBundleName", "()Ljava/lang/String;", false);
                resId.visitVarInsn(Opcodes.ALOAD, 0);
                resId.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "dev/icerock/moko/resources/PluralsResource",
                    "getKey", "()Ljava/lang/String;", false);
                resId.visitMethodInsn(Opcodes.INVOKESTATIC, "desktopand/MokoBridge", "registerId",
                    "(Ljava/lang/Object;Ljava/lang/ClassLoader;Ljava/lang/String;Ljava/lang/String;)I", false);
                resId.visitInsn(Opcodes.IRETURN);
                resId.visitMaxs(0, 0);
                resId.visitEnd();

                MethodVisitor qty = super.visitMethod(Opcodes.ACC_PUBLIC, "getQuantityString",
                    "(Landroid/content/Context;I)Ljava/lang/String;", null, null);
                qty.visitCode();
                qty.visitVarInsn(Opcodes.ALOAD, 0);
                qty.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Locale", "getDefault",
                    "()Ljava/util/Locale;", false);
                qty.visitVarInsn(Opcodes.ILOAD, 2);
                qty.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "dev/icerock/moko/resources/PluralsResource",
                    "localized", "(Ljava/util/Locale;I)Ljava/lang/String;", false);
                qty.visitInsn(Opcodes.ARETURN);
                qty.visitMaxs(0, 0);
                qty.visitEnd();

                super.visitEnd();
            }
        }, 0);
        return writer.toByteArray();
    }

    private static byte[] addStringDescToString(byte[] clazz) {
        ClassReader reader = new ClassReader(clazz);
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public void visitEnd() {
                MethodVisitor mv = super.visitMethod(Opcodes.ACC_PUBLIC, "toString",
                    "(Landroid/content/Context;)Ljava/lang/String;", null, null);
                mv.visitCode();
                mv.visitVarInsn(Opcodes.ALOAD, 0);
                mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, "dev/icerock/moko/resources/desc/StringDesc",
                    "localized", "()Ljava/lang/String;", true);
                mv.visitInsn(Opcodes.ARETURN);
                mv.visitMaxs(0, 0);
                mv.visitEnd();
                super.visitEnd();
            }
        }, 0);
        return writer.toByteArray();
    }
}
