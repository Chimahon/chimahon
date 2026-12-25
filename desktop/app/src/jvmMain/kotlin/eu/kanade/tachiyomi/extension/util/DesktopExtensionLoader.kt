package eu.kanade.tachiyomi.extension.util

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.model.LoadResult
import eu.kanade.tachiyomi.animesource.AnimeSourceFactory
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.SourceFactory
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.io.File
import java.net.URLClassLoader
import java.util.zip.ZipFile

/**
 * Desktop replacement for the Android package-based ExtensionLoader.
 *
 * Extensions live as JVM bundles under `filesDir/exts/<pkg>/`
 * (source.jar + resources + meta.json) and their sources are instantiated
 * directly in-process, mirroring upstream Android's reflection flow:
 * manifest `tachiyomi.extension.class` -> no-arg constructor -> Source or
 * SourceFactory.createSources(). No APK parsing, no DexClassLoader, no
 * transpiler or JS engine.
 */
internal object ExtensionLoader {

    const val LIB_VERSION_MIN = 1.4
    const val LIB_VERSION_MAX = 1.6

    private const val PRIVATE_EXTENSION_EXTENSION = "ext"

    private val loaders = HashMap<String, URLClassLoader>()

    fun getPrivateExtensionDir(context: Context): File = File(context.filesDir, "exts")

    fun getBundleDir(context: Context, pkgName: String): File = File(getPrivateExtensionDir(context), pkgName)

    fun installPrivateExtensionFile(context: Context, file: File): Boolean {
        // Desktop installs go through ExtensionInstaller (download only);
        // a bare file has no Available metadata to build a bundle from.
        logcat(LogPriority.WARN) { "installPrivateExtensionFile is unsupported on desktop: $file" }
        return false
    }

    fun uninstallPrivateExtension(context: Context, pkgName: String) {
        unload(pkgName)
        getBundleDir(context, pkgName).deleteRecursively()
    }

    fun loadExtensions(context: Context): List<LoadResult> {
        val dir = getPrivateExtensionDir(context)
        if (!dir.exists()) return emptyList()
        return dir.listFiles().orEmpty()
            .filter { it.isDirectory && File(it, "meta.json").exists() }
            .map { bundle ->
                try {
                    val normalizedBundle = migrateLegacySuffixedBundle(dir, bundle)
                    loadFromBundle(normalizedBundle)
                } catch (e: Exception) {
                    logcat(LogPriority.ERROR, e) { "Failed to load extension bundle ${bundle.name}" }
                    LoadResult.Error
                }
            }
    }

    /**
     * Migrates pre-fix desktop bundles stored under `<pkgName>-<sourceId>` to `<pkgName>`
     * so already-installed extensions also match the repo's base `pkgName`.
     */
    private fun migrateLegacySuffixedBundle(extsDir: File, bundleDir: File): File {
        val meta = readMeta(bundleDir) ?: return bundleDir
        val normalizedPkg = ExtensionInstaller.stripSourceIdSuffix(meta.pkgName)
        if (normalizedPkg == meta.pkgName && bundleDir.name == normalizedPkg) {
            return bundleDir
        }
        var targetDir = bundleDir
        if (bundleDir.name != normalizedPkg) {
            val candidate = File(extsDir, normalizedPkg)
            if (!candidate.exists() && bundleDir.renameTo(candidate)) {
                targetDir = candidate
            }
        }
        if (meta.pkgName != normalizedPkg) {
            writeMeta(targetDir, meta.copy(pkgName = normalizedPkg), emptyList(), preserveExistingSources = true)
        }
        return targetDir
    }

    suspend fun loadExtensionFromPkgName(context: Context, pkgName: String): LoadResult {
        val bundle = getBundleDir(context, pkgName)
        if (!File(bundle, "meta.json").exists()) {
            logcat(LogPriority.ERROR) { "Extension bundle not found ($pkgName)" }
            return LoadResult.Error
        }
        return try {
            loadFromBundle(bundle)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Failed to load extension $pkgName" }
            LoadResult.Error
        }
    }

    fun getExtensionPackageInfoFromPkgName(context: Context, pkgName: String): PackageInfo? {
        val bundleDir = getBundleDir(context, pkgName)
        val meta = readMeta(bundleDir) ?: return null
        val iconFile = resolveBundleIconFile(bundleDir)
        if (iconFile != null) {
            desktopand.ResourceTable.registerPackageIcon(meta.pkgName, iconFile.absolutePath)
        }
        return PackageInfo().apply {
            packageName = meta.pkgName
            versionName = meta.versionName
            versionCode = meta.versionCode.toInt()
            applicationInfo = ApplicationInfo().apply {
                packageName = meta.pkgName
                name = meta.name
                sourceDir = bundleDir.absolutePath
                publicSourceDir = bundleDir.absolutePath
                icon = if (iconFile != null) 1 else 0
            }
        }
    }

