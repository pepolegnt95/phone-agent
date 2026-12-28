package com.phoneuse.keys

import com.phoneuse.model.InputItem
import com.phoneuse.model.ModelClient
import com.phoneuse.model.ModelException
import com.phoneuse.model.ModelTurn
import com.phoneuse.model.ToolSpec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** v4: key vault ordering, rotation classification, export/import, and the rotating client. */
class KeyVaultTest {

    private fun entry(id: String, provider: String = "gemini", label: String = id, key: String = "key-$id-1234") =
        ApiKeyEntry(id, provider, label, key)

    @Test
    fun attemptOrderPutsActiveFirstAndCoolingLast() {
        val now = 1_000_000L
        val state = VaultState(
            entries = listOf(
                entry("a").copy(cooldownUntilMs = now + 60_000),
                entry("b"),
                entry("c"),
            ),
            activeByProvider = mapOf("gemini" to "c"),
        )
        assertEquals(listOf("c", "b", "a"), state.attemptOrder("gemini", now).map { it.id })
    }

    @Test
    fun rotationOffTriesOnlyTheActiveKey() {
        val state = VaultState(
            entries = listOf(entry("a"), entry("b")),
            activeByProvider = mapOf("gemini" to "b"),
            rotationOn = false,
        )
        assertEquals(listOf("b"), state.attemptOrder("gemini", 0L).map { it.id })
    }

    @Test
    fun removeActivePromotesNextAndUpsertKeepsActive() {
        var state = VaultState().upsert(entry("a")).upsert(entry("b"))
        assertEquals("a", state.activeEntry("gemini")?.id)
        state = state.remove("a")
        assertEquals("b", state.activeEntry("gemini")?.id)
        state = state.remove("b")
        assertNull(state.activeEntry("gemini"))
    }

    @Test
    fun markFailedCoolsDownAndActivatesNext() {
        val now = 5_000L
        val state = VaultState(entries = listOf(entry("a"), entry("b")), activeByProvider = mapOf("gemini" to "a"))
            .markFailed("a", now, KeyRotation.COOLDOWN_MS)
        assertEquals("b", state.activeEntry("gemini")?.id)
        assertTrue(state.entries.first { it.id == "a" }.cooling(now + 1))
    }

    @Test
    fun maskNeverShowsTheKey() {
        assertEquals("••••1234", mask("AIzaSyExampleKey1234"))
        assertEquals("••••", mask("abc"))
        assertFalse(mask("AIzaSyExampleKey1234").contains("Example"))
    }

    @Test
    fun classifyRotatableFailures() {
        assertEquals(KeyFailure.RATE_LIMIT, KeyRotation.classify(ModelException(429, "slow down")))
        assertEquals(KeyFailure.QUOTA, KeyRotation.classify(ModelException(429, "insufficient_quota")))
        assertEquals(KeyFailure.QUOTA, KeyRotation.classify(ModelException(402, "no balance")))
        assertEquals(KeyFailure.AUTH, KeyRotation.classify(ModelException(401, "bad key")))
        assertEquals(KeyFailure.AUTH, KeyRotation.classify(ModelException(400, "API_KEY_INVALID")))
        assertEquals(KeyFailure.OTHER, KeyRotation.classify(ModelException(500, "boom")))
        assertEquals(KeyFailure.OTHER, KeyRotation.classify(ModelException(null, "network")))
        assertTrue(KeyRotation.shouldRotate(ModelException(429, "x"), emittedOutput = false))
        assertFalse(KeyRotation.shouldRotate(ModelException(429, "x"), emittedOutput = true))
        assertFalse(KeyRotation.shouldRotate(ModelException(500, "x"), emittedOutput = false))
    }

    @Test
    fun jsonRoundTripAndExportWithoutKeys() {
        val state = VaultState(
            entries = listOf(entry("a", label = "الأساسي"), entry("b", provider = "groq")),
            activeByProvider = mapOf("gemini" to "a"),
            fallbackProviderId = "groq",
            fallbackModel = "llama-3.3-70b-versatile",
        )
        val decoded = VaultJson.decode(VaultJson.encode(state))
        assertEquals(state.entries, decoded?.entries)
        assertEquals("groq", decoded?.fallbackProviderId)

        val exported = VaultJson.exportJson(state, withKeys = false)
        assertFalse(exported.contains("key-a-1234"))
        assertFalse(exported.contains("key-b-1234"))
        assertTrue(exported.contains("الأساسي"))
        val withKeys = VaultJson.exportJson(state, withKeys = true)
        assertTrue(withKeys.contains("key-a-1234"))
        assertTrue(withKeys.contains("\"containsKeys\":true"))
    }

