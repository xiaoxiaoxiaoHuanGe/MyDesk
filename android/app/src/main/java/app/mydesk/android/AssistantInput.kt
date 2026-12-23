package app.mydesk.android

import java.util.UUID
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal const val AssistantProxy = "http://127.0.0.1:17891"

internal data class AssistantConfig(
    val baseUrl: String = "https://api.openai.com/v1",
    val model: String = "gpt-6.2-sol",
    val proxy: String = AssistantProxy,
    val configured: Boolean = false
) {
    fun payload(key: String): JsonObject {
        val url = baseUrl.trim().toHttpUrlOrNull()
        require(url != null && url.isHttps && url.encodedUsername.isEmpty() && url.encodedPassword.isEmpty()
            && url.query == null && url.fragment == null) { "请填写 HTTPS API 地址，凭据只填在密钥栏" }
        return buildJsonObject {
            put("base_url", baseUrl.trim().trimEnd('/'))
            put("proxy", proxy.trim())
            put("model", model.trim())
            if (key.isNotBlank()) put("api_key", key.trim())
        }
    }

    companion object {
        fun from(data: JsonObject) = AssistantConfig(
            baseUrl = data.text("base_url", "https://api.openai.com/v1"),
            model = data.text("model", ""),
            proxy = data.text("proxy", AssistantProxy),
            configured = data.text("configured") == "true"
        )
    }
}

internal fun assistantChatRequest(session: String, message: String, localIp: String, retry: JsonObject? = null): JsonObject {
    val text = message.trim()
    require(text.length in 1..2000) { "请输入 1 到 2000 个字符" }
    if (retry != null && retry.text("session_id", "") == session && retry.text("text", "") == text) return retry
    return buildJsonObject {
        put("request_id", UUID.randomUUID().toString())
        if (session.isNotEmpty()) put("session_id", session)
        put("text", text)
        if (localIp.isNotBlank() && Regex("(?i)ip|代理|出口|网络地址|公网|归属地").containsMatchIn(text)) {
            put("ip", localIp.take(1000))
        }
    }
}

internal fun assistantPlanDecision(session: String, confirmation: String, replace: Boolean, retry: JsonObject? = null): JsonObject {
    require(session.isNotBlank() && confirmation.isNotBlank()) { "请重新打开对话，确认当前计划" }
    if (retry != null && retry.text("session_id", "") == session &&
        retry.text("confirm_id", "") == confirmation && retry.text("replace") == replace.toString()) return retry
    return buildJsonObject {
        put("session_id", session)
        put("request_id", UUID.randomUUID().toString())
        put("confirm_id", confirmation)
        put("replace", replace)
    }
}

internal fun assistantError(error: Exception): String = when (error) {
    is ApiError -> when (error.status) {
        404 -> "服务或对话不可用，请检查服务器版本与设置"
        413 -> "录音过长，请分段发送"
        else -> error.message?.replace("设置 → AI 助手","工具 → 设置 → MyAgent") ?: "助手服务暂时不可用"
    }
    is IllegalArgumentException -> error.message ?: "请检查输入"
    is java.io.IOException -> "连接中断，请检查网络后重试"
    else -> "操作未完成，请稍后重试"
}
