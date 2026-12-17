package chimahon.build;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.TaskAction;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

/**
 * ASM bytecode link-check verifying that every android.*, dalvik.*, and
 * javax.microedition.* class, method, and field referenced by compiled desktop
 * app and project modules exists in :desktopand. Fails the build on any gap so
 * missing Android runtime leaves cannot regress silently to click-time crashes.
 */
public abstract class CheckAndroidLinkageTask extends DefaultTask {

    @InputFiles
    public abstract ConfigurableFileCollection getScanTargets();

    @InputFiles
    public abstract ConfigurableFileCollection getDesktopandClasses();

    @InputFiles
    public abstract ConfigurableFileCollection getSupportJars();

    @OutputFile
    public abstract RegularFileProperty getReportFile();

    private static final class ClassInfo {
        String name;
        String superName;
        final List<String> interfaces = new ArrayList<>();
        final Set<String> methods = new HashSet<>();
        final Set<String> fields = new HashSet<>();
    }

    @TaskAction
    public void verify() throws IOException {
        Map<String, ClassInfo> desktopandIndex = new HashMap<>();
        for (File root : getDesktopandClasses().getFiles()) {
            indexInput(root, desktopandIndex);
        }

        Map<String, ClassInfo> supportIndex = new HashMap<>();
        for (File jar : getSupportJars().getFiles()) {
            if (jar.isFile() && jar.getName().endsWith(".jar")) {
                indexJar(jar, supportIndex, false);
            }
        }

        Map<String, Set<String>> missingClasses = new TreeMap<>();
        Map<String, Set<String>> missingMethods = new TreeMap<>();
        Map<String, Set<String>> missingFields = new TreeMap<>();
        int[] scannedCount = new int[] { 0 };

        for (File target : getScanTargets().getFiles()) {
            if (!target.exists()) continue;
            if (target.isDirectory()) {
                try (Stream<Path> walk = Files.walk(target.toPath())) {
                    for (Path p : (Iterable<Path>) walk.filter(f -> f.toString().endsWith(".class"))::iterator) {
                        scanClass(Files.readAllBytes(p), desktopandIndex, supportIndex,
                                missingClasses, missingMethods, missingFields, scannedCount);
                    }
                }
            } else if (target.isFile() && target.getName().endsWith(".jar")) {
                try (JarFile jf = new JarFile(target)) {
                    Enumeration<JarEntry> entries = jf.entries();
                    while (entries.hasMoreElements()) {
                        JarEntry entry = entries.nextElement();
                        if (!entry.isDirectory() && entry.getName().endsWith(".class")) {
                            try (InputStream is = jf.getInputStream(entry)) {
                                scanClass(is.readAllBytes(), desktopandIndex, supportIndex,
                                        missingClasses, missingMethods, missingFields, scannedCount);
                            }
                        }
                    }
                }
            }
        }

        StringBuilder report = new StringBuilder();
        report.append("SCANNED_CLASSES=").append(scannedCount[0]).append('\n');
        report.append("DESKTOPAND_CLASSES=").append(desktopandIndex.size()).append('\n');
        report.append("MISSING_CLASSES=").append(missingClasses.size()).append('\n');
        for (Map.Entry<String, Set<String>> e : missingClasses.entrySet()) {
            report.append("  C ").append(e.getKey())
                    .append(" (callers=").append(e.getValue().size())
                    .append(", e.g. ").append(e.getValue().iterator().next()).append(")\n");
        }
        report.append("MISSING_METHODS=").append(missingMethods.size()).append('\n');
        for (Map.Entry<String, Set<String>> e : missingMethods.entrySet()) {
            report.append("  M ").append(e.getKey())
                    .append(" (callers=").append(e.getValue().size())
                    .append(", e.g. ").append(e.getValue().iterator().next()).append(")\n");
        }
        report.append("MISSING_FIELDS=").append(missingFields.size()).append('\n');
        for (Map.Entry<String, Set<String>> e : missingFields.entrySet()) {
            report.append("  F ").append(e.getKey())
                    .append(" (callers=").append(e.getValue().size())
                    .append(", e.g. ").append(e.getValue().iterator().next()).append(")\n");
        }

        File outFile = getReportFile().get().getAsFile();
        if (outFile.getParentFile() != null) outFile.getParentFile().mkdirs();
        Files.writeString(outFile.toPath(), report.toString(), StandardCharsets.UTF_8);

        int totalGaps = missingClasses.size() + missingMethods.size() + missingFields.size();
        if (totalGaps > 0) {
            String summary = "Android bytecode linkage check failed: "
                    + missingClasses.size() + " missing classes, "
                    + missingMethods.size() + " missing methods, "
                    + missingFields.size() + " missing fields. See " + outFile.getAbsolutePath()
                    + "\n" + report;
            throw new GradleException(summary);
        }

        getLogger().lifecycle(
                "checkAndroidLinkage: OK ({} app/module classes verified against {} :desktopand classes; 0 gaps)",
                scannedCount[0], desktopandIndex.size());
    }

