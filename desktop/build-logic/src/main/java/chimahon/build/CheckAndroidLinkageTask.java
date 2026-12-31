package chimahon.build;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.TaskAction;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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
 * app and project modules exists in :desktop:android-shims.
 *
 * <p>AndroidX and other runtime libraries are compiled against the full Android
 * SDK, so their wrapper methods can also call framework APIs that :desktop:android-shims
 * does not implement (e.g. ContextCompat.getExternalFilesDirs -> Context.getExternalFilesDirs,
 * androidx.biometric.BiometricManager -> android.hardware.biometrics.BiometricManager).
 * The check therefore also follows calls from app/module bytecode into runtime
 * library jars (bounded to maxWrapperDepth wrapper hops) and fails the build when
 * a wrapper references a missing framework shim. This turns click-time
 * NoClassDefFoundError/NoSuchMethodError crashes into build-time failures.
 */
public abstract class CheckAndroidLinkageTask extends DefaultTask {

    @InputFiles
    public abstract ConfigurableFileCollection getScanTargets();

    @InputFiles
    public abstract ConfigurableFileCollection getDesktopandClasses();

    @InputFiles
    public abstract ConfigurableFileCollection getSupportJars();

    /**
     * Runtime dependency jars (AndroidX/third-party libraries actually shipped).
     * Methods invoked from app/module bytecode are scanned inside these jars to
     * catch missing framework shims hidden behind library wrappers.
     */
    @InputFiles
    public abstract ConfigurableFileCollection getRuntimeJars();

    /** Maximum number of library wrapper hops to follow from app/module calls. */
    @Input
    @Optional
    public abstract Property<Integer> getMaxWrapperDepth();

    /** When true, fail the build if any reachable androidx/* class/method/field is missing on the runtime classpath. */
    @Input
    @Optional
    public abstract Property<Boolean> getFailOnAndroidxGaps();

    @OutputFile
    public abstract RegularFileProperty getReportFile();

    private static final int DEFAULT_MAX_WRAPPER_DEPTH = 3;

    private static final class ClassInfo {
        String name;
        String superName;
        final List<String> interfaces = new ArrayList<>();
        final Set<String> methods = new HashSet<>();
        // Methods that actually have bytecode (not abstract/native).
        final Set<String> codeMethods = new HashSet<>();
        final Set<String> fields = new HashSet<>();
    }

    private static final class GapMaps {
        final Map<String, Set<String>> classes = new TreeMap<>();
        final Map<String, Set<String>> methods = new TreeMap<>();
        final Map<String, Set<String>> fields = new TreeMap<>();

        int total() {
            return classes.size() + methods.size() + fields.size();
        }
    }

