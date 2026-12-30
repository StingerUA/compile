package com.stingerua.rttranslator.speech

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Непрерывное распознавание поверх [SpeechRecognizer]: сессии Android короткие,
 * поэтому после каждого результата, тишины или сбоя запускается следующая.
 * Все методы вызываются из главного потока.
 */
class ContinuousRecognizer(
    private val context: Context,
    private val languageTag: String,
    private val listener: Listener,
) {
    enum class Problem { NO_RECOGNIZER, LANGUAGE, PERMISSION, NETWORK }

    interface Listener {
        fun onPartial(text: String)

        /** Сессия закончилась; null — итогового текста нет. */
        fun onFinal(text: String?)

        fun onProblem(problem: Problem, fatal: Boolean)
    }

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var services: List<ComponentName?> = emptyList()
    private var serviceIndex = 0
    private var wanted = false
    private var finishing = false
    private var session = 0
    private var failures = 0
    private var lastEventAt = 0L

    fun start() {
        if (wanted) return
        if (finishing) finish(null)
        services = findServices()
        if (services.isEmpty()) {
            listener.onProblem(Problem.NO_RECOGNIZER, fatal = true)
            return
        }
        serviceIndex = serviceIndex.coerceAtMost(services.lastIndex)
        wanted = true
        failures = 0
        listen()
        handler.postDelayed(watchdog, WATCHDOG_PERIOD_MS)
    }

    /** Останавливает запись, но даёт распознать уже сказанное. */
    fun stop() {
        if (!wanted) return
        wanted = false
        handler.removeCallbacksAndMessages(null)
        finishing = true
        runCatching { recognizer?.stopListening() }
        handler.postDelayed({ finish(null) }, FINAL_RESULT_WAIT_MS)
    }

    fun destroy() {
        wanted = false
        finishing = false
        handler.removeCallbacksAndMessages(null)
        release()
    }

    private fun finish(text: String?) {
        finishing = false
        handler.removeCallbacksAndMessages(null)
        release()
        listener.onFinal(text)
    }

    private fun listen() {
        if (!wanted) return
        val id = ++session
        lastEventAt = SystemClock.elapsedRealtime()
        try {
            val current = recognizer ?: create().also { recognizer = it }
            current.setRecognitionListener(SessionListener(id))
            current.startListening(intent())
        } catch (e: RuntimeException) {
            release()
            listenAfter(500)
        }
    }

    private fun listenAfter(delayMs: Long) {
        handler.removeCallbacks(restart)
        handler.postDelayed(restart, delayMs)
    }

    private val restart = Runnable { listen() }

    /** На части телефонов служба молча «засыпает» — тогда пересоздаём её. */
    private val watchdog = object : Runnable {
        override fun run() {
            if (!wanted) return
            if (SystemClock.elapsedRealtime() - lastEventAt > STALL_MS) {
                listener.onFinal(null)
                release()
                listen()
            }
            handler.postDelayed(this, WATCHDOG_PERIOD_MS)
        }
    }

    private fun create(): SpeechRecognizer {
        val service = services[serviceIndex]
        return if (service != null) {
            SpeechRecognizer.createSpeechRecognizer(context, service)
        } else {
            SpeechRecognizer.createSpeechRecognizer(context)
        }
    }

    private fun release() {
        session++
        recognizer?.let { old ->
            runCatching { old.cancel() }
            runCatching { old.destroy() }
        }
        recognizer = null
    }

    /** Сначала служба приложения Google, затем системная по умолчанию (null). */
    private fun findServices(): List<ComponentName?> {
        val google = context.packageManager
            .queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
            .map { it.serviceInfo }
            .firstOrNull { it.packageName == GOOGLE_APP }
            ?.let { ComponentName(it.packageName, it.name) }
        return buildList {
            if (google != null) add(google)
            if (SpeechRecognizer.isRecognitionAvailable(context)) add(null)
        }
    }

    private fun intent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag)
        putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, true)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        // Дольше держим сессию открытой, чтобы реже перезапускаться.
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 4000)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 4000)
    }

    private inner class SessionListener(private val id: Int) : RecognitionListener {
        /** Поздние события закрытой сессии игнорируются. */
        private fun isCurrent(): Boolean {
            if (id != session) return false
            lastEventAt = SystemClock.elapsedRealtime()
            return true
        }

        override fun onReadyForSpeech(params: Bundle?) { isCurrent() }
        override fun onBeginningOfSpeech() { isCurrent() }
        override fun onRmsChanged(rmsdB: Float) { isCurrent() }
        override fun onBufferReceived(buffer: ByteArray?) { isCurrent() }
        override fun onEndOfSpeech() { isCurrent() }
        override fun onEvent(eventType: Int, params: Bundle?) { isCurrent() }

        override fun onPartialResults(partialResults: Bundle?) {
            if (!isCurrent()) return
            failures = 0
            partialResults.firstText()?.let(listener::onPartial)
        }

        override fun onResults(results: Bundle?) {
            if (!isCurrent()) return
            failures = 0
            session++
            val text = results.firstText()
            if (finishing) {
                finish(text)
            } else {
                listener.onFinal(text)
                listenAfter(0)
            }
        }

        override fun onError(error: Int) {
            if (!isCurrent()) return
            session++
            if (finishing) {
                finish(null)
                return
            }
            listener.onFinal(null)
            handleError(error)
        }
    }

    private fun handleError(error: Int) {
        when (error) {
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> listenAfter(50)

            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> fail(Problem.PERMISSION)

            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> {
                release()
                if (serviceIndex < services.lastIndex) {
                    serviceIndex++
                    listenAfter(100)
                } else {
                    serviceIndex = 0
                    fail(Problem.LANGUAGE)
                }
            }

            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
            SpeechRecognizer.ERROR_SERVER -> {
                listener.onProblem(Problem.NETWORK, fatal = false)
                backOff()
            }

            // BUSY, CLIENT, AUDIO, TOO_MANY_REQUESTS, SERVER_DISCONNECTED
            else -> {
                release()
                backOff()
            }
        }
    }

    private fun backOff() {
        failures++
        listenAfter(minOf(300L * failures, 3000L))
    }

    private fun fail(problem: Problem) {
        destroy()
        listener.onProblem(problem, fatal = true)
    }

    private fun Bundle?.firstText(): String? =
        this?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull()
            ?.takeIf { it.isNotBlank() }

    private companion object {
        const val GOOGLE_APP = "com.google.android.googlequicksearchbox"
        const val FINAL_RESULT_WAIT_MS = 1500L
        const val WATCHDOG_PERIOD_MS = 3000L
        const val STALL_MS = 12_000L
    }
}
