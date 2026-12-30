package com.stingerua.rttranslator

import android.app.Application
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.stingerua.rttranslator.net.Message
import com.stingerua.rttranslator.net.PeerLink
import com.stingerua.rttranslator.speech.ContinuousRecognizer
import com.stingerua.rttranslator.speech.PhraseChunker
import com.stingerua.rttranslator.speech.ScriptFilter
import com.stingerua.rttranslator.speech.Speaker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ModelState { DOWNLOADING, READY, FAILED }

data class Phrase(val id: Long, val mine: Boolean, val text: String, val secondary: String)

data class UiState(
    val recording: Boolean = false,
    val model: ModelState = ModelState.DOWNLOADING,
    val myLive: String = "",
    val peerLive: String = "",
    val phrases: List<Phrase> = emptyList(),
    @StringRes val notice: Int? = null,
)

class TranslatorViewModel(app: Application) : AndroidViewModel(app) {
    private val side = Side.current
    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui

    private var nextId = 0L
    private var pauseTimer: Job? = null
    private var lastHypothesis = ""
    private val chunker = PhraseChunker()

    private val speaker = Speaker(app, side.locale) { notify(R.string.err_tts) }
    private val link = PeerLink(app, side, viewModelScope, ::onPeerMessage)
    val linkState: StateFlow<PeerLink.State> = link.state
    val manualIp: String? get() = link.manualIp

    private val translations = TranslationQueue(
        side = side,
        scope = viewModelScope,
        onPartial = { source, translated ->
            link.send(Message(Message.Type.PARTIAL, translated, source))
        },
        onChunk = { source, translated ->
            if (translated.isNullOrBlank()) {
                addPhrase(mine = true, text = source, secondary = "")
                notify(R.string.err_translate)
            } else {
                addPhrase(mine = true, text = source, secondary = translated)
                link.send(Message(Message.Type.CHUNK, translated, source))
            }
        },
    )

    private val recognizer = ContinuousRecognizer(
        app,
        side.speechTag,
        object : ContinuousRecognizer.Listener {
            override fun onPartial(text: String) = onHypothesis(text)
            override fun onFinal(text: String?) = onSessionEnd(text)
            override fun onProblem(problem: ContinuousRecognizer.Problem, fatal: Boolean) {
                if (fatal) _ui.update { it.copy(recording = false) }
                notify(
                    when (problem) {
                        ContinuousRecognizer.Problem.NO_RECOGNIZER -> R.string.err_no_recognizer
                        ContinuousRecognizer.Problem.LANGUAGE -> R.string.err_language
                        ContinuousRecognizer.Problem.PERMISSION -> R.string.err_mic_permission
                        ContinuousRecognizer.Problem.NETWORK -> R.string.err_speech_network
                    }
                )
            }
        },
    )

    init {
        link.start()
        downloadModel()
    }

    fun downloadModel() {
        _ui.update { it.copy(model = ModelState.DOWNLOADING) }
        viewModelScope.launch {
            val result = try {
                translations.downloadModel()
                ModelState.READY
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ModelState.FAILED
            }
            _ui.update { it.copy(model = result) }
        }
    }

    fun toggleRecording() {
        if (_ui.value.recording) {
            stopRecording()
        } else {
            _ui.update { it.copy(recording = true, notice = null) }
            recognizer.start()
        }
    }

    fun stopRecording() {
        if (!_ui.value.recording) return
        _ui.update { it.copy(recording = false) }
        recognizer.stop()
    }

    fun microphoneDenied() = notify(R.string.err_mic_permission)

    fun setManualIp(ip: String?) = link.setManualIp(ip)

    // ---- Моя речь ----

    private fun onHypothesis(text: String) {
        if (text == lastHypothesis || !ScriptFilter.accepts(side, text)) return
        lastHypothesis = text
        if (_ui.value.notice == R.string.err_speech_network) _ui.update { it.copy(notice = null) }
        publish(chunker.onPartial(text))
        pauseTimer?.cancel()
        pauseTimer = viewModelScope.launch {
            delay(PAUSE_MS)
            publish(chunker.onPause())
        }
    }

    private fun onSessionEnd(text: String?) {
        pauseTimer?.cancel()
        lastHypothesis = ""
        if (text != null && !ScriptFilter.accepts(side, text)) {
            chunker.reset()
            publish(emptyList())
        } else {
            publish(chunker.onFinal(text))
        }
    }

    private fun publish(chunks: List<String>) {
        chunks.forEach(translations::chunk)
        val tail = chunker.tail
        if (tail != _ui.value.myLive || chunks.isNotEmpty()) {
            _ui.update { it.copy(myLive = tail) }
            translations.partial(tail)
        }
    }

    // ---- Речь собеседника ----

    private fun onPeerMessage(message: Message) {
        when (message.type) {
            Message.Type.PARTIAL -> _ui.update { it.copy(peerLive = message.text) }
            Message.Type.CHUNK -> {
                _ui.update { it.copy(peerLive = "") }
                addPhrase(mine = false, text = message.text, secondary = message.source)
                speaker.speak(message.text)
            }
            else -> Unit
        }
    }

    private fun addPhrase(mine: Boolean, text: String, secondary: String) {
        val phrase = Phrase(nextId++, mine, text, secondary)
        _ui.update { it.copy(phrases = (it.phrases + phrase).takeLast(MAX_PHRASES)) }
    }

    private fun notify(@StringRes text: Int) = _ui.update { it.copy(notice = text) }

    override fun onCleared() {
        recognizer.destroy()
        link.stop()
        speaker.shutdown()
        translations.close()
    }

    private companion object {
        const val PAUSE_MS = 900L
        const val MAX_PHRASES = 200
    }
}
