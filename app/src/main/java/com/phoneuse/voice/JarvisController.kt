package com.phoneuse.voice

import android.content.Context
import android.speech.SpeechRecognizer
import com.phoneuse.app.ReadAloud
import com.phoneuse.team.RunTrace
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Jarvis voice layer over the existing team: tap the orb (or say the wake phrase when that explicit
 * toggle is on), speak Egyptian Arabic, the command goes to [onCommand] — the same send path as
 * typing, so planner/executor/reviewer, confirmation cards and timeouts apply unchanged — and the
 * reply is spoken back in Arabic with short progress lines while the executor works.
 *
 * Degrades honestly: no recognizer on the device, or no Arabic TTS voice, produces a clear Arabic
 * message and the text UI keeps working. Wake listening runs only while [setWakeArmed] is on and the
 * chat screen is visible (the UI stops it on dispose); [stop] ends listening, speaking and wake.
 * Main thread only, like [VoiceRecognizer].
 */
class JarvisController(
    private val context: Context,
    private val onCommand: (String) -> Boolean,
) {
    private val _state = MutableStateFlow(JarvisState())
    val state: StateFlow<JarvisState> = _state.asStateFlow()

    /** True after a voice command was accepted, until its reply has been spoken. */
    private var awaitingReply = false
    private var lastProgressLine: String? = null
    private var lastProgressAt = 0L

    private val recognizer = VoiceRecognizer(
        context = context,
        onText = { heard -> onHeard(heard) },
        onPartial = { partial -> emit(JarvisEvent.Heard(partial)) },
        onInterrupted = { heard -> if (heard.isNotBlank()) onHeard(heard) },
        onAudioActivity = {},
    )

    private fun emit(event: JarvisEvent) {
        _state.value = _state.value.reduce(event)
    }

    /** Orb tap: start listening, finish the command, or stop everything (see [JarvisState.reduce]). */
    fun tapOrb() {
        when (_state.value.phase) {
            JarvisPhase.IDLE, JarvisPhase.ERROR -> startListening()
            JarvisPhase.LISTENING -> recognizer.stop()
            else -> stop()
        }
    }

    fun startListening() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            emit(JarvisEvent.Failed(JarvisLines.NO_STT))
            RunTrace.log("jarvis", "voice", "stt-unavailable")
            return
        }
        ReadAloud.stop()
        emit(JarvisEvent.TapOrb)
        recognizer.start(ARABIC_EGYPT, waitSeconds = 8, pauseSeconds = VoiceRecognizer.SERVICE_PAUSE)
    }

    /** Wake-word listening: explicit toggle only, chat screen visible only. */
    fun setWakeArmed(armed: Boolean) {
        emit(JarvisEvent.WakeArmed(armed))
        if (armed && _state.value.phase == JarvisPhase.IDLE) listenForWake()
        if (!armed && _state.value.phase == JarvisPhase.LISTENING && !awaitingReply) recognizer.cancel()
    }

    private fun listenForWake() {
        if (!_state.value.wakeArmed || _state.value.phase != JarvisPhase.IDLE) return
        if (!SpeechRecognizer.isRecognitionAvailable(context)) return
        recognizer.start(ARABIC_EGYPT, waitSeconds = 10, pauseSeconds = VoiceRecognizer.SERVICE_PAUSE)
    }

    private fun onHeard(heard: String) {
        val text = heard.trim()
        if (text.isBlank()) {
            if (_state.value.phase == JarvisPhase.LISTENING) emit(JarvisEvent.Failed(JarvisLines.NOT_HEARD))
            listenForWake()
            return
        }
        // Wake mode: ignore speech without the phrase; a command in the same breath runs at once.
        if (_state.value.wakeArmed && _state.value.phase == JarvisPhase.IDLE) {
            val command = WakeWord.commandAfter(text)
            when {
                command != null -> submit(command)
                WakeWord.matches(text) -> startListening()
                else -> listenForWake()
            }
            return
        }
        submit(text)
    }

    private fun submit(command: String) {
        emit(JarvisEvent.Command(command))
        RunTrace.log("jarvis", "voice", "command", command)
        awaitingReply = onCommand(command)
        if (awaitingReply) {
            emit(JarvisEvent.RunStarted)
            speak(JarvisLines.WORKING)
        } else {
            emit(JarvisEvent.Failed(JarvisLines.NOT_HEARD))
        }
    }

    /** Executor step lines while a voice task runs; only a few are worth saying out loud. */
    fun onStepLine(line: String) {
        if (!awaitingReply) return
        val spoken = JarvisLines.progressFor(line) ?: return
        val now = System.currentTimeMillis()
        if (spoken == lastProgressLine && now - lastProgressAt < PROGRESS_GAP_MS) return
        lastProgressLine = spoken
        lastProgressAt = now
        emit(JarvisEvent.StepUpdate(spoken))
        speak(spoken)
    }

    /** The run ended; speak the reply (Arabic TTS when present, clear message when not). */
    fun onReply(reply: String) {
        if (!awaitingReply) return
        awaitingReply = false
        emit(JarvisEvent.RunFinished)
        RunTrace.log("jarvis", "voice", "reply", reply.take(120))
        speak(reply) { available ->
            if (!available) emit(JarvisEvent.Failed(JarvisLines.NO_ARABIC_TTS))
            else emit(JarvisEvent.SpeechDone)
            listenForWake()
        }
    }

    fun onRunEndedWithoutReply() {
        if (!awaitingReply) return
        awaitingReply = false
        emit(JarvisEvent.SpeechDone)
        listenForWake()
    }

    private fun speak(text: String, onDone: ((Boolean) -> Unit)? = null) {
        ReadAloud.speakChecked(context, text, ARABIC_EGYPT) { available -> onDone?.invoke(available) }
    }

    /** Clear stop: listening, speaking, wake loop and any pending spoken reply all end. */
    fun stop() {
        awaitingReply = false
        recognizer.cancel()
        ReadAloud.stop()
        emit(JarvisEvent.Stop)
    }

    fun destroy() {
        stop()
        recognizer.destroy()
    }

    companion object {
        const val ARABIC_EGYPT = "ar-EG"
        private const val PROGRESS_GAP_MS = 6_000L
    }
}