    @TaskAction
    public void verify() throws IOException {
        Map<String, ClassInfo> desktopandIndex = new HashMap<>();
        for (File root : getDesktopandClasses().getFiles()) {
            indexInput(root, desktopandIndex);
        }

        // Compile classpath + runtime jars: used both to resolve non-android
        // owners for the existing app/module check and to resolve wrapper targets.
        Map<String, ClassInfo> libraryIndex = new HashMap<>();
        for (File jar : getSupportJars().getFiles()) {
            if (jar.isFile() && jar.getName().endsWith(".jar")) {
                indexJar(jar, libraryIndex, false, true);
            }
        }
        List<File> runtimeJarFiles = collectRuntimeJars();
        for (File jar : runtimeJarFiles) {
            indexJar(jar, libraryIndex, false, false);
        }

        // Pre-index the app/module classes so calls into them are not mistaken
        // for external wrapper calls.
        Map<String, ClassInfo> moduleIndex = new HashMap<>();
        for (File target : getScanTargets().getFiles()) {
            if (!target.exists()) continue;
            indexInput(target, moduleIndex);
        }

        GapMaps appGaps = new GapMaps();
        int[] scannedCount = new int[] { 0 };
        Map<String, Set<String>> wrapperTargets = new LinkedHashMap<>();

        for (File target : getScanTargets().getFiles()) {
            if (!target.exists()) continue;
            if (target.isDirectory()) {
                try (Stream<Path> walk = Files.walk(target.toPath())) {
                    for (Path p : (Iterable<Path>) walk.filter(f -> f.toString().endsWith(".class"))::iterator) {
                        scanClass(Files.readAllBytes(p), desktopandIndex, libraryIndex, moduleIndex,
                                appGaps, scannedCount, wrapperTargets);
                    }
                }
            } else if (target.isFile() && target.getName().endsWith(".jar")) {
                try (JarFile jf = new JarFile(target)) {
                    Enumeration<JarEntry> entries = jf.entries();
                    while (entries.hasMoreElements()) {
                        JarEntry entry = entries.nextElement();
                        if (!entry.isDirectory() && entry.getName().endsWith(".class")) {
                            try (InputStream is = jf.getInputStream(entry)) {
                                scanClass(is.readAllBytes(), desktopandIndex, libraryIndex, moduleIndex,
                                        appGaps, scannedCount, wrapperTargets);
                            }
                        }
                    }
                }
            }
        }

        GapMaps libraryGaps = new GapMaps();
        int[] wrapperStats = new int[] { 0, 0 };
        int maxDepth = getMaxWrapperDepth().getOrElse(DEFAULT_MAX_WRAPPER_DEPTH);
        scanRuntimeWrappers(runtimeJarFiles, wrapperTargets, desktopandIndex, libraryIndex, moduleIndex,
                libraryGaps, wrapperStats, maxDepth);

        // True runtime index (no compile-only Android AARs): catches missing
        // androidx.* classes/methods/fields (e.g. AndroidPaint_androidKt,
        // CompositionErrorContextKt, ShaderKt descriptor mismatches, DataStore proto).
        Map<String, ClassInfo> runtimeIndex = new HashMap<>();
        runtimeIndex.putAll(desktopandIndex);
        for (Map.Entry<String, ClassInfo> e : moduleIndex.entrySet()) {
            runtimeIndex.putIfAbsent(e.getKey(), e.getValue());
        }
        for (File jar : runtimeJarFiles) {
            indexJar(jar, runtimeIndex, true, false);
        }
        GapMaps androidxGaps = new GapMaps();
        scanAndroidxLinkage(getScanTargets().getFiles(), runtimeJarFiles, wrapperTargets,
                desktopandIndex, runtimeIndex, moduleIndex, androidxGaps, maxDepth);

        StringBuilder report = new StringBuilder();
        report.append("SCANNED_CLASSES=").append(scannedCount[0]).append('\n');
        report.append("DESKTOPAND_CLASSES=").append(desktopandIndex.size()).append('\n');
        report.append("MISSING_CLASSES=").append(appGaps.classes.size()).append('\n');
        appendGaps(report, appGaps.classes, "C");
        report.append("MISSING_METHODS=").append(appGaps.methods.size()).append('\n');
        appendGaps(report, appGaps.methods, "M");
        report.append("MISSING_FIELDS=").append(appGaps.fields.size()).append('\n');
        appendGaps(report, appGaps.fields, "F");
        report.append("LIBRARY_WRAPPER_CLASSES=").append(wrapperStats[0]).append('\n');
        report.append("LIBRARY_WRAPPER_METHODS=").append(wrapperStats[1]).append('\n');
        report.append("LIBRARY_MISSING_CLASSES=").append(libraryGaps.classes.size()).append('\n');
        appendGaps(report, libraryGaps.classes, "C");
        report.append("LIBRARY_MISSING_METHODS=").append(libraryGaps.methods.size()).append('\n');
        appendGaps(report, libraryGaps.methods, "M");
        report.append("LIBRARY_MISSING_FIELDS=").append(libraryGaps.fields.size()).append('\n');
        appendGaps(report, libraryGaps.fields, "F");
        report.append("ANDROIDX_MISSING_CLASSES=").append(androidxGaps.classes.size()).append('\n');
        appendGaps(report, androidxGaps.classes, "C");
        report.append("ANDROIDX_MISSING_METHODS=").append(androidxGaps.methods.size()).append('\n');
        appendGaps(report, androidxGaps.methods, "M");
        report.append("ANDROIDX_MISSING_FIELDS=").append(androidxGaps.fields.size()).append('\n');
        appendGaps(report, androidxGaps.fields, "F");

        File outFile = getReportFile().get().getAsFile();
        if (outFile.getParentFile() != null) outFile.getParentFile().mkdirs();
        Files.writeString(outFile.toPath(), report.toString(), StandardCharsets.UTF_8);

        boolean failOnAndroidx = getFailOnAndroidxGaps().getOrElse(false);
        int totalGaps = appGaps.total() + libraryGaps.total() + (failOnAndroidx ? androidxGaps.total() : 0);
        if (totalGaps > 0) {
            String summary = "Android bytecode linkage check failed: "
                    + appGaps.classes.size() + " missing classes, "
                    + appGaps.methods.size() + " missing methods, "
                    + appGaps.fields.size() + " missing fields in app/module bytecode; "
                    + libraryGaps.classes.size() + " missing classes, "
                    + libraryGaps.methods.size() + " missing methods, "
                    + libraryGaps.fields.size() + " missing fields referenced from runtime library wrappers ("
                    + wrapperStats[1] + " methods in " + wrapperStats[0] + " classes scanned); "
                    + androidxGaps.classes.size() + " missing androidx classes, "
                    + androidxGaps.methods.size() + " missing androidx methods, "
                    + androidxGaps.fields.size() + " missing androidx fields. See "
                    + outFile.getAbsolutePath() + "\n" + report;
            throw new GradleException(summary);
        }

        getLogger().lifecycle(
                "checkAndroidLinkage: OK ({} app/module classes verified against {} :desktopand classes, {} runtime wrapper methods verified; 0 android gaps; {} androidx gaps reported)",
                scannedCount[0], desktopandIndex.size(), wrapperStats[1], androidxGaps.total());
    }

