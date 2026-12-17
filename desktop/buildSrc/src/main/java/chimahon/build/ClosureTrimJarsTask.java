package chimahon.build;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.TaskAction;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Repacks allowlisted library jars keeping only classes reachable from the
 * application (root jars) plus META-INF/services providers, computed over
 * the union graph of every shipped jar. Edges are scanned from class bytes
 * (slash and dotted internal names), which over-approximates real linkage
 * (string literals count too) — the safe direction for a trimmer. Non-class
 * entries (resources, natives, kotlin_module, ...) are copied verbatim.
 * This is the deterministic desktop analogue of release shrinking for the
 * big leaf jars (e.g. material-icons-extended: 11105 classes, ~220 used);
 * it replaces the need for R8 on those jars. Duplicated classes across
 * jars merge their edges (union), again the safe direction.
 */
public abstract class ClosureTrimJarsTask extends DefaultTask {

    /** Jars whose classes are reachability roots (app.jar + patched lib-first jars). */
    @InputFiles
    public abstract ConfigurableFileCollection getRootJars();

    /** Every jar that will ship in lib/ (graph + services + trim candidates). */
    @InputFiles
    public abstract ConfigurableFileCollection getAllJars();

    /** Ant-style filename globs of jars to actually repack trimmed. */
    @Input
    public abstract ListProperty<String> getTrimPatterns();

    @OutputDirectory
    public abstract DirectoryProperty getOutputDir();

    // NOTE: no lookbehind here. A Utf8 entry's length low byte often is an
    // ASCII letter/digit; a lookbehind would reject those matches entirely,
    // while plain leftmost matching only pollutes the token when that byte
    // is alphanumeric (dropped later by retainAll) and still matches when it
    // is not. The inner/outer name closure below covers the polluted cases
    // (e.g. lambda inner classes named only in such a Utf8 entry).
    private static final Pattern SLASH_NAME =
        Pattern.compile("[a-zA-Z_$][a-zA-Z0-9_$]*(?:/[a-zA-Z_$][a-zA-Z0-9_$]*)+");
    // Descriptor form L<internal name>; — classes used only as signature types.
    private static final Pattern DESCRIPTOR_NAME =
        Pattern.compile("L([a-zA-Z_$][a-zA-Z0-9_$]*(?:/[a-zA-Z_$][a-zA-Z0-9_$]*)+);");
    private static final Pattern DOTTED_NAME =
        Pattern.compile("[a-zA-Z_$][a-zA-Z0-9_$]*(?:\\.[a-zA-Z_$][a-zA-Z0-9_$]*)+");

    @TaskAction
    public void trim() throws Exception {
        File outDir = getOutputDir().get().getAsFile();
        deleteRecursively(outDir);
        Files.createDirectories(outDir.toPath());

        List<File> roots = new ArrayList<>(getRootJars().getFiles());
        List<File> all = new ArrayList<>(getAllJars().getFiles());
        List<Pattern> trimGlobs = new ArrayList<>();
        for (String g : getTrimPatterns().get()) trimGlobs.add(globToPattern(g));

        // union of every jar scanned for the graph
        Map<String, File> scanSet = new java.util.LinkedHashMap<>();
        for (File f : all) scanSet.put(f.getAbsolutePath(), f);
        for (File f : roots) scanSet.put(f.getAbsolutePath(), f);

        Set<String> allClasses = new HashSet<>();
        Set<String> serviceRoots = new HashSet<>();
        Map<String, Set<String>> edges = new HashMap<>();
        Map<String, Set<String>> classesByJarPath = new HashMap<>();
        Set<String> rootClasses = new HashSet<>();

        for (File jar : scanSet.values()) {
            Set<String> jarClasses = new HashSet<>();
            try (ZipFile zip = new ZipFile(jar)) {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry e = entries.nextElement();
                    String name = e.getName();
                    if (name.endsWith(".class")) {
                        String className = name.substring(0, name.length() - 6);
                        jarClasses.add(className);
                        allClasses.add(className);
                        byte[] bytes = zip.getInputStream(e).readAllBytes();
                        Set<String> refs = new HashSet<>();
                        String text = new String(bytes, StandardCharsets.ISO_8859_1);
                        Matcher slash = SLASH_NAME.matcher(text);
                        while (slash.find()) refs.add(slash.group());
                        Matcher descriptor = DESCRIPTOR_NAME.matcher(text);
                        while (descriptor.find()) refs.add(descriptor.group(1));
                        Matcher dotted = DOTTED_NAME.matcher(text);
                        while (dotted.find()) refs.add(dotted.group().replace('.', '/'));
                        edges.computeIfAbsent(className, k -> new HashSet<>()).addAll(refs);
                    } else if (name.startsWith("META-INF/services/") && name.indexOf('/', 17) < 0) {
                        String body = new String(zip.getInputStream(e).readAllBytes(), StandardCharsets.UTF_8);
                        for (String line : body.split("\\R")) {
                            String provider = line.split("#")[0].trim();
                            if (!provider.isEmpty()) serviceRoots.add(provider.replace('.', '/'));
                        }
                    }
                }
            }
            classesByJarPath.put(jar.getAbsolutePath(), jarClasses);
        }
        // Restrict edges to known classes, recovering tokens polluted by a
        // leading byte: a Utf8 entry whose length low byte is alphanumeric
        // (or a descriptor's 'L') merges into the regex match as an extra
        // first character (e.g. "Dandroidx/compose/runtime/SnapshotStateKt__...").
        // Such a token is accepted if dropping its first character yields a
        // real shipped class; false positives are impossible by construction.
        edges.values().forEach(refs -> {
            Set<String> fixed = new HashSet<>();
            for (String r : refs) {
                if (allClasses.contains(r)) fixed.add(r);
                else if (r.length() > 1 && allClasses.contains(r.substring(1))) fixed.add(r.substring(1));
            }
            refs.clear();
            refs.addAll(fixed);
        });

