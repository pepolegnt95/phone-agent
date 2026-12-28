package com.phoneuse.team

/**
 * Per-step timeout policy for the executor, so a hung model call or tool never leaves the user
 * staring at "Thinking" for minutes (Mohammed's first test hung five minutes with no reply).
 *
 * - A model step gets [MODEL_STEP_MS], one retry, then an explicit failure. Retrying a model call
 *   is safe: nothing on the phone has happened yet.
 * - A tool step gets [TOOL_STEP_MS]. Only read-only tools are retried once; an action tool (tap,
 *   type, send, delete, pay…) is never blindly repeated after a timeout, because it may already
 *   have happened — the run fails explicitly instead and says so.
 * - Tools that can wait on the user's confirmation card are never timed out here: the wait is the
 *   user deciding, not a hang. Their own gate timeouts (routines) still apply.
 */
object StepTimeout {

    /** One model call (planner, executor turn, reviewer). The HTTP layer already caps a call at 180s. */
    const val MODEL_STEP_MS: Long = 120_000

    /** Planner/reviewer side calls are short; they should never hold a run hostage. */
    const val SIDE_CALL_MS: Long = 45_000

    /** One read-only tool step. */
    const val TOOL_STEP_MS: Long = 60_000

    /** Attempts for a timed-out step: the first try plus exactly one retry. */
    const val MAX_ATTEMPTS: Int = 2

    /**
     * Tools safe to run again after a timeout: they only read. Everything else either changes the
     * phone or can wait on a confirmation card, so a timeout there is an explicit failure, not a retry.
     */
    private val READ_ONLY_TOOLS = setOf(
        "get_screen", "screenshot", "calendar_list", "find_contact", "device_status",
        "battery_status", "file_info", "get_location", "geocode", "web_search", "lookup",
    )

    fun isRetryableTool(name: String): Boolean = name in READ_ONLY_TOOLS

    /** Whether [name] gets the tool-step timeout at all (read-only tools only; see class doc). */
    fun toolHasTimeout(name: String): Boolean = name in READ_ONLY_TOOLS

    /** The explicit failure the user sees after the retry also times out. */
    fun failureMessage(what: String, seconds: Long, arabic: Boolean): String =
        if (arabic) {
            "انتهت مهلة $what بعد $seconds ثانية، وحاولت مرة تانية وبرضه ما ردش. وقفت بدل ما أسيبك مستني. جرّب تاني، ولو اتكررت جرّب نموذج تاني أو اتأكد من النت."
        } else {
            "$what timed out after $seconds seconds and did not answer on the retry either, so I stopped instead of leaving you waiting. Try again; if it repeats, try another model or check the connection."
        }

    /** A tool timeout where repeating could double an action: explicit, and honest about the unknown. */
    fun toolFailureMessage(name: String, seconds: Long, arabic: Boolean): String =
        if (arabic) {
            "خطوة «$name» عدّت $seconds ثانية من غير نتيجة، فما كررتهاش عشان ما تتنفذش مرتين. اتأكد من الشاشة إنها حصلت ولا لأ قبل ما تطلبها تاني."
        } else {
            "The '$name' step ran past $seconds seconds with no result, so I did not repeat it — it may already have happened. Check the screen before asking again."
        }
}
