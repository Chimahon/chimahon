package chimahon.build;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Generates the desktop stub sources that AGP would normally generate from
 * resources/layouts: R classes (from every module res root), BuildConfig
 * objects, and ViewBinding-style binding classes for the layouts the app
 * inflates through the desktop LayoutInflater leaf. Binding semantics match
 * the previous hand-written stubs: root is a RecyclerView,
 * generic inflate/bind only set root, and ReaderErrorBinding builds its
 * real views (retry/open-in-webview) programmatically.
 */
public abstract class GenDesktopStubsTask extends DefaultTask {

    @Internal
    public abstract DirectoryProperty getMihonDir();

    @InputFiles
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getResourceFiles();

    @OutputDirectory
    public abstract DirectoryProperty getOutputDir();

    @Input @Optional public abstract Property<String> getAppVersionName();
    @Input @Optional public abstract Property<Integer> getAppVersionCode();
    @Input @Optional public abstract Property<String> getAppBuildTime();
    @Input @Optional public abstract Property<String> getAppBuildType();
    @Input @Optional public abstract Property<String> getAppCommitSha();
    @Input @Optional public abstract Property<String> getAppCommitCount();
    @Input @Optional public abstract Property<Boolean> getAppUpdaterEnabled();

    private static final List<String> R_TYPES = List.of(
        "anim", "array", "attr", "color", "drawable", "id", "layout", "menu",
        "mipmap", "raw", "string", "style", "xml"
    );

    private static final List<String> BINDING_LAYOUTS = List.of(
        "description_adapter_8m", "description_adapter_eh", "description_adapter_la",
        "description_adapter_md", "description_adapter_nh", "description_adapter_pu",
        "dialog_stub_textinput", "download_anime_item", "download_header",
        "download_item", "download_list", "edit_anime_dialog", "edit_manga_dialog",
        "edit_merged_settings_dialog", "edit_merged_settings_header",
        "edit_merged_settings_item", "player_layout", "reader_activity",
        "reader_error", "recommendation_search_bottom_sheet"
    );

    // R fields contributed by AAR dependencies (appcompat/material/cast/
    // aboutlibraries) and generated resources (locales_config) that AGP
    // merges into the app R class but that do not exist under mihon res/.
    // Derived by diffing the previous hand-harvested stub R against a clean
    // scan of mihon resources; keep in sync if app code starts referencing
    // new library resources.
    private static final Map<String, List<String>> EXTRA_R_FIELDS = Map.of(
        "attr", List.of("action", "actionOverflowMenuStyle", "colorAccent", "colorPrimary",
            "editTextStyle", "materialButtonStyle", "preferenceTheme", "state_checked",
            "state_focused", "state_pressed"),
        "drawable", List.of("cast_ic_notification_0", "ic_flag_la", "ic_menu_report_image",
            "quantum_ic_stop_white_24", "stat_sys_download", "stat_sys_download_done", "stat_sys_warning"),
        "id", List.of("content"),
        "layout", List.of("simple_spinner_dropdown_item"),
        "raw", List.of("aboutlibraries"),
        "string", List.of("action_cancel", "action_ok", "action_save", "action_stop",
            "action_web_view", "add_tag", "app_cast_id", "app_name", "artist_hint",
            "author_hint", "cancel", "cancelled", "completed", "description_hint",
            "discord_app_description", "discord_app_description_anime",
            "discord_download_button", "discord_status_browsing", "discord_status_description",
            "discord_status_messing", "discord_status_scrolling", "discord_status_using",
            "download_notifier_downloader_title", "download_notifier_no_network",
            "download_notifier_text_only_wifi", "label_default", "label_library",
            "label_recent_manga", "label_recent_updates", "label_settings", "label_sources",
            "licensed", "manga", "novel_singular", "ok", "on_hiatus", "ongoing",
            "pref_discord_rpc", "publishing_finished", "reading", "screen_lookup_title",
            "sync_complete", "sync_error", "syncing_library", "title", "title_hint",
            "video", "watching"),
        "style", List.of("ThemeOverlay_Material3_MaterialAlertDialog_Centered"),
        "xml", List.of("locales_config")
    );

