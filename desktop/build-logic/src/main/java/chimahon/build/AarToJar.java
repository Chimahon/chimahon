package chimahon.build;

import org.gradle.api.artifacts.transform.InputArtifact;
import org.gradle.api.artifacts.transform.TransformAction;
import org.gradle.api.artifacts.transform.TransformOutputs;
import org.gradle.api.artifacts.transform.TransformParameters;
import org.gradle.api.file.FileSystemLocation;
import org.gradle.api.provider.Provider;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Turns an Android AAR into the plain classes jar consumed by the desktop
 * JVM targets, and synthesizes `<pkg>/R.class` + `<pkg>/R$<type>.class` from
 * the AAR's `AndroidManifest.xml` and `R.txt` so AndroidX/third-party AAR
 * bytecode never hits NoClassDefFoundError / NoSuchFieldError on library R
 * classes at runtime.
 */
public abstract class AarToJar implements TransformAction<TransformParameters.None> {
    private static final Pattern PKG_PATTERN = Pattern.compile("\\bpackage\\s*=\\s*\"([^\"]+)\"");

    @InputArtifact
    public abstract Provider<FileSystemLocation> getInputArtifact();

    private static final class RIntField {
        final String name;
        final int value;

        RIntField(String name, int value) {
            this.name = name;
            this.value = value;
        }
    }

    private static final class RIntArrayField {
        final String name;
        final int length;

        RIntArrayField(String name, int length) {
            this.name = name;
            this.length = length;
        }
    }

    private static final class RTypeSpec {
        final List<RIntField> intFields = new ArrayList<>();
        final List<RIntArrayField> arrayFields = new ArrayList<>();
    }

    @Override
    public void transform(TransformOutputs outputs) {
        File aar = getInputArtifact().get().getAsFile();
        String name = aar.getName();
        File output = outputs.file((name.endsWith(".aar") ? name.substring(0, name.length() - 4) : name) + ".jar");
        try (ZipFile zip = new ZipFile(aar)) {
            ZipEntry classes = zip.getEntry("classes.jar");
            ZipEntry rTxt = zip.getEntry("R.txt");
            ZipEntry manifest = zip.getEntry("AndroidManifest.xml");

            String pkg = (manifest != null) ? readManifestPackage(zip, manifest) : null;
            Map<String, RTypeSpec> rTypes = (pkg != null && rTxt != null) ? parseRTxt(zip, rTxt, pkg) : null;

            if (classes == null && (rTypes == null || rTypes.isEmpty())) {
                // Resource-only AAR with no R.txt: emit an empty valid zip jar.
                try (ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(output)))) {
                    return;
                }
            }

            if (rTypes == null || rTypes.isEmpty()) {
                // Fast path: no R.txt to synthesize, stream classes.jar verbatim.
                try (InputStream input = zip.getInputStream(classes);
                     FileOutputStream out = new FileOutputStream(output)) {
                    input.transferTo(out);
                }
                return;
            }