    /** Closes the loaded jar, which Windows can't replace or delete while it is open. */
    fun unload(pkgName: String) {
        synchronized(loaders) { loaders.remove(pkgName) }?.close()
    }

    private fun classLoaderFor(bundleDir: File, jarFile: File): URLClassLoader =
        synchronized(loaders) {
            loaders.getOrPut(bundleDir.name) {
                URLClassLoader(arrayOf(jarFile.toURI().toURL()), ExtensionLoader::class.java.classLoader)
            }
        }

    /**
     * Mirrors upstream Android `loadMangaSources`: parse the jar's
     * AndroidManifest.xml for `tachiyomi.extension.class`, instantiate each
     * entry class reflectively, and collect Source/SourceFactory sources.
     * Anime factories are not hosted by the manga loader (desktop scope).
     */
    private fun loadJvmSources(bundleDir: File, jarFile: File): Pair<List<Source>, String?>? {
        val (pkgName, classNames) = manifestEntryClasses(jarFile) ?: return null
        val loader = classLoaderFor(bundleDir, jarFile)
        val result = mutableListOf<Source>()
        for (rawName in classNames) {
            val className = toAbsoluteClassName(rawName, pkgName)
            try {
                val obj = Class.forName(className, false, loader).getDeclaredConstructor()
                    .apply { isAccessible = true }.newInstance()
                when (obj) {
                    is Source -> result += obj
                    is SourceFactory -> result += obj.createSources()
                    is AnimeSourceFactory ->
                        logcat(LogPriority.WARN) { "Anime extension factory not hosted by desktop manga loader: $className" }
                    else -> {
                        logcat(LogPriority.ERROR) { "Unknown source class type: ${obj.javaClass}" }
                        return null
                    }
                }
            } catch (e: Throwable) {
                logcat(LogPriority.ERROR, e) { "Extension load error: ${bundleDir.name} ($className)" }
                return null
            }
        }
        return result to classNames.joinToString(";")
    }

