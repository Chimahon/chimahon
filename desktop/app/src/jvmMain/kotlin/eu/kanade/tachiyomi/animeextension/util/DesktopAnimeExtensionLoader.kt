package eu.kanade.tachiyomi.animeextension.util

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import eu.kanade.tachiyomi.animeextension.model.AnimeExtension
import eu.kanade.tachiyomi.animeextension.model.AnimeLoadResult
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.AnimeSourceFactory
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.io.File
import java.net.URLClassLoader
import java.util.zip.ZipFile

/**
 * Desktop replacement for the Android package-based AnimeExtensionLoader.
 *
 * Anime extensions live as JVM bundles under `filesDir/exts-anime/<pkg>/`
 * (source.jar + resources + meta.json, written by
 * [eu.kanade.tachiyomi.animeextension.util.DesktopAnimeExtensionInstaller])
 * and their sources are instantiated directly in-process, mirroring upstream
 * Android's reflection flow: manifest `tachiyomi.animeextension.class` ->
 * no-arg constructor -> AnimeSource or AnimeSourceFactory.createSources().
 * There is no signature-trust gate on desktop (bundles are user-initiated
 * downloads from configured repos, same as the manga leaf), so results are
 * only Success/Error.
 */
internal object AnimeExtensionLoader {

    const val LIB_VERSION_MIN = 12.0
    // AY -->
    const val LIB_VERSION_MAX = 17.0
    // <-- AY

    private const val METADATA_SOURCE_CLASS = "tachiyomi.animeextension.class"
    private const val METADATA_SOURCE_CLASS_FALLBACK = "tachiyomi.extension.class"
    private const val METADATA_SOURCE_FACTORY = "tachiyomi.animeextension.factory"

    private val loaders = HashMap<String, URLClassLoader>()

    fun getPrivateExtensionDir(context: Context): File = File(context.filesDir, "exts-anime")

    fun getBundleDir(context: Context, pkgName: String): File = File(getPrivateExtensionDir(context), pkgName)

    fun installPrivateExtensionFile(context: Context, file: File): Boolean {
        // Desktop installs go through DesktopAnimeExtensionInstaller
        // (download only); a bare file has no Available metadata.
        logcat(LogPriority.WARN) { "installPrivateExtensionFile is unsupported on desktop: $file" }
        return false
    }

    fun uninstallPrivateExtension(context: Context, pkgName: String) {
        unload(pkgName)
        getBundleDir(context, pkgName).deleteRecursively()
    }

    fun loadExtensions(context: Context): List<AnimeLoadResult> {
        val dir = getPrivateExtensionDir(context)
        if (!dir.exists()) return emptyList()
        return dir.listFiles().orEmpty()
            .filter { it.isDirectory && File(it, "meta.json").exists() }
            .map { bundle ->
                try {
                    loadFromBundle(bundle)
                } catch (e: Exception) {
                    logcat(LogPriority.ERROR, e) { "Failed to load anime extension bundle ${bundle.name}" }
                    AnimeLoadResult.Error
                }
            }
    }

    suspend fun loadExtensionFromPkgName(context: Context, pkgName: String): AnimeLoadResult {
        val bundle = getBundleDir(context, pkgName)
        if (!File(bundle, "meta.json").exists()) {
            logcat(LogPriority.ERROR) { "Anime extension bundle not found ($pkgName)" }
            return AnimeLoadResult.Error
        }
        return try {
            loadFromBundle(bundle)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Failed to load anime extension $pkgName" }
            AnimeLoadResult.Error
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
                URLClassLoader(arrayOf(jarFile.toURI().toURL()), AnimeExtensionLoader::class.java.classLoader)
            }
        }

    /**
     * Mirrors upstream Android `loadExtension`: parse the jar's
     * AndroidManifest.xml for `tachiyomi.animeextension.class`, instantiate
     * each entry class reflectively, and collect AnimeSource /
     * AnimeSourceFactory sources.
     */
    private fun loadJvmAnimeSources(bundleDir: File, jarFile: File): Pair<List<AnimeSource>, String?>? {
        val (pkgName, classNames, factory) = manifestEntryClasses(jarFile) ?: return null
        val loader = classLoaderFor(bundleDir, jarFile)
        val result = mutableListOf<AnimeSource>()
        for (rawName in classNames) {
            val className = toAbsoluteClassName(rawName, pkgName)
            try {
                val obj = Class.forName(className, false, loader).getDeclaredConstructor()
                    .apply { isAccessible = true }.newInstance()
                when (obj) {
                    is AnimeSource -> result += obj
                    is AnimeSourceFactory -> result += obj.createSources()
                    else -> {
                        logcat(LogPriority.ERROR) { "Unknown anime source class type: ${obj.javaClass}" }
                        return null
                    }
                }
            } catch (e: Throwable) {
                logcat(LogPriority.ERROR, e) { "Anime extension load error: ${bundleDir.name} ($className)" }
                return null
            }
        }
        return result to (factory ?: classNames.joinToString(";"))
    }

