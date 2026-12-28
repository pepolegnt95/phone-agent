package com.phoneuse.app

import com.phoneuse.i18n.tr
import com.phoneuse.keys.ApiKeyEntry
import com.phoneuse.keys.KeyFailure
import com.phoneuse.keys.KeyRotation
import com.phoneuse.keys.ProviderKind
import com.phoneuse.keys.ProviderSpec
import com.phoneuse.model.ChatCompletionsClient
import com.phoneuse.model.ClaudeClient
import com.phoneuse.model.ModelException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/**
 * "Test connection" for one vault key: one tiny models-list request (no tokens spent), reported
 * in the app language. The key itself is never in the result, a log, or an error message.
 */
object KeyConnectionTest {

    data class Result(val ok: Boolean, val message: String, val models: List<String> = emptyList())

    suspend fun test(spec: ProviderSpec, entry: ApiKeyEntry, http: OkHttpClient): Result =
        withContext(Dispatchers.IO) {
            try {
                val models = when (spec.kind) {
                    ProviderKind.CLAUDE -> ClaudeClient.listModels(ClaudeClient.sdkClient(entry.key))
                    ProviderKind.OPENAI_RESPONSES ->
                        com.phoneuse.auth.PlanModels.list(http, entry.key).filter { ModelProviders.openAiChatModel(it) }
                    ProviderKind.CHAT_COMPLETIONS -> {
                        val base = entry.baseUrl.trim().ifBlank { spec.baseUrl }
                        if (base.isBlank()) {
                            return@withContext Result(
                                false,
                                tr("Enter the server address first.", "서버 주소를 먼저 입력해 주세요."),
                            )
                        }
                        ChatCompletionsClient.listModels(
                            ChatCompletionsClient.Endpoint(base, tr("Check your API key", "API 키를 확인해 주세요")),
                            entry.key, http,
                        ).filter { ModelProviders.chatCapable(it) }
                    }
                }
                Result(
                    true,
                    tr("Connected. The key works.", "연결됐어요. 키가 동작해요.") +
                        if (models.isNotEmpty()) " " + tr("Models found:", "찾은 모델:") + " " + models.size else "",
                    models,
                )
            } catch (e: ModelException) {
                Result(false, failureMessage(e))
            } catch (e: Exception) {
                Result(false, tr("Couldn't reach the provider. Check your internet connection.", "제공자에 연결하지 못했어요. 인터넷 연결을 확인해 주세요."))
            }
        }

    private fun failureMessage(e: ModelException): String = when (KeyRotation.classify(e)) {
        KeyFailure.AUTH -> tr(
            "The provider refused this key. Check that it is copied in full and belongs to this provider.",
            "제공자가 이 키를 거부했어요. 전체가 복사됐는지, 이 제공자의 키인지 확인해 주세요.",
        )
        KeyFailure.RATE_LIMIT -> tr(
            "The key works but is rate limited right now. Try again in a few minutes.",
            "키는 동작하지만 지금 속도 제한에 걸렸어요. 몇 분 뒤 다시 시도해 주세요.",
        )
        KeyFailure.QUOTA -> tr(
            "This key's quota or balance is used up.",
            "이 키의 할당량이나 잔액이 다 됐어요.",
        )
        KeyFailure.OTHER -> tr(
            "Connection failed. Check the server address and your internet connection.",
            "연결에 실패했어요. 서버 주소와 인터넷 연결을 확인해 주세요.",
        )
    }
}
