package eu.kanade.tachiyomi.ui.controller

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.net.toUri
import androidx.preference.PreferenceManager
import androidx.test.platform.app.InstrumentationRegistry
import chimahon.DictionaryRepository
import chimahon.HoshiDicts
import chimahon.anki.AnkiCardBridge
import chimahon.anki.AnkiCardCreator
import chimahon.anki.AnkiProfile
import chimahon.dictionary.DictionaryCommitter
import chimahon.dictionary.detectedTypes
import chimahon.novel.data.BookImporter
import chimahon.novel.data.BookStorage
import chimahon.novel.data.NovelReaderSettings
import chimahon.novel.data.novelReaderDataStore
import eu.kanade.domain.base.BasePreferences
import eu.kanade.tachiyomi.ui.dictionary.DictionaryPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReaderOrientation
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.MultipleFailureException
import org.junit.runners.model.Statement
import tachiyomi.core.common.preference.Preference
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.novel.repository.NovelRepository
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.domain.storage.service.StoragePreferences
import tachiyomi.source.local.LocalSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** A small book, manga, video and dictionary. Afterwards, the app is as it was before the test. */
class ControllerFixtures : TestRule {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val folder = File(context.getExternalFilesDir(null), NAME)
    private val undo = ArrayDeque<() -> Unit>()

    val preferences: ControllerPreferences = Injekt.get()

    /** The fields of the cards that were sent to Anki. They do not get further than this. */
    val cards = CopyOnWriteArrayList<Map<String, String>>()

    // ExternalResource skips after() if setup fails, even if preferences were already changed.
    override fun apply(base: Statement, description: Description) = object : Statement() {
        override fun evaluate() {
            val failures = mutableListOf<Throwable>()
            runCatching {
                setUp()
                base.evaluate()
            }.onFailure(failures::add)
            while (undo.isNotEmpty()) {
                runCatching(undo.removeFirst()).onFailure(failures::add)
            }
            MultipleFailureException.assertEmpty(failures)
        }
    }

    private fun setUp() {
        // Flush restored settings before instrumentation kills the process.
        undo.addFirst { check(PreferenceManager.getDefaultSharedPreferences(context).edit().commit()) }
        folder.deleteRecursively()
        folder.mkdirs()
        undo.addFirst { folder.deleteRecursively() }
        preferences.run {
            enabled().use(true)
            cursorStart().use(CursorStart.FIRST_CHARACTER)
            fallbackCharsPerHour().use(6_000)
            holdMs().use(300)
            holdFireOn().use(HoldFireOn.THRESHOLD)
            listOf(cursorTurnsPages(), lookupWhileMoving()).forEach { it.use(true) }
            bindings().use(emptyMap())
        }
        Injekt.get<BasePreferences>().shownOnboardingFlow().use(true)
        Injekt.get<ReaderPreferences>().run {
            ocrOverlayEnabled().use(true)
            // In landscape, two pages are side by side.
            defaultOrientationType().use(ReaderOrientation.LOCKED_PORTRAIT.flagValue)
        }
        Injekt.get<DictionaryPreferences>().run {
            rawActiveProfileId().use("")
            rawProfiles().use("[]")
            scrollBehavior().use(DictionaryPreferences.SCROLL_INSTANT)
            val profile = AnkiProfile.createDefault().copy(
                enabledDictionaries = setOf(NAME, SECOND),
                dictionaryOrder = listOf(NAME, SECOND),
                ankiEnabled = true,
                ankiDeck = NAME,
                ankiModel = NAME,
                ankiFieldMap = """{"word":"{expression}","selection":"{popup-selection-text}"}""",
            )
            profileStore.saveProfiles(listOf(profile))
        }
        replaceAnki()
        // Longer than the popup.
        fun definition(start: Char) = "\"$start${"あ".repeat(300)}\""
        addDictionary(
            NAME,
            "猫" to """"cat"""",
            "な" to """"particle"""",
            "図書館" to """{"type":"structured-content","content":[
                {"tag":"span","data":{"class":"tag"},"content":"noun"}," library 本を読む所"]}""",
            "本" to """"book"""",
            "本を" to definition('一'),
            "本を" to definition('二'),
            "外" to """"outside"""",
            "外では雨" to """"rain"""",
        )
        addDictionary(SECOND, "本を" to definition('三'))
    }

