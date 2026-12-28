package com.phoneuse.team

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TeamV2Test {

    @Test
    fun reviewerRulesApproveClearCompletion() {
        val v = ReviewerRules.review("افتح يوتيوب ودور على مهرجانات", "فتحت يوتيوب ودورت على مهرجانات، النتائج ظاهرة.")
        assertTrue(v is ReviewerRules.Verdict.Approved)
    }

    @Test
    fun reviewerRulesCatchAdmittedFailureAndWaiting() {
        assertTrue(
            ReviewerRules.review("ابعت لأخويا إني جاي", "ما قدرتش أبعت الرسالة، حصل خطأ.")
                is ReviewerRules.Verdict.Missing,
        )
        assertTrue(
            ReviewerRules.review("انشر البوست", "مستني تأكيدك قبل النشر.")
                is ReviewerRules.Verdict.Missing,
        )
    }

    @Test
    fun reviewerRulesSendRiskyWithoutEvidenceToModel() {
        val v = ReviewerRules.review("ابعت 500 جنيه لأحمد", "تمام، خلصت اللي طلبته.")
        // "خلصت" is generic evidence but the amount is not echoed: the model must decide.
        assertTrue(v is ReviewerRules.Verdict.NeedsModel)
        val ok = ReviewerRules.review("ابعت 500 جنيه لأحمد", "تم الإرسال: 500 جنيه لأحمد.")
        assertTrue(ok is ReviewerRules.Verdict.Approved)
    }

    @Test
    fun keyValuesExtractsNumbersAndQuotes() {
        assertEquals(listOf("17:00", "500", "أنا جاي"), ReviewerRules.keyValues("ظبط منبه 17:00 وابعت 500 وقول \"أنا جاي\""))
    }

    @Test
    fun stepTimeoutPolicy() {
        assertTrue(StepTimeout.isRetryableTool("get_screen"))
        assertTrue(StepTimeout.toolHasTimeout("screenshot"))
        // Action and confirmation-waiting tools are never timed out or blindly repeated.
        assertFalse(StepTimeout.isRetryableTool("tap"))
        assertFalse(StepTimeout.toolHasTimeout("type_text"))
        assertFalse(StepTimeout.toolHasTimeout("send_message"))
        assertEquals(2, StepTimeout.MAX_ATTEMPTS)
        assertTrue(StepTimeout.failureMessage("الخطوة", 120, arabic = true).contains("120"))
        assertTrue(StepTimeout.toolFailureMessage("tap", 60, arabic = false).contains("tap"))
    }

    @Test
    fun traceEntryRoundTripAndSanitize() {
        val e = RunTrace.Entry(123L, "run-1", "planner", "plan", "GOAL: done")
        assertEquals(e, RunTrace.Entry.parse(e.format()))
        assertEquals(null, RunTrace.Entry.parse("garbage"))
        // Long digit runs (phone numbers, codes) are masked before storage.
        assertFalse(RunTrace.sanitize("call 01000000000 now").contains("01000000000"))
        assertTrue(RunTrace.sanitize("x".repeat(500)).length <= 300)
    }
}
