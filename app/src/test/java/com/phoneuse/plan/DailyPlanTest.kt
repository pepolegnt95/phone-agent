package com.phoneuse.plan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.LocalDate

class DailyPlanTest {

    @Test
    fun normalizeTime() {
        assertEquals("17:00", PlanEntry.normalizeTime("17:00"))
        assertEquals("09:05", PlanEntry.normalizeTime("9:5"))
        assertEquals("09:00", PlanEntry.normalizeTime("9"))
        assertNull(PlanEntry.normalizeTime(""))
        assertNull(PlanEntry.normalizeTime("25:00"))
        assertNull(PlanEntry.normalizeTime("noon"))
    }

    @Test
    fun markerRoundTrip() {
        val entry = PlanEntry(id = 7, date = "2026-12-28", name = "x")
        assertEquals("2026-12-28" to 7L, PlanEntry.parseMarker(entry.routineMarker))
        assertNull(PlanEntry.parseMarker("make a routine"))
        assertNull(PlanEntry.parseMarker(null))
    }

    @Test
    fun planForDayOrdersTimedThenUntimedDoneLast() {
        val today = LocalDate.of(2026, 12, 28)
        val entries = listOf(
            PlanEntry(1, "2026-12-28", null, "untimed"),
            PlanEntry(2, "2026-12-28", "17:00", "later"),
            PlanEntry(3, "2026-12-28", "09:00", "early"),
            PlanEntry(4, "2026-12-28", "08:00", "done early", done = true),
            PlanEntry(5, "2026-12-27", "08:00", "yesterday"),
        )
        assertEquals(listOf("early", "later", "untimed", "done early"), planForDay(entries, today).map { it.name })
    }

    @Test
    fun storeRoundTripAndAutoRunNeedsTime() {
        val dir = Files.createTempDirectory("daily-plan-test").toFile()
        try {
            val file = File(dir, DailyPlanStore.FILE_NAME)
            val store = DailyPlanStore(file)
            val today = LocalDate.now().toString()
            val saved = store.save(PlanEntry(date = today, time = "17:00", name = "  مهمة  ", autoRun = true))
            assertTrue(saved.id > 0)
            assertEquals("مهمة", saved.name)
            val noTime = store.save(PlanEntry(date = today, name = "بدون وقت", autoRun = true))
            assertEquals(false, noTime.autoRun)

            val reopened = DailyPlanStore(file)
            assertEquals(2, reopened.entries.value.size)
            reopened.delete(saved.id)
            assertEquals(1, DailyPlanStore(file).entries.value.size)
            assertTrue(saved.promptText().contains("ask for confirmation"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
