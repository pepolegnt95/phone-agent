package com.phoneuse.keys

import com.phoneuse.model.ModelException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * The API-key vault (Mohammed's fork, v4): several labelled keys per provider, rotation on
 * rate-limit/quota/auth failure, and one fallback provider/model behind them.
 *
 * The whole [VaultState] is stored as ONE secret sealed by the Android Keystore
 * (see SettingsStore.keyVault), so keys are encrypted at rest, never logged, never in the run
 * trace, and only ever shown masked ([mask]). Export drops keys by default; exporting with keys
 * is a separate, explicitly warned action ([exportJson]).
 */
data class ApiKeyEntry(
    val id: String,
    val providerId: String,
    val label: String,
    val key: String,
    /** Custom-server base URL for this entry; empty = the provider's own. */
    val baseUrl: String = "",
    /** Model pinned to this key; empty = the run's chosen model. */
    val model: String = "",
    /** Epoch ms until which rotation skips this key after a rate-limit/quota failure. */
    val cooldownUntilMs: Long = 0L,
) {
    val masked: String get() = mask(key)
    fun cooling(nowMs: Long): Boolean = cooldownUntilMs > nowMs
}

data class VaultState(
    val entries: List<ApiKeyEntry> = emptyList(),
    /** providerId -> entry id tried first. */
    val activeByProvider: Map<String, String> = emptyMap(),
    /** Provider tried after every key of the primary provider failed rotatably; "" = none. */
    val fallbackProviderId: String = "",
    /** Model for the fallback provider; "" = its default. */
    val fallbackModel: String = "",
    val rotationOn: Boolean = true,
) {
    fun entriesFor(providerId: String): List<ApiKeyEntry> = entries.filter { it.providerId == providerId }

    fun activeEntry(providerId: String): ApiKeyEntry? {
        val mine = entriesFor(providerId)
        return mine.firstOrNull { it.id == activeByProvider[providerId] } ?: mine.firstOrNull()
    }

    /**
     * The order a run tries [providerId]'s keys: the active one first, then the rest in saved
     * order, with cooling keys moved to the end (still tried if everything else failed — a
     * cooldown is a guess, not a ban). Rotation off = only the active key.
     */
    fun attemptOrder(providerId: String, nowMs: Long): List<ApiKeyEntry> {
        val mine = entriesFor(providerId)
        if (mine.isEmpty()) return emptyList()
        val active = activeEntry(providerId)
        val ordered = listOfNotNull(active) + mine.filter { it.id != active?.id }
        if (!rotationOn) return ordered.take(1)
        return ordered.filterNot { it.cooling(nowMs) } + ordered.filter { it.cooling(nowMs) }
    }

    fun upsert(entry: ApiKeyEntry): VaultState {
        val exists = entries.any { it.id == entry.id }
        val next = if (exists) entries.map { if (it.id == entry.id) entry else it } else entries + entry
        val active = if (activeByProvider[entry.providerId] == null) {
            activeByProvider + (entry.providerId to entry.id)
        } else {
            activeByProvider
        }
        return copy(entries = next, activeByProvider = active)
    }

    fun remove(id: String): VaultState {
        val gone = entries.firstOrNull { it.id == id } ?: return this
        val next = entries.filterNot { it.id == id }
        val active = activeByProvider.toMutableMap()
        if (active[gone.providerId] == id) {
            val replacement = next.firstOrNull { it.providerId == gone.providerId }
            if (replacement == null) active.remove(gone.providerId) else active[gone.providerId] = replacement.id
        }
        return copy(entries = next, activeByProvider = active)
    }

    fun setActive(providerId: String, entryId: String): VaultState =
        if (entries.any { it.id == entryId && it.providerId == providerId }) {
            copy(activeByProvider = activeByProvider + (providerId to entryId))
        } else {
            this
        }

    /** After a rotatable failure: cool the key down and make the next one active for later runs. */
    fun markFailed(entryId: String, nowMs: Long, cooldownMs: Long): VaultState {
        val entry = entries.firstOrNull { it.id == entryId } ?: return this
        val cooled = copy(entries = entries.map {
            if (it.id == entryId) it.copy(cooldownUntilMs = nowMs + cooldownMs) else it
        })
        val next = cooled.attemptOrder(entry.providerId, nowMs).firstOrNull { it.id != entryId }
        return if (next != null) cooled.setActive(entry.providerId, next.id) else cooled
    }
}

/** "••••1234": enough to tell keys apart, never enough to use one. */
fun mask(key: String): String {
    val k = key.trim()
    return if (k.length <= 4) "••••" else "••••" + k.takeLast(4)
}

/** Why a model call failed, for rotation and for the Arabic message shown to Mohammed. */
enum class KeyFailure { RATE_LIMIT, QUOTA, AUTH, OTHER }

object KeyRotation {
    /** How long a rate-limited key rests before rotation prefers it again. */
    const val COOLDOWN_MS = 5 * 60_000L
    /** Quota/auth failures rest longer: they rarely clear in minutes. */
    const val LONG_COOLDOWN_MS = 60 * 60_000L

    fun classify(e: ModelException): KeyFailure {
        val m = e.message.orEmpty()
        return when {
            e.code == ModelException.PLAN_USAGE_LIMIT -> KeyFailure.QUOTA
            e.status == 401 || e.status == 403 -> KeyFailure.AUTH
            e.status == 400 && (m.contains("API_KEY_INVALID") || m.contains("API key not valid", ignoreCase = true)) -> KeyFailure.AUTH
            e.code in QUOTA_CODES || m.contains("insufficient_quota") || m.contains("quota", ignoreCase = true) &&
                (e.status == 429 || e.status == 402) -> KeyFailure.QUOTA
            e.status == 429 -> KeyFailure.RATE_LIMIT
            e.status == 402 -> KeyFailure.QUOTA
            else -> KeyFailure.OTHER
        }
    }

    /**
     * Rotation is only for failures another key could fix, and only before any output streamed:
     * after output, retrying elsewhere would duplicate text, and a tool call must never run twice.
     * (Tools execute in the agent loop after a successful turn, so a failed model call has run
     * nothing yet — confirmation cards are untouched by rotation.)
     */
    fun shouldRotate(e: ModelException, emittedOutput: Boolean): Boolean =
        !emittedOutput && !e.afterOutput && classify(e) != KeyFailure.OTHER

    fun cooldownMs(failure: KeyFailure): Long =
        if (failure == KeyFailure.RATE_LIMIT) COOLDOWN_MS else LONG_COOLDOWN_MS

    private val QUOTA_CODES = setOf("usage_limit_reached", "usage_not_included", "insufficient_quota", "insufficient_balance")
}

/** JSON for storage and for export/import. Storage form holds keys (sealed before it is saved). */
object VaultJson {
    private const val FORMAT = "phone-agent-keys"
    private const val VERSION = 1

    fun encode(state: VaultState): String = buildJsonObject {
        put("format", FORMAT)
        put("version", VERSION)
        put("rotationOn", state.rotationOn)
        put("fallbackProviderId", state.fallbackProviderId)
        put("fallbackModel", state.fallbackModel)
        put("activeByProvider", buildJsonObject {
            for ((provider, id) in state.activeByProvider) put(provider, id)
        })
        put("entries", buildJsonArray {
            for (e in state.entries) add(entryJson(e, withKey = true))
        })
    }.toString()

    fun decode(text: String): VaultState? = runCatching {
        val root = Json.parseToJsonElement(text).jsonObject
        if (root["format"]?.jsonPrimitive?.contentOrNull != FORMAT) return null
        val entries = (root["entries"] as? JsonArray).orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val providerId = o.str("providerId") ?: return@mapNotNull null
            if (KeyProviders.byId(providerId) == null) return@mapNotNull null
            ApiKeyEntry(
                id = o.str("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null,
                providerId = providerId,
                label = o.str("label").orEmpty(),
                key = o.str("key").orEmpty(),
                baseUrl = o.str("baseUrl").orEmpty(),
                model = o.str("model").orEmpty(),
                cooldownUntilMs = o["cooldownUntilMs"]?.jsonPrimitive?.longOrNull ?: 0L,
            )
        }
        val active = (root["activeByProvider"] as? JsonObject)?.entries
            ?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }
            ?.toMap().orEmpty()
        VaultState(
            entries = entries,
            activeByProvider = active.filter { (p, id) -> entries.any { it.providerId == p && it.id == id } },
            fallbackProviderId = root.str("fallbackProviderId").orEmpty()
                .takeIf { KeyProviders.byId(it) != null }.orEmpty(),
            fallbackModel = root.str("fallbackModel").orEmpty(),
            rotationOn = root["rotationOn"]?.jsonPrimitive?.contentOrNull != "false",
        )
    }.getOrNull()

    /**
     * Settings export. Without keys by default: labels, providers, models and the fallback travel,
     * secrets do not. [withKeys] is the explicitly warned path and marks itself in the file.
     */
    fun exportJson(state: VaultState, withKeys: Boolean): String = buildJsonObject {
        put("format", FORMAT)
        put("version", VERSION)
        put("containsKeys", withKeys)
        put("rotationOn", state.rotationOn)
        put("fallbackProviderId", state.fallbackProviderId)
        put("fallbackModel", state.fallbackModel)
        put("entries", buildJsonArray {
            for (e in state.entries) add(entryJson(e, withKey = withKeys))
        })
    }.toString()

    /**
     * Merges an imported file into [current]: settings (fallback, rotation) are taken over;
     * entries are added when they carry a key not already saved, or matched by label+provider to
     * fill in model/base URL. Keyless entries never overwrite a saved key.
     */
    fun importInto(current: VaultState, text: String): VaultState? {
        val imported = decode(text) ?: return null
        var next = current.copy(
            rotationOn = imported.rotationOn,
            fallbackProviderId = imported.fallbackProviderId,
            fallbackModel = imported.fallbackModel,
        )
        for (e in imported.entries) {
            val sameKey = e.key.isNotBlank() && next.entries.any { it.providerId == e.providerId && it.key == e.key }
            if (sameKey) continue
            val sameLabel = next.entries.firstOrNull {
                it.providerId == e.providerId && it.label.equals(e.label, ignoreCase = true) && e.label.isNotBlank()
            }
            next = when {
                e.key.isNotBlank() -> next.upsert(e.copy(id = newEntryId(), cooldownUntilMs = 0L))
                sameLabel != null -> next.upsert(
                    sameLabel.copy(
                        baseUrl = e.baseUrl.ifBlank { sameLabel.baseUrl },
                        model = e.model.ifBlank { sameLabel.model },
                    ),
                )
                else -> next
            }
        }
        return next
    }

    private fun entryJson(e: ApiKeyEntry, withKey: Boolean) = buildJsonObject {
        put("id", e.id)
        put("providerId", e.providerId)
        put("label", e.label)
        if (withKey) put("key", e.key)
        put("baseUrl", e.baseUrl)
        put("model", e.model)
        put("cooldownUntilMs", e.cooldownUntilMs)
    }

    private fun JsonObject.str(name: String): String? =
        (this[name] as? JsonPrimitive)?.contentOrNull

    private fun JsonArray?.orEmpty(): JsonArray = this ?: JsonArray(emptyList())
}

fun newEntryId(): String = java.util.UUID.randomUUID().toString()