    private static final Map<String, String> SIMPLE_TAG_TYPES = Map.ofEntries(
        Map.entry("View", "android.view.View"),
        Map.entry("TextView", "android.widget.TextView"),
        Map.entry("EditText", "android.widget.EditText"),
        Map.entry("Button", "android.widget.Button"),
        Map.entry("ImageView", "android.widget.ImageView"),
        Map.entry("ImageButton", "android.widget.ImageButton"),
        Map.entry("Spinner", "android.widget.Spinner"),
        Map.entry("CheckBox", "android.widget.CheckBox"),
        Map.entry("ProgressBar", "android.widget.ProgressBar"),
        Map.entry("LinearLayout", "android.widget.LinearLayout"),
        Map.entry("FrameLayout", "android.widget.FrameLayout"),
        Map.entry("RelativeLayout", "android.widget.RelativeLayout"),
        Map.entry("ScrollView", "android.widget.ScrollView"),
        Map.entry("HorizontalScrollView", "android.widget.HorizontalScrollView"),
        Map.entry("RecyclerView", "androidx.recyclerview.widget.RecyclerView"),
        Map.entry("ConstraintLayout", "androidx.constraintlayout.widget.ConstraintLayout"),
        Map.entry("WebView", "android.webkit.WebView"),
        Map.entry("SurfaceView", "android.view.SurfaceView"),
        Map.entry("RatingBar", "android.widget.RatingBar"),
        Map.entry("SeekBar", "android.widget.SeekBar"),
        Map.entry("Switch", "android.widget.Switch"),
        Map.entry("CompoundButton", "android.widget.CompoundButton"),
        Map.entry("RadioGroup", "android.widget.RadioGroup"),
        Map.entry("RadioButton", "android.widget.RadioButton")
    );

    @TaskAction
    public void generate() throws Exception {
        Path mihon = getMihonDir().get().getAsFile().toPath();
        Path out = getOutputDir().get().getAsFile().toPath();
        List<Path> resRoots = findResRoots(mihon);
        writeR(mihon, resRoots, out);
        writeBuildConfigs(out);
        writeBindings(resRoots, out);
    }

