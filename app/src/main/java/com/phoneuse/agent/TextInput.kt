package com.phoneuse.agent

/**
 * How the executor writes into a field, in order. Mohammed's Ultron test opened apps but could not
 * type at all: tapping keyboard keys is the weakest path (many keyboards expose no key nodes), so it
 * is the last resort, never the plan.
 *
 * 1. [SET_TEXT] Accessibility ACTION_SET_TEXT on the editable node (focus first when needed).
 * 2. [PASTE] clipboard + ACTION_PASTE on the focused field (clipboard restored afterwards).
 * 3. [KEY_TAPS] tapping the on-screen keyboard's keys, only when every character has a visible key.
 *
 * Every strategy is verified by reading the field back; a strategy that reports success but leaves
 * different text in the field counts as failed and the next one runs. Password fields are refused
 * before any strategy (see ToolExecutor and AccessibilityDeviceController).
 */
enum class TextInputStrategy { SET_TEXT, PASTE, KEY_TAPS }

object TextInput {

    val ORDER = listOf(TextInputStrategy.SET_TEXT, TextInputStrategy.PASTE, TextInputStrategy.KEY_TAPS)

    /** The full text the field should hold after writing [text] over/after [existing]. */
    fun target(existing: String?, text: String, append: Boolean): String =
        if (append && !existing.isNullOrEmpty()) existing + text else text

    /**
     * Did the write land? [actual] is the field's text read back (null = unreadable, or the field is
     * showing its hint). Comparison ignores surrounding whitespace and bidi control marks some apps
     * insert around Arabic text. For append, the field must end with the added text.
     */
    fun landed(want: String, actual: String?, append: Boolean = false): Boolean {
        if (actual == null) return false
        val a = clean(actual)
        val w = clean(want)
        if (w.isEmpty()) return a.isEmpty()
        return if (append) a.endsWith(w) else a == w
    }

    fun clean(s: String): String =
        s.replace(Regex("[\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]"), "").trim()

    /**
     * Characters that can be tapped on a typical Arabic/Latin keyboard. Null when the text holds a
     * character with no key (emoji, symbols, newline): key taps would silently drop it, so the
     * strategy must not run at all rather than write a mangled message.
     */
    fun keyTapPlan(text: String): List<Char>? {
        if (text.isEmpty() || text.length > MAX_KEY_TAPS) return null
        return text.toList().takeIf { chars -> chars.all { it in KEY_CHARS } }
    }

    /** Labels a keyboard key for [c] may carry as its text or content description. */
    fun keyLabels(c: Char): List<String> = when (c) {
        ' ' -> listOf(" ", "Space", "مسافة", "مسافه")
        else -> listOf(c.toString(), c.uppercaseChar().toString(), c.lowercaseChar().toString()).distinct()
    }

    private const val MAX_KEY_TAPS = 200

    private val KEY_CHARS: Set<Char> = buildSet {
        addAll('a'..'z'); addAll('A'..'Z'); addAll('0'..'9')
        addAll(" .,:;!?؟،؛'\"-()/@#".toList())
        // Arabic letters on the standard Arabic keyboard layout.
        addAll("ضصثقفغعهخحجدشسيبلاتنمكطئءؤرلاىةوزظذ".toList())
        addAll("َُِّْٰ".toList()) // harakat, when a keyboard shows them
    }
}
