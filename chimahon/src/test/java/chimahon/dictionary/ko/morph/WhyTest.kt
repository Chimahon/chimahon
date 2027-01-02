package chimahon.dictionary.ko.morph

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable

/** Why a word is not read. `KO_WHY=<words>`, with spaces between them, prints it for each. */
class WhyTest {
    private fun why(text: String) = whyNotRead(text, Grammar.default, Fixtures.lexiconA)

    @Test
    fun `a refused word names the ending and the argument`() {
        assertEquals(listOf("`notAfter` of connective ending -(으)러 refuses it: 먹다 + -았/었/였- + -(으)러"), why("먹었으러"))
        assertEquals(listOf("`alsoAfter` of construction -고 싶다 refuses it: 먹다 + -았/었/였- + -고 싶다"), why("먹었고 싶다"))
    }

    @Test
    fun `a word no argument refuses says so`() {
        assertEquals(listOf("it is read: 먹다 + -(으)러"), why("먹으러"))
        assertTrue(why("먹아서").single().startsWith("no single argument refuses it; nothing is read."), why("먹아서").toString())
        assertTrue(why("사람을도").single().startsWith("no single argument refuses it; only 사람을 is read: 사람 + 을/를."), why("사람을도").toString())
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "KO_WHY", matches = ".+")
    fun `print why`() {
        for (word in System.getenv("KO_WHY").orEmpty().split(' ').filter { it.isNotEmpty() }) {
            println("$word\n    ${why(word).joinToString("\n    ")}")
        }
    }
}
