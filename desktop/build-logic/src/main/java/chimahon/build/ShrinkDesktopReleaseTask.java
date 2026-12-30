package chimahon.build;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.Classpath;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.TaskAction;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

/**
 * Merges desktop program jars in exact runtime classpath order (deduplicating
 * shadowed Android classes and merging META-INF/services providers) and runs
 * R8 in JVM --classfile mode to shrink unused bytecode for the desktop release.
 */
public abstract class ShrinkDesktopReleaseTask extends DefaultTask {

    @Classpath
    public abstract ConfigurableFileCollection getProgramJars();

    @Classpath
    public abstract ConfigurableFileCollection getLibraryJars();

    @Classpath
    public abstract ConfigurableFileCollection getR8Classpath();

    @InputFiles
    public abstract ConfigurableFileCollection getRulesFiles();

    @OutputFile
    public abstract RegularFileProperty getOutputJar();

    @TaskAction
    public void shrink() throws Exception {
        File outJar = getOutputJar().get().getAsFile();
        File workDir = new File(outJar.getParentFile(), "r8-work");
        workDir.mkdirs();
        File mergedInput = new File(workDir, "program-merged.jar");
        File serviceKeepRules = new File(workDir, "services-keep.pro");

        long rawBytes = 0L;
        List<File> orderedProgramJars = new ArrayList<>();
        Set<String> seenJarPaths = new HashSet<>();
        for (File f : getProgramJars().getFiles()) {
            if (f != null && f.isFile() && f.getName().endsWith(".jar")) {
                String canon = f.getCanonicalPath();
                if (seenJarPaths.add(canon)) {
                    orderedProgramJars.add(f);
                    rawBytes += f.length();
                }
            }
        }

        // Merge program jars in precedence order so shadowed classes never cause
        // duplicate-class errors in R8, while combining META-INF/services/*.
        Map<String, LinkedHashSet<String>> services = new LinkedHashMap<>();
        Set<String> writtenEntries = new HashSet<>();
        try (JarOutputStream jos = new JarOutputStream(new BufferedOutputStream(new FileOutputStream(mergedInput)))) {
            for (File jar : orderedProgramJars) {
                try (JarFile jf = new JarFile(jar)) {
                    Enumeration<JarEntry> entries = jf.entries();
                    while (entries.hasMoreElements()) {
                        JarEntry entry = entries.nextElement();
                        String name = entry.getName();
                        if (entry.isDirectory()) continue;
                        if (name.equals("META-INF/MANIFEST.MF")
                                || name.endsWith(".SF")
                                || name.endsWith(".DSA")
                                || name.endsWith(".RSA")
                                || name.equals("module-info.class")
                                || name.startsWith("META-INF/versions/")
                                // Never let legacy jars (e.g. xml-apis) shadow JDK java.xml classes
                                // in R8 program inputs, or R8 can rewrite their return types.
                                || name.startsWith("javax/xml/")
                                || name.startsWith("org/w3c/dom/")
                                || name.startsWith("org/xml/sax/")) {
                            continue;
                        }
                        if (name.startsWith("META-INF/services/") && name.length() > "META-INF/services/".length()) {
                            String text = readUtf8(jf, entry);
                            LinkedHashSet<String> lines = services.computeIfAbsent(name, k -> new LinkedHashSet<>());
                            for (String line : text.split("\\r?\\n")) {
                                String trimmed = line.trim();
                                if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
                                    lines.add(trimmed);
                                }
                            }
                            continue;
                        }
                        if (!writtenEntries.add(name)) continue;
                        JarEntry outEntry = new JarEntry(name);
                        outEntry.setTime(0L);
                        jos.putNextEntry(outEntry);
                        try (InputStream is = jf.getInputStream(entry)) {
                            is.transferTo(jos);
                        }
                        jos.closeEntry();
                    }
                }
            }
            for (Map.Entry<String, LinkedHashSet<String>> e : services.entrySet()) {
                JarEntry outEntry = new JarEntry(e.getKey());
                outEntry.setTime(0L);
                jos.putNextEntry(outEntry);
                String body = String.join("\n", e.getValue()) + "\n";
                jos.write(body.getBytes(StandardCharsets.UTF_8));
                jos.closeEntry();
            }
        }

        // Generate keep rules for all discovered META-INF/services providers.
        StringBuilder keepSb = new StringBuilder();
        for (LinkedHashSet<String> providers : services.values()) {
            for (String impl : providers) {
                if (!impl.contains(" ")) {
                    keepSb.append("-keep class ").append(impl).append(" { *; }\n");
                }
            }
        }
        Files.writeString(serviceKeepRules.toPath(), keepSb.toString(), StandardCharsets.UTF_8);

        if (outJar.exists()) outJar.delete();
        if (outJar.getParentFile() != null) outJar.getParentFile().mkdirs();
        File r8OutJar = new File(workDir, "r8-classes.jar");
        if (r8OutJar.exists()) r8OutJar.delete();

