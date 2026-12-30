package com.stingerua.rttranslator.speech

import com.stingerua.rttranslator.Side

/** Отсекает фразы, записанные не тем алфавитом. */
object ScriptFilter {
    private const val MIN_CYRILLIC_SHARE = 0.7
    // Â, Î, Û встречаются в обычных турецких словах (kâğıt, resmî).
    private const val TURKISH_EXTRA = "ÇçĞğİıÖöŞşÜüÂâÎîÛû"

    fun accepts(side: Side, text: String): Boolean {
        val letters = text.filter { it.isLetter() }
        // Чистые числа («500») языка не имеют, но в разговоре важны.
        if (letters.isEmpty()) return text.any { it.isDigit() }
        return when (side) {
            Side.RUSSIAN -> letters.count(::isCyrillic) >= letters.length * MIN_CYRILLIC_SHARE
            Side.TURKISH -> letters.all { it in 'a'..'z' || it in 'A'..'Z' || it in TURKISH_EXTRA }
        }
    }

    private fun isCyrillic(c: Char) =
        Character.UnicodeScript.of(c.code) == Character.UnicodeScript.CYRILLIC
}
