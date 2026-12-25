package chimahon.local.ocr

import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class LiveVocabularyTest {
    @Test
    fun preservesExactCtcIndices(@TempDir dir: File) {
        val dictionary = File(dir, "ppocrv6_dict.txt")
        dictionary.writeText("𠮷\r\n々\r\n\r\nカ\n")
        assertEquals(listOf("", "𠮷", "々", "", "カ", " "), readLiveVocabulary(dictionary, Job()))
    }

    @Test
    fun cancelledInitializationDoesNotOpenTheDictionary(@TempDir dir: File) {
        val job = Job().apply { cancel() }
        assertThrows(CancellationException::class.java) {
            readLiveVocabulary(File(dir, "missing"), job)
        }
    }
}
