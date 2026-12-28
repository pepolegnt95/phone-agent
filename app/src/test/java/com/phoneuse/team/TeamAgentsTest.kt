package com.phoneuse.team

import com.phoneuse.memory.Confidence
import com.phoneuse.memory.Memory
import com.phoneuse.memory.MemoryKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TeamAgentsTest {

    private fun memory(id: Long, text: String, kind: MemoryKind, confidence: Confidence = Confidence.SURE) =
        Memory(id, text, kind, confidence, createdAt = id, updatedAt = id)

    @Test
    fun taskHeuristic() {
        assertTrue(TeamAgents.looksLikeTask("افتح واتساب وابعت لأخويا إني جاي"))
        assertTrue(TeamAgents.looksLikeTask("open YouTube and search for mahraganat"))
        assertFalse(TeamAgents.looksLikeTask("hi"))
        assertFalse(TeamAgents.looksLikeTask("إزيك عامل إيه"))
        assertFalse(TeamAgents.looksLikeTask("what is the capital of Egypt?"))
    }

    @Test
    fun profileBlockGroupsConfirmedOnly() {
        val block = TeamAgents.profileBlock(
            listOf(
                memory(1, "بيحب الردود القصيرة", MemoryKind.HABIT),
                memory(2, "اسمه محمد وبيشتغل منجد", MemoryKind.ME),
                memory(3, "تخمين غير مؤكد", MemoryKind.ME, Confidence.GUESS),
                memory(4, "نصيحة تطبيق", MemoryKind.APP_TIP),
            ),
        )!!
        assertTrue(block.indexOf("اسمه محمد") < block.indexOf("بيحب الردود"))
        assertFalse(block.contains("تخمين"))
        assertFalse(block.contains("نصيحة تطبيق"))
        assertNull(TeamAgents.profileBlock(emptyList()))
        assertNull(TeamAgents.profileBlock(listOf(memory(1, "x", MemoryKind.ME, Confidence.GUESS))))
    }

    @Test
    fun planNoteAndReviewParsing() {
        assertNull(TeamAgents.planNote(null))
        assertNull(TeamAgents.planNote("  "))
        assertTrue(TeamAgents.planNote("GOAL: done")!!.contains("GOAL: done"))

        assertNull(TeamAgents.reviewMissing("OK"))
        assertNull(TeamAgents.reviewMissing(null))
        assertNull(TeamAgents.reviewMissing("looks fine to me"))
        assertEquals("الرسالة ما اتبعتتش", TeamAgents.reviewMissing("MISSING: الرسالة ما اتبعتتش"))
    }
}
