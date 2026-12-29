package chimahon.novel.source

import kotlinx.coroutines.sync.Mutex

/** Volumes share one folder. Bound the number of locks even for very large libraries. */
internal object NovelFolderLocks {
    private val locks = Array(64) { Mutex() }

    fun forBook(id: String): Mutex {
        val folder = id.substringBefore("/volumes/").lowercase()
        return locks[Math.floorMod(folder.hashCode(), locks.size)]
    }

    // Consolidation can move a book between folders and deletion can remove aliases.
    // Take all locks in a fixed order, returning even partially acquired locks on cancellation.
    suspend fun <T> withAll(block: suspend () -> T): T {
        var acquired = 0
        try {
            for (lock in locks) {
                lock.lock()
                acquired++
            }
            return block()
        } finally {
            while (acquired > 0) locks[--acquired].unlock()
        }
    }
}