    private fun manifestEntryClasses(jarFile: File): Pair<String, List<String>>? {
        val text: String = ZipFile(jarFile).use { zip ->
            val entry = zip.getEntry("AndroidManifest.xml") ?: return null
            zip.getInputStream(entry).bufferedReader().use { it.readText() }
        }
        val pkgName = Regex("""package="([^"]+)"""").find(text)?.groupValues?.get(1).orEmpty()
        val classes = Regex("""<meta-data[^>]*>""").findAll(text).mapNotNull { tag ->
            val name = Regex("""android:name="([^"]+)"""").find(tag.value)?.groupValues?.get(1)
            if (name != "tachiyomi.extension.class") null
            else Regex("""android:value="([^"]+)"""").find(tag.value)?.groupValues?.get(1)
        }.flatMap { it.split(";") }.map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (classes.isEmpty()) {
            logcat(LogPriority.ERROR) { "No tachiyomi.extension.class in ${jarFile.name} manifest" }
            return null
        }
        return pkgName to classes
    }

    private fun toAbsoluteClassName(name: String, pkgName: String): String = when {
        name.startsWith(".") -> pkgName + name
        name.contains(".") -> name
        pkgName.isEmpty() -> name
        else -> "$pkgName.$name"
    }

    private fun loadFromBundle(bundleDir: File): LoadResult {
        val meta = readMeta(bundleDir) ?: return LoadResult.Error
        val jarFile = File(bundleDir, "source.jar")
        if (!jarFile.isFile) {
            logcat(LogPriority.ERROR) { "JVM extension bundle has no source.jar (transpiled bundles are unsupported): $bundleDir" }
            return LoadResult.Error
        }
        val (sources, pkgFactory) = loadJvmSources(bundleDir, jarFile) ?: return LoadResult.Error
        if (sources.isEmpty()) return LoadResult.Error
        val iconFile = resolveBundleIconFile(bundleDir)
        if (iconFile != null) {
            desktopand.ResourceTable.registerPackageIcon(meta.pkgName, iconFile.absolutePath)
        }
        val iconDrawable = iconFile?.let { desktopand.ResourceTable.decodeDrawable(it) }
        val langs = sources.filterIsInstance<CatalogueSource>().map { it.lang }.distinct()
        val extension = Extension.Installed(
            name = meta.name,
            pkgName = meta.pkgName,
            versionName = meta.versionName,
            versionCode = meta.versionCode,
            libVersion = meta.libVersion,
            lang = when (langs.size) {
                0 -> ""
                1 -> langs.first()
                else -> "all"
            },
            isNsfw = meta.isNsfw,
            signatureHash = meta.signatureHash,
            storeName = meta.storeName,
            pkgFactory = pkgFactory,
            sources = sources,
            icon = iconDrawable,
            hasUpdate = false,
            isObsolete = false,
            // Desktop bundles are native desktop installs, not Android private APK extensions.
            isShared = true,
            isRedundant = false,
            iconUrl = if (iconDrawable == null) meta.iconUrl else null,
        )
        return LoadResult.Success(extension)
    }

    internal fun resolveBundleIconFile(bundleDir: File): File? {
        val direct = File(bundleDir, "icon.png")
        if (direct.isFile && direct.length() > 0L) return direct
        val resDir = File(bundleDir, "resources")
        if (!resDir.isDirectory) return null
        return resDir.walkTopDown()
            .filter {
                it.isFile &&
                    (it.extension.equals("png", ignoreCase = true) ||
                        it.extension.equals("webp", ignoreCase = true) ||
                        it.extension.equals("jpg", ignoreCase = true))
            }
            .maxByOrNull { it.length() }
    }

    internal data class CachedSource(
        val bridgeId: Long,
        val name: String,
        val lang: String,
        val baseUrl: String,
        val supportsLatest: Boolean = true,
    )

    internal data class ExtMeta(
        val pkgName: String,
        val name: String,
        val versionName: String,
        val versionCode: Long,
        val libVersion: Double,
        val lang: String?,
        val isNsfw: Boolean,
        val signatureHash: String,
        val storeName: String?,
        val iconUrl: String? = null,
        val trusted: Boolean = true,
        val cachedSources: List<CachedSource>? = null,
    )

    internal fun readMeta(bundleDir: File): ExtMeta? {
        val file = File(bundleDir, "meta.json")
        if (!file.exists()) return null
        return try {
            val obj = Json.parseToJsonElement(file.readText()).jsonObject
            fun str(key: String): String = obj[key]?.jsonPrimitive?.contentOrNull.orEmpty()
            val cachedSources = obj["cachedSources"]?.jsonArray?.mapNotNull { el ->
                val s = el as? JsonObject ?: return@mapNotNull null
                CachedSource(
                    bridgeId = s["bridgeId"]?.jsonPrimitive?.longOrNull ?: 0L,
                    name = s["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    lang = s["lang"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    baseUrl = s["baseUrl"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    supportsLatest = s["supportsLatest"]?.jsonPrimitive?.booleanOrNull ?: true,
                )
            }
            ExtMeta(
                pkgName = str("pkgName"),
                name = str("name"),
                versionName = str("versionName"),
                versionCode = obj["versionCode"]?.jsonPrimitive?.longOrNull ?: 0L,
                libVersion = obj["libVersion"]?.jsonPrimitive?.doubleOrNull ?: 1.6,
                lang = obj["lang"]?.jsonPrimitive?.contentOrNull,
                isNsfw = obj["isNsfw"]?.jsonPrimitive?.booleanOrNull ?: false,
                signatureHash = str("signatureHash"),
                storeName = obj["storeName"]?.jsonPrimitive?.contentOrNull,
                iconUrl = obj["iconUrl"]?.jsonPrimitive?.contentOrNull,
                trusted = obj["trusted"]?.jsonPrimitive?.booleanOrNull ?: true,
                cachedSources = cachedSources,
            )
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Failed to read ${file.absolutePath}" }
            null
        }
    }

    internal fun writeMeta(
        bundleDir: File,
        meta: ExtMeta,
        sources: List<Source>,
        preserveExistingSources: Boolean = false,
    ) {
        bundleDir.mkdirs()
        val metaFile = File(bundleDir, "meta.json")
        val existingSources = if (preserveExistingSources && metaFile.exists()) {
            runCatching { Json.parseToJsonElement(metaFile.readText()).jsonObject["sources"]?.jsonArray }.getOrNull()
        } else {
            null
        }
        val obj = buildJsonObject {
            put("pkgName", meta.pkgName)
            put("name", meta.name)
            put("versionName", meta.versionName)
            put("versionCode", meta.versionCode)
            put("libVersion", meta.libVersion)
            meta.lang?.let { put("lang", it) }
            put("isNsfw", meta.isNsfw)
            put("signatureHash", meta.signatureHash)
            meta.storeName?.let { put("storeName", it) }
            meta.iconUrl?.let { put("iconUrl", it) }
            put("trusted", meta.trusted)
            meta.cachedSources?.let { cached ->
                put("cachedSources", buildJsonArray {
                    cached.forEach { s ->
                        add(buildJsonObject {
                            put("bridgeId", s.bridgeId)
                            put("name", s.name)
                            put("lang", s.lang)
                            put("baseUrl", s.baseUrl)
                            put("supportsLatest", s.supportsLatest)
                        })
                    }
                })
            }
            if (existingSources != null) {
                put("sources", existingSources)
            } else {
                put("sources", buildJsonArray {
                    sources.forEach { source ->
                        add(buildJsonObject {
                            put("id", source.id)
                            put("name", source.name)
                            put("lang", source.lang)
                        })
                    }
                })
            }
        }
        metaFile.writeText(Json.encodeToString(JsonObject.serializer(), obj))
    }
}