    private static boolean isAndroidFrameworkType(String internalName) {
        return internalName != null && (
                internalName.startsWith("android/")
                        || internalName.startsWith("dalvik/")
                        || internalName.startsWith("javax/microedition/"));
    }

    private static void indexInput(File root, Map<String, ClassInfo> index) throws IOException {
        if (!root.exists()) return;
        if (root.isDirectory()) {
            try (Stream<Path> walk = Files.walk(root.toPath())) {
                for (Path p : (Iterable<Path>) walk.filter(f -> f.toString().endsWith(".class"))::iterator) {
                    indexClass(Files.readAllBytes(p), index);
                }
            }
        } else if (root.isFile() && root.getName().endsWith(".jar")) {
            indexJar(root, index, true);
        }
    }

    private static void indexJar(File jar, Map<String, ClassInfo> index, boolean includeAndroid) throws IOException {
        try (JarFile jf = new JarFile(jar)) {
            Enumeration<JarEntry> entries = jf.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                if (!entry.isDirectory() && entry.getName().endsWith(".class")) {
                    if (!includeAndroid && isAndroidFrameworkType(entry.getName().substring(0, entry.getName().length() - 6))) {
                        continue;
                    }
                    try (InputStream is = jf.getInputStream(entry)) {
                        indexClass(is.readAllBytes(), index);
                    }
                }
            }
        }
    }

    private static void indexClass(byte[] bytes, Map<String, ClassInfo> index) {
        ClassReader cr = new ClassReader(bytes);
        ClassInfo info = new ClassInfo();
        cr.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
                info.name = name;
                info.superName = superName;
                if (interfaces != null) info.interfaces.addAll(Arrays.asList(interfaces));
            }

            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                info.methods.add(name + descriptor);
                return null;
            }

            @Override
            public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
                info.fields.add(name + ":" + descriptor);
                return null;
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        index.put(info.name, info);
    }

    private static boolean hasMethod(
            String owner, String methodKey,
            Map<String, ClassInfo> desktopandIndex,
            Map<String, ClassInfo> supportIndex,
            Set<String> visited) {
        if (owner == null || !visited.add(owner)) return false;
        ClassInfo ci = desktopandIndex.get(owner);
        if (ci == null && !isAndroidFrameworkType(owner)) {
            ci = supportIndex.get(owner);
        }
        if (ci == null) {
            if (isAndroidFrameworkType(owner)) return false;
            return jdkHasMethod(owner, methodKey);
        }
        if (ci.methods.contains(methodKey)) return true;
        if (hasMethod(ci.superName, methodKey, desktopandIndex, supportIndex, visited)) return true;
        for (String iface : ci.interfaces) {
            if (hasMethod(iface, methodKey, desktopandIndex, supportIndex, visited)) return true;
        }
        return false;
    }

    private static boolean hasField(
            String owner, String fieldKey,
            Map<String, ClassInfo> desktopandIndex,
            Map<String, ClassInfo> supportIndex,
            Set<String> visited) {
        if (owner == null || !visited.add(owner)) return false;
        ClassInfo ci = desktopandIndex.get(owner);
        if (ci == null && !isAndroidFrameworkType(owner)) {
            ci = supportIndex.get(owner);
        }
        if (ci == null) return false;
        if (ci.fields.contains(fieldKey)) return true;
        if (hasField(ci.superName, fieldKey, desktopandIndex, supportIndex, visited)) return true;
        for (String iface : ci.interfaces) {
            if (hasField(iface, fieldKey, desktopandIndex, supportIndex, visited)) return true;
        }
        return false;
    }

    private static boolean jdkHasMethod(String owner, String methodKey) {
        try {
            Class<?> c = Class.forName(owner.replace('/', '.'), false, ClassLoader.getSystemClassLoader());
            int paren = methodKey.indexOf('(');
            String name = methodKey.substring(0, paren);
            String desc = methodKey.substring(paren);
            if ("<init>".equals(name)) {
                for (java.lang.reflect.Constructor<?> ctor : c.getDeclaredConstructors()) {
                    if (Type.getConstructorDescriptor(ctor).equals(desc)) return true;
                }
                return false;
            }
            for (java.lang.reflect.Method m : c.getMethods()) {
                if (m.getName().equals(name) && Type.getMethodDescriptor(m).equals(desc)) return true;
            }
            for (java.lang.reflect.Method m : c.getDeclaredMethods()) {
                if (m.getName().equals(name) && Type.getMethodDescriptor(m).equals(desc)) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static void scanClass(
            byte[] bytes,
            Map<String, ClassInfo> desktopandIndex,
            Map<String, ClassInfo> supportIndex,
            Map<String, Set<String>> missingClasses,
            Map<String, Set<String>> missingMethods,
            Map<String, Set<String>> missingFields,
            int[] scannedCount) {
        ClassReader cr = new ClassReader(bytes);
        String clsName = cr.getClassName();
        if (clsName.startsWith("android/") || clsName.startsWith("androidx/") || clsName.startsWith("desktopand/")
                || clsName.startsWith("dalvik/") || clsName.startsWith("javax/microedition/")) {
            return;
        }
        scannedCount[0]++;

        cr.accept(new ClassVisitor(Opcodes.ASM9) {
            void checkType(String owner) {
                if (owner == null) return;
                if (owner.startsWith("[")) {
                    Type t = Type.getType(owner);
                    while (t.getSort() == Type.ARRAY) t = t.getElementType();
                    if (t.getSort() == Type.OBJECT) owner = t.getInternalName();
                    else return;
                }
                if (isAndroidFrameworkType(owner) && !desktopandIndex.containsKey(owner)) {
                    missingClasses.computeIfAbsent(owner, k -> new TreeSet<>()).add(clsName);
                }
            }

            void checkDesc(String desc) {
                if (desc == null) return;
                if (desc.startsWith("(")) {
                    for (Type arg : Type.getArgumentTypes(desc)) checkTypeObj(arg);
                    checkTypeObj(Type.getReturnType(desc));
                } else {
                    checkTypeObj(Type.getType(desc));
                }
            }

            void checkTypeObj(Type t) {
                while (t.getSort() == Type.ARRAY) t = t.getElementType();
                if (t.getSort() == Type.OBJECT) checkType(t.getInternalName());
            }

            @Override
            public void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
                checkType(superName);
                if (interfaces != null) for (String i : interfaces) checkType(i);
            }

            @Override
            public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
                checkDesc(descriptor);
                return null;
            }

            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                checkDesc(descriptor);
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitTypeInsn(int opcode, String type) {
                        checkType(type);
                    }

                    @Override
                    public void visitLdcInsn(Object value) {
                        if (value instanceof Type) checkTypeObj((Type) value);
                    }

                    @Override
                    public void visitMethodInsn(int opcode, String owner, String mname, String mdesc, boolean isInterface) {
                        checkType(owner);
                        checkDesc(mdesc);
                        if (isAndroidFrameworkType(owner) && desktopandIndex.containsKey(owner)) {
                            String key = mname + mdesc;
                            if (!hasMethod(owner, key, desktopandIndex, supportIndex, new HashSet<>())) {
                                missingMethods.computeIfAbsent(owner + "." + key, k -> new TreeSet<>()).add(clsName);
                            }
                        }
                    }

                    @Override
                    public void visitFieldInsn(int opcode, String owner, String fname, String fdesc) {
                        checkType(owner);
                        checkDesc(fdesc);
                        if (isAndroidFrameworkType(owner) && desktopandIndex.containsKey(owner)) {
                            String key = fname + ":" + fdesc;
                            if (!hasField(owner, key, desktopandIndex, supportIndex, new HashSet<>())) {
                                missingFields.computeIfAbsent(owner + "." + key, k -> new TreeSet<>()).add(clsName);
                            }
                        }
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
    }
}
