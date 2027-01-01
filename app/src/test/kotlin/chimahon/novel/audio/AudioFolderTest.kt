package chimahon.novel.audio

import android.net.Uri
import android.text.TextUtils
import chimahon.novel.data.BookImporter
import chimahon.novel.data.audioDigest
import chimahon.novel.source.LocalNovelFiles
import chimahon.novel.source.LocalVolumeOrder
import chimahon.novel.source.recoverOverwrites
import com.hippo.unifile.UniFile
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class AudioFolderTest {
    @Test
    fun `failed private reimport preserves the old book even without attachments`(@TempDir root: File) {
        val book = File(root, "Novel").apply { mkdir() }
        val original = File(book, "Novel.epub").apply { writeText("original") }
        val incoming = File(root, "extracted").apply { mkdir() }
        assertThrows<java.io.IOException> {
            BookImporter.replaceLocalBook(book, incoming, File(root, "missing.epub"))
        }
        original.readText() shouldBe "original"
        root.listFiles()!!.toList() shouldBe listOf(book)
    }

    @BeforeEach
    fun androidFileHelpers() {
        mockkStatic(TextUtils::class, Uri::class)
        every { TextUtils.isEmpty(any()) } answers { firstArg<CharSequence?>().isNullOrEmpty() }
        every { Uri.fromFile(any()) } answers {
            val path = firstArg<File>().toURI().toString()
            val uri = mockk<Uri>()
            every { uri.toString() } returns path
            uri
        }
    }

    @AfterEach
    fun resetFileHelpers() {
        unmockkStatic(TextUtils::class, Uri::class)
    }

    @Test
    fun `volume playback belongs to the series and only discovers its own files`(@TempDir root: File) {
        val hash = LocalNovelFiles.volumeHash("Two.epub")
        val key = "Series/volumes/$hash"
        listeningKey(File(root, key), root) shouldBe key
        listeningKey(File(root, "Series"), root) shouldBe "Series"
        listeningKey(File(root, "Other/volumes/$hash"), root) shouldBe "Other/volumes/$hash"

        val dir = File(root, "Series").apply { mkdir() }
        val folder = checkNotNull(UniFile.fromFile(dir))
        for (name in listOf("One.epub", "Two.epub", "One.mp3", "One.srt")) File(dir, name).createNewFile()
        folder.discover(AudioState(), volumeHash = hash) shouldBe null
        for (name in listOf("Two.mp3", "Two.srt")) File(dir, name).createNewFile()
        val result = folder.discover(AudioState(), volumeHash = hash)
        result?.audioName shouldBe "Two.mp3"
        result?.srtName shouldBe "Two.srt"
    }

    @Test
    fun `discovery recovers both new files as one import after a restart`(@TempDir root: File) {
        for (published in 0..2) {
            for (commit in listOf(false, true)) {
                if (commit && published < 2) continue
                val dir = File(root, "$published-$commit").apply { mkdir() }
                val folder = checkNotNull(UniFile.fromFile(dir))
                File(dir, "existing.mp3").writeText("other recording")
                val transaction = AudioCopy()
                val names = listOf("new.srt", "new.mp3")
                names.forEachIndexed { index, name ->
                    val digest = MessageDigest.getInstance("SHA-256").digest(name.toByteArray())
                    transaction.recordCreation(folder, name, "staging-$index", digest.joinToString("") { "%02x".format(it) })
                    if (index < published) File(dir, name).writeText(name)
                }
                if (commit) transaction.commit()
                repeat(2) { folder.recoverOverwrites() }
                dir.list()?.toSet() shouldBe if (commit) names.toSet() + "existing.mp3" else setOf("existing.mp3")
            }
        }
    }

    @Test
    fun `recovery preserves a changed target and a competing file before publication`(@TempDir dir: File) {
        val folder = checkNotNull(UniFile.fromFile(dir))
        val digest = MessageDigest.getInstance("SHA-256").digest("original".toByteArray()).joinToString("") { "%02x".format(it) }
        val transaction = AudioCopy()
        transaction.recordCreation(folder, "changed.srt", "gone.part", digest)
        transaction.recordCreation(folder, "other.mp3", "pending.part", digest)
        File(dir, "pending.part").writeText("original")
        File(dir, "changed.srt").writeText("user edit")
        File(dir, "other.mp3").writeText("original")
        folder.recoverOverwrites()
        File(dir, "changed.srt").readText() shouldBe "user edit"
        File(dir, "other.mp3").readText() shouldBe "original"
    }

    @Test
    fun `public reimport replaces the named EPUB and preserves loose media even on write failure`(@TempDir root: File) {
        val dir = File(root, "Novel").apply { mkdir() }
        val folder = checkNotNull(UniFile.fromFile(dir))
        val epub = File(root, "incoming.epub").apply { writeText("first") }
        BookImporter.importPublicEpub(folder, "Novel.epub", epub) shouldBe true
        dir.list()?.toSet() shouldBe setOf("Novel.epub")
        val audio = File(dir, "voice.mp3").apply { writeText("voice") }
        val srt = File(dir, "voice.srt").apply { writeText("subtitles") }
        File(dir, "Second.epub").writeText("another volume")
        File(dir, "cover.jpg").writeText("custom cover")
        epub.writeText("second")
        BookImporter.importPublicEpub(folder, "Novel.epub", epub) shouldBe true
        File(dir, "Novel.epub").readText() shouldBe "second"
        epub.delete()
        BookImporter.importPublicEpub(folder, "Novel.epub", epub) shouldBe false
        File(dir, "Novel.epub").readText() shouldBe "second"
        dir.list()?.toSet() shouldBe setOf("Novel.epub", "voice.mp3", "voice.srt", "Second.epub", "cover.jpg")
        audio.readText() shouldBe "voice"
        srt.readText() shouldBe "subtitles"
    }

    @Test
    fun `catalog replacement preserves the companion and upstream reading order`(@TempDir dir: File) {
        val id = "opds_" + "1234abcd".repeat(4)
        val edition = File(dir, "$id.epub").apply { writeText("old edition") }
        val companion = File(dir, "companion.epub").apply { writeText("larger companion") }
        val incoming = File(dir, "download.tmp").apply { writeText("new") }
        val folder = checkNotNull(UniFile.fromFile(dir))
        BookImporter.replacePublicEpub(folder, "$id.epub", incoming)
        edition.readText() shouldBe "new"
        companion.readText() shouldBe "larger companion"
        val files = checkNotNull(folder.listFiles()).asList()
        LocalNovelFiles.sourceEpub(files)?.name shouldBe listOf(edition.name, companion.name).minWith(LocalVolumeOrder.comparator)
    }

    @Test
    fun `automatic narration follows reader volume order instead of file size`(@TempDir dir: File) {
        val folder = checkNotNull(UniFile.fromFile(dir))
        for (stem in listOf("Volume 10", "Volume 2")) {
            File(dir, "$stem.epub").writeText(if (stem == "Volume 10") "larger edition" else "small")
            File(dir, "$stem.mp3").createNewFile()
            File(dir, "$stem.srt").createNewFile()
        }
        val result = folder.discover(AudioState())
        result?.audioName shouldBe "Volume 2.mp3"
        result?.srtName shouldBe "Volume 2.srt"
    }

    @Test
    fun `a foreign backup cannot replace a recording`(@TempDir dir: File) {
        val recording = File(dir, "voice.mp3").apply { writeText("recording") }
        val backup = File(dir, ".voice.mp3.${java.util.UUID.randomUUID()}.backup").apply { writeText("other") }
        checkNotNull(UniFile.fromFile(dir)).recoverOverwrites()
        recording.readText() shouldBe "recording"
        backup.readText() shouldBe "other"
    }

    @Test
    fun `an incomplete public EPUB cannot shadow the previous edition`(@TempDir dir: File) {
        val folder = checkNotNull(UniFile.fromFile(dir))
        File(dir, "previous.epub").writeText("good")
        val next = File(dir, "Novel.epub").apply { writeText("larger but incomplete") }
        val marker = File(dir, LocalNovelFiles.importMarker(next.name))
        marker.writeBytes(byteArrayOf(0))
        LocalNovelFiles.sourceEpub(folder.listFiles()!!.asList())?.name shouldBe "previous.epub"
        marker.writeBytes(byteArrayOf(1))
        LocalNovelFiles.sourceEpub(folder.listFiles()!!.asList())?.name shouldBe next.name
    }

    @Test
    fun `overwrite recovery preserves edits made after the interruption`(@TempDir dir: File) {
        val id = java.util.UUID.randomUUID()
        File(dir, ".chimahon-audio-$id.voice.srt.backup").writeText("old before import")
        File(dir, "voice.srt").writeText("edited after crash")
        val folder = checkNotNull(UniFile.fromFile(dir))

        File(dir, "voice (recovered 1).srt").writeText("earlier recovery")
        repeat(2) { folder.recoverOverwrites() }
        File(dir, "voice.srt").readText() shouldBe "edited after crash"
        File(dir, "voice (recovered 1).srt").readText() shouldBe "earlier recovery"
        File(dir, "voice (recovered 2).srt").readText() shouldBe "old before import"
    }

    private fun interruptedOverwrite(dir: File): AudioCopy {
        val folder = checkNotNull(UniFile.fromFile(dir))
        val original = File(dir, "voice.mp3").apply { writeText("original") }
        val copy = AudioCopy()
        copy.backUp(folder, checkNotNull(UniFile.fromFile(original)), original.name)
        copy.recordCreation(folder, original.name, "gone.part", "unvalidated".byteInputStream().audioDigest())
        original.writeText("unvalidated")
        return copy
    }

    @Test
    fun `cancellation and restart both preserve edited replacements`(@TempDir root: File) {
        for (restart in listOf(true, false)) {
            val dir = File(root, restart.toString()).apply { mkdir() }
            val copy = interruptedOverwrite(dir)
            File(dir, "voice.mp3").writeText("edited")
            if (!restart) copy.finish()
            checkNotNull(UniFile.fromFile(dir)).recoverOverwrites()
            dir.list()?.toSet() shouldBe setOf("voice.mp3", "voice (recovered 1).mp3")
            File(dir, "voice.mp3").readText() shouldBe "edited"
            File(dir, "voice (recovered 1).mp3").readText() shouldBe "original"
        }
    }

    @Test
    fun `pruning recovers an interrupted overwrite before removing extracted files`(@TempDir dir: File) {
        File(dir, "Novel.epub").writeText("book")
        interruptedOverwrite(dir)
        File(dir, "page.xhtml").writeText("extracted")
        LocalNovelFiles.pruneExtractedFiles(checkNotNull(UniFile.fromFile(dir))) shouldBe true
        dir.list()?.toSet() shouldBe setOf("Novel.epub", "voice.mp3")
        File(dir, "voice.mp3").readText() shouldBe "original"
    }

    @Test
    fun `reimport preserves a committed recording before removing its backup`(@TempDir root: File) {
        val id = java.util.UUID.randomUUID()
        val dir = File(root, "Novel").apply { mkdir() }
        File(dir, "voice.mp3").writeText("replacement")
        File(dir, ".chimahon-audio-$id.voice.mp3.backup").writeText("old")
        File(dir, ".chimahon-audio-$id.commit").createNewFile()
        val extracted = File(root, "incoming").apply { mkdir() }
        File(extracted, "page.xhtml").writeText("<p>new book</p>")
        val epub = File(root, "source.epub").apply { writeText("book") }
        BookImporter.replaceLocalBook(dir, extracted, epub)
        File(dir, "voice.mp3").readText() shouldBe "replacement"
        dir.list()?.toSet() shouldBe setOf("voice.mp3", "page.xhtml", "Novel.epub")
    }

    @Test
    fun `discovers a sole pair even when the names differ`() {
        matchAudioFiles(listOf("book.epub", "Recording.M4B", "translation.SRT")) shouldBe
            ("Recording.M4B" to "translation.SRT")
    }

    @Test
    fun `matching editions then alphabetical names win regardless of listing order`() {
        val files = listOf("first.mp3", "second.mp3", "Second.srt")
        matchAudioFiles(files) shouldBe ("second.mp3" to "Second.srt")
        matchAudioFiles(files + "first.srt") shouldBe ("first.mp3" to "first.srt")
        matchAudioFiles(listOf("02.mp3", "01.mp3", "whole.srt")) shouldBe ("01.mp3" to "whole.srt")
    }

    @Test
    fun `last pair outranks the book name and missing selections recover independently`() {
        val files = listOf("A.m4b", "A.srt", "Book.mp3", "Book.srt", "Z.mp3", "Z.srt")
        matchAudioFiles(files, "Z.mp3", "A.srt", "Book.epub") shouldBe ("Z.mp3" to "A.srt")
        matchAudioFiles(files, "lost.mp3", "Z.srt", "Book.epub") shouldBe ("Z.mp3" to "Z.srt")
        matchAudioFiles(files, "A.m4b", "lost.srt", "Book.epub") shouldBe ("A.m4b" to "A.srt")
        matchAudioFiles(files, "lost.mp3", "lost.srt", "Book.epub") shouldBe ("Book.mp3" to "Book.srt")
        matchAudioFiles(listOf("book.epub", "A.srt")) shouldBe null
    }

    @Test
    fun `publisher resources update while loose and edited recordings survive`(@TempDir root: File) {
        val book = File(root, "Novel").apply { mkdir() }
        val archive = File(book, "Novel.epub")
        val clips = listOf("changed.mp3", "removed.mp3", "edited.mp3")
        ZipOutputStream(archive.outputStream()).use { zip ->
            for (name in clips) {
                zip.putNextEntry(ZipEntry(name))
                zip.write("original".toByteArray())
                zip.closeEntry()
                File(book, name).writeText("original")
            }
        }
        File(book, "edited.mp3").writeText("personal edit")
        File(book, "loose.srt").writeText("user subtitles")
        val incoming = File(root, "incoming").apply { mkdir() }
        File(incoming, "page.xhtml").writeText("<p>Updated</p>")
        File(incoming, "changed.mp3").writeText("updated")
        BookImporter.replaceLocalBook(book, incoming, File(root, "new.epub").apply { writeText("new book") })

        File(book, "changed.mp3").readText() shouldBe "updated"
        File(book, "removed.mp3").exists() shouldBe false
        File(book, "edited.mp3").readText() shouldBe "personal edit"
        File(book, "loose.srt").readText() shouldBe "user subtitles"
    }

    @Test
    fun `a conflicting reimport preserves the original book and recording`(@TempDir root: File) {
        val book = File(root, "Novel").apply { mkdir() }
        File(book, "Novel.epub").writeText("original book")
        File(book, "voice.mp3").writeText("recording one")
        fun incoming(audio: String) = File(root, "extracted").apply {
            mkdir()
            File(this, "page.xhtml").writeText("<p>New text</p>")
            File(this, "voice.mp3").writeText(audio)
        }
        val epub = File(root, "replacement.epub").apply { writeText("replacement book") }
        assertThrows<IllegalStateException> { BookImporter.replaceLocalBook(book, incoming("recording two"), epub) }
        File(book, "Novel.epub").readText() shouldBe "original book"
        File(book, "voice.mp3").readText() shouldBe "recording one"
        BookImporter.replaceLocalBook(book, incoming("recording one"), epub)
        File(book, "Novel.epub").readText() shouldBe "replacement book"
        File(book, "voice.mp3").readText() shouldBe "recording one"
    }

    @Test
    fun `single and multiple volume layouts keep the same per EPUB playback key`(@TempDir root: File) {
        val cache = File(root, "cache")
        val series = File(cache, "Series").apply { mkdirs() }
        val first = LocalNovelFiles.volumeHash("One.epub")
        val second = LocalNovelFiles.volumeHash("Two.epub")
        val marker = File(series, ".staged")
        File(series, "book.epub").createNewFile()
        marker.writeText("300:400:$first")
        listeningKey(series, cache) shouldBe "Series/volumes/$first"
        listeningKey(File(series, "volumes/$first"), cache) shouldBe "Series/volumes/$first"
        listeningKey(File(series, "volumes/$second"), cache) shouldBe "Series/volumes/$second"
        marker.writeText("300:400:$second")
        listeningKey(series, cache) shouldBe "Series/volumes/$second"

        val direct = File(root, "Series").apply { mkdirs() }
        for (name in listOf("Two.epub", "One.mp3", "One.srt")) File(direct, name).createNewFile()
        listeningKey(direct, cache) shouldBe "Series/volumes/$second"
        val folder = checkNotNull(UniFile.fromFile(direct))
        folder.discover(AudioState(), volumeHash = second) shouldBe null
        File(direct, "Two.mp3").createNewFile()
        File(direct, "Two.srt").createNewFile()
        folder.discover(AudioState(), volumeHash = second)?.audioName shouldBe "Two.mp3"
    }

    @Test
    fun `an EPUB named after its folder does not claim a removed sibling's audio`(@TempDir root: File) {
        val book = File(root, "Series").apply { mkdir() }
        for (name in listOf("Series.epub", "Two.epub", "Two.mp3", "Two.srt")) File(book, name).createNewFile()
        val folder = checkNotNull(UniFile.fromFile(book))
        val hash = LocalNovelFiles.volumeHash("Series.epub")
        folder.discover(AudioState(), volumeHash = hash) shouldBe null
        File(book, "Two.epub").delete() shouldBe true
        folder.discover(AudioState(), volumeHash = hash) shouldBe null
    }
}
