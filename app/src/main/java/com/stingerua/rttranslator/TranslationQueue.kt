package com.stingerua.rttranslator

import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * Переводит строго по порядку. Готовые куски важнее живого текста, а из живого
 * текста нужен только самый свежий. Работает в главном потоке.
 */
class TranslationQueue(
    side: Side,
    private val scope: CoroutineScope,
    private val onPartial: (source: String, translated: String) -> Unit,
    private val onChunk: (source: String, translated: String?) -> Unit,
) {
    private val translator = Translation.getClient(
        TranslatorOptions.Builder()
            .setSourceLanguage(side.mlKitLanguage)
            .setTargetLanguage(side.other.mlKitLanguage)
            .build()
    )
    private val chunks = ArrayDeque<String>()
    private var partial: String? = null
    private val wake = Channel<Unit>(Channel.CONFLATED)

    init {
        scope.launch {
            for (signal in wake) drain()
        }
    }

    suspend fun downloadModel() {
        translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
    }

    fun chunk(text: String) {
        chunks += text
        partial = null
        wake.trySend(Unit)
    }

    fun partial(text: String) {
        partial = text
        wake.trySend(Unit)
    }

    fun close() = translator.close()

    private suspend fun drain() {
        while (true) {
            val chunk = chunks.removeFirstOrNull()
            if (chunk != null) {
                onChunk(chunk, translator.translate(chunk).orNull())
                continue
            }
            val live = partial ?: return
            partial = null
            val translated = if (live.isEmpty()) "" else translator.translate(live).orNull()
            // Пока переводили, этот текст мог уйти готовым куском.
            if (translated != null && chunks.isEmpty()) onPartial(live, translated)
        }
    }

    private suspend fun Task<String>.orNull(): String? = try {
        await()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}
