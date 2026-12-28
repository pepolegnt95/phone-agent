package com.phoneuse.plan

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDate
import java.time.LocalTime

/**
 * "What are we doing today" (هنعمل إيه النهاردة): the user's own plan entries for one day.
 * Fully user-defined — a name, an optional time, an optional description. Nothing is preset.
 *
 * An entry with [autoRun] and a [time] is also synced to a one-shot time routine (see
 * DailyPlanSection.syncRoutine), so the existing scheduler/alarm/boot machinery fires the agent
 * loop with the entry's text at that time. Routine runs never send/post/delete without the
 * confirm card (sendWithoutConfirm stays false), so an automated task always asks first
 * before an irreversible step.
 */
data class PlanEntry(
    val id: Long = 0,
    /** ISO date, e.g. "2026-12-28". */
    val date: String,
    /** "HH:mm" 24h, or null for an untimed entry. */
    val time: String? = null,
    val name: String,
    val description: String = "",
    val done: Boolean = false,
    /** Fire the agent automatically at [time] (needs a time). */
    val autoRun: Boolean = false,
) {
    val localTime: LocalTime? get() = time?.let { runCatching { LocalTime.parse(it) }.getOrNull() }

    /** The text handed to the agent when this entry fires. */
    fun promptText(): String = buildString {
        append(name.trim())
        description.trim().takeIf { it.isNotEmpty() }?.let { append("\n").append(it) }
        append(
            "\n\nThis is a scheduled task from today's plan. Do it now. " +
                "Before anything irreversible (posting, sending, deleting, paying), ask for confirmation first.",
        )
    }

    /** Marker stored in the synced routine's sentence, so the entry and its routine stay linked. */
    val routineMarker: String get() = marker(date, id)

    companion object {
        const val MAX_NAME = 80
        const val MAX_DESCRIPTION = 500

        fun marker(date: String, id: Long): String = "daily-plan:$date:$id"

        /** The (date, entryId) of a synced routine's marker, or null for an ordinary routine. */
        fun parseMarker(sentence: String?): Pair<String, Long>? {
            val parts = sentence?.split(":") ?: return null
            if (parts.size != 3 || parts[0] != "daily-plan") return null
            val id = parts[2].toLongOrNull() ?: return null
            if (runCatching { LocalDate.parse(parts[1]) }.isFailure) return null
            return parts[1] to id
        }

        /** "9:5" / "09:05" / "9" -> "09:05" / "09:00"; null when not a time. Blank stays null. */
        fun normalizeTime(raw: String): String? {
            val t = raw.trim()
            if (t.isEmpty()) return null
            val m = Regex("""(\d{1,2})(?::(\d{1,2}))?""").matchEntire(t) ?: return null
            val hour = m.groupValues[1].toInt()
            val minute = m.groupValues[2].ifEmpty { "0" }.toInt()
            if (hour !in 0..23 || minute !in 0..59) return null
            return "%02d:%02d".format(hour, minute)
        }
    }
}

/** Today's entries in display order: timed first by time, then untimed, done ones last within each group. */
fun planForDay(entries: List<PlanEntry>, date: LocalDate): List<PlanEntry> =
    entries.filter { it.date == date.toString() }
        .sortedWith(compareBy({ it.done }, { it.time == null }, { it.time ?: "" }, { it.id }))

/**
 * Plan entries in one JSON file in the app's private storage (same atomic-write pattern as
 * RoutineStore). Old days are pruned on write, keeping the last [KEEP_DAYS] days.
 */
class DailyPlanStore(private val file: File) {
    private val lock = Any()
    private val fresh = File(file.path + ".new")
    private var nextId: Long = 1
    private val _entries = MutableStateFlow<List<PlanEntry>>(emptyList())
    val entries: StateFlow<List<PlanEntry>> = _entries.asStateFlow()

    init {
        load()
    }

    fun save(entry: PlanEntry): PlanEntry = synchronized(lock) {
        val clean = entry.copy(
            name = entry.name.trim().take(PlanEntry.MAX_NAME),
            description = entry.description.trim().take(PlanEntry.MAX_DESCRIPTION),
            time = entry.time?.let { PlanEntry.normalizeTime(it) },
            autoRun = entry.autoRun && entry.time != null,
        )
        val stored = if (clean.id == 0L) clean.copy(id = nextId++) else clean
        val list = (_entries.value.filter { it.id != stored.id } + stored)
            .filter { it.date >= LocalDate.now().minusDays(KEEP_DAYS).toString() }
        persist(list)
        _entries.value = list
        stored
    }

    fun delete(id: Long) = synchronized(lock) {
        val list = _entries.value.filter { it.id != id }
        persist(list)
        _entries.value = list
    }

    private fun load() {
        if (!file.isFile) return
        runCatching {
            val root = Json.parseToJsonElement(file.readText()) as? JsonObject ?: return
            nextId = (root["nextId"] as? JsonPrimitive)?.longOrNull ?: 1
            _entries.value = ((root["entries"] as? JsonArray) ?: JsonArray(emptyList())).mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                fun str(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
                val id = (o["id"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
                val date = str("date") ?: return@mapNotNull null
                val name = str("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                PlanEntry(
                    id = id,
                    date = date,
                    time = str("time"),
                    name = name,
                    description = str("description") ?: "",
                    done = (o["done"] as? JsonPrimitive)?.booleanOrNull ?: false,
                    autoRun = (o["autoRun"] as? JsonPrimitive)?.booleanOrNull ?: false,
                )
            }
            nextId = maxOf(nextId, (_entries.value.maxOfOrNull { it.id } ?: 0) + 1)
        }
    }

    private fun persist(list: List<PlanEntry>) {
        val root = buildJsonObject {
            put("nextId", nextId)
            put(
                "entries",
                buildJsonArray {
                    for (e in list) add(
                        buildJsonObject {
                            put("id", e.id)
                            put("date", e.date)
                            e.time?.let { put("time", it) }
                            put("name", e.name)
                            put("description", e.description)
                            put("done", e.done)
                            put("autoRun", e.autoRun)
                        },
                    )
                },
            )
        }
        file.parentFile?.mkdirs()
        FileOutputStream(fresh).use { out ->
            out.write(root.toString().toByteArray(Charsets.UTF_8))
            out.fd.sync()
        }
        Files.move(fresh.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    companion object {
        const val FILE_NAME = "daily-plan.json"
        private const val KEEP_DAYS = 30L
    }
}