            Set<String> seen = new HashSet<>();
            try (ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(output), 1 << 16))) {
                if (classes != null) {
                    try (ZipInputStream zis = new ZipInputStream(zip.getInputStream(classes))) {
                        ZipEntry e;
                        byte[] buf = new byte[8192];
                        while ((e = zis.getNextEntry()) != null) {
                            String en = e.getName();
                            if (!seen.add(en)) continue;
                            zos.putNextEntry(new ZipEntry(en));
                            if (!e.isDirectory()) {
                                int n;
                                while ((n = zis.read(buf)) > 0) zos.write(buf, 0, n);
                            }
                            zos.closeEntry();
                        }
                    }
                }

                String pkgInternal = pkg.replace('.', '/');
                String rOuter = pkgInternal + "/R";
                if (seen.add(rOuter + ".class")) {
                    zos.putNextEntry(new ZipEntry(rOuter + ".class"));
                    zos.write(generateROuter(rOuter, rTypes.keySet()));
                    zos.closeEntry();
                }
                for (Map.Entry<String, RTypeSpec> entry : rTypes.entrySet()) {
                    String innerName = rOuter + "$" + entry.getKey();
                    if (!seen.add(innerName + ".class")) continue;
                    zos.putNextEntry(new ZipEntry(innerName + ".class"));
                    zos.write(generateRInner(rOuter, innerName, entry.getKey(), entry.getValue()));
                    zos.closeEntry();
                }
            }
        } catch (IOException e) {
            throw new RuntimeException("Failed to transform AAR " + aar, e);
        }
    }

    private static String readManifestPackage(ZipFile zip, ZipEntry manifest) throws IOException {
        try (InputStream is = zip.getInputStream(manifest)) {
            byte[] bytes = is.readAllBytes();
            String text = new String(bytes, StandardCharsets.UTF_8);
            Matcher m = PKG_PATTERN.matcher(text);
            return m.find() ? m.group(1).trim() : null;
        }
    }

    private static Map<String, RTypeSpec> parseRTxt(ZipFile zip, ZipEntry rTxt, String pkg) throws IOException {
        Map<String, RTypeSpec> types = new LinkedHashMap<>();
        int pkgHash = (pkg.hashCode() & 0x7F) | 0x01; // keep high byte in 0x7f01..0x7f7f (valid non-zero Android tag key)
        int seq = 1;
        try (BufferedReader br = new BufferedReader(new InputStreamReader(zip.getInputStream(rTxt), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) continue;
                if (line.startsWith("int[] ")) {
                    int s1 = line.indexOf(' ', 6);
                    if (s1 < 0) continue;
                    String type = line.substring(6, s1);
                    int s2 = line.indexOf(' ', s1 + 1);
                    if (s2 < 0) continue;
                    String fieldName = line.substring(s1 + 1, s2);
                    int lb = line.indexOf('{', s2);
                    int rb = line.lastIndexOf('}');
                    int count = 0;
                    if (lb >= 0 && rb > lb) {
                        String inner = line.substring(lb + 1, rb).trim();
                        if (!inner.isEmpty()) {
                            count = 1;
                            for (int i = 0; i < inner.length(); i++) {
                                if (inner.charAt(i) == ',') count++;
                            }
                        }
                    }
                    types.computeIfAbsent(type, k -> new RTypeSpec()).arrayFields.add(new RIntArrayField(fieldName, count));
                } else if (line.startsWith("int ")) {
                    String[] parts = line.split("\\s+");
                    if (parts.length < 4) continue;
                    String type = parts[1];
                    String fieldName = parts[2];
                    String rawVal = parts[3];
                    int val;
                    if ("styleable".equals(type)) {
                        try {
                            val = Integer.decode(rawVal);
                        } catch (NumberFormatException ex) {
                            val = 0;
                        }
                    } else {
                        int parsed = 0;
                        try {
                            parsed = (int) Long.decode(rawVal).longValue();
                        } catch (NumberFormatException ignored) {}
                        // Assign deterministic non-zero IDs (0x7fXXXXXX) so View.setTag(R.id.*, ...) succeeds
                        val = (parsed != 0) ? parsed : (0x7f000000 | (pkgHash << 16) | (seq++ & 0xFFFF));
                    }
                    types.computeIfAbsent(type, k -> new RTypeSpec()).intFields.add(new RIntField(fieldName, val));
                }
            }
        }
        return types;
    }

    private static byte[] generateROuter(String rOuter, Set<String> innerTypes) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL | Opcodes.ACC_SUPER, rOuter, null, "java/lang/Object", null);
        for (String t : innerTypes) {
            cw.visitInnerClass(rOuter + "$" + t, rOuter, t, Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL);
        }
        MethodVisitor init = cw.visitMethod(Opcodes.ACC_PRIVATE, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] generateRInner(String rOuter, String innerName, String simpleName, RTypeSpec spec) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL | Opcodes.ACC_SUPER, innerName, null, "java/lang/Object", null);
        cw.visitInnerClass(innerName, rOuter, simpleName, Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL);

        for (RIntField f : spec.intFields) {
            cw.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, f.name, "I", null, null).visitEnd();
        }
        for (RIntArrayField f : spec.arrayFields) {
            cw.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, f.name, "[I", null, null).visitEnd();
        }

        MethodVisitor init = cw.visitMethod(Opcodes.ACC_PRIVATE, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();

        if (!spec.intFields.isEmpty() || !spec.arrayFields.isEmpty()) {
            MethodVisitor cl = cw.visitMethod(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
            cl.visitCode();
            for (RIntField f : spec.intFields) {
                if (f.value != 0) {
                    pushInt(cl, f.value);
                    cl.visitFieldInsn(Opcodes.PUTSTATIC, innerName, f.name, "I");
                }
            }
            for (RIntArrayField f : spec.arrayFields) {
                pushInt(cl, f.length);
                cl.visitIntInsn(Opcodes.NEWARRAY, Opcodes.T_INT);
                cl.visitFieldInsn(Opcodes.PUTSTATIC, innerName, f.name, "[I");
            }
            cl.visitInsn(Opcodes.RETURN);
            cl.visitMaxs(0, 0);
            cl.visitEnd();
        }

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static void pushInt(MethodVisitor mv, int v) {
        if (v >= -1 && v <= 5) {
            mv.visitInsn(Opcodes.ICONST_0 + v);
        } else if (v >= Byte.MIN_VALUE && v <= Byte.MAX_VALUE) {
            mv.visitIntInsn(Opcodes.BIPUSH, v);
        } else if (v >= Short.MIN_VALUE && v <= Short.MAX_VALUE) {
            mv.visitIntInsn(Opcodes.SIPUSH, v);
        } else {
            mv.visitLdcInsn(v);
        }
    }
}
