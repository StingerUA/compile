package com.stingerua.rttranslator

import com.stingerua.rttranslator.speech.PhraseChunker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhraseChunkerTest {
    private val chunker = PhraseChunker()

    /** Гипотеза растёт по одному слову. */
    private fun dictate(text: String): List<String> {
        val words = text.split(" ")
        return words.indices.flatMap { chunker.onPartial(words.take(it + 1).joinToString(" ")) }
    }

    @Test fun nothingIsLostOrRepeated() {
        val text = (1..40).joinToString(" ") { "слово$it" }
        val out = dictate(text) + chunker.onFinal(text)
        assertEquals(text, out.joinToString(" "))
        assertTrue(out.dropLast(1).all { it.split(" ").size in 5..7 })
    }

    @Test fun chunksLeaveBeforeSpeechEnds() {
        assertEquals(listOf("a b c d e"), dictate("a b c d e f g"))
        assertEquals("f g", chunker.tail)
    }

    @Test fun pauseSendsTheRestOnce() {
        dictate("завтра приходи в восемь")
        assertEquals(listOf("завтра приходи в восемь"), chunker.onPause())
        assertTrue(chunker.onPause().isEmpty())
        assertTrue(chunker.onFinal("Завтра приходи в восемь.").isEmpty())
    }

    @Test fun rewrittenWordsDoNotShiftTheCut() {
        dictate("нужно взять двадцать пять коробок")
        chunker.onPause()
        assertEquals(
            listOf("и отвезти на склад"),
            chunker.onFinal("нужно взять 25 коробок и отвезти на склад"),
        )
    }

    @Test fun hypothesisRestartingAfterPauseIsNewText() {
        dictate("первая длинная часть фразы здесь")
        chunker.onPause()
        chunker.onPartial("потом")
        chunker.onPartial("потом вторая")
        assertEquals(listOf("потом вторая"), chunker.onPause())
        assertTrue(chunker.onFinal("первая длинная часть фразы здесь потом вторая").isEmpty())
    }

    @Test fun errorWithoutResultStillSendsTail() {
        dictate("подожди меня")
        assertEquals(listOf("подожди меня"), chunker.onFinal(null))
        assertEquals(listOf("новая фраза"), chunker.onFinal("новая фраза"))
    }

    @Test fun longTailIsSplitEvenly() {
        assertEquals(listOf("1 2 3 4", "5 6 7 8"), chunker.onFinal("1 2 3 4 5 6 7 8"))
    }
}
