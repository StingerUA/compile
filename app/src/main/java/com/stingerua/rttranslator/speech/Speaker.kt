package com.stingerua.rttranslator.speech

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import java.util.Locale

/** Озвучивает входящие фрагменты подряд, не перебивая предыдущие. */
class Speaker(
    context: Context,
    private val locale: Locale,
    private val onUnavailable: () -> Unit,
) {
    private var ready = false
    private var failed = false
    private val waiting = ArrayDeque<String>()
    private var counter = 0L
    private val tts = TextToSpeech(context) { status -> onInit(status) }

    fun speak(text: String) {
        when {
            ready -> enqueue(text)
            failed -> onUnavailable()
            else -> waiting += text
        }
    }

    fun shutdown() {
        tts.stop()
        tts.shutdown()
    }

    private fun onInit(status: Int) {
        val supported = status == TextToSpeech.SUCCESS &&
            tts.setLanguage(locale) >= TextToSpeech.LANG_AVAILABLE
        if (!supported) {
            failed = true
            waiting.clear()
            onUnavailable()
            return
        }
        tts.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        ready = true
        while (waiting.isNotEmpty()) enqueue(waiting.removeFirst())
    }

    private fun enqueue(text: String) {
        tts.speak(text, TextToSpeech.QUEUE_ADD, null, "chunk-${counter++}")
    }
}
