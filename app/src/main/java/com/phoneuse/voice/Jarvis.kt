package com.phoneuse.voice

/**
 * Jarvis layer (Mohammed's request): talk to the assistant, hear it answer in Arabic, watch the orb.
 * This file is the pure state machine; [JarvisController] wires it to SpeechRecognizer, TTS and the
 * agent team. Voice commands go through the exact same send path as typed ones, so planner /
 * executor / reviewer, confirmation cards and step timeouts all apply unchanged.
 *
 * Listening is never always-on by default: the user taps the orb to talk. Wake-word listening
 * ("يا جارفيس") exists only behind its own explicit settings toggle and only while the chat screen
 * is visible; the stop control ends listening, speaking and any wake loop at once.
 */
enum class JarvisPhase { IDLE, LISTENING, THINKING, WORKING, SPEAKING, ERROR }

data class JarvisState(
    val phase: JarvisPhase = JarvisPhase.IDLE,
    /** What the recognizer heard so far (live partial), shown under the orb. */
    val heard: String = "",
    /** Short Arabic status line for the orb ("بسمعك", "بشتغل", ...). */
    val status: String = "",
    /** True while wake-word listening is armed (explicit toggle only). */
    val wakeArmed: Boolean = false,
) {
    val active: Boolean get() = phase != JarvisPhase.IDLE
}

sealed interface JarvisEvent {
    data object TapOrb : JarvisEvent
    data class Heard(val partial: String) : JarvisEvent
    data class Command(val text: String) : JarvisEvent
    data object RunStarted : JarvisEvent
    data class StepUpdate(val line: String) : JarvisEvent
    data object RunFinished : JarvisEvent
    data object SpeechStarted : JarvisEvent
    data object SpeechDone : JarvisEvent
    data class Failed(val message: String) : JarvisEvent
    data object Stop : JarvisEvent
    data class WakeArmed(val armed: Boolean) : JarvisEvent
}

fun JarvisState.reduce(event: JarvisEvent): JarvisState = when (event) {
    JarvisEvent.TapOrb -> when (phase) {
        JarvisPhase.IDLE, JarvisPhase.ERROR ->
            copy(phase = JarvisPhase.LISTENING, heard = "", status = JarvisLines.LISTENING)
        // Tapping while listening finishes the command; while busy it stops everything.
        JarvisPhase.LISTENING -> copy(phase = JarvisPhase.THINKING, status = JarvisLines.THINKING)
        else -> copy(phase = JarvisPhase.IDLE, heard = "", status = "")
    }
    is JarvisEvent.Heard -> if (phase == JarvisPhase.LISTENING) copy(heard = event.partial) else this
    is JarvisEvent.Command -> copy(phase = JarvisPhase.THINKING, heard = event.text, status = JarvisLines.THINKING)
    JarvisEvent.RunStarted -> copy(phase = JarvisPhase.WORKING, status = JarvisLines.WORKING)
    is JarvisEvent.StepUpdate ->
        if (phase == JarvisPhase.WORKING || phase == JarvisPhase.THINKING) copy(status = event.line) else this
    JarvisEvent.RunFinished -> copy(phase = JarvisPhase.SPEAKING, status = JarvisLines.SPEAKING)
    JarvisEvent.SpeechStarted -> copy(phase = JarvisPhase.SPEAKING, status = JarvisLines.SPEAKING)
    JarvisEvent.SpeechDone -> copy(phase = JarvisPhase.IDLE, heard = "", status = "")
    is JarvisEvent.Failed -> copy(phase = JarvisPhase.ERROR, status = event.message)
    JarvisEvent.Stop -> JarvisState(wakeArmed = wakeArmed)
    is JarvisEvent.WakeArmed -> copy(wakeArmed = event.armed)
}

/** Spoken/status lines, Egyptian Arabic (Mohammed speaks Egyptian; MSA speakers still follow). */
object JarvisLines {
    const val LISTENING = "بسمعك، اتكلم"
    const val THINKING = "لحظة، بفكر"
    const val WORKING = "بشتغل على طلبك"
    const val SPEAKING = "بقولك النتيجة"
    const val NO_STT = "التعرف على الصوت مش متاح على الجهاز ده، اكتب طلبك بدل كده"
    const val NO_ARABIC_TTS = "الصوت العربي مش متثبت على الجهاز، هكتب الرد هنا بدل ما أقوله"
    const val NO_MIC = "محتاج إذن الميكروفون عشان أسمعك"
    const val NOT_HEARD = "ما سمعتش حاجة، جرّب تاني"
    const val CONFIRM_NEEDED = "محتاج تأكيدك على الشاشة قبل ما أكمل"

    /** A short spoken progress line for an executor step, or null when the step is not worth saying. */
    fun progressFor(stepLine: String): String? {
        val s = stepLine.lowercase()
        return when {
            "type_text" in s || "typed" in s || "entered text" in s -> "بكتب الرسالة"
            "open_app" in s || "opened" in s -> "بفتح التطبيق"
            "tap" in s || "clicked" in s -> null // too chatty to narrate every tap
            "search" in s -> "بدوّر"
            "confirm" in s -> CONFIRM_NEEDED
            else -> null
        }
    }
}

object WakeWord {
    private val PHRASES = listOf("يا جارفيس", "جارفيس", "jarvis", "يا جارفس", "جارفس")

    /** True when [heard] contains the wake phrase; [commandAfter] is what followed it, if anything. */
    fun matches(heard: String): Boolean {
        val t = heard.trim().lowercase()
        return PHRASES.any { it in t }
    }

    /** The command spoken after the wake phrase in the same breath, or null to listen for it next. */
    fun commandAfter(heard: String): String? {
        val t = heard.trim()
        val lower = t.lowercase()
        for (phrase in PHRASES) {
            val i = lower.indexOf(phrase)
            if (i >= 0) {
                val rest = t.substring(i + phrase.length).trim(' ', '،', ',', ':', '؛')
                return rest.takeIf { it.length >= 3 }
            }
        }
        return null
    }
}
