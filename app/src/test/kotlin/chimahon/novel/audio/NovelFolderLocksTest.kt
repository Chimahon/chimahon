package chimahon.novel.audio

import chimahon.novel.source.NovelFolderLocks
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test

class NovelFolderLocksTest {
    @Test
    fun `a pending copy isolates sibling volumes while another book can load`(): Unit = runBlocking {
        val folder = NovelFolderLocks.forBook("Series/volumes/one")
        folder.withLock {
            NovelFolderLocks.forBook("Series/volumes/two").isLocked shouldBe true
            NovelFolderLocks.forBook("Series").isLocked shouldBe true
            withTimeout(1000) { NovelFolderLocks.forBook("Other").withLock {} }
            val cleanup = launch(start = CoroutineStart.UNDISPATCHED) {
                NovelFolderLocks.withAll { error("Cleanup entered a pending import") }
            }
            cleanup.cancelAndJoin()
        }
        // Cancellation while acquiring multiple locks must release all earlier locks.
        withTimeout(1000) { NovelFolderLocks.withAll { folder.isLocked shouldBe true } }
    }
}
