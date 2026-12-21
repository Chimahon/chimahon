package androidx.compose.ui.res

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.Dp
import org.jetbrains.skia.Image
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.max

/**
 * Desktop Android resource loader: reads the real `res/drawable*` XML/bitmap
 * files from the Chimahon source tree by R id and turns them into Compose
 * vectors/images. Production replaces the file lookup with generated Compose
 * resources; the ids stay the same.
 */
object AndroidDrawables {

    private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"

    private val resRoots: List<File> by lazy {
        val roots = LinkedHashSet<File>()
        (System.getProperty("chimahon.resDir") ?: System.getenv("CHIMAHON_RES_DIR"))
            ?.takeIf { it.isNotBlank() }
            ?.let { File(it) }
            ?.takeIf { it.isDirectory }
            ?.let { roots += it.canonicalFile }
        // When no explicit resource directory is set, walk up to repo root or sibling mihon/ module res dirs.
        if (roots.isEmpty()) {
            var dir: File? = File(System.getProperty("user.dir")).absoluteFile
            while (dir != null) {
                val repoRoot = when {
                    File(dir, "app/src/main/res").isDirectory -> dir
                    File(dir, "mihon/app/src/main/res").isDirectory -> File(dir, "mihon")
                    else -> null
                }
                if (repoRoot != null) {
                    fun scanModules(folder: File, depth: Int) {
                        if (depth > 2) return
                        folder.listFiles()
                            ?.filter { it.isDirectory }
                            ?.sortedWith(compareBy({ it.name != "app" }, { it.name }))
                            ?.forEach { child ->
                                val n = child.name
                                if (n.startsWith(".") || n == "build" || n == "gradle" || n == "src" || n == "desktop") return@forEach
                                val res = File(child, "src/main/res")
                                if (res.isDirectory) roots += res.canonicalFile
                                scanModules(child, depth + 1)
                            }
                    }
                    scanModules(repoRoot, 0)
                    break
                }
                dir = dir.parentFile
            }
        }
        roots.toList()
    }

    private val idToName: Map<Int, String> by lazy {
        val out = HashMap<Int, String>()
        val classNames = LinkedHashSet<String>().apply {
            // Known app/presentation R classes (works even when Gradle JavaExec
            // wraps a long Windows classpath into a manifest-only temp jar).
            add("eu.kanade.tachiyomi.R\$drawable")
            add("eu.kanade.tachiyomi.R\$mipmap")
            add("tachiyomi.presentation.core.R\$drawable")
            add("tachiyomi.presentation.widget.R\$drawable")
        }
        fun scanEntry(entry: String) {
            if (entry.endsWith("/R\$drawable.class") || entry.endsWith("/R\$mipmap.class")) {
                if (entry.startsWith("eu/kanade/") || entry.startsWith("tachiyomi/")) {
                    classNames += entry.removeSuffix(".class").replace('/', '.')
                }
            }
        }
        for (cpItem in System.getProperty("java.class.path", "").split(File.pathSeparatorChar)) {
            if (cpItem.isBlank()) continue
            val f = File(cpItem)
            if (f.isDirectory) {
                f.walkTopDown().filter { it.isFile && (it.name == "R\$drawable.class" || it.name == "R\$mipmap.class") }.forEach {
                    scanEntry(it.relativeTo(f).invariantSeparatorsPath)
                }
            } else if (f.isFile && f.name.endsWith(".jar")) {
                try {
                    java.util.jar.JarFile(f).use { jar ->
                        val entries = jar.entries()
                        while (entries.hasMoreElements()) {
                            scanEntry(entries.nextElement().name)
                        }
                    }
                } catch (_: Throwable) {
                }
            }
        }
        for (cls in classNames) {
            try {
                val c = Class.forName(cls)
                for (f in c.fields) {
                    if (f.type == Int::class.javaPrimitiveType) out[f.getInt(null)] = f.name
                }
            } catch (_: Throwable) {
            }
        }
        out
    }