    private fun manifestEntryClasses(jarFile: File): Triple<String, List<String>, String?>? {
        val text: String = ZipFile(jarFile).use { zip ->
            val entry = zip.getEntry("AndroidManifest.xml") ?: return null
            zip.getInputStream(entry).bufferedReader().use { it.readText() }
        }
        val pkgName = Regex("""package="([^"]+)"""").find(text)?.groupValues?.get(1).orEmpty()
        fun metaValue(key: String): String? = Regex("""<meta-data[^>]*>""").findAll(text).mapNotNull { tag ->
            val name = Regex("""android:name="([^"]+)"""").find(tag.value)?.groupValues?.get(1)
            if (name != key) null
            else Regex("""android:value="([^"]+)"""").find(tag.value)?.groupValues?.get(1)
        }.firstOrNull()
        val classes = (metaValue(METADATA_SOURCE_CLASS) ?: metaValue(METADATA_SOURCE_CLASS_FALLBACK))
            ?.split(";")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        if (classes.isEmpty()) {
            logcat(LogPriority.ERROR) { "No $METADATA_SOURCE_CLASS in ${jarFile.name} manifest" }
            return null
        }
        return Triple(pkgName, classes, metaValue(METADATA_SOURCE_FACTORY))
    }

    private fun toAbsoluteClassName(name: String, pkgName: String): String = when {
        name.startsWith(".") -> pkgName + name
        name.contains(".") -> name
        pkgName.isEmpty() -> name
        else -> "$pkgName.$name"
    }

    private fun loadFromBundle(bundleDir: File): AnimeLoadResult {
        val meta = readMeta(bundleDir) ?: return AnimeLoadResult.Error
        if (meta.versionName.isBlank()) {
            logcat(LogPriority.WARN) { "Missing versionName for anime extension ${meta.name}" }
            return AnimeLoadResult.Error
        }
        val jarFile = File(bundleDir, "source.jar")
        if (!jarFile.isFile) {
            logcat(LogPriority.ERROR) { "JVM anime extension bundle has no source.jar: $bundleDir" }
            return AnimeLoadResult.Error
        }
        val (sources, pkgFactory) = loadJvmAnimeSources(bundleDir, jarFile) ?: return AnimeLoadResult.Error
        if (sources.isEmpty()) return AnimeLoadResult.Error
        val iconFile = resolveBundleIconFile(bundleDir)
        if (iconFile != null) {
            desktopand.ResourceTable.registerPackageIcon(meta.pkgName, iconFile.absolutePath)
        }
        val iconDrawable = iconFile?.let { desktopand.ResourceTable.decodeDrawable(it) }
        val langs = sources.filterIsInstance<AnimeCatalogueSource>().map { it.lang }.distinct()
        val extension = AnimeExtension.Installed(
            name = meta.name.removePrefix("Aniyomi: ").removePrefix("Tachiyomi: "),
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
            isTorrent = meta.isTorrent,
            signatureHash = meta.signatureHash,
            repoName = meta.repoName,
            pkgFactory = pkgFactory,
            sources = sources,
            icon = iconDrawable,
            isShared = true,
        )
        return AnimeLoadResult.Success(extension)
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

    internal data class AnimeExtMeta(
        val pkgName: String,
        val name: String,
        val versionName: String,
        val versionCode: Long,
        val libVersion: Double,
        val lang: String?,
        val isNsfw: Boolean,
        val isTorrent: Boolean,
        val signatureHash: String,
        val repoName: String?,
    )

    internal fun readMeta(bundleDir: File): AnimeExtMeta? {
        val file = File(bundleDir, "meta.json")
        if (!file.exists()) return null
        return try {
            val obj = Json.parseToJsonElement(file.readText()).jsonObject
            fun str(key: String): String = obj[key]?.jsonPrimitive?.contentOrNull.orEmpty()
            AnimeExtMeta(
                pkgName = str("pkgName"),
                name = str("name"),
                versionName = str("versionName"),
                versionCode = obj["versionCode"]?.jsonPrimitive?.longOrNull ?: 0L,
                libVersion = obj["libVersion"]?.jsonPrimitive?.doubleOrNull ?: 12.0,
                lang = obj["lang"]?.jsonPrimitive?.contentOrNull,
                isNsfw = obj["isNsfw"]?.jsonPrimitive?.booleanOrNull ?: false,
                isTorrent = obj["isTorrent"]?.jsonPrimitive?.booleanOrNull ?: false,
                signatureHash = str("signatureHash"),
                repoName = obj["repoName"]?.jsonPrimitive?.contentOrNull,
            )
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Failed to read ${file.absolutePath}" }
            null
        }
    }
}
