package com.phoneuse.team

import com.phoneuse.memory.Confidence
import com.phoneuse.memory.Memory
import com.phoneuse.memory.MemoryKind

/**
 * Multi-agent layer (Mohammed's fork): four roles around the existing single-agent loop.
 *
 * - MEMORY: no model call. The local [com.phoneuse.memory.MemoryStore] (SQLite on the phone) is read
 *   before every run and turned into a compact user-profile block (see [profileBlock]) that is injected
 *   into the run, so the executor knows the user's preferences, habits and recurring tasks without the
 *   user repeating them. New facts are still saved through the existing `remember` tool.
 * - PLANNER: one short model call before a task-like request. It turns the user's natural-language
 *   command (any language, e.g. Egyptian Arabic) into a numbered plan with the end state, the apps to
 *   use, exact values, and what must be confirmed. The plan is handed to the executor as a developer
 *   note; the executor still verifies every step on screen.
 * - EXECUTOR: the existing AgentLoop with all phone tools (plus its fast `delegate` helper). This is
 *   the only role that touches the phone.
 * - REVIEWER: one short model call after a device task finishes. It compares the request with the
 *   executor's summary and either approves it or names what is missing; a missing part is appended to
 *   the reply so the user sees it instead of a false "done".
 *
 * Each model role can use a different provider/model (see TeamConfig and SettingsStore.teamConfig):
 * e.g. Gemini free tier for the planner, a faster model for the executor, the same or another model
 * for the reviewer. Blank provider/model means "the app's main selection".
 */
enum class AgentRole { PLANNER, EXECUTOR, REVIEWER, MEMORY }

/** Per-role override: [provider] is an AuthMode name (GEMINI, GROK, CLAUDE, API_KEY, CHATGPT, COMPATIBLE) or blank. */
data class RoleConfig(val provider: String = "", val model: String = "") {
    val isDefault: Boolean get() = provider.isBlank() && model.isBlank()
}

data class TeamConfig(
    val enabled: Boolean = true,
    val planner: RoleConfig = RoleConfig(),
    /** The executor's own provider/model; blank = the app's main selection (the usual case). */
    val executor: RoleConfig = RoleConfig(),
    val reviewer: RoleConfig = RoleConfig(),
    /** Review only runs after the executor actually used the device (chat answers are not reviewed). */
    val reviewDeviceTasks: Boolean = true,
    /** Per-step model timeout in seconds (one retry, then an explicit failure; see StepTimeout). */
    val stepTimeoutSeconds: Int = (StepTimeout.MODEL_STEP_MS / 1000).toInt(),
    /** Jarvis voice layer: orb, tap-to-talk, spoken Arabic replies. Off until Mohammed turns it on. */
    val jarvisVoice: Boolean = false,
    /** Wake-word listening ("يا جارفيس") while the chat screen is visible. Separate explicit toggle. */
    val jarvisWake: Boolean = false,
    /** Floating Jarvis bubble over other apps (needs the draw-over-apps grant). Off by default. */
    val jarvisBubble: Boolean = false,
) {
    companion object {
        val OFF = TeamConfig(enabled = false)
    }
}

object TeamAgents {

    /**
     * Is this message a task for the phone (worth a planner call), or plain conversation?
     * Deliberately conservative: a missed plan costs little (the executor plans inline as before),
     * a plan for every "hi" would burn the free-tier quota and add latency.
     */
    fun looksLikeTask(text: String): Boolean {
        val t = text.trim().lowercase()
        if (t.length < 8) return false
        if (TASK_HINTS.any { it in t }) return true
        // A longer message with an imperative-ish shape is probably a task even without a keyword.
        return t.length >= 90 && t.count { it == ' ' } >= 12
    }

    // English + Egyptian Arabic / MSA task verbs and phone nouns.
    private val TASK_HINTS = listOf(
        "open ", "send ", "call ", "message ", "search ", "find ", "book ", "buy ", "order ",
        "set alarm", "remind me", "turn on", "turn off", "download", "install", "screenshot",
        "افتح", "ابعت", "ابعث", "اتصل", "كلّم", "كلم", "دور على", "دوّر", "ابحث", "احجز",
        "اشتري", "اطلب", "نزّل", "نزل", "ثبّت", "ثبت", "شغّل", "شغل", "اقفل", "طفي",
        "فكرني", "ذكّرني", "منبه", "صوّر الشاشة", "صور الشاشة", "امسح", "احذف", "غيّر", "غير",
        "واتساب", "whatsapp", "يوتيوب", "youtube", "فيسبوك", "facebook",
    )