    @Test
    fun importMergesWithoutOverwritingSavedKeys() {
        val current = VaultState(entries = listOf(entry("a", label = "الأساسي", key = "saved-key-9999")))
        val exported = VaultJson.exportJson(
            VaultState(
                entries = listOf(
                    entry("x", label = "الأساسي", key = "").copy(model = "gemini-2.5-flash"),
                    entry("y", provider = "deepseek", label = "ديب سيك", key = "ds-key-7777"),
                ),
                fallbackProviderId = "deepseek",
            ),
            withKeys = true,
        )
        val merged = VaultJson.importInto(current, exported)!!
        assertEquals("saved-key-9999", merged.entries.first { it.id == "a" }.key)
        assertEquals("gemini-2.5-flash", merged.entries.first { it.id == "a" }.model)
        assertEquals(1, merged.entriesFor("deepseek").size)
        assertEquals("deepseek", merged.fallbackProviderId)
        assertNull(VaultJson.importInto(current, "not json"))
    }

    private class FakeClient(
        private val fail: ModelException?,
        private val emitFirst: Boolean = false,
    ) : ModelClient {
        var calls = 0
        override suspend fun next(
            instructions: String,
            input: List<InputItem>,
            tools: List<ToolSpec>,
            onTextDelta: (String) -> Unit,
        ): ModelTurn {
            calls++
            if (emitFirst) onTextDelta("partial")
            fail?.let { throw it }
            return ModelTurn("done", emptyList(), null)
        }
    }

    @Test
    fun rotatingClientFallsThroughKeysThenFallback() = runBlocking {
        val first = FakeClient(ModelException(429, "rate"))
        val second = FakeClient(ModelException(401, "bad"))
        val fallback = FakeClient(null)
        val rotations = mutableListOf<String>()
        val client = RotatingClient(
            listOf(
                KeyAttempt("Gemini", "أول", "a", first),
                KeyAttempt("Gemini", "تاني", "b", second),
                KeyAttempt("Groq", "احتياطي", "c", fallback),
            ),
            onRotate = { failed, failure, next -> rotations += "${failed.label}->$failure->${next.label}" },
        )
        val turn = client.next("i", emptyList(), emptyList())
        assertEquals("done", turn.text)
        assertEquals(2, rotations.size)
        assertEquals("Groq · احتياطي", ActiveKey.label.value)
    }

    @Test
    fun rotatingClientNeverRotatesAfterOutput() = runBlocking {
        val first = FakeClient(ModelException(429, "rate"), emitFirst = true)
        val second = FakeClient(null)
        val client = RotatingClient(
            listOf(KeyAttempt("Gemini", "أول", "a", first), KeyAttempt("Gemini", "تاني", "b", second)),
        )
        try {
            client.next("i", emptyList(), emptyList())
            fail("should have thrown")
        } catch (e: ModelException) {
            assertEquals(429, e.status)
        }
        assertEquals(0, second.calls)
    }

    @Test
    fun providersCoverMohammedsListWithFreeBadges() {
        for (id in listOf("gemini", "openai", "claude", "deepseek", "qwen", "groq", "openrouter", "custom")) {
            assertTrue(id, KeyProviders.byId(id) != null)
        }
        assertTrue(KeyProviders.GEMINI.freeTier)
        assertTrue(KeyProviders.GROQ.freeTier)
        assertTrue(KeyProviders.OPENROUTER.freeTier)
        assertEquals("deepseek", KeyProviders.byName("DEEPSEEK")?.id)
        assertEquals("gemini", KeyProviders.byName("GEMINI")?.id)
        assertEquals("groq", KeyProviders.forBaseUrl("https://api.groq.com/openai/v1/")?.id)
    }
}
