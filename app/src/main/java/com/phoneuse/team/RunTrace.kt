package com.phoneuse.team

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Per-run trace: one line per event (planner output, executor steps, reviewer verdict, timeouts),
 * appended to a local log in the app's private files. It never leaves the phone; the team settings
 * page shows the tail and can clear it. Details are truncated and long digit runs (phone numbers,
 * codes) are masked before writing, so the log is safe to show or screenshot.
 */
object RunTrace {

    data class Entry(val atMs: Long, val runId: String, val role: String, val event: String, val detail: String) {
        fun format(): String = listOf(atMs.toString(), runId, role, event, detail)
            .joinToString("\t") { it.replace("\t", " ").replace("\n", " ") }

        fun display(): String {
            val time = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date(atMs))
            return "$time · $role · $event" + if (detail.isBlank()) "" else " — $detail"
        }

        companion object {
            fun parse(line: String): Entry? {
                val parts = line.split("\t", limit = 5)
                if (parts.size < 4) return null
                val at = parts[0].toLongOrNull() ?: return null
                return Entry(at, parts[1], parts[2], parts[3], parts.getOrElse(4) { "" })
            }
        }
    }

    private const val FILE_NAME = "run-trace.log"
    private const val MAX_BYTES = 512 * 1024
    private const val MAX_DETAIL = 300

    @Volatile
    private var file: File? = null

    fun init(context: Context) {
        file = File(context.filesDir, FILE_NAME)
    }

    /** Masks long digit runs and truncates; applied to every detail before it is stored. */
    fun sanitize(detail: String): String =
        detail.replace(Regex("""\d{7,}"""), "•••").replace(Regex("""\s+"""), " ").trim().take(MAX_DETAIL)

    @Synchronized
    fun log(runId: String, role: String, event: String, detail: String = "") {
        val f = file ?: return
        try {
            if (f.exists() && f.length() > MAX_BYTES) {
                // Keep the newest half; a trace is for the last runs, not an archive.
                val lines = f.readLines()
                f.writeText(lines.drop(lines.size / 2).joinToString("\n", postfix = "\n"))
            }
            f.appendText(Entry(System.currentTimeMillis(), runId, role, event, sanitize(detail)).format() + "\n")
        } catch (e: Exception) {
            // Tracing must never break a run.
        }
    }

    @Synchronized
    fun tail(max: Int = 80): List<Entry> {
        val f = file ?: return emptyList()
        return try {
            if (!f.exists()) emptyList() else f.readLines().mapNotNull { Entry.parse(it) }.takeLast(max)
        } catch (e: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun clear() {
        try {
            file?.delete()
        } catch (e: Exception) {
            // Nothing to clear is fine.
        }
    }
}
