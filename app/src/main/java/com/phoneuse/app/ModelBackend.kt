package com.phoneuse.app

import com.phoneuse.auth.ApiKeyAuth
import com.phoneuse.keys.ApiKeyEntry
import com.phoneuse.keys.KeyAttempt
import com.phoneuse.keys.KeyProviders
import com.phoneuse.keys.KeyRotation
import com.phoneuse.keys.ProviderKind
import com.phoneuse.keys.ProviderSpec
import com.phoneuse.keys.RotatingClient
import com.phoneuse.keys.VaultState
import com.phoneuse.team.RunTrace
import com.phoneuse.auth.SettingsPlanStore
import com.phoneuse.model.ChatCompletionsClient
import com.phoneuse.model.ClaudeClient
import com.phoneuse.model.ModelAuth
import com.phoneuse.model.ModelClient
import com.phoneuse.model.ModelOptions
import com.phoneuse.model.OpenAiResponsesClient
import com.phoneuse.usage.PlanLimitsFeed
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

data class ModelSelection(val mode: AuthMode, val main: String, val light: String?, val baseUrl: String = "") {
    val quick: String get() = light ?: main
}

/** Where a run's model calls go, as the settings say (see [AgentRunner.resolveBackend]); [client] builds one. */
sealed interface ModelBackend {
    val selection: ModelSelection
    val mode: AuthMode get() = selection.mode

    /** A client for [options]. */
    fun client(options: ModelOptions, http: OkHttpClient): ModelClient

    /** The quick model for side calls (helper, suggestions, briefs); null = this provider has none, use the chosen one. */
    val lightModel: String? get() = selection.light

    class OpenAi(override val selection: ModelSelection, val auth: ModelAuth) : ModelBackend {
        // The plan route's responses may carry its 5-hour and weekly limits; they are read on the way through.
        override fun client(options: ModelOptions, http: OkHttpClient): ModelClient =
            OpenAiResponsesClient(auth, options, if (auth.planUsage) PlanLimitsFeed.watching(http) else http)
    }

    class Claude(private val apiKey: String, override val selection: ModelSelection) : ModelBackend {
        // Fast mode is OpenAI's priority tier.
        override fun client(options: ModelOptions, http: OkHttpClient): ModelClient =
            ClaudeClient(ClaudeClient.sdkClient(apiKey), options.copy(fast = false))
    }

    class Chat(override val selection: ModelSelection, private val endpoint: ChatCompletionsClient.Endpoint, private val apiKey: String) : ModelBackend {
        override fun client(options: ModelOptions, http: OkHttpClient): ModelClient =
            ChatCompletionsClient(endpoint, apiKey, options.copy(fast = false, webSearch = false), http)
    }

    /**
     * Several labelled keys (and possibly the fallback provider) behind one selection: the client
     * rotates on 429/quota/auth before any output (see [RotatingClient]). [build] makes the
     * attempt clients for the caller's options; each attempt may carry its own model.
     */
    class Rotating(
        override val selection: ModelSelection,
        val activeLabel: String,
        private val build: (ModelOptions, OkHttpClient) -> ModelClient,
    ) : ModelBackend {
        override fun client(options: ModelOptions, http: OkHttpClient): ModelClient = build(options, http)
    }
}

/**
 * The provider and sign-in these settings choose, or null when it has nothing configured (signed out, no key).
 * [planAuth] is the caller's one plan sign-in.
 */
internal suspend fun SettingsStore.chosenBackend(planAuth: ModelAuth): ModelBackend? =
    backendForSelection(modelSelection(), planAuth)

/**
 * The backend for one team role (planner/reviewer): [providerName] is an [AuthMode] name whose key the
 * user already saved, [modelOverride] an optional model id. Blank provider = the main selection.
 * Null when that provider has nothing configured; the caller then falls back to the main backend.
 */