    private val colorNames: Map<String, String> by lazy {
        val out = HashMap<String, String>()
        for (root in resRoots) {
            val f = File(root, "values/colors.xml")
            if (!f.exists()) continue
            try {
                val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f)
                val list = doc.getElementsByTagName("color")
                for (i in 0 until list.length) {
                    val e = list.item(i) as Element
                    out[e.getAttribute("name")] = e.textContent.trim()
                }
            } catch (_: Throwable) {
            }
        }
        out
    }

    private val vectorCache = HashMap<Int, ImageVector>()
    private val bitmapCache = HashMap<Int, ImageBitmap>()

    fun imageVector(id: Int): ImageVector? {
        vectorCache[id]?.let { return it }
        val file = findXmlFile(id) ?: return null
        val vector = try {
            parseXmlFile(file)
        } catch (_: Throwable) {
            null
        }
        if (vector != null) vectorCache[id] = vector
        return vector
    }

    fun imageBitmap(id: Int): ImageBitmap? {
        bitmapCache[id]?.let { return it }
        val file = findRasterFile(id) ?: return null
        val bitmap = try {
            Image.makeFromEncoded(file.readBytes()).toComposeImageBitmap()
        } catch (_: Throwable) {
            null
        }
        if (bitmap != null) bitmapCache[id] = bitmap
        return bitmap
    }

    fun findFile(id: Int): File? = findRasterFile(id) ?: findXmlFile(id)

    fun findRasterFile(id: Int): File? = findResourceFile(id, listOf("png", "webp", "jpg", "jpeg"))

    private fun findXmlFile(id: Int): File? = findResourceFile(id, listOf("xml"))

    private fun dirPriority(name: String): Int = when {
        name.contains("-night") -> 900
        name.contains("anydpi") -> 800
        name == "mipmap-xxxhdpi" || name == "drawable-xxxhdpi" -> 1
        name == "mipmap-xxhdpi" || name == "drawable-xxhdpi" -> 2
        name == "mipmap-xhdpi" || name == "drawable-xhdpi" -> 3
        name == "mipmap-hdpi" || name == "drawable-hdpi" -> 4
        name == "mipmap-mdpi" || name == "drawable-mdpi" -> 5
        name == "drawable-nodpi" || name == "mipmap-nodpi" -> 6
        name == "drawable" || name == "mipmap" -> 7
        else -> 50
    }

    private fun findResourceFile(id: Int, exts: List<String>): File? {
        val name = idToName[id] ?: return null
        for (root in resRoots) {
            if (!root.exists()) continue
            val dirs = root.listFiles().orEmpty()
                .filter { it.isDirectory && (it.name.startsWith("drawable") || it.name.startsWith("mipmap")) }
                .sortedBy { dirPriority(it.name) }
            for (dir in dirs) {
                for (ext in exts) {
                    val f = File(dir, "$name.$ext")
                    if (f.exists()) return f
                }
            }
        }
        return null
    }

    private fun parseXmlFile(file: File): ImageVector? {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val root = doc.documentElement ?: return null
        val tag = root.tagName.substringAfter(':')
        return when (tag) {
            "vector" -> parseVector(root)
            "animated-vector" -> {
                // Support inline <aapt:attr name="android:drawable"><vector>...</vector></aapt:attr>
                // as well as external android:drawable="@drawable/...".
                val aaptNodes = root.getElementsByTagName("aapt:attr")
                for (i in 0 until aaptNodes.length) {
                    val attrEl = aaptNodes.item(i) as? Element ?: continue
                    val attrName = attrEl.getAttribute("name")
                    if (attrName == "android:drawable" || attrName == "drawable") {
                        for (j in 0 until attrEl.childNodes.length) {
                            val child = attrEl.childNodes.item(j)
                            if (child.nodeType == Node.ELEMENT_NODE && (child as Element).tagName.substringAfter(':') == "vector") {
                                return parseVector(child)
                            }
                        }
                    }
                }
                val ref = attr(root, "drawable") ?: return null
                val refName = ref.substringAfter("/")
                val id = idToName.entries.firstOrNull { it.value == refName }?.key
                if (id != null) imageVector(id) else null
            }
            "layer-list", "selector" -> {
                var result: ImageVector? = null
                val children = root.getElementsByTagName("item")
                for (i in 0 until children.length) {
                    val e = children.item(i) as Element
                    val ref = attr(e, "drawable") ?: continue
                    val refName = ref.substringAfter("/")
                    val id = idToName.entries.firstOrNull { it.value == refName }?.key ?: continue
                    result = imageVector(id)
                    if (result != null) break
                }
                result
            }
            "adaptive-icon" -> {
                val fgNodes = root.getElementsByTagName("foreground")
                for (i in 0 until fgNodes.length) {
                    val e = fgNodes.item(i) as? Element ?: continue
                    val ref = attr(e, "drawable") ?: continue
                    val refName = ref.substringAfter("/")
                    val id = idToName.entries.firstOrNull { it.value == refName }?.key ?: continue
                    imageVector(id)?.let { return it }
                }
                null
            }
            "shape" -> shapeAsVector(root)
            else -> null
        }
    }

    private fun parseVector(root: Element): ImageVector {
        val width = dp(attr(root, "width")) ?: 24f
        val height = dp(attr(root, "height")) ?: 24f
        val viewportWidth = attr(root, "viewportWidth")?.toFloatOrNull() ?: width
        val viewportHeight = attr(root, "viewportHeight")?.toFloatOrNull() ?: height
        val builder = ImageVector.Builder(
            name = "android-vector",
            defaultWidth = Dp(width),
            defaultHeight = Dp(height),
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
        )
        addVectorChildren(builder, root)
        return builder.build()
    }

    private fun addVectorChildren(builder: ImageVector.Builder, parent: Element) {
        for (i in 0 until parent.childNodes.length) {
            val n = parent.childNodes.item(i)
            if (n.nodeType != Node.ELEMENT_NODE) continue
            val e = n as Element
            when (e.tagName.substringAfter(':')) {
                "group" -> {
                    builder.addGroup(
                        attr(e, "name") ?: "",
                        attr(e, "rotation")?.toFloatOrNull() ?: 0f,
                        attr(e, "pivotX")?.toFloatOrNull() ?: 0f,
                        attr(e, "pivotY")?.toFloatOrNull() ?: 0f,
                        attr(e, "scaleX")?.toFloatOrNull() ?: 1f,
                        attr(e, "scaleY")?.toFloatOrNull() ?: 1f,
                        attr(e, "translateX")?.toFloatOrNull() ?: 0f,
                        attr(e, "translateY")?.toFloatOrNull() ?: 0f,
                        emptyList(),
                    )
                    addVectorChildren(builder, e)
                    builder.clearGroup()
                }
                "path" -> addPath(builder, e)
            }
        }
    }

    private fun addPath(builder: ImageVector.Builder, e: Element) {
        val rawData = attr(e, "pathData") ?: return
        val data = rawData.trim().replace(Regex("\\s+[a-wyzA-WYZ]$"), " Z")
        val nodes = try {
            PathParser().parsePathString(data).toNodes()
        } catch (_: Throwable) {
            try {
                PathParser().parsePathString(rawData).toNodes()
            } catch (_: Throwable) {
                try {
                    addPathNodes(data)
                } catch (_: Throwable) {
                    return
                }
            }
        }
        val fillColor = color(attr(e, "fillColor"))
        val strokeColor = color(attr(e, "strokeColor"))
        val fillAlpha = attr(e, "fillAlpha")?.toFloatOrNull() ?: 1f
        val strokeAlpha = attr(e, "strokeAlpha")?.toFloatOrNull() ?: 1f
        val fill: Brush? = fillColor?.let { SolidColor(it.copy(alpha = it.alpha * fillAlpha)) }
        val stroke: Brush? = strokeColor?.let { SolidColor(it.copy(alpha = it.alpha * strokeAlpha)) }
        builder.addPath(
            pathData = nodes,
            pathFillType = if (attr(e, "fillType") == "evenOdd") PathFillType.EvenOdd else PathFillType.NonZero,
            fill = fill,
            stroke = stroke,
            strokeLineWidth = attr(e, "strokeWidth")?.toFloatOrNull() ?: 0f,
            strokeLineCap = when (attr(e, "strokeLineCap")) {
                "round" -> StrokeCap.Round
                "square" -> StrokeCap.Square
                else -> StrokeCap.Butt
            },
            strokeLineJoin = when (attr(e, "strokeLineJoin")) {
                "round" -> StrokeJoin.Round
                "bevel" -> StrokeJoin.Bevel
                else -> StrokeJoin.Miter
            },
            strokeLineMiter = attr(e, "strokeMiterLimit")?.toFloatOrNull() ?: 4f,
        )
    }

    private fun shapeAsVector(root: Element): ImageVector? {
        val builder = ImageVector.Builder(
            name = "shape",
            defaultWidth = Dp(24f),
            defaultHeight = Dp(24f),
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        val solid = root.getElementsByTagName("solid").item(0) as? Element
        val c = solid?.let { color(attr(it, "color")) } ?: Color.Transparent
        builder.addPath(
            pathData = addPathNodes("M0,0 L24,0 L24,24 L0,24 Z"),
            fill = SolidColor(c),
        )
        return builder.build()
    }

    private fun attr(e: Element, name: String): String? {
        val v = e.getAttributeNS(ANDROID_NS, name)
        if (v.isNotEmpty()) return v
        val v2 = e.getAttribute("android:$name")
        return v2.takeIf { it.isNotEmpty() }
    }

    private fun dp(value: String?): Float? = value
        ?.removeSuffix("dp")
        ?.removeSuffix("dip")
        ?.toFloatOrNull()

    private fun color(value: String?): Color? {
        if (value.isNullOrBlank()) return null
        if (value.startsWith("@color/")) {
            val resolved = colorNames[value.substringAfter("@color/")] ?: return null
            return color(resolved)
        }
        if (value.startsWith("?attr/") || value.startsWith("?android:attr/")) return Color.Black
        if (value == "@android:color/transparent") return Color.Transparent
        if (value == "@android:color/white") return Color.White
        if (value == "@android:color/black") return Color.Black
        if (!value.startsWith("#")) return Color.Black
        val hex = value.substring(1)
        val argb = when (hex.length) {
            3 -> "FF${hex[0]}${hex[0]}${hex[1]}${hex[1]}${hex[2]}${hex[2]}"
            4 -> "${hex[0]}${hex[0]}${hex[1]}${hex[1]}${hex[2]}${hex[2]}${hex[3]}${hex[3]}"
            6 -> "FF$hex"
            8 -> hex
            else -> return Color.Black
        }
        return try {
            Color(argb.toLong(16))
        } catch (_: Throwable) {
            Color.Black
        }
    }
}
