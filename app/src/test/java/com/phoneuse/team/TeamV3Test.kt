package com.phoneuse.team

import com.phoneuse.agent.TextInput
import com.phoneuse.agent.TextInputStrategy
import com.phoneuse.voice.JarvisEvent
import com.phoneuse.voice.JarvisLines
import com.phoneuse.voice.JarvisPhase
import com.phoneuse.voice.JarvisState
import com.phoneuse.voice.WakeWord
import com.phoneuse.voice.reduce
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v3: reliable text input strategies and the Jarvis voice state machine (pure logic). */
class TeamV3Test {

    @Test
    fun strategyOrderIsSetTextPasteKeys() {
        assertEquals(
            listOf(TextInputStrategy.SET_TEXT, TextInputStrategy.PASTE, TextInputStrategy.KEY_TAPS),
            TextInput.ORDER,
        )
    }

    @Test
    fun landedVerifiesArabicAndAppend() {
        assertTrue(TextInput.landed("ازيك عامل ايه", "ازيك عامل ايه"))
        assertTrue(TextInput.landed("hello", "  hello  "))
        assertFalse(TextInput.landed("hello", "hell"))
        assertFalse(TextInput.landed("hello", null))
        assertTrue(TextInput.landed("تمام", "ازيك تمام", append = true))
        assertFalse(TextInput.landed("تمام", "تمام ازيك", append = true))
        assertEquals("ازيك تمام", TextInput.target("ازيك ", "تمام", append = true))
        assertEquals("تمام", TextInput.target("ازيك", "تمام", append = false))
    }

    @Test
    fun keyTapPlanRefusesUntypableText() {
        assertEquals("ازيك".toList(), TextInput.keyTapPlan("ازيك"))
        assertEquals("hi there".toList(), TextInput.keyTapPlan("hi there"))
        assertNull(TextInput.keyTapPlan("hi 😀"))
        assertNull(TextInput.keyTapPlan("line1\nline2"))
        assertNull(TextInput.keyTapPlan(""))
        assertTrue("مسافة" in TextInput.keyLabels(' '))
    }

    @Test
    fun jarvisStateMachine() {
        var s = JarvisState()
        s = s.reduce(JarvisEvent.TapOrb)
        assertEquals(JarvisPhase.LISTENING, s.phase)
        s = s.reduce(JarvisEvent.Heard("افتح واتساب"))
        assertEquals("افتح واتساب", s.heard)
        s = s.reduce(JarvisEvent.Command("افتح واتساب وابعت لاحمد ازيك"))
        assertEquals(JarvisPhase.THINKING, s.phase)
        s = s.reduce(JarvisEvent.RunStarted)
        assertEquals(JarvisPhase.WORKING, s.phase)
        s = s.reduce(JarvisEvent.StepUpdate(JarvisLines.progressFor("type_text done")!!))
        assertEquals("بكتب الرسالة", s.status)
        s = s.reduce(JarvisEvent.RunFinished)
        assertEquals(JarvisPhase.SPEAKING, s.phase)
        s = s.reduce(JarvisEvent.SpeechDone)
        assertEquals(JarvisPhase.IDLE, s.phase)
        // Stop from anywhere returns to idle but keeps the wake toggle as set.
        s = s.reduce(JarvisEvent.WakeArmed(true)).reduce(JarvisEvent.TapOrb).reduce(JarvisEvent.Stop)
        assertEquals(JarvisPhase.IDLE, s.phase)
        assertTrue(s.wakeArmed)
    }

    @Test
    fun wakeWordParsing() {
        assertTrue(WakeWord.matches("يا جارفيس"))
        assertTrue(WakeWord.matches("جارفيس افتح يوتيوب"))
        assertFalse(WakeWord.matches("افتح يوتيوب"))
        assertEquals("افتح يوتيوب", WakeWord.commandAfter("يا جارفيس افتح يوتيوب"))
        assertNull(WakeWord.commandAfter("يا جارفيس"))
    }

    @Test
    fun progressLinesAreSelective() {
        assertEquals("بكتب الرسالة", JarvisLines.progressFor("executor type_text: entered text"))
        assertNull(JarvisLines.progressFor("tap [12]"))
        assertEquals(JarvisLines.CONFIRM_NEEDED, JarvisLines.progressFor("waiting confirm card"))
    }
}
