package com.phoneuse.team

/**
 * Rule-first reviewer: a cheap text check that runs before any reviewer model call, so the free-tier
 * quota is only spent when the rules cannot settle the verdict.
 *
 * - [Verdict.Approved]: the summary plainly shows the requested end state (success evidence, and the
 *   command's key values echoed back). No model call.
 * - [Verdict.Missing]: the summary plainly shows the task did not finish (it admits failure, or it is
 *   waiting on a confirmation). No model call; the note is appended to the reply as-is.
 * - [Verdict.NeedsModel]: anything ambiguous — risky actions without clear evidence, partial claims,
 *   no overlap between command and summary. The reviewer model decides, as before.
 */
object ReviewerRules {

    sealed interface Verdict {
        data object Approved : Verdict
        data class Missing(val note: String) : Verdict
        data class NeedsModel(val reason: String) : Verdict
    }

    fun review(command: String, summary: String): Verdict {
        val cmd = command.trim().lowercase()
        val sum = summary.trim()
        val low = sum.lowercase()
        if (sum.isBlank()) return Verdict.Missing("المنفذ ما رجّعش نتيجة، فالمهمة مش مؤكدة.")
        // The summary itself admits it did not finish: no model needed to say so.
        if (FAILURE_MARKERS.any { it in low }) {
            return Verdict.Missing("الملخص بيقول إن المهمة ما كملتش، راجع اللي حصل قبل ما تعتمد عليها.")
        }
        if (WAITING_MARKERS.any { it in low }) {
            return Verdict.Missing("المهمة واقفة مستنية تأكيدك، لسه ما اتنفذتش.")
        }
        val risky = RISKY_HINTS.any { it in cmd }
        val evidence = EVIDENCE_MARKERS.any { it in low }
        // A send/pay/delete/post claim needs explicit evidence in the summary; without it, ask the model.
        if (risky && !evidence) return Verdict.NeedsModel("risky action without explicit evidence")
        // Key values from the command (numbers, quoted text) should echo in a real completion summary.
        val values = keyValues(command)
        val echoed = values.count { it.lowercase() in low }
        if (values.isNotEmpty() && echoed == 0) return Verdict.NeedsModel("command values not echoed in summary")
        if (evidence && (values.isEmpty() || echoed >= (values.size + 1) / 2)) return Verdict.Approved
        // A short, concrete summary of a non-risky task with some word overlap is enough.
        if (!risky && sum.length >= 12 && overlap(cmd, low) >= 1) return Verdict.Approved
        return Verdict.NeedsModel("no clear success evidence")
    }

    /** Numbers and quoted strings in the command: the values a completion summary should mention. */
    fun keyValues(command: String): List<String> {
        val numbers = Regex("""\d[\d.,:]*\d|\d""").findAll(command).map { it.value }.toList()
        val quoted = Regex("""["«“]([^"»”]{2,60})["»”]""").findAll(command).map { it.groupValues[1] }.toList()
        return (numbers + quoted).distinct().take(6)
    }

    private fun overlap(cmd: String, low: String): Int =
        cmd.split(Regex("""[^\p{L}\p{N}]+""")).filter { it.length >= 4 }.distinct().count { it in low }

    private val FAILURE_MARKERS = listOf(
        "couldn't", "could not", "failed", "failure", "error:", "timed out", "timeout",
        "ما قدرتش", "مقدرتش", "فشل", "ما كملتش", "ماكملتش", "حصل خطأ", "انتهت المهلة",
        "لم يتم", "ما اتبعتتش", "ما اتنفذتش", "مش قادر",
    )

    private val WAITING_MARKERS = listOf(
        "waiting for your confirmation", "awaiting confirmation", "please confirm",
        "مستني تأكيدك", "في انتظار تأكيدك", "محتاج تأكيدك", "أكّد عشان أكمل",
    )

    private val RISKY_HINTS = listOf(
        "send", "pay", "delete", "post", "publish", "transfer", "buy", "order",
        "ابعت", "ابعث", "ادفع", "امسح", "احذف", "انشر", "نزّل بوست", "حوّل", "اشتري", "اطلب",
    )

    private val EVIDENCE_MARKERS = listOf(
        "sent", "posted", "published", "deleted", "paid", "done", "completed", "opened", "set ",
        "تم الإرسال", "اتبعت", "تم النشر", "اتنشر", "تم الحذف", "اتمسح", "تم الدفع", "اتدفع",
        "خلصت", "تم", "فتحت", "اتفتح", "ظبطت", "حجزت", "اشتريت", "طلبت",
    )
}