internal suspend fun SettingsStore.roleBackend(
    providerName: String,
    modelOverride: String,
    planAuth: ModelAuth,
): ModelBackend? {
    if (providerName.isBlank()) {
        val main = modelSelection()
        return backendForSelection(
            if (modelOverride.isBlank()) main else main.copy(main = modelOverride.trim()),
            planAuth,
        )
    }
    // A vault provider with no legacy AuthMode (DeepSeek, Qwen, Groq, OpenRouter, custom):
    // its keys and default model come from the vault/catalog.
    val spec = KeyProviders.byName(providerName)
    val mode = AuthMode.entries.firstOrNull { it.name == providerName.trim().uppercase() }
    if (mode == null) {
        if (spec == null) return null
        val model = modelOverride.trim().ifBlank { spec.defaultModel }
        if (model.isBlank()) return null
        return vaultBackend(spec, ModelSelection(AuthMode.COMPATIBLE, model, null, spec.baseUrl), planAuth)
    }
    return backendForSelection(selectionFor(mode, modelOverride), planAuth)
}

private suspend fun SettingsStore.backendForSelection(selected: ModelSelection, planAuth: ModelAuth): ModelBackend? {
    val mode = selected.mode
    if (mode == AuthMode.CHATGPT) {
        if (SettingsPlanStore(this).load() == null) return null
        // The plan first; the fallback provider's keys behind it if it hits its usage limit.
        val vault = keyVaultMerged()
        val fallback = fallbackAttempts(vault, selected, planAuth)
        if (fallback.isEmpty()) return ModelBackend.OpenAi(selected, planAuth)
        return rotatingBackend(selected, "ChatGPT", vault) { options, http ->
            listOf(KeyAttempt("ChatGPT", "", null, ModelBackend.OpenAi(selected, planAuth).client(options, http))) +
                fallback.map { it(options, http) }
        }
    }
    val spec = when (mode) {
        AuthMode.COMPATIBLE -> KeyProviders.forBaseUrl(selected.baseUrl) ?: KeyProviders.CUSTOM
        else -> KeyProviders.forAuthMode(mode.name)
    }
    if (spec != null) {
        vaultBackend(spec, selected, planAuth)?.let { return it }
    }
    // Legacy single-key path (no vault entries for this provider).
    return when (mode) {
        AuthMode.CHATGPT -> null
        AuthMode.API_KEY -> apiKey.first().takeIf { it.isNotBlank() }?.let { ModelBackend.OpenAi(selected, ApiKeyAuth(it)) }
        AuthMode.CLAUDE -> providerKey(mode).first().takeIf { it.isNotBlank() }?.let { ModelBackend.Claude(it, selected) }
        AuthMode.GROK, AuthMode.GEMINI -> providerKey(mode).first().takeIf { it.isNotBlank() }?.let { key ->
            ModelBackend.Chat(selected, ModelProviders.endpoint(mode)!!, key)
        }
        AuthMode.COMPATIBLE -> compatibleCredentials().takeIf { (base, _) ->
            base.isNotBlank() && base == selected.baseUrl && selected.main.isNotBlank()
        }?.let { (base, key) -> ModelBackend.Chat(selected, ModelProviders.compatibleEndpoint(base), key) }
    }
}

/**
 * The backend for [spec] from the vault: its keys in rotation order, then the fallback
 * provider's keys. Null when the vault holds no usable key for it (caller uses the legacy path).
 */
private suspend fun SettingsStore.vaultBackend(
    spec: ProviderSpec,
    selected: ModelSelection,
    planAuth: ModelAuth,
): ModelBackend? {
    val vault = keyVaultMerged()
    val primary = attemptBuilders(vault, spec, selected.main.ifBlank { spec.defaultModel }, selected.baseUrl)
    if (primary.isEmpty()) return null
    val all = primary + fallbackAttempts(vault, selected, planAuth, exclude = spec.id)
    val active = vault.activeEntry(spec.id)
    return rotatingBackend(selected, active?.let { "${spec.name} · ${it.label}" } ?: spec.name, vault) { options, http ->
        all.map { it(options, http) }
    }
}