        String javaExe = resolveJavaExe();
        String r8Cp = joinPaths(getR8Classpath().getFiles());
        String r8Xmx = System.getProperty("chimahon.r8.xmx", "3g");
        List<String> cmd = new ArrayList<>();
        cmd.add(javaExe);
        cmd.add("-Xmx" + r8Xmx);
        cmd.add("-cp");
        cmd.add(r8Cp);
        cmd.add("com.android.tools.r8.R8");
        cmd.add("--release");
        cmd.add("--classfile");
        cmd.add("--lib");
        cmd.add(System.getProperty("java.home"));
        for (File lib : getLibraryJars().getFiles()) {
            if (lib != null && lib.isFile() && lib.getName().endsWith(".jar")) {
                cmd.add("--lib");
                cmd.add(lib.getAbsolutePath());
            }
        }
        for (File rules : getRulesFiles().getFiles()) {
            if (rules != null && rules.isFile()) {
                cmd.add("--pg-conf");
                cmd.add(rules.getAbsolutePath());
            }
        }
        cmd.add("--pg-conf");
        cmd.add(serviceKeepRules.getAbsolutePath());
        cmd.add("--output");
        cmd.add(r8OutJar.getAbsolutePath());
        cmd.add(mergedInput.getAbsolutePath());

        getLogger().lifecycle("shrinkRelease: running R8 --classfile on {} program jars ({} MB raw)...",
                orderedProgramJars.size(), String.format("%.1f", rawBytes / (1024.0 * 1024.0)));

        ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true);
        Process proc = pb.start();
        String output;
        try (InputStream is = proc.getInputStream()) {
            output = new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
        int exit = proc.waitFor();
        if (exit != 0 || !r8OutJar.isFile()) {
            throw new GradleException("R8 --classfile failed (exit " + exit + "):\n" + output);
        }

        // Combine R8-shrunk bytecode with all non-.class resources from mergedInput
        // (publicsuffixes.gz, MOKO resources, META-INF/services, fonts, properties).
        Set<String> finalEntries = new HashSet<>();
        try (JarOutputStream jos = new JarOutputStream(new BufferedOutputStream(new FileOutputStream(outJar)))) {
            try (JarFile r8Jar = new JarFile(r8OutJar)) {
                Enumeration<JarEntry> entries = r8Jar.entries();
                while (entries.hasMoreElements()) {
                    JarEntry entry = entries.nextElement();
                    if (entry.isDirectory()) continue;
                    String name = entry.getName();
                    if (!finalEntries.add(name)) continue;
                    JarEntry outEntry = new JarEntry(name);
                    outEntry.setTime(0L);
                    jos.putNextEntry(outEntry);
                    try (InputStream is = r8Jar.getInputStream(entry)) {
                        is.transferTo(jos);
                    }
                    jos.closeEntry();
                }
            }
            try (JarFile resJar = new JarFile(mergedInput)) {
                Enumeration<JarEntry> entries = resJar.entries();
                while (entries.hasMoreElements()) {
                    JarEntry entry = entries.nextElement();
                    if (entry.isDirectory()) continue;
                    String name = entry.getName();
                    if (name.endsWith(".class") || name.endsWith(".kotlin_module")) continue;
                    if (!finalEntries.add(name)) continue;
                    JarEntry outEntry = new JarEntry(name);
                    outEntry.setTime(0L);
                    jos.putNextEntry(outEntry);
                    try (InputStream is = resJar.getInputStream(entry)) {
                        is.transferTo(jos);
                    }
                    jos.closeEntry();
                }
            }
        }

        getLogger().lifecycle("shrinkRelease: R8 OK — {} MB raw -> {} MB shrunk ({}% saved)",
                String.format("%.1f", rawBytes / (1024.0 * 1024.0)),
                String.format("%.1f", outJar.length() / (1024.0 * 1024.0)),
                String.format("%.1f", rawBytes > 0 ? (1.0 - (double) outJar.length() / rawBytes) * 100.0 : 0.0));
    }

    private static String readUtf8(JarFile jf, JarEntry entry) throws IOException {
        try (InputStream is = jf.getInputStream(entry)) {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            is.transferTo(baos);
            return baos.toString(StandardCharsets.UTF_8);
        }
    }

    private static String resolveJavaExe() {
        boolean isWin = System.getProperty("os.name").toLowerCase().contains("win");
        File f = new File(System.getProperty("java.home"), isWin ? "bin/java.exe" : "bin/java");
        return f.isFile() ? f.getAbsolutePath() : "java";
    }

    private static String joinPaths(Set<File> files) {
        StringBuilder sb = new StringBuilder();
        for (File f : files) {
            if (f == null || !f.exists()) continue;
            if (sb.length() > 0) sb.append(File.pathSeparatorChar);
            sb.append(f.getAbsolutePath());
        }
        return sb.toString();
    }
}