    private fun <T> Preference<T>.use(value: T) {
        val old = if (isSet()) get() else null
        undo.addFirst { if (old == null) delete() else set(old) }
        set(value)
    }

    private fun replaceAnki() {
        val fake = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(AnkiCardBridge::class.java)) { _, call, args ->
            when (call.name) {
                "hasPermission" -> true
                "getDeckId" -> 1L
                "findNotes" -> emptyList<Long>()
                "addNote" -> {
                    @Suppress("UNCHECKED_CAST")
                    cards += args[2] as Map<String, String>
                    error("Refused, so that the app does not count it")
                }
                else -> error("Not expected: ${call.name}")
            }
        }
        val factory = AnkiCardCreator::class.java.getDeclaredField("bridgeFactory").apply { isAccessible = true }
        val real = factory.get(null)
        undo.addFirst { factory.set(null, real) }
        factory.set(null, { _: Context -> fake })
    }

    private fun addDictionary(title: String, vararg words: Pair<String, String>) {
        val terms = words.joinToString(prefix = "[", postfix = "]") { (word, meaning) ->
            """["$word","","","",1,[$meaning],1,""]"""
        }
        val zip = zip(
            "$title.zip",
            "index.json" to """{"title":"$title","format":3,"revision":"1"}""",
            "term_bank_1.json" to terms,
        )
        val imported = File(folder, title).apply { mkdirs() }
        val result = HoshiDicts.importDictionary(zip.path, imported.path)
        val dictionaries = File(context.getExternalFilesDir(null), "dictionaries").apply { mkdirs() }
        val report =
            DictionaryCommitter.commit(imported.listFiles()!!.single(), dictionaries, title, result.detectedTypes())
        undo.addFirst {
            report.writtenDir.deleteRecursively()
            Injekt.get<DictionaryRepository>().invalidateSession()
        }
        Injekt.get<DictionaryRepository>().invalidateSession()
    }

    /** Two chapters. Returns the folder it was imported to. */
    fun book(): File = runBlocking {
        fun chapter(text: String) =
            """<html xmlns="http://www.w3.org/1999/xhtml"><head><title/></head><body><p>$text</p></body></html>"""
        val epub = zip(
            "book.epub",
            "META-INF/container.xml" to """<container version="1.0"
                xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile
                full-path="book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
            "book.opf" to """<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">
                <metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="id">$NAME</dc:identifier>
                <dc:title>$NAME</dc:title><dc:language>ja</dc:language></metadata><manifest>
                <item id="c1" href="c1.xhtml" media-type="application/xhtml+xml"/>
                <item id="c2" href="c2.xhtml" media-type="application/xhtml+xml"/></manifest>
                <spine><itemref idref="c1"/><itemref idref="c2"/></spine></package>""",
            "c1.xhtml" to chapter("猫は静かな図書館で本を読んでいた。".repeat(100)),
            "c2.xhtml" to chapter("外では雨が降っている。</p><p>本を読む。"),
        )
        // Left from another test, it would open the book where that one stopped.
        val novels = Injekt.get<NovelRepository>()
        novels.getNovelByLocalFolder(NAME)?.let { novels.deleteNovel(it.id) }
        val result = BookImporter.importEpub(context, epub.toUri())
        val name = checkNotNull(result.metadata?.folder) { result.error.orEmpty() }
        File(BookStorage.getBooksDirectory(context), name).also { undo.addFirst { it.deleteRecursively() } }
    }

    /** Books scroll instead of turning pages. */
    fun scrollNovels() = runBlocking {
        val store = context.novelReaderDataStore
        val old = store.data.first()
        undo.addFirst { runBlocking { store.updateData { old } } }
        val profile = Injekt.get<DictionaryPreferences>().profileStore.getActiveProfile()
        NovelReaderSettings(context, profile.id).setContinuousMode(true)
    }

    /** Manga is a long strip instead of separate pages. */
    fun longStrip() = Injekt.get<ReaderPreferences>().defaultReadingMode().use(ReadingMode.WEBTOON.flagValue)

    /** A page with two text boxes, one without text, and one with a single box. Returns the manga and chapter. */
    fun manga(): Pair<Long, Long> = runBlocking {
        // Or it would stay in the reading statistics.
        Injekt.get<BasePreferences>().incognitoMode().use(true)
        val storage = Injekt.get<StoragePreferences>().baseStorageDirectory()
        storage.use(folder.toUri().toString())
        withTimeout(STORAGE_TIMEOUT_MS) {
            while (Injekt.get<StorageManager>().getLocalSourceDirectory()?.filePath?.startsWith(folder.path) != true) {
                delay(STORAGE_POLL_INTERVAL_MS)
            }
        }
        val pages = listOf(
            listOf(Triple(800, 200, "猫、静かな"), Triple(300, 200, "図書館で")),
            emptyList(),
            listOf(Triple(800, 200, "外では雨")),
        )
        val manga = File(folder, "local/$NAME")
        val chapter = File(manga, "ch1").apply { mkdirs() }
        val text = pages.mapIndexed { index, boxes ->
            val image = "$index.png"
            Bitmap.createBitmap(1000, 1500, Bitmap.Config.ARGB_8888).run {
                eraseColor(Color.WHITE)
                File(chapter, image).outputStream().use { compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            val blocks = boxes.joinToString { (x, y, line) ->
                val right = x + 60
                val bottom = y + 60 * line.length
                """{"box":[$x,$y,$right,$bottom],"vertical":true,"font_size":60,"lines":["$line"],
                    "lines_coords":[[[$x,$y],[$right,$y],[$right,$bottom],[$x,$bottom]]]}"""
            }
            """{"img_path":"$image","img_width":1000,"img_height":1500,"blocks":[$blocks]}"""
        }
        File(manga, "ch1.mokuro").writeText("""{"title":"$NAME","volume":"ch1","pages":$text}""")

        val mangas = Injekt.get<MangaRepository>()
        val row = Manga.create().copy(source = LocalSource.ID, url = NAME, ogTitle = NAME, initialized = true)
        val mangaId = mangas.insertNetworkManga(listOf(row)).single().id
        undo.addFirst { runBlocking { mangas.deleteManga(mangaId) } }
        val chapters = listOf(Chapter.create().copy(mangaId = mangaId, url = "$NAME/ch1", name = "ch1"))
        mangaId to Injekt.get<ChapterRepository>().addAll(chapters).single().id
    }

    /** A minute of grey with two subtitles. The player freezes on much smaller files. */
    fun video(): File {
        File(folder, "video.srt").writeText(
            """
            1
            00:00:00,000 --> 00:00:30,000
            猫、図書館で本を読む

            2
            00:00:30,000 --> 00:00:59,000
            外では雨が降っている
            """.trimIndent(),
        )
        return File(folder, "video.mkv").apply {
            outputStream().use { instrumentation.context.assets.open(name).copyTo(it) }
        }
    }

    private fun zip(name: String, vararg files: Pair<String, String>) = File(folder, name).apply {
        ZipOutputStream(outputStream()).use { zip ->
            for ((path, text) in files) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(text.toByteArray())
            }
        }
    }

    private companion object {
        const val STORAGE_TIMEOUT_MS = 5_000L
        const val STORAGE_POLL_INTERVAL_MS = 50L
        const val NAME = "ControllerTest"
        const val SECOND = "$NAME 2"
    }
}