    private List<File> collectRuntimeJars() {
        List<File> jars = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (File f : getRuntimeJars().getFiles()) {
            if (f == null || !f.isFile() || !f.getName().endsWith(".jar")) continue;
            String key;
            try {
                key = f.getCanonicalPath();
            } catch (IOException e) {
                key = f.getAbsolutePath();
            }
            if (seen.add(key)) jars.add(f);
        }
        return jars;
    }

    private static void appendGaps(StringBuilder report, Map<String, Set<String>> gaps, String kind) {
        for (Map.Entry<String, Set<String>> e : gaps.entrySet()) {
            report.append("  ").append(kind).append(' ').append(e.getKey())
                    .append(" (callers=").append(e.getValue().size())
                    .append(", e.g. ").append(e.getValue().iterator().next()).append(")\n");
        }
    }

    private static boolean isAndroidFrameworkType(String internalName) {
        return internalName != null && (
                internalName.startsWith("android/")
                        || internalName.startsWith("dalvik/")
                        || internalName.startsWith("javax/microedition/"));
    }

    /**
     * Android-only Activities, Cast controllers, and Glance home-screen widgets
     * that are replaced by desktop screens (Main.kt, DesktopPlayerScreen.kt,
     * DesktopNovelReaderScreen.kt) and never instantiated on desktop.
     */
    private static boolean isDesktopUnusedRoot(String clsName) {
        if (clsName == null) return false;
        int dollar = clsName.indexOf('$');
        String base = dollar >= 0 ? clsName.substring(0, dollar) : clsName;
        if (base.endsWith("Activity") && !base.equals("eu/kanade/tachiyomi/ui/reader/ReaderActivity")) {
            return true;
        }
        return base.equals("eu/kanade/tachiyomi/ui/player/CastManager")
                || clsName.startsWith("eu/kanade/tachiyomi/ui/player/cast/")
                || clsName.startsWith("eu/kanade/tachiyomi/ui/player/controls/")
                || base.equals("eu/kanade/tachiyomi/ui/player/PlayerViewModelProviderFactory")
                || base.equals("eu/kanade/tachiyomi/ui/dictionary/ScreenLookupOverlayController")
                || clsName.startsWith("eu/kanade/tachiyomi/glance/")
                || clsName.startsWith("tachiyomi/presentation/widget/");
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
            indexJar(root, index, true, true);
        }
    }

    private static void indexJar(File jar, Map<String, ClassInfo> index, boolean includeAndroid, boolean overwrite) throws IOException {
        try (JarFile jf = new JarFile(jar)) {
            Enumeration<JarEntry> entries = jf.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                if (!entry.isDirectory() && entry.getName().endsWith(".class")) {
                    if (!includeAndroid && isAndroidFrameworkType(entry.getName().substring(0, entry.getName().length() - 6))) {
                        continue;
                    }
                    try (InputStream is = jf.getInputStream(entry)) {
                        indexClass(is.readAllBytes(), index, overwrite);
                    }
                }
            }
        }
    }

    private static void indexClass(byte[] bytes, Map<String, ClassInfo> index) {
        indexClass(bytes, index, true);
    }

    private static void indexClass(byte[] bytes, Map<String, ClassInfo> index, boolean overwrite) {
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
                String key = name + descriptor;
                info.methods.add(key);
                if ((access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) == 0) {
                    info.codeMethods.add(key);
                }
                return null;
            }

            @Override
            public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
                info.fields.add(name + ":" + descriptor);
                return null;
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        if (overwrite || !index.containsKey(info.name)) {
            index.put(info.name, info);
        }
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

    /**
     * Checks android.* references made by one app/module class and collects
     * non-android method targets so their library wrapper bodies can be checked.
     */
    private static void scanClass(
            byte[] bytes,
            Map<String, ClassInfo> desktopandIndex,
            Map<String, ClassInfo> supportIndex,
            Map<String, ClassInfo> moduleIndex,
            GapMaps gaps,
            int[] scannedCount,
            Map<String, Set<String>> wrapperTargets) {
        ClassReader cr = new ClassReader(bytes);
        String clsName = cr.getClassName();
        if (clsName.startsWith("android/") || clsName.startsWith("androidx/") || clsName.startsWith("desktopand/")
                || clsName.startsWith("dalvik/") || clsName.startsWith("javax/microedition/")
                || isDesktopUnusedRoot(clsName)) {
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
                    gaps.classes.computeIfAbsent(owner, k -> new TreeSet<>()).add(clsName);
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

            void collectLibraryTarget(String owner, String name, String desc, String callerMethod) {
                if (owner == null || owner.startsWith("[") || isAndroidFrameworkType(owner)) return;
                String target = resolveLibraryMethodTarget(owner, name, desc, moduleIndex, supportIndex);
                if (target != null) {
                    wrapperTargets.computeIfAbsent(target, k -> new TreeSet<>()).add(callerMethod);
                }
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
                String callerMethod = clsName + "." + name + descriptor;
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitTryCatchBlock(org.objectweb.asm.Label start, org.objectweb.asm.Label end,
                            org.objectweb.asm.Label handler, String type) {
                        if (type != null) checkType(type);
                    }

                    @Override
                    public void visitTypeInsn(int opcode, String type) {
                        checkType(type);
                    }

                    @Override
                    public void visitLdcInsn(Object value) {
                        if (value instanceof Type) checkTypeObj((Type) value);
                    }

                    @Override
                    public void visitInvokeDynamicInsn(String name, String descriptor, Handle bsm, Object... bsmArgs) {
                        checkDesc(descriptor);
                        for (Object arg : bsmArgs) {
                            if (arg instanceof Handle) {
                                Handle h = (Handle) arg;
                                checkType(h.getOwner());
                                checkDesc(h.getDesc());
                                if ((h.getTag() >= Opcodes.H_INVOKEVIRTUAL && h.getTag() <= Opcodes.H_INVOKEINTERFACE)
                                        || h.getTag() == Opcodes.H_NEWINVOKESPECIAL) {
                                    collectLibraryTarget(h.getOwner(), h.getName(), h.getDesc(), callerMethod);
                                }
                            } else if (arg instanceof Type) {
                                checkTypeObj((Type) arg);
                            }
                        }
                    }

                    @Override
                    public void visitMethodInsn(int opcode, String owner, String mname, String mdesc, boolean isInterface) {
                        checkType(owner);
                        checkDesc(mdesc);
                        if (isAndroidFrameworkType(owner) && desktopandIndex.containsKey(owner)) {
                            String key = mname + mdesc;
                            if (!hasMethod(owner, key, desktopandIndex, supportIndex, new HashSet<>())) {
                                gaps.methods.computeIfAbsent(owner + "." + key, k -> new TreeSet<>()).add(callerMethod);
                            }
                        } else {
                            collectLibraryTarget(owner, mname, mdesc, callerMethod);
                        }
                    }

                    @Override
                    public void visitFieldInsn(int opcode, String owner, String fname, String fdesc) {
                        checkType(owner);
                        checkDesc(fdesc);
                        if (isAndroidFrameworkType(owner) && desktopandIndex.containsKey(owner)) {
                            String key = fname + ":" + fdesc;
                            if (!hasField(owner, key, desktopandIndex, supportIndex, new HashSet<>())) {
                                gaps.fields.computeIfAbsent(owner + "." + key, k -> new TreeSet<>()).add(callerMethod);
                            }
                        }
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
    }

    /**
     * Resolves a non-android call to the declaring library class method that has
     * bytecode. Returns {@code owner.name+desc} when the implementation lives in a
     * runtime library wrapper, or {@code null} when it is app/module code (already
     * scanned), JDK code, or an abstract/interface declaration (no body to scan).
     */
    private static String resolveLibraryMethodTarget(
            String owner, String name, String desc,
            Map<String, ClassInfo> moduleIndex,
            Map<String, ClassInfo> libraryIndex) {
        if (owner == null || owner.startsWith("[")) return null;
        String key = name + desc;
        Deque<String> queue = new ArrayDeque<>();
        Set<String> visited = new HashSet<>();
        queue.add(owner);
        while (!queue.isEmpty()) {
            String current = queue.poll();
            if (!visited.add(current)) continue;
            ClassInfo inModule = moduleIndex.get(current);
            if (inModule != null) {
                if (inModule.methods.contains(key)) return null;
                if (inModule.superName != null) queue.add(inModule.superName);
                queue.addAll(inModule.interfaces);
                continue;
            }
            ClassInfo lib = libraryIndex.get(current);
            if (lib != null) {
                if (lib.methods.contains(key)) {
                    return lib.codeMethods.contains(key) ? current + "." + key : null;
                }
                if (lib.superName != null) queue.add(lib.superName);
                queue.addAll(lib.interfaces);
                continue;
            }
            if (!isAndroidFrameworkType(current)) {
                // JDK class (or unknown): nothing to scan.
                // Do not recurse into JDK hierarchies for targets.
            }
        }
        return null;
    }

    /**
     * Follows calls from app/module bytecode into runtime library wrappers up to
     * {@code maxDepth} hops, checking each reached library method for missing
     * android.* shim references. App-only missing references were already reported
     * by {@link #scanClass}; this path reports only findings from runtime library
     * classes (e.g. AndroidX compat wrappers) that the app can invoke.
     */
    private static void scanRuntimeWrappers(
            List<File> runtimeJars,
            Map<String, Set<String>> initialTargets,
            Map<String, ClassInfo> desktopandIndex,
            Map<String, ClassInfo> libraryIndex,
            Map<String, ClassInfo> moduleIndex,
            GapMaps libraryGaps,
            int[] wrapperStats,
            int maxDepth) throws IOException {
        if (runtimeJars.isEmpty() || initialTargets.isEmpty() || maxDepth <= 0) return;

        Map<String, Set<String>> pending = new LinkedHashMap<>();
        for (Map.Entry<String, Set<String>> e : initialTargets.entrySet()) {
            pending.put(e.getKey(), new TreeSet<>(e.getValue()));
        }
        Set<String> scannedTargets = new HashSet<>();
        Set<String> verifiedWrapperClasses = new HashSet<>();

        for (int depth = 0; depth < maxDepth && !pending.isEmpty(); depth++) {
            // Group pending targets by declaring class owner.
            Map<String, Map<String, Set<String>>> byOwner = new LinkedHashMap<>();
            for (Map.Entry<String, Set<String>> e : pending.entrySet()) {
                String target = e.getKey();
                int dot = target.indexOf('.');
                if (dot <= 0) continue;
                String owner = target.substring(0, dot);
                String methodKey = target.substring(dot + 1);
                String classKey = owner + "#" + methodKey;
                if (scannedTargets.contains(classKey)) continue;
                scannedTargets.add(classKey);
                byOwner.computeIfAbsent(owner, k -> new LinkedHashMap<>())
                        .put(methodKey, e.getValue());
            }
            if (byOwner.isEmpty()) break;

            Map<String, Set<String>> next = new LinkedHashMap<>();
            for (File jar : runtimeJars) {
                try (JarFile jf = new JarFile(jar)) {
                    Enumeration<JarEntry> entries = jf.entries();
                    while (entries.hasMoreElements()) {
                        JarEntry entry = entries.nextElement();
                        String entryName = entry.getName();
                        if (entry.isDirectory() || !entryName.endsWith(".class")) continue;
                        String internalName = entryName.substring(0, entryName.length() - 6);
                        if (internalName.equals("androidx/activity/compose/ComponentActivityKt")) continue;
                        Map<String, Set<String>> targetMethods = byOwner.remove(internalName);
                        if (targetMethods == null) continue;
                        if (moduleIndex.containsKey(internalName) || desktopandIndex.containsKey(internalName)) continue;
                        byte[] bytes;
                        try (InputStream is = jf.getInputStream(entry)) {
                            bytes = is.readAllBytes();
                        }
                        boolean firstClassVisit = verifiedWrapperClasses.add(internalName);
                        scanLibraryWrapperClass(bytes, internalName, targetMethods, firstClassVisit, desktopandIndex,
                                libraryIndex, moduleIndex, libraryGaps, wrapperStats, next);
                    }
                }
            }
            pending = next;
        }
    }

    private static void scanLibraryWrapperClass(
            byte[] bytes,
            String expectedInternalName,
            Map<String, Set<String>> targetMethods,
            boolean firstClassVisit,
            Map<String, ClassInfo> desktopandIndex,
            Map<String, ClassInfo> libraryIndex,
            Map<String, ClassInfo> moduleIndex,
            GapMaps gaps,
            int[] wrapperStats,
            Map<String, Set<String>> nextTargets) {
        ClassReader cr = new ClassReader(bytes);
        String clsName = cr.getClassName();
        if (!clsName.equals(expectedInternalName)) return;
        if (clsName.startsWith("android/") || clsName.startsWith("desktopand/")) return;

        // Representative app caller for class-level checks (<clinit>, fields, verifier checks).
        String classFirstCaller = "<unknown>";
        Set<String> allClassCallers = new TreeSet<>();
        for (Set<String> cs : targetMethods.values()) {
            allClassCallers.addAll(cs);
        }
        if (!allClassCallers.isEmpty()) {
            classFirstCaller = allClassCallers.iterator().next();
        }
        final String classCallerSuffix = " <- " + classFirstCaller;

        boolean[] classCounted = new boolean[] { false };
        cr.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
                if (!firstClassVisit) return;
                // Class must resolve its supertype/interfaces when loaded.
                checkAndroidType(superName, clsName + classCallerSuffix, gaps.classes, desktopandIndex);
                if (interfaces != null) {
                    for (String i : interfaces) {
                        checkAndroidType(i, clsName + classCallerSuffix, gaps.classes, desktopandIndex);
                    }
                }
            }

            @Override
            public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
                if (firstClassVisit) {
                    checkAndroidDescriptor(descriptor, clsName + "." + name + classCallerSuffix, gaps.classes, desktopandIndex);
                }
                return null;
            }

            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                String methodKey = name + descriptor;
                Set<String> appCallers = targetMethods.get(methodKey);
                boolean isClinit = firstClassVisit && "<clinit>".equals(name) && "()V".equals(descriptor);
                if ((access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) != 0) return null;

                if (appCallers == null && !isClinit) {
                    // Uncalled method on a reached library class: the JVM verifier still
                    // verifies every method of the class on first use (loading catch types
                    // and android.* classes referenced in assignability/signature checks,
                    // e.g. ActivityCompat.setEnterSharedElementCallback -> SharedElementCallback).
                    if (!firstClassVisit) return null;
                    String verifierLabel = clsName + "." + methodKey + " [verify]" + classCallerSuffix;
                    checkAndroidDescriptor(descriptor, verifierLabel, gaps.classes, desktopandIndex);
                    return new MethodVisitor(Opcodes.ASM9) {
                        @Override
                        public void visitTryCatchBlock(org.objectweb.asm.Label start, org.objectweb.asm.Label end,
                                org.objectweb.asm.Label handler, String type) {
                            if (type != null) checkAndroidType(type, verifierLabel, gaps.classes, desktopandIndex);
                        }

                        @Override
                        public void visitTypeInsn(int opcode, String type) {
                            checkAndroidType(type, verifierLabel, gaps.classes, desktopandIndex);
                        }

                        @Override
                        public void visitMethodInsn(int opcode, String owner, String mname, String mdesc, boolean isInterface) {
                            checkAndroidType(owner, verifierLabel, gaps.classes, desktopandIndex);
                            checkAndroidDescriptor(mdesc, verifierLabel, gaps.classes, desktopandIndex);
                        }

                        @Override
                        public void visitFieldInsn(int opcode, String owner, String fname, String fdesc) {
                            checkAndroidType(owner, verifierLabel, gaps.classes, desktopandIndex);
                            checkAndroidDescriptor(fdesc, verifierLabel, gaps.classes, desktopandIndex);
                        }
                    };
                }

                Set<String> effectiveCallers = (appCallers != null) ? appCallers : allClassCallers;
                if (!classCounted[0]) {
                    classCounted[0] = true;
                    wrapperStats[0]++;
                }
                wrapperStats[1]++;
                String firstAppCaller = effectiveCallers.isEmpty() ? "<unknown>" : effectiveCallers.iterator().next();
                String callerLabel = clsName + "." + methodKey + " <- " + firstAppCaller;

                checkAndroidDescriptor(descriptor, callerLabel, gaps.classes, desktopandIndex);

                return new MethodVisitor(Opcodes.ASM9) {
                    void checkType(String owner) {
                        checkAndroidType(owner, callerLabel, gaps.classes, desktopandIndex);
                    }

                    void checkDesc(String desc) {
                        checkAndroidDescriptor(desc, callerLabel, gaps.classes, desktopandIndex);
                    }

                    void checkTypeObj(Type t) {
                        while (t.getSort() == Type.ARRAY) t = t.getElementType();
                        if (t.getSort() == Type.OBJECT) checkType(t.getInternalName());
                    }

                    void collectTarget(String owner, String mname, String mdesc) {
                        if (owner == null || owner.startsWith("[") || isAndroidFrameworkType(owner)) return;
                        String target = resolveLibraryMethodTarget(owner, mname, mdesc, moduleIndex, libraryIndex);
                        if (target == null) return;
                        String classKey = target;
                        if (nextTargets.containsKey(classKey)) {
                            nextTargets.get(classKey).addAll(effectiveCallers);
                        } else {
                            nextTargets.put(classKey, new TreeSet<>(effectiveCallers));
                        }
                    }

                    @Override
                    public void visitTryCatchBlock(org.objectweb.asm.Label start, org.objectweb.asm.Label end,
                            org.objectweb.asm.Label handler, String type) {
                        if (type != null) checkType(type);
                    }

                    @Override
                    public void visitTypeInsn(int opcode, String type) {
                        checkType(type);
                    }

                    @Override
                    public void visitLdcInsn(Object value) {
                        if (value instanceof Type) checkTypeObj((Type) value);
                    }

                    @Override
                    public void visitInvokeDynamicInsn(String name, String desc, Handle bsm, Object... bsmArgs) {
                        checkDesc(desc);
                        for (Object arg : bsmArgs) {
                            if (arg instanceof Handle) {
                                Handle h = (Handle) arg;
                                checkType(h.getOwner());
                                checkDesc(h.getDesc());
                                if ((h.getTag() >= Opcodes.H_INVOKEVIRTUAL && h.getTag() <= Opcodes.H_INVOKEINTERFACE)
                                        || h.getTag() == Opcodes.H_NEWINVOKESPECIAL) {
                                    collectTarget(h.getOwner(), h.getName(), h.getDesc());
                                }
                            } else if (arg instanceof Type) {
                                checkTypeObj((Type) arg);
                            }
                        }
                    }

                    @Override
                    public void visitMethodInsn(int opcode, String owner, String mname, String mdesc, boolean isInterface) {
                        checkType(owner);
                        checkDesc(mdesc);
                        if (isAndroidFrameworkType(owner)) {
                            if (desktopandIndex.containsKey(owner)) {
                                String key = mname + mdesc;
                                if (!hasMethod(owner, key, desktopandIndex, libraryIndex, new HashSet<>())) {
                                    gaps.methods.computeIfAbsent(owner + "." + key, k -> new TreeSet<>())
                                            .add(callerLabel);
                                }
                            }
                        } else {
                            collectTarget(owner, mname, mdesc);
                        }
                    }

                    @Override
                    public void visitFieldInsn(int opcode, String owner, String fname, String fdesc) {
                        checkType(owner);
                        checkDesc(fdesc);
                        if (isAndroidFrameworkType(owner) && desktopandIndex.containsKey(owner)) {
                            String key = fname + ":" + fdesc;
                            if (!hasField(owner, key, desktopandIndex, libraryIndex, new HashSet<>())) {
                                gaps.fields.computeIfAbsent(owner + "." + key, k -> new TreeSet<>())
                                        .add(callerLabel);
                            }
                        }
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
    }

    private static void checkAndroidType(
            String owner, String caller, Map<String, Set<String>> missingClasses,
            Map<String, ClassInfo> desktopandIndex) {
        if (owner == null) return;
        if (owner.startsWith("[")) {
            Type t = Type.getType(owner);
            while (t.getSort() == Type.ARRAY) t = t.getElementType();
            if (t.getSort() != Type.OBJECT) return;
            owner = t.getInternalName();
        }
        if (isAndroidFrameworkType(owner) && !desktopandIndex.containsKey(owner)) {
            missingClasses.computeIfAbsent(owner, k -> new TreeSet<>()).add(caller);
        }
    }

    private static void checkAndroidDescriptor(
            String desc, String caller, Map<String, Set<String>> missingClasses,
            Map<String, ClassInfo> desktopandIndex) {
        if (desc == null) return;
        if (desc.startsWith("(")) {
            for (Type arg : Type.getArgumentTypes(desc)) {
                Type t = arg;
                while (t.getSort() == Type.ARRAY) t = t.getElementType();
                if (t.getSort() == Type.OBJECT) checkAndroidType(t.getInternalName(), caller, missingClasses, desktopandIndex);
            }
            Type ret = Type.getReturnType(desc);
            while (ret.getSort() == Type.ARRAY) ret = ret.getElementType();
            if (ret.getSort() == Type.OBJECT) checkAndroidType(ret.getInternalName(), caller, missingClasses, desktopandIndex);
        } else {
            Type t = Type.getType(desc);
            while (t.getSort() == Type.ARRAY) t = t.getElementType();
            if (t.getSort() == Type.OBJECT) checkAndroidType(t.getInternalName(), caller, missingClasses, desktopandIndex);
        }
    }

    private static boolean isAndroidxType(String internalName) {
        return internalName != null && internalName.startsWith("androidx/");
    }

    private static boolean hasRuntimeMethod(String owner, String methodKey, Map<String, ClassInfo> runtimeIndex, Set<String> visited) {
        if (owner == null || !visited.add(owner)) return false;
        ClassInfo ci = runtimeIndex.get(owner);
        if (ci == null) return !isAndroidxType(owner) && !isAndroidFrameworkType(owner) && jdkHasMethod(owner, methodKey);
        if (ci.methods.contains(methodKey)) return true;
        if (hasRuntimeMethod(ci.superName, methodKey, runtimeIndex, visited)) return true;
        for (String iface : ci.interfaces) {
            if (hasRuntimeMethod(iface, methodKey, runtimeIndex, visited)) return true;
        }
        return false;
    }

    private static boolean hasRuntimeField(String owner, String fieldKey, Map<String, ClassInfo> runtimeIndex, Set<String> visited) {
        if (owner == null || !visited.add(owner)) return false;
        ClassInfo ci = runtimeIndex.get(owner);
        if (ci == null) return false;
        if (ci.fields.contains(fieldKey)) return true;
        if (hasRuntimeField(ci.superName, fieldKey, runtimeIndex, visited)) return true;
        for (String iface : ci.interfaces) {
            if (hasRuntimeField(iface, fieldKey, runtimeIndex, visited)) return true;
        }
        return false;
    }

    private static void scanAndroidxLinkage(
            Set<File> scanTargets,
            List<File> runtimeJars,
            Map<String, Set<String>> initialTargets,
            Map<String, ClassInfo> desktopandIndex,
            Map<String, ClassInfo> runtimeIndex,
            Map<String, ClassInfo> moduleIndex,
            GapMaps gaps,
            int maxDepth) throws IOException {
        for (File target : scanTargets) {
            if (!target.exists()) continue;
            if (target.isDirectory()) {
                try (Stream<Path> walk = Files.walk(target.toPath())) {
                    for (Path p : (Iterable<Path>) walk.filter(f -> f.toString().endsWith(".class"))::iterator) {
                        scanClassForAndroidx(Files.readAllBytes(p), null, runtimeIndex, gaps);
                    }
                }
            } else if (target.isFile() && target.getName().endsWith(".jar")) {
                try (JarFile jf = new JarFile(target)) {
                    Enumeration<JarEntry> entries = jf.entries();
                    while (entries.hasMoreElements()) {
                        JarEntry entry = entries.nextElement();
                        if (!entry.isDirectory() && entry.getName().endsWith(".class")) {
                            try (InputStream is = jf.getInputStream(entry)) {
                                scanClassForAndroidx(is.readAllBytes(), null, runtimeIndex, gaps);
                            }
                        }
                    }
                }
            }
        }

        if (runtimeJars.isEmpty() || initialTargets.isEmpty() || maxDepth <= 0) return;
        Map<String, Set<String>> pending = new LinkedHashMap<>();
        for (Map.Entry<String, Set<String>> e : initialTargets.entrySet()) {
            pending.put(e.getKey(), new TreeSet<>(e.getValue()));
        }
        Set<String> scanned = new HashSet<>();
        for (int depth = 0; depth < maxDepth && !pending.isEmpty(); depth++) {
            Map<String, Map<String, Set<String>>> byOwner = new LinkedHashMap<>();
            for (Map.Entry<String, Set<String>> e : pending.entrySet()) {
                String target = e.getKey();
                int dot = target.indexOf('.');
                if (dot <= 0) continue;
                String owner = target.substring(0, dot);
                String methodKey = target.substring(dot + 1);
                if (!scanned.add(owner + "#" + methodKey)) continue;
                byOwner.computeIfAbsent(owner, k -> new LinkedHashMap<>()).put(methodKey, e.getValue());
            }
            if (byOwner.isEmpty()) break;
            Map<String, Set<String>> next = new LinkedHashMap<>();
            for (File jar : runtimeJars) {
                try (JarFile jf = new JarFile(jar)) {
                    Enumeration<JarEntry> entries = jf.entries();
                    while (entries.hasMoreElements()) {
                        JarEntry entry = entries.nextElement();
                        String entryName = entry.getName();
                        if (entry.isDirectory() || !entryName.endsWith(".class")) continue;
                        String internalName = entryName.substring(0, entryName.length() - 6);
                        if (internalName.equals("androidx/activity/compose/ComponentActivityKt")) continue;
                        Map<String, Set<String>> targetMethods = byOwner.remove(internalName);
                        if (targetMethods == null || moduleIndex.containsKey(internalName) || desktopandIndex.containsKey(internalName)) continue;
                        try (InputStream is = jf.getInputStream(entry)) {
                            byte[] bytes = is.readAllBytes();
                            scanClassForAndroidx(bytes, targetMethods, runtimeIndex, gaps);
                            collectNextTargets(bytes, targetMethods, moduleIndex, runtimeIndex, next);
                        }
                    }
                }
            }
            pending = next;
        }
    }

    private static void collectNextTargets(
            byte[] bytes,
            Map<String, Set<String>> targetMethods,
            Map<String, ClassInfo> moduleIndex,
            Map<String, ClassInfo> runtimeIndex,
            Map<String, Set<String>> next) {
        ClassReader cr = new ClassReader(bytes);
        cr.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                Set<String> callers = targetMethods.get(name + descriptor);
                if (callers == null || (access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) != 0) return null;
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitMethodInsn(int opcode, String owner, String mname, String mdesc, boolean isInterface) {
                        if (owner == null || owner.startsWith("[") || isAndroidFrameworkType(owner)) return;
                        String t = resolveLibraryMethodTarget(owner, mname, mdesc, moduleIndex, runtimeIndex);
                        if (t != null) {
                            next.computeIfAbsent(t, k -> new TreeSet<>()).addAll(callers);
                        }
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
    }

    private static void scanClassForAndroidx(
            byte[] bytes,
            Map<String, Set<String>> filterMethods,
            Map<String, ClassInfo> runtimeIndex,
            GapMaps gaps) {
        ClassReader cr = new ClassReader(bytes);
        String clsName = cr.getClassName();
        if (filterMethods == null && isDesktopUnusedRoot(clsName)) {
            return;
        }
        cr.accept(new ClassVisitor(Opcodes.ASM9) {
            private void checkAxType(String owner, String caller) {
                if (owner == null) return;
                if (owner.startsWith("[")) {
                    Type t = Type.getType(owner);
                    while (t.getSort() == Type.ARRAY) t = t.getElementType();
                    if (t.getSort() != Type.OBJECT) return;
                    owner = t.getInternalName();
                }
                if (isAndroidxType(owner) && !runtimeIndex.containsKey(owner)) {
                    gaps.classes.computeIfAbsent(owner, k -> new TreeSet<>()).add(caller);
                }
            }

            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                String methodKey = name + descriptor;
                String caller;
                if (filterMethods != null) {
                    Set<String> appCallers = filterMethods.get(methodKey);
                    if (appCallers == null) return null;
                    String first = appCallers.isEmpty() ? "<unknown>" : appCallers.iterator().next();
                    caller = clsName + "." + methodKey + " <- " + first;
                } else {
                    caller = clsName + "." + methodKey;
                }
                if ((access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) != 0) return null;
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitTypeInsn(int opcode, String type) {
                        checkAxType(type, caller);
                    }

                    @Override
                    public void visitMethodInsn(int opcode, String owner, String mname, String mdesc, boolean isInterface) {
                        checkAxType(owner, caller);
                        if (isAndroidxType(owner) && runtimeIndex.containsKey(owner)) {
                            String mkey = mname + mdesc;
                            if (!hasRuntimeMethod(owner, mkey, runtimeIndex, new HashSet<>())) {
                                gaps.methods.computeIfAbsent(owner + "." + mkey, k -> new TreeSet<>()).add(caller);
                            }
                        }
                    }

                    @Override
                    public void visitFieldInsn(int opcode, String owner, String fname, String fdesc) {
                        checkAxType(owner, caller);
                        if (isAndroidxType(owner) && runtimeIndex.containsKey(owner)) {
                            String fkey = fname + ":" + fdesc;
                            if (!hasRuntimeField(owner, fkey, runtimeIndex, new HashSet<>())) {
                                gaps.fields.computeIfAbsent(owner + "." + fkey, k -> new TreeSet<>()).add(caller);
                            }
                        }
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
    }
}