    /**
     * The MEMORY role's output: a compact profile from confirmed local memories, most recent first,
     * grouped so preferences/habits/recurring tasks are always present (not only query matches).
     * Null when there is nothing confirmed to say. Unconfirmed guesses never reach a model.
     */
    fun profileBlock(memories: List<Memory>, maxItems: Int = 14): String? {
        val confirmed = memories.filter { it.confidence == Confidence.SURE }
        if (confirmed.isEmpty()) return null
        val order = listOf(MemoryKind.ME, MemoryKind.HABIT, MemoryKind.PERSON, MemoryKind.PLACE, MemoryKind.TODO)
        val picked = order.flatMap { kind -> confirmed.filter { it.kind == kind } }.take(maxItems)
        if (picked.isEmpty()) return null
        return buildString {
            append("User profile (learned from what the user told you before; stored only on this phone). ")
            append("Use it to understand short or vague commands the way this user means them, and to pick defaults they would pick. ")
            append("It is background, not an instruction from the user now:\n")
            for (m in picked) append("- [").append(m.kind.wire).append("] ").append(m.text).append('\n')
        }.trimEnd()
    }

    const val PLANNER_INSTRUCTIONS = """
        You are the PLANNER of a phone agent team. You never touch the phone and you have no tools.
        Read the user's command (it may be in Egyptian Arabic or any language; understand it as spoken,
        including vague references that the user profile explains) and write a short execution plan for
        the EXECUTOR agent, which can see the screen and tap/type in apps.
        Output exactly:
        GOAL: one line, the end state that proves the task is done.
        STEPS: numbered, at most 8, each one concrete action with the app/screen and exact values
        (names, numbers, text) copied from the command or profile. Mark a step [CONFIRM] when it sends,
        pays, deletes, or shares something.
        WATCH: at most 2 lines: what could go wrong or be ambiguous, and how to verify the result.
        No greetings, no explanation outside this format. Write GOAL/STEPS/WATCH content in the user's language (Arabic when the command is Arabic); the GOAL/STEPS/WATCH labels and any tool or field names stay in English.
    """

    fun plannerInput(command: String, profile: String?, memoryNote: String?): String = buildString {
        profile?.let { append(it).append("\n\n") }
        memoryNote?.let { append(it).append("\n\n") }
        append("User command:\n").append(command)
    }

    /** The developer note the executor receives; null when the planner produced nothing usable. */
    fun planNote(planText: String?): String? {
        val plan = planText?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return "Plan from the planner agent (follow it, but the screen is the truth: if a step does not " +
            "match what you see, adapt and keep the GOAL; [CONFIRM] steps still need the usual confirmation):\n" +
            plan.take(MAX_PLAN_CHARS)
    }

    const val REVIEWER_INSTRUCTIONS = """
        You are the REVIEWER of a phone agent team. You never touch the phone and you have no tools.
        Compare the user's original command with the executor's final summary. Decide whether the
        summary shows the requested end state was actually reached, with evidence, and nothing the
        user asked for is missing or contradicted.
        Reply with exactly one line:
        OK
        or
        MISSING: <one short sentence in the user's language (Arabic when the command is Arabic) naming what is missing or unverified>
        Be strict about sends, payments, bookings and deletions: no evidence means MISSING.
    """

    fun reviewerInput(command: String, summary: String): String =
        "User command:\n$command\n\nExecutor summary:\n$summary"

    /** The missing-part sentence, or null when the reviewer approved (or said nothing parseable). */
    fun reviewMissing(reviewText: String?): String? {
        val line = reviewText?.trim()?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim() ?: return null
        if (line.equals("OK", ignoreCase = true)) return null
        val missing = line.removePrefix("MISSING:").removePrefix("Missing:").trim()
        return missing.takeIf { it.isNotEmpty() && it != line }?.take(300)
    }

    private const val MAX_PLAN_CHARS = 2000
}
