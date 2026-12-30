package com.stingerua.rttranslator.speech

import kotlin.math.abs

/**
 * Режет растущую гипотезу распознавания на куски для мгновенной озвучки.
 *
 * Распознаватель каждый раз присылает фразу целиком и может переписать уже
 * сказанные слова, поэтому уходят только слова, совпавшие в двух гипотезах
 * подряд, а место, на котором остановились, ищется по последним отправленным
 * словам, а не просто по их количеству.
 */
class PhraseChunker(
    private val minWords: Int = 5,
    private val maxWords: Int = 7,
) {
    private val committed = mutableListOf<String>()
    private var segmentStart = 0
    private var previous = emptyList<String>()
    private var cut = 0

    /** Ещё не отправленный хвост текущей гипотезы. */
    val tail: String get() = previous.drop(cut).joinToString(" ")

    fun onPartial(text: String): List<String> {
        val words = split(text)
        if (words.isEmpty()) return emptyList()
        val out = mutableListOf<String>()

        // Некоторые версии Google после паузы начинают гипотезу с нуля.
        if (startsOver(words)) {
            out += flush()
            segmentStart = committed.size
            previous = emptyList()
        }

        cut = align(words)
        // Последнее слово почти всегда ещё меняется.
        val stableEnd = minOf(commonPrefix(previous, words), words.size - 1)
        previous = words
        while (stableEnd - cut >= minWords) {
            out += commit(minOf(maxWords, stableEnd - cut))
        }
        return out
    }

    /** Говорящий замолчал: отправляем всё, что накопилось. */
    fun onPause(): List<String> = flush()

    /** Конец сессии распознавания. [text] == null, если итога не было. */
    fun onFinal(text: String?): List<String> {
        val words = text?.let(::split).orEmpty()
        if (words.isNotEmpty()) {
            cut = align(words)
            previous = words
        }
        return flush().also { reset() }
    }

    fun reset() {
        committed.clear()
        segmentStart = 0
        previous = emptyList()
        cut = 0
    }

    private fun flush(): List<String> {
        val left = previous.size - cut
        if (left <= 0) return emptyList()
        // Делим поровну, чтобы не оставлять обрывок из одного слова.
        val parts = (left + maxWords - 1) / maxWords
        return List(parts) { i -> commit(left / parts + if (i < left % parts) 1 else 0) }
    }

    private fun commit(count: Int): String {
        val words = previous.subList(cut, cut + count).toList()
        committed += words.map(::normalize)
        cut += count
        return words.joinToString(" ")
    }

    private fun startsOver(words: List<String>) =
        previous.size >= 3 &&
            words.size * 2 < previous.size &&
            normalize(words.first()) != normalize(previous.first())

    /** Сколько первых слов гипотезы уже отправлено. */
    private fun align(words: List<String>): Int {
        if (committed.isEmpty()) return 0
        val inSegment = committed.size - segmentStart
        val expected = listOf(inSegment, committed.size).filter { it > 0 }
        val normalized = words.map(::normalize)
        var best = minOf(inSegment, words.size)
        var bestScore = 0
        var bestDistance = Int.MAX_VALUE
        for (end in 1..words.size) {
            var score = 0
            while (score < 4 && score < end && score < committed.size &&
                normalized[end - 1 - score] == committed[committed.size - 1 - score]
            ) score++
            val distance = expected.minOf { abs(end - it) }
            val plausible = when {
                score == 0 -> false
                score == 1 -> inSegment > 0 && distance <= 2
                else -> distance <= 4
            }
            if (plausible && (score > bestScore || score == bestScore && distance < bestDistance)) {
                best = end
                bestScore = score
                bestDistance = distance
            }
        }
        return best
    }

    private fun commonPrefix(a: List<String>, b: List<String>): Int =
        a.zip(b).takeWhile { (x, y) -> normalize(x) == normalize(y) }.size

    private fun split(text: String) = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }

    private fun normalize(word: String) =
        word.lowercase().filter { it.isLetterOrDigit() }.ifEmpty { word }
}