    private List<Path> findResRoots(Path mihon) throws IOException {
        List<Path> roots = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(mihon, 5)) {
            walk.filter(Files::isDirectory)
                .filter(p -> p.getFileName().toString().equals("res"))
                .filter(p -> p.getParent() != null && p.getParent().getFileName().toString().equals("main"))
                .filter(p -> p.getParent().getParent() != null
                    && p.getParent().getParent().getFileName().toString().equals("src"))
                .forEach(p -> {
                    Path rel = mihon.relativize(p);
                    for (Path part : rel) {
                        String s = part.toString();
                        if (s.equals("ref") || s.equals("build") || s.equals("desktop") || s.startsWith(".")) return;
                    }
                    roots.add(p);
                });
        }
        roots.sort(Comparator.comparing(Path::toString));
        return roots;
    }

    private void writeR(Path mihon, List<Path> resRoots, Path out) throws Exception {
        Map<String, Set<String>> byType = new LinkedHashMap<>();
        for (String t : R_TYPES) byType.put(t, new TreeSet<>());
        Pattern idPattern = Pattern.compile("@\\+id/([A-Za-z0-9_]+)");

        for (Path res : resRoots) {
            try (Stream<Path> dirs = Files.list(res)) {
                for (Path dir : (Iterable<Path>) dirs::iterator) {
                    if (!Files.isDirectory(dir)) continue;
                    String dirName = dir.getFileName().toString();
                    String base = dirName.split("-")[0];
                    if (dirName.startsWith("drawable") || dirName.startsWith("mipmap")) {
                        String type = dirName.startsWith("drawable") ? "drawable" : "mipmap";
                        try (Stream<Path> files = Files.list(dir)) {
                            files.filter(Files::isRegularFile).forEach(f -> byType.get(type).add(stripExt(f.getFileName().toString())));
                        }
                    } else if (base.equals("layout") || base.equals("menu") || base.equals("anim") || base.equals("raw") || base.equals("xml")) {
                        try (Stream<Path> files = Files.list(dir)) {
                            files.filter(Files::isRegularFile)
                                .filter(f -> base.equals("raw") || f.getFileName().toString().endsWith(".xml"))
                                .forEach(f -> byType.get(base).add(stripExt(f.getFileName().toString())));
                        }
                    } else if (dirName.startsWith("values")) {
                        try (Stream<Path> files = Files.list(dir)) {
                            for (Path f : (Iterable<Path>) files::iterator) {
                                if (!f.getFileName().toString().endsWith(".xml")) continue;
                                Document doc = parseXml(f);
                                collectValueNames(doc, byType);
                            }
                        }
                    }
                }
            }
            // @+id/ creations anywhere in this res tree
            try (Stream<Path> walk = Files.walk(res)) {
                for (Path f : (Iterable<Path>) walk::iterator) {
                    if (!f.getFileName().toString().endsWith(".xml")) continue;
                    Matcher m = idPattern.matcher(Files.readString(f));
                    while (m.find()) byType.get("id").add(m.group(1));
                }
            }
        }

        EXTRA_R_FIELDS.forEach((type, names) -> byType.get(type).addAll(names));

        StringBuilder body = new StringBuilder();
        int nextId = 86815;
        for (String type : R_TYPES) {
            body.append("    object ").append(type).append(" {\n");
            for (String name : byType.get(type)) {
                body.append("        const val ").append(kotlinIdent(name)).append(": Int = ").append(nextId++).append("\n");
            }
            body.append("    }\n");
        }
        for (String pkg : new String[]{"eu.kanade.tachiyomi", "eu.kanade.tachiyomi.source"}) {
            String content = "// Generated by GenDesktopStubsTask from mihon resources. Do not edit.\n"
                + "package " + pkg + "\n\nobject R {\n" + body + "}\n";
            Path target = out.resolve(pkg.replace('.', '/') + "/R.kt");
            Files.createDirectories(target.getParent());
            Files.writeString(target, content, StandardCharsets.UTF_8);
        }
    }

    private void collectValueNames(Document doc, Map<String, Set<String>> byType) {
        NodeList children = doc.getDocumentElement().getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node n = children.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            Element el = (Element) n;
            String name = el.getAttribute("name");
            if (name.isEmpty()) continue;
            switch (el.getTagName()) {
                case "string" -> byType.get("string").add(name);
                case "color" -> byType.get("color").add(name);
                case "style" -> byType.get("style").add(name);
                case "attr" -> byType.get("attr").add(name);
                case "array", "string-array", "integer-array" -> byType.get("array").add(name);
                case "item" -> {
                    if (el.getAttribute("type").equals("id")) byType.get("id").add(name);
                }
                default -> { /* bool/integer/dimen/plurals have no R inner in the stubs */ }
            }
        }
    }

    private static String escapeKt(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "").replace("\r", "");
    }

    private void writeBuildConfigs(Path out) throws IOException {
        String verName = escapeKt(getAppVersionName().getOrElse(""));
        int verCode = getAppVersionCode().getOrElse(1);
        String buildTime = escapeKt(getAppBuildTime().getOrElse("1970-01-01T00:00:00Z"));
        String buildType = escapeKt(getAppBuildType().getOrElse("release"));
        String commitSha = escapeKt(getAppCommitSha().getOrElse(""));
        String commitCount = escapeKt(getAppCommitCount().getOrElse(""));
        boolean updaterEnabled = getAppUpdaterEnabled().getOrElse(true);

        String fields = ("""
                const val APPLICATION_ID: String = "app.chimahon.desktop"
                const val BUILD_TIME: String = "%s"
                const val BUILD_TYPE: String = "%s"
                const val COMMIT_COUNT: String = "%s"
                const val COMMIT_SHA: String = "%s"
                const val DEBUG: Boolean = false
                const val DICTIONARY_RENDERER_SOURCE_SHA256: String = ""
                const val HAS_LOCAL_OCR: Boolean = true
                const val NATIVE_RENDERER_DIAGNOSTICS: Boolean = false
                const val UPDATER_ENABLED: Boolean = %s
                const val VERSION_CODE: Int = %d
                const val VERSION_NAME: String = "%s"
            """.formatted(buildTime, buildType, commitCount, commitSha, updaterEnabled, verCode, verName)).indent(4);
        for (String pkg : new String[]{"eu.kanade.tachiyomi", "eu.kanade.tachiyomi.source"}) {
            String content = "// Generated by GenDesktopStubsTask. Do not edit.\npackage " + pkg
                + "\n\nobject BuildConfig {\n" + fields + "}\n";
            Path target = out.resolve(pkg.replace('.', '/') + "/BuildConfig.kt");
            Files.createDirectories(target.getParent());
            Files.writeString(target, content, StandardCharsets.UTF_8);
        }
        Path chimahon = out.resolve("mihon/chimahon/BuildConfigStub.kt");
        Files.createDirectories(chimahon.getParent());
        Files.writeString(chimahon,
            "// Generated by GenDesktopStubsTask. Do not edit.\npackage mihon.chimahon\n\nobject BuildConfig {\n    const val DEBUG: Boolean = false\n}\n",
            StandardCharsets.UTF_8);
    }

    private void writeBindings(List<Path> resRoots, Path out) throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append("// Generated by GenDesktopStubsTask from mihon layouts. Do not edit.\n");
        sb.append("package eu.kanade.tachiyomi.databinding\n\n");
        sb.append("import android.view.Gravity\n");
        sb.append("import android.view.LayoutInflater\n");
        sb.append("import android.view.View\n");
        sb.append("import android.view.ViewGroup\n");
        sb.append("import android.widget.FrameLayout\n");
        sb.append("import android.widget.LinearLayout\n");
        sb.append("import android.widget.TextView\n");
        sb.append("import androidx.recyclerview.widget.RecyclerView\n");
        sb.append("import eu.kanade.tachiyomi.ui.reader.viewer.ReaderButton\n");
        sb.append("import tachiyomi.core.common.i18n.stringResource\n");
        sb.append("import tachiyomi.i18n.MR\n\n");

        for (String layout : BINDING_LAYOUTS) {
            String className = pascalCase(layout) + "Binding";
            Map<String, String> fields = layoutFields(resRoots, layout);
            sb.append("class ").append(className).append(" {\n");
            String rootType = layout.equals("reader_error") ? "LinearLayout" : "RecyclerView";
            sb.append("    lateinit var root: ").append(rootType).append("\n");
            for (Map.Entry<String, String> e : fields.entrySet()) {
                sb.append("    lateinit var ").append(e.getKey()).append(": ").append(e.getValue()).append("\n");
            }
            sb.append("\n    companion object {\n");
            if (layout.equals("reader_error")) {
                sb.append("""
        @JvmStatic
        fun inflate(inflater: LayoutInflater): ReaderErrorBinding {
            val binding = ReaderErrorBinding()
            val context = inflater.context
            binding.errorMessage = TextView(context)
            binding.actionRetry = ReaderButton(context).apply { text = context.stringResource(MR.strings.action_retry) }
            binding.actionOpenInWebView = ReaderButton(context).apply {
                text = context.stringResource(MR.strings.action_open_in_web_view)
                visibility = View.GONE
            }
            binding.root = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER,
                )
                val margin = (8 * context.resources.displayMetrics.density).toInt()
                listOf(binding.errorMessage, binding.actionRetry, binding.actionOpenInWebView).forEach { child ->
                    val params = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    params.setMargins(margin, margin, margin, margin)
                    addView(child, params)
                }
            }
            return binding
        }

        @JvmStatic
        fun inflate(inflater: LayoutInflater, parent: ViewGroup?): ReaderErrorBinding = inflate(inflater)

        @JvmStatic
        fun inflate(inflater: LayoutInflater, parent: ViewGroup?, attachToParent: Boolean): ReaderErrorBinding {
            val binding = inflate(inflater)
            if (attachToParent) parent?.addView(binding.root)
            return binding
        }

        @JvmStatic
        fun bind(root: View): ReaderErrorBinding {
            val binding = ReaderErrorBinding()
            binding.root = root as LinearLayout
            return binding
        }
""");
            } else {
                sb.append("        @JvmStatic\n");
                sb.append("        fun inflate(inflater: LayoutInflater): ").append(className).append(" {\n");
                sb.append("            val binding = ").append(className).append("()\n");
                sb.append("            val ctx = inflater.context\n");
                sb.append("            binding.root = RecyclerView(ctx)\n");
                for (Map.Entry<String, String> e : fields.entrySet()) {
                    String t = e.getValue();
                    if (t.equals("eu.kanade.tachiyomi.ui.player.AniyomiMPVView")
                        || t.equals("eu.kanade.tachiyomi.ui.reader.ReaderNavigationOverlayView")
                        || t.equals("androidx.cardview.widget.CardView")
                        || t.equals("androidx.constraintlayout.widget.ConstraintLayout")) {
                        continue;
                    }
                    sb.append("            try { binding.").append(e.getKey()).append(" = ").append(t).append("(ctx) } catch (_: Throwable) {}\n");
                }
                sb.append("            return binding\n");
                sb.append("        }\n\n");
                sb.append("        @JvmStatic\n");
                sb.append("        fun inflate(inflater: LayoutInflater, parent: ViewGroup?): ").append(className).append(" = inflate(inflater)\n\n");
                sb.append("        @JvmStatic\n");
                sb.append("        fun inflate(inflater: LayoutInflater, parent: ViewGroup?, attachToParent: Boolean): ").append(className).append(" = inflate(inflater)\n\n");
                sb.append("        @JvmStatic\n");
                sb.append("        fun bind(root: View): ").append(className).append(" {\n");
                sb.append("            val binding = ").append(className).append("()\n");
                sb.append("            binding.root = root as RecyclerView\n");
                sb.append("            return binding\n");
                sb.append("        }\n");
            }
            sb.append("    }\n");
            sb.append("}\n\n");
        }
        Path target = out.resolve("eu/kanade/tachiyomi/databinding/GeneratedBindings.kt");
        Files.createDirectories(target.getParent());
        Files.writeString(target, sb.toString(), StandardCharsets.UTF_8);
    }

    private Map<String, String> layoutFields(List<Path> resRoots, String layout) throws Exception {
        Path file = null;
        for (Path res : resRoots) {
            Path candidate = res.resolve("layout/" + layout + ".xml");
            if (Files.isRegularFile(candidate)) {
                file = candidate;
                break;
            }
        }
        if (file == null) throw new IOException("Layout not found: " + layout);
        Document doc = parseXml(file);
        Map<String, String> fields = new LinkedHashMap<>();
        collectFields(doc.getDocumentElement(), fields);
        return fields;
    }

    private void collectFields(Node node, Map<String, String> fields) {
        if (node.getNodeType() == Node.ELEMENT_NODE) {
            Element el = (Element) node;
            String id = el.getAttribute("android:id");
            if (id.startsWith("@+id/") || id.startsWith("@id/")) {
                String idName = id.substring(id.indexOf('/') + 1);
                String field = camelCase(idName);
                fields.putIfAbsent(field, typeForTag(el.getTagName()));
            }
        }
        NodeList children = node.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) collectFields(children.item(i), fields);
    }

    private String typeForTag(String tag) {
        if (tag.contains(".")) return tag;
        return SIMPLE_TAG_TYPES.getOrDefault(tag, "android.view.View");
    }

    private static Document parseXml(Path file) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(false);
        factory.setExpandEntityReferences(false);
        try {
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        } catch (Exception ignored) {
        }
        return factory.newDocumentBuilder().parse(file.toFile());
    }

    private static String stripExt(String fileName) {
        if (fileName.endsWith(".9.png")) return fileName.substring(0, fileName.length() - 6);
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : fileName;
    }

    private static String pascalCase(String snake) {
        StringBuilder sb = new StringBuilder();
        for (String part : snake.split("_")) {
            if (part.isEmpty()) continue;
            sb.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        return sb.toString();
    }

    private static String camelCase(String snake) {
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (String part : snake.split("_")) {
            if (part.isEmpty()) continue;
            if (first) {
                sb.append(part);
                first = false;
            } else {
                sb.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
            }
        }
        return sb.toString();
    }

    private static final Set<String> KEYWORDS = Set.of(
        "as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if", "in",
        "interface", "is", "null", "object", "package", "return", "super", "this", "throw",
        "true", "try", "typealias", "typeof", "val", "var", "when", "while"
    );

    private static String kotlinIdent(String name) {
        // AAPT exposes dotted/dashed resource names (mostly styles) with
        // underscores in R fields; mirror that so app references resolve.
        String clean = name.replace('.', '_').replace('-', '_');
        if (clean.matches("[a-zA-Z_][a-zA-Z0-9_]*") && !KEYWORDS.contains(clean)) return clean;
        return "`" + clean.replace("`", "") + "`";
    }
}
