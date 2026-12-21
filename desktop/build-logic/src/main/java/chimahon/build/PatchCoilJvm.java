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
 * Adds Android-signature bridges to JVM Coil classes so Chimahon code compiled
 * against the Android Coil artifacts links and runs on the JVM runtime:
 *   ImageRequest$Builder.<init>(Landroid/content/Context;) -> PlatformContext.INSTANCE
 *   ImageLoader$Builder.<init>(Landroid/content/Context;)  -> PlatformContext.INSTANCE
 *   SingletonImageLoader.get(Landroid/content/Context;)     -> get(PlatformContext.INSTANCE)
 *   Options.getContext()Landroid/content/Context;           -> null (only used for content:// URIs)
 *   MemoryCache$Builder.maxSizePercent(Context,double) + $default -> PlatformContext.INSTANCE overload
 *   ImageRequests_androidKt crossfade -> ImageRequests_nonAndroidKt.crossfade; Android-only flags -> no-op
 * Usage: PatchCoilJvm <in.jar> <out.jar>
 */
public final class PatchCoilJvm {
    private PatchCoilJvm() {}
    public static void patch(Path in, Path out) throws Exception {
        Path tmp = Path.of(out.toString() + ".tmp");
        try (JarFile jar = new JarFile(in.toFile());
             JarOutputStream jos = new JarOutputStream(new FileOutputStream(tmp.toFile()))) {
            boolean hasImageLoader = jar.getEntry("coil3/ImageLoader.class") != null;
            boolean hasAndroidImageRequests = jar.getEntry("coil3/request/ImageRequests_androidKt.class") != null;
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry e = entries.nextElement();
                byte[] data = jar.getInputStream(e).readAllBytes();
                String name = e.getName();
                if (name.equals("coil3/request/ImageRequest$Builder.class")
                        || name.equals("coil3/ImageLoader$Builder.class")) {
                    data = addContextCtor(data, name.contains("ImageRequest") ? "coil3/request/ImageRequest$Builder" : "coil3/ImageLoader$Builder");
                } else if (name.equals("coil3/SingletonImageLoader.class")) {
                    data = addGetOverload(data);
                } else if (name.equals("coil3/request/Options.class")) {
                    data = addAndroidContextGetter(data);
                } else if (name.equals("coil3/memory/MemoryCache$Builder.class")) {
                    data = addMemoryCacheAndroidOverloads(data);
                } else if (name.equals("coil3/BitmapImage.class")) {
                    data = addBitmapImageAndroidBridge(data);
                }
                jos.putNextEntry(new JarEntry(name));
                jos.write(data);
                jos.closeEntry();
            }
            if (hasImageLoader && !hasAndroidImageRequests) {
                jos.putNextEntry(new JarEntry("coil3/request/ImageRequests_androidKt.class"));
                jos.write(generateImageRequestsAndroidKt());
                jos.closeEntry();
            }
        }
        Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING);
        // patched output written by PatchCoilJvmTask
    }

    private static byte[] addContextCtor(byte[] clazz, String internalName) {
        ClassReader reader = new ClassReader(clazz);
        ClassWriter writer = new ClassWriter(0);
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public void visitEnd() {
                MethodVisitor mv = super.visitMethod(Opcodes.ACC_PUBLIC, "<init>",
                        "(Landroid/content/Context;)V", null, null);
                mv.visitCode();
                mv.visitVarInsn(Opcodes.ALOAD, 0);
                mv.visitFieldInsn(Opcodes.GETSTATIC, "coil3/PlatformContext", "INSTANCE", "Lcoil3/PlatformContext;");
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL, internalName, "<init>", "(Lcoil3/PlatformContext;)V", false);
                mv.visitInsn(Opcodes.RETURN);
                mv.visitMaxs(2, 2);
                mv.visitEnd();
                super.visitEnd();
            }
        }, 0);
        return writer.toByteArray();
    }

    private static byte[] addGetOverload(byte[] clazz) {
        ClassReader reader = new ClassReader(clazz);
        ClassWriter writer = new ClassWriter(0);
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public void visitEnd() {
                MethodVisitor mv = super.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                        "get", "(Landroid/content/Context;)Lcoil3/ImageLoader;", null, null);
                mv.visitCode();
                mv.visitFieldInsn(Opcodes.GETSTATIC, "coil3/PlatformContext", "INSTANCE", "Lcoil3/PlatformContext;");
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "coil3/SingletonImageLoader", "get",
                        "(Lcoil3/PlatformContext;)Lcoil3/ImageLoader;", false);
                mv.visitInsn(Opcodes.ARETURN);
                mv.visitMaxs(1, 1);
                mv.visitEnd();
                super.visitEnd();
            }
        }, 0);
        return writer.toByteArray();
    }

    private static byte[] addAndroidContextGetter(byte[] clazz) {
        ClassReader reader = new ClassReader(clazz);
        ClassWriter writer = new ClassWriter(0);
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public void visitEnd() {
                MethodVisitor mv = super.visitMethod(Opcodes.ACC_PUBLIC,
                        "getContext", "()Landroid/content/Context;", null, null);
                mv.visitCode();
                mv.visitInsn(Opcodes.ACONST_NULL);
                mv.visitInsn(Opcodes.ARETURN);
                mv.visitMaxs(1, 1);
                mv.visitEnd();
                super.visitEnd();
            }
        }, 0);
        return writer.toByteArray();
    }

    private static byte[] addMemoryCacheAndroidOverloads(byte[] clazz) {
        ClassReader reader = new ClassReader(clazz);
        ClassWriter writer = new ClassWriter(0);
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public void visitEnd() {
                MethodVisitor mv = super.visitMethod(Opcodes.ACC_PUBLIC,
                        "maxSizePercent", "(Landroid/content/Context;D)Lcoil3/memory/MemoryCache$Builder;", null, null);
                mv.visitCode();
                mv.visitVarInsn(Opcodes.ALOAD, 0);
                mv.visitFieldInsn(Opcodes.GETSTATIC, "coil3/PlatformContext", "INSTANCE", "Lcoil3/PlatformContext;");
                mv.visitVarInsn(Opcodes.DLOAD, 2);
                mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "coil3/memory/MemoryCache$Builder", "maxSizePercent",
                        "(Lcoil3/PlatformContext;D)Lcoil3/memory/MemoryCache$Builder;", false);
                mv.visitInsn(Opcodes.ARETURN);
                mv.visitMaxs(4, 4);
                mv.visitEnd();

                MethodVisitor dv = super.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                        "maxSizePercent$default",
                        "(Lcoil3/memory/MemoryCache$Builder;Landroid/content/Context;DILjava/lang/Object;)Lcoil3/memory/MemoryCache$Builder;",
                        null, null);
                dv.visitCode();
                dv.visitVarInsn(Opcodes.ALOAD, 0);
                dv.visitFieldInsn(Opcodes.GETSTATIC, "coil3/PlatformContext", "INSTANCE", "Lcoil3/PlatformContext;");
                dv.visitVarInsn(Opcodes.DLOAD, 2);
                dv.visitVarInsn(Opcodes.ILOAD, 4);
                dv.visitVarInsn(Opcodes.ALOAD, 5);
                dv.visitMethodInsn(Opcodes.INVOKESTATIC, "coil3/memory/MemoryCache$Builder", "maxSizePercent$default",
                        "(Lcoil3/memory/MemoryCache$Builder;Lcoil3/PlatformContext;DILjava/lang/Object;)Lcoil3/memory/MemoryCache$Builder;",
                        false);
                dv.visitInsn(Opcodes.ARETURN);
                dv.visitMaxs(6, 6);
                dv.visitEnd();
                super.visitEnd();
            }
        }, 0);
        return writer.toByteArray();
    }

    private static byte[] addBitmapImageAndroidBridge(byte[] clazz) {
        ClassReader reader = new ClassReader(clazz);
        ClassWriter writer = new ClassWriter(0);
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public void visitEnd() {
                // BitmapImage(android.graphics.Bitmap, boolean) -> delegate to Skia ctor.
                MethodVisitor mv = super.visitMethod(Opcodes.ACC_PUBLIC, "<init>",
                        "(Landroid/graphics/Bitmap;Z)V", null, null);
                mv.visitCode();
                mv.visitVarInsn(Opcodes.ALOAD, 0);
                mv.visitVarInsn(Opcodes.ALOAD, 1);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "desktopand/SkiaBridge", "skiaBitmapCloneOf",
                        "(Landroid/graphics/Bitmap;)Lorg/jetbrains/skia/Bitmap;", false);
                mv.visitVarInsn(Opcodes.ILOAD, 2);
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "coil3/BitmapImage", "<init>",
                        "(Lorg/jetbrains/skia/Bitmap;Z)V", false);
                mv.visitInsn(Opcodes.RETURN);
                mv.visitMaxs(3, 3);
                mv.visitEnd();

                // getBitmap()Landroid/graphics/Bitmap; overload (same name/params as the
                // Skia getter, distinguished by return type in the descriptor).
                MethodVisitor gv = super.visitMethod(Opcodes.ACC_PUBLIC,
                        "getBitmap", "()Landroid/graphics/Bitmap;", null, null);
                gv.visitCode();
                gv.visitVarInsn(Opcodes.ALOAD, 0);
                gv.visitFieldInsn(Opcodes.GETFIELD, "coil3/BitmapImage", "bitmap",
                        "Lorg/jetbrains/skia/Bitmap;");
                gv.visitMethodInsn(Opcodes.INVOKESTATIC, "desktopand/SkiaBridge", "androidBitmapOf",
                        "(Lorg/jetbrains/skia/Bitmap;)Landroid/graphics/Bitmap;", false);
                gv.visitInsn(Opcodes.ARETURN);
                gv.visitMaxs(2, 1);
                gv.visitEnd();
                super.visitEnd();
            }
        }, 0);
        return writer.toByteArray();
    }

    private static void addStaticMethod(ClassWriter cw, String name, String desc, int arity, boolean delegateInt, int opcode, String delegateOwner, String delegateName, String delegateDesc) {
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, name, desc, null, null);
        mv.visitCode();
        if (opcode == Opcodes.ARETURN && delegateInt) {
            mv.visitVarInsn(Opcodes.ALOAD, 0);
            mv.visitVarInsn(Opcodes.ILOAD, 1);
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, delegateOwner, delegateName, delegateDesc, false);
            mv.visitInsn(Opcodes.ARETURN);
        } else {
            mv.visitVarInsn(Opcodes.ALOAD, 0);
            mv.visitInsn(Opcodes.ARETURN);
        }
        mv.visitMaxs(arity + 1, arity + 1);
        mv.visitEnd();
    }

    private static byte[] generateImageRequestsAndroidKt() {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL,
                "coil3/request/ImageRequests_androidKt", null, "java/lang/Object", null);
        addStaticMethod(cw, "crossfade", "(Lcoil3/ImageLoader$Builder;I)Lcoil3/ImageLoader$Builder;", 2, true,
                Opcodes.ARETURN, "coil3/request/ImageRequests_nonAndroidKt", "crossfade",
                "(Lcoil3/ImageLoader$Builder;I)Lcoil3/ImageLoader$Builder;");
        addStaticMethod(cw, "crossfade", "(Lcoil3/request/ImageRequest$Builder;I)Lcoil3/request/ImageRequest$Builder;", 2, true,
                Opcodes.ARETURN, "coil3/request/ImageRequests_nonAndroidKt", "crossfade",
                "(Lcoil3/request/ImageRequest$Builder;I)Lcoil3/request/ImageRequest$Builder;");
        for (String builder : new String[]{"coil3/ImageLoader$Builder", "coil3/request/ImageRequest$Builder"}) {
            String desc = "(L" + builder + ";Z)L" + builder + ";";
            addStaticMethod(cw, "allowRgb565", desc, 2, false, Opcodes.ARETURN, null, null, null);
            addStaticMethod(cw, "allowHardware", desc, 2, false, Opcodes.ARETURN, null, null, null);
            addStaticMethod(cw, "allowPartialImage", desc, 2, false, Opcodes.ARETURN, null, null, null);
        }
        // Options.bitmapConfig (Android Coil): desktop decoders always produce
        // ARGB_8888 Skia bitmaps, so the HARDWARE check in TachiyomiImageDecoder
        // correctly takes the software path.
        for (String[] getter : new String[][]{
                {"(Lcoil3/request/Options;)Landroid/graphics/Bitmap$Config;"},
                {"(Lcoil3/request/ImageRequest;)Landroid/graphics/Bitmap$Config;"}}) {
            MethodVisitor gv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                    "getBitmapConfig", getter[0], null, null);
            gv.visitCode();
            gv.visitFieldInsn(Opcodes.GETSTATIC, "android/graphics/Bitmap$Config", "ARGB_8888",
                    "Landroid/graphics/Bitmap$Config;");
            gv.visitInsn(Opcodes.ARETURN);
            gv.visitMaxs(1, 1);
            gv.visitEnd();
        }
        for (String builder : new String[]{"coil3/ImageLoader$Builder", "coil3/request/ImageRequest$Builder"}) {
            String desc = "(L" + builder + ";Landroid/graphics/Bitmap$Config;)L" + builder + ";";
            addStaticMethod(cw, "bitmapConfig", desc, 2, false, Opcodes.ARETURN, null, null, null);
        }
        cw.visitEnd();
        return cw.toByteArray();
    }
}
