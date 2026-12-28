package com.phoneuse.keys

import com.phoneuse.model.InputItem
import com.phoneuse.model.ModelClient
import com.phoneuse.model.ModelException
import com.phoneuse.model.ModelTurn
import com.phoneuse.model.ToolSpec
import com.phoneuse.model.WebSearchCall
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Which key label is serving right now ("Gemini · المفتاح الأساسي"), for the UI and the trace.
 * Labels only — a key value never goes in here.
 */
object ActiveKey {
    private val _label = MutableStateFlow<String?>(null)
    val label: StateFlow<String?> = _label
    fun set(value: String?) {
        _label.value = value
    }
}

/** One way to make the call: a labelled key (or the plan sign-in) and the client built for it. */
class KeyAttempt(
    val providerName: String,
    val label: String,
    val entryId: String?,
    val client: ModelClient,
) {
    val display: String get() = if (label.isBlank()) providerName else "$providerName · $label"
}

/**
 * Tries each attempt in order when a call fails rotatably (429/quota/auth, before any output):
 * the next key of the same provider, then the fallback provider's keys. Any other failure, and
 * any failure after output streamed, is thrown as-is — rotation never re-runs a turn that already
 * produced text or tool calls, so nothing is sent, posted or deleted twice and confirmation
 * cards keep their meaning. The existing step timeout wraps the whole chain from outside.
 */
class RotatingClient(
    private val attempts: List<KeyAttempt>,
    private val onRotate: (failed: KeyAttempt, failure: KeyFailure, next: KeyAttempt) -> Unit = { _, _, _ -> },
    private val onActive: (KeyAttempt) -> Unit = {},
) : ModelClient {

    init {
        require(attempts.isNotEmpty()) { "RotatingClient needs at least one attempt" }
    }

    override fun endRun() {
        attempts.forEach { runCatching { it.client.endRun() } }
    }

    override suspend fun next(
        instructions: String,
        input: List<InputItem>,
        tools: List<ToolSpec>,
        onTextDelta: (String) -> Unit,
    ): ModelTurn = run(onTextDelta) { client, delta -> client.next(instructions, input, tools, delta) }

    override suspend fun next(
        instructions: String,
        input: List<InputItem>,
        tools: List<ToolSpec>,
        onTextDelta: (String) -> Unit,
        onSearch: (WebSearchCall) -> Unit,
    ): ModelTurn = run(onTextDelta) { client, delta -> client.next(instructions, input, tools, delta, onSearch) }

    private suspend fun run(
        onTextDelta: (String) -> Unit,
        call: suspend (ModelClient, (String) -> Unit) -> ModelTurn,
    ): ModelTurn {
        var last: ModelException? = null
        for ((index, attempt) in attempts.withIndex()) {
            var emitted = false
            try {
                onActive(attempt)
                ActiveKey.set(attempt.display)
                return call(attempt.client) { delta ->
                    if (delta.isNotEmpty()) emitted = true
                    onTextDelta(delta)
                }
            } catch (e: ModelException) {
                last = e
                val next = attempts.getOrNull(index + 1)
                if (next == null || !KeyRotation.shouldRotate(e, emitted)) throw e
                onRotate(attempt, KeyRotation.classify(e), next)
            }
        }
        throw last ?: ModelException(null, "No model attempt ran")
    }

}
