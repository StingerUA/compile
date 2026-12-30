package com.stingerua.rttranslator

import com.stingerua.rttranslator.speech.ScriptFilter
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptFilterTest {
    @Test fun russianNeedsSeventyPercentCyrillic() {
        assertTrue(ScriptFilter.accepts(Side.RUSSIAN, "Привет, как дела?"))
        assertTrue(ScriptFilter.accepts(Side.RUSSIAN, "включи пожалуйста wifi"))
        assertFalse(ScriptFilter.accepts(Side.RUSSIAN, "merhaba nasılsın"))
        assertFalse(ScriptFilter.accepts(Side.RUSSIAN, "да merhaba nasılsın"))
    }

    @Test fun turkishRejectsAnyCyrillic() {
        assertTrue(ScriptFilter.accepts(Side.TURKISH, "Çok güzel, ığdır İstanbul şöyle kâğıt"))
        assertFalse(ScriptFilter.accepts(Side.TURKISH, "merhaba да"))
        assertFalse(ScriptFilter.accepts(Side.TURKISH, "привет"))
    }

    @Test fun numbersPassAndEmptyDoesNot() {
        for (side in Side.entries) {
            assertTrue(ScriptFilter.accepts(side, "500"))
            assertFalse(ScriptFilter.accepts(side, " ... "))
        }
    }
}
