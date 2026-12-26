package chimahon.novel.audio

import android.content.ContentResolver
import android.content.Context
import android.content.res.AssetFileDescriptor
import android.net.Uri
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.domain.library.service.AutomaticListening
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class AudioFilesTest {
    @Test
    fun `leaving a reader during a slow provider open closes the late descriptor`(): Unit = runBlocking {
        val context = mockk<Context>()
        val resolver = mockk<ContentResolver>()
        val uri = mockk<Uri>()
        val descriptor = mockk<AssetFileDescriptor>()
        val opening = CompletableDeferred<Unit>()
        val closed = CompletableDeferred<Unit>()
        val unblock = CountDownLatch(1)
        every { context.contentResolver } returns resolver
        every { resolver.openAssetFileDescriptor(uri, "r", any()) } answers {
            opening.complete(Unit)
            check(unblock.await(5, TimeUnit.SECONDS))
            descriptor
        }
        every { descriptor.close() } answers {
            closed.complete(Unit)
            Unit
        }
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            context.openRecording(uri).use { error("Cancelled reader received a recording") }
        }
        try {
            withTimeout(3000) {
                opening.await()
                job.cancelAndJoin()
            }
        } finally {
            unblock.countDown()
        }
        withTimeout(3000) { closed.await() }
    }

    @Test
    fun `rediscovering an edition resumes it but a new selection resets playback`() {
        val saved = AudioState("audio", "sub", "book.mp3", "book.srt", lineIndex = 12, positionMs = 45_000)
        val moved = saved.copy(audioUri = "moved")
        saved.withRecording(moved, selected = null, lastIndex = 14) shouldBe moved
        saved.withRecording(moved, selected = moved, lastIndex = 14) shouldBe moved.copy(lineIndex = 0, positionMs = null)
        saved.withRecording(moved, selected = saved, lastIndex = 10) shouldBe moved.copy(lineIndex = 10)
    }

    @Test
    fun `options saved before first playback survive a new default and a discovered selection`(@TempDir dir: File): Unit = runBlocking {
        val context = mockk<Context>()
        every { context.applicationContext } returns context
        every { context.filesDir } returns dir
        val key = "unplayed"
        val initial = AudioStore.load(context, key) { AudioState(speed = 1.2f) }
        val discovered = initial.copy(audioUri = "audio", audioName = "recording", srtUri = "srt", srtName = "subtitles")
        val edited = initial.copy(speed = 1.4f, mode = PlayMode.MANUAL.name)
        AudioStore.save(context, AudioStore.open(key), edited)

        val restored = AudioStore.load(context, key) { AudioState(speed = 1.6f) }
        restored shouldBe edited
        restored.withFilesFrom(discovered) shouldBe discovered.copy(speed = 1.4f, mode = PlayMode.MANUAL.name)
    }

    @Test
    fun `book deletion invalidates stale readers and a reimport can save fresh state`(@TempDir dir: File): Unit = runBlocking {
        val context = mockk<Context>()
        every { context.applicationContext } returns context
        every { context.filesDir } returns dir
        val previous = AudioStore.open("book")
        AudioStore.open("book") shouldBe previous
        val state = AudioState(lineIndex = 12, speed = 1.25f)
        AudioStore.save(context, previous, state)
        AudioStore.save(context, AudioStore.open("other"), state)
        AudioStore.delete(context, setOf("book"))
        AudioStore.save(context, previous, state)
        AudioStore.load(context, "book") shouldBe AudioState()
        AudioStore.load(context, "other") shouldBe state

        val fresh = AudioState(lineIndex = 2)
        AudioStore.save(context, AudioStore.open("book"), fresh)
        AudioStore.save(context, previous, state)
        AudioStore.load(context, "book") shouldBe fresh
    }

    @Test
    fun `cancelling a replacement preserves both files and the saved cue on reopen`(@TempDir dir: File): Unit = runBlocking {
        val context = mockk<Context>(relaxed = true)
        every { context.applicationContext } returns context
        every { context.filesDir } returns dir
        val saved = AudioState(audioUri = "content://audio", srtUri = "content://original", lineIndex = 12)
        AudioStore.save(context, AudioStore.open("book"), saved)

        val controller = AudioController(context, "book", isLocalBook = true, scope = this)
        controller.checkFiles()
        controller.ready shouldBe false
        controller.state shouldBe saved
        controller.changeFiles()
        val replacement = mockk<Uri>(relaxed = true)
        every { replacement.toString() } returns "content://replacement"
        controller.setFile(true, replacement, "replacement.srt")
        controller.draft?.srtUri shouldBe "content://replacement"
        controller.cancelChanges()
        controller.release()

        AudioStore.load(context, "book") shouldBe saved
    }

    @Test
    fun `saving an unlink suppresses automatic discovery until files are linked again`(@TempDir dir: File): Unit = runBlocking {
        val context = mockk<Context>(relaxed = true)
        every { context.applicationContext } returns context
        every { context.filesDir } returns dir
        val saved = AudioState(audioUri = "content://audio", srtUri = "content://subtitles", listening = true, speed = 1.25f)
        AudioStore.save(context, AudioStore.open("book"), saved)
        val controller = AudioController(context, "book", isLocalBook = true, scope = this)
        controller.checkFiles()
        controller.changeFiles()
        controller.setFile(subtitle = false, uri = null, name = null)
        controller.draft?.srtUri shouldBe saved.srtUri
        controller.cancelChanges()
        controller.state shouldBe saved
        controller.changeFiles()
        controller.setFile(subtitle = true, uri = null, name = null)
        controller.draft?.audioUri shouldBe saved.audioUri
        controller.setFile(subtitle = false, uri = null, name = null)
        controller.applyFiles()
        controller.release()

        val reopened = AudioController(context, "book", isLocalBook = true, scope = this)
        try {
            AutomaticListening.entries.forEach { reopened.shouldStartListening(it) shouldBe false }
            reopened.state shouldBe AudioState(filesUnlinked = true, speed = saved.speed)
        } finally {
            reopened.release()
        }
    }

    @Test
    fun `leaving playback after unavailable files have finished opening dismisses recovery`(@TempDir dir: File): Unit = runBlocking {
        val context = mockk<Context>(relaxed = true)
        every { context.applicationContext } returns context
        every { context.filesDir } returns dir
        val saved = AudioState(audioUri = "content://missing/audio", srtUri = "content://missing/subtitles")
        AudioStore.save(context, AudioStore.open("book"), saved)

        val controller = AudioController(context, "book", isLocalBook = true, scope = this)
        try {
            controller.prepare()
            withTimeout(5000) {
                while (controller.draft == null || controller.loading) delay(5)
            }
            controller.leavePlayback()
            controller.draft shouldBe null
            controller.error shouldBe null
            controller.ready shouldBe false
            AudioStore.load(context, "book") shouldBe saved
        } finally {
            controller.release()
        }
    }
}
