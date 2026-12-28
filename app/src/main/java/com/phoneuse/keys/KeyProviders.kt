package com.phoneuse.keys

/**
 * The providers the key vault knows (Mohammed's fork, v4). Each one can hold several API keys with
 * labels, and a run rotates through them on rate-limit/quota/auth failures before falling back to
 * the configured fallback provider. [freeTier] marks providers with a usable free tier so the UI
 * can badge them — Mohammed runs on free tiers, so that marker matters more than raw power.
 *
 * Base URLs match [com.phoneuse.app.CompatibleEndpoints.PRESETS] / ModelProviders (checked against
 * provider docs there). [kind] says which client speaks to it.
 */
enum class ProviderKind { OPENAI_RESPONSES, CLAUDE, CHAT_COMPLETIONS }

data class ProviderSpec(
    val id: String,
    val name: String,
    val kind: ProviderKind,
    /** Chat Completions base URL ending with a slash; empty for the native clients. */
    val baseUrl: String,
    val freeTier: Boolean,
    val keyHint: String,
    val defaultModel: String,
    val modelPresets: List<String>,
    /** The legacy AuthMode name this provider maps to, when it has one (keeps old settings in sync). */
    val authMode: String? = null,
    /** Where the user gets a key; shown as a hint, never fetched automatically. */
    val keyPage: String = "",
)

object KeyProviders {
    val GEMINI = ProviderSpec(
        id = "gemini", name = "Gemini", kind = ProviderKind.CHAT_COMPLETIONS,
        baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai/",
        freeTier = true, keyHint = "AIza…", defaultModel = "gemini-flash-latest",
        modelPresets = listOf("gemini-flash-latest", "gemini-2.5-flash", "gemini-2.5-flash-lite", "gemini-2.5-pro"),
        authMode = "GEMINI", keyPage = "aistudio.google.com/apikey",
    )
    val GROQ = ProviderSpec(
        id = "groq", name = "Groq", kind = ProviderKind.CHAT_COMPLETIONS,
        baseUrl = "https://api.groq.com/openai/v1/",
        freeTier = true, keyHint = "gsk_…", defaultModel = "llama-3.3-70b-versatile",
        modelPresets = listOf("llama-3.3-70b-versatile", "llama-3.1-8b-instant", "openai/gpt-oss-120b", "openai/gpt-oss-20b"),
        keyPage = "console.groq.com/keys",
    )
    val OPENROUTER = ProviderSpec(
        id = "openrouter", name = "OpenRouter", kind = ProviderKind.CHAT_COMPLETIONS,
        baseUrl = "https://openrouter.ai/api/v1/",
        freeTier = true, keyHint = "sk-or-…", defaultModel = "openrouter/free",
        modelPresets = listOf("openrouter/free", "deepseek/deepseek-chat-v3-0324:free", "meta-llama/llama-3.3-70b-instruct:free", "qwen/qwen3-235b-a22b:free"),
        keyPage = "openrouter.ai/keys",
    )
    val DEEPSEEK = ProviderSpec(
        id = "deepseek", name = "DeepSeek", kind = ProviderKind.CHAT_COMPLETIONS,
        baseUrl = "https://api.deepseek.com/v1/",
        freeTier = false, keyHint = "sk-…", defaultModel = "deepseek-chat",
        modelPresets = listOf("deepseek-chat", "deepseek-reasoner"),
        keyPage = "platform.deepseek.com/api_keys",
    )
    val QWEN = ProviderSpec(
        id = "qwen", name = "Qwen", kind = ProviderKind.CHAT_COMPLETIONS,
        baseUrl = "https://dashscope-intl.aliyuncs.com/compatible-mode/v1/",
        freeTier = false, keyHint = "sk-…", defaultModel = "qwen-plus",
        modelPresets = listOf("qwen-plus", "qwen-turbo", "qwen-max", "qwen3-235b-a22b"),
        keyPage = "modelstudio.console.alibabacloud.com",
    )
    val OPENAI = ProviderSpec(
        id = "openai", name = "OpenAI", kind = ProviderKind.OPENAI_RESPONSES,
        baseUrl = "", freeTier = false, keyHint = "sk-…", defaultModel = "gpt-6.3-astra",
        modelPresets = listOf("gpt-6.3-astra", "gpt-6.2-sol", "gpt-6.1-terra", "gpt-6-luna"), authMode = "API_KEY", keyPage = "platform.openai.com/api-keys",
    )
    val CLAUDE = ProviderSpec(
        id = "claude", name = "Claude", kind = ProviderKind.CLAUDE,
        baseUrl = "", freeTier = false, keyHint = "sk-ant-…", defaultModel = "claude-opus-5-5",
        modelPresets = listOf("claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-5-5", "claude-fable-5-1"), authMode = "CLAUDE", keyPage = "console.anthropic.com",
    )
    val GROK = ProviderSpec(
        id = "grok", name = "Grok (xAI)", kind = ProviderKind.CHAT_COMPLETIONS,
        baseUrl = "https://api.x.ai/v1/",
        freeTier = false, keyHint = "xai-…", defaultModel = "grok-4",
        modelPresets = listOf("grok-4", "grok-4-fast"),
        authMode = "GROK", keyPage = "console.x.ai",
    )
    /** Any other OpenAI-compatible server; the base URL is entered per key entry. */
    val CUSTOM = ProviderSpec(
        id = "custom", name = "Custom server", kind = ProviderKind.CHAT_COMPLETIONS,
        baseUrl = "", freeTier = false, keyHint = "sk-…", defaultModel = "",
        modelPresets = emptyList(), authMode = "COMPATIBLE",
    )

    /** Free-tier providers first: that is the order Mohammed picks from. */
    val ALL: List<ProviderSpec> = listOf(GEMINI, GROQ, OPENROUTER, DEEPSEEK, QWEN, OPENAI, CLAUDE, GROK, CUSTOM)

    fun byId(id: String): ProviderSpec? = ALL.firstOrNull { it.id == id.trim().lowercase() }

    /** A role/fallback provider name: a vault id ("deepseek") or a legacy AuthMode name ("GEMINI"). */
    fun byName(name: String): ProviderSpec? {
        val n = name.trim()
        if (n.isEmpty()) return null
        return byId(n) ?: ALL.firstOrNull { it.authMode.equals(n, ignoreCase = true) }
    }

    /** The provider a legacy AuthMode's keys belong to; null for the ChatGPT plan sign-in. */
    fun forAuthMode(mode: String): ProviderSpec? = ALL.firstOrNull { it.authMode == mode }

    /** The known provider behind a compatible base URL, so its keys group under its own name. */
    fun forBaseUrl(baseUrl: String): ProviderSpec? =
        ALL.firstOrNull { it.baseUrl.isNotEmpty() && it.baseUrl == baseUrl }
}