private fun SettingsStore.rotatingBackend(
    selected: ModelSelection,
    activeLabel: String,
    vault: VaultState,
    buildAttempts: (ModelOptions, OkHttpClient) -> List<KeyAttempt>,
): ModelBackend = ModelBackend.Rotating(selected, activeLabel) { options, http ->
    RotatingClient(
        buildAttempts(options, http),
        onRotate = { failed, failure, next ->
            // Labels only in the trace; the key value never leaves the vault.
            RunTrace.log("keys", "keys", "rotate", "${failed.display} -> ${next.display} ($failure)")
            val entryId = failed.entryId
            if (entryId != null) {
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                    runCatching {
                        val now = System.currentTimeMillis()
                        saveKeyVault(keyVaultMerged().markFailed(entryId, now, KeyRotation.cooldownMs(failure)))
                    }
                }
            }
        },
    )
}

/** Attempt builders for [spec]'s keys in rotation order; each pins its own model when set. */
private fun attemptBuilders(
    vault: VaultState,
    spec: ProviderSpec,
    model: String,
    baseUrlOverride: String = "",
): List<(ModelOptions, OkHttpClient) -> KeyAttempt> {
    val now = System.currentTimeMillis()
    return vault.attemptOrder(spec.id, now)
        .filter { it.key.isNotBlank() || spec.id == KeyProviders.CUSTOM.id }
        // A custom entry for another server, or an attempt with no model at all, cannot serve.
        .filter { entry ->
            val base = entry.baseUrl.trim().ifBlank { baseUrlOverride.trim() }.ifBlank { spec.baseUrl }
            (spec.kind != ProviderKind.CHAT_COMPLETIONS || base.isNotBlank()) &&
                entry.model.trim().ifBlank { model }.isNotBlank() &&
                (baseUrlOverride.isBlank() || entry.baseUrl.isBlank() || entry.baseUrl.trim() == baseUrlOverride.trim())
        }
        .map { entry ->
            { options: ModelOptions, http: OkHttpClient ->
                KeyAttempt(spec.name, entry.label, entry.id, clientFor(spec, entry, options, http, model, baseUrlOverride))
            }
        }
}

/** The fallback provider's attempt builders; empty when none is configured or it has no keys. */
private fun fallbackAttempts(
    vault: VaultState,
    selected: ModelSelection,
    planAuth: ModelAuth,
    exclude: String = "",
): List<(ModelOptions, OkHttpClient) -> KeyAttempt> {
    val spec = KeyProviders.byId(vault.fallbackProviderId) ?: return emptyList()
    if (spec.id == exclude) return emptyList()
    val model = vault.fallbackModel.trim().ifBlank { spec.defaultModel }
    if (model.isBlank()) return emptyList()
    return attemptBuilders(vault, spec, model)
}

private fun clientFor(
    spec: ProviderSpec,
    entry: ApiKeyEntry,
    options: ModelOptions,
    http: OkHttpClient,
    model: String,
    baseUrlOverride: String,
): ModelClient {
    val opts = options.copy(model = entry.model.trim().ifBlank { model })
    return when (spec.kind) {
        ProviderKind.OPENAI_RESPONSES -> OpenAiResponsesClient(ApiKeyAuth(entry.key), opts, http)
        ProviderKind.CLAUDE -> ClaudeClient(ClaudeClient.sdkClient(entry.key), opts.copy(fast = false))
        ProviderKind.CHAT_COMPLETIONS -> {
            val base = entry.baseUrl.trim().ifBlank { baseUrlOverride.trim() }.ifBlank { spec.baseUrl }
            ChatCompletionsClient(
                ChatCompletionsClient.Endpoint(base, "Check your ${spec.name} API key"),
                entry.key,
                opts.copy(fast = false, webSearch = false),
                http,
            )
        }
    }
}