        for (File r : roots) {
            Set<String> cs = classesByJarPath.get(r.getAbsolutePath());
            if (cs != null) rootClasses.addAll(cs);
        }
        rootClasses.addAll(serviceRoots);
        rootClasses.retainAll(allClasses);

        Set<String> keep = new HashSet<>(rootClasses);
        ArrayDeque<String> stack = new ArrayDeque<>(rootClasses);

        // Fixpoint of (a) byte-scan edges and (b) inner/outer name closure.
        // Both are needed iteratively: Kotlin lambda/anonymous/companion and
        // switch-map classes are often reachable only through their outer
        // class (the outer's Utf8 entry for the inner name can also be
        // missed by the byte scan when its length byte pollutes the match),
        // and inners added by name then contribute their own edges (e.g.
        // Application_desktopKt$awaitApplication$2 -> YieldFrameClock), whose
        // targets in turn keep their inners.
        java.util.TreeSet<String> sortedAll = new java.util.TreeSet<>(allClasses);
        boolean changed = true;
        while (changed) {
            changed = false;
            while (!stack.isEmpty()) {
                String c = stack.pop();
                Set<String> refs = edges.get(c);
                if (refs == null) continue;
                for (String t : refs) {
                    if (keep.add(t)) { stack.push(t); changed = true; }
                }
            }
            for (String k : new ArrayList<>(keep)) {
                String cur = k;
                int idx;
                while ((idx = cur.lastIndexOf('$')) > 0) {
                    cur = cur.substring(0, idx);
                    if (allClasses.contains(cur) && keep.add(cur)) { stack.push(cur); changed = true; }
                }
                String prefix = k + "$";
                for (String cand : sortedAll.subSet(prefix, prefix + "\uffff")) {
                    if (keep.add(cand)) { stack.push(cand); changed = true; }
                }
            }
        }

        for (File jar : all) {
            String fileName = jar.getName();
            boolean match = false;
            for (Pattern p : trimGlobs) {
                if (p.matcher(fileName).matches()) { match = true; break; }
            }
            if (!match) continue;
            File out = new File(outDir, fileName);
            int total = 0;
            int kept = 0;
            try (ZipFile zip = new ZipFile(jar);
                 OutputStream fos = Files.newOutputStream(out.toPath());
                 ZipOutputStream zos = new ZipOutputStream(fos)) {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry e = entries.nextElement();
                    String name = e.getName();
                    boolean isClass = name.endsWith(".class");
                    if (isClass) {
                        total++;
                        String className = name.substring(0, name.length() - 6);
                        if (!keep.contains(className)) continue;
                        kept++;
                    }
                    ZipEntry copy = new ZipEntry(name);
                    copy.setTime(e.getTime());
                    copy.setMethod(ZipEntry.DEFLATED);
                    zos.putNextEntry(copy);
                    zip.getInputStream(e).transferTo(zos);
                    zos.closeEntry();
                }
            }
            getLogger().lifecycle("trimLibJars: {} kept {}/{} classes ({} -> {} KB)",
                fileName, kept, total, jar.length() / 1024, out.length() / 1024);
        }
    }

    private static Pattern globToPattern(String glob) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            if (c == '*') sb.append(".*");
            else if (c == '?') sb.append(".");
            else sb.append(Pattern.quote(String.valueOf(c)));
        }
        return Pattern.compile(sb.toString());
    }

    private static void deleteRecursively(File dir) throws IOException {
        if (!dir.exists()) return;
        try (var stream = Files.walk(dir.toPath())) {
            stream.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (IOException ignored) {}
            });
        }
    }
}
