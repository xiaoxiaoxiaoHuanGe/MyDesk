package app.mydesk.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Base64

internal suspend fun AppGraph.assistantCall(
    session: MyDeskApi, action: String, body: JsonObject = buildJsonObject { }
): JsonObject {
    if (assistantSession() !== session) throw CancellationException("登录状态已更新")
    return inboxRequest("/api/assistant/$action", "POST", body)
}

internal data class AssistantLine(
    val user: Boolean,
    val text: String,
    val confirmation: String = "",
    val steps: Boolean = false
)

internal class AssistantModel(private val graph: AppGraph, private val session: MyDeskApi) : ViewModel() {
    var lines by mutableStateOf(emptyList<AssistantLine>())
        private set
    var sessions by mutableStateOf(emptyList<JsonObject>())
        private set
    var history by mutableStateOf(false)
        private set
    var draft by mutableStateOf("")
    var progress by mutableStateOf("")
        private set
    var error by mutableStateOf("")
    var retry by mutableStateOf<JsonObject?>(null)
        private set
    private var sessionId = ""
    private var job: Job? = null
    val busy get() = progress.isNotEmpty()

    init {
        viewModelScope.launch {
            graph.state.first { !it.authenticated || graph.assistantSession() !== session }
            job?.cancel()
            clear()
            sessions = emptyList()
        }
    }

    private fun run(label: String, block: suspend () -> Unit) {
        if (busy || graph.assistantSession() !== session) return
        progress = label
        error = ""
        job = viewModelScope.launch {
            try {
                block()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                error = assistantError(e)
            } finally {
                progress = ""
            }
        }
    }

    fun clear() {
        history = false
        sessionId = ""
        lines = emptyList()
        draft = ""
        error = ""
        retry = null
    }

    fun toggleHistory() {
        if (history) {
            history = false
            error = ""
            return
        }
        history = true
        run("正在加载历史记录") {
            sessions = graph.assistantCall(session, "history").rows("sessions")
        }
    }

    fun open(id: String) = run("正在打开对话") {
        val data = graph.assistantCall(session, "history", buildJsonObject { put("session_id", id) })
        check(data.text("session_id", "") == id)
        clear()
        sessionId = id
        lines = data.rows("messages").map { row ->
            AssistantLine(row.text("role") == "user", row.text("text", ""),
                row.text("confirm_id", ""), row.text("steps") == "true")
        }
    }

    fun send(ip: String) {
        if (busy || draft.isBlank()) return
        if (draft.trim().length > 2000) {
            error = "每条消息最多 2000 个字符"
            return
        }
        val request = assistantChatRequest(sessionId, draft, ip, retry)
        run("正在处理") { submit(request) }
    }

    fun decide(id: String, replace: Boolean) {
        if (sessionId.isBlank() || id.isBlank() || busy) return
        val request = assistantPlanDecision(sessionId, id, replace, retry)
        run("正在处理") { submit(request) }
    }

    fun resend(request: JsonObject) {
        if (request == retry) run("正在重试") { submit(request) }
    }

    private suspend fun submit(request: JsonObject) {
        // The original UUID also covers ambiguous results such as losing the connection after acceptance.
        val question = request.text("text", if (request.text("replace") == "true") "替换为新计划" else "保留原计划")
        retry = request
        val response = graph.assistantCall(session, "chat", request)
        val answer = response.text("reply", "")
        val id = response.text("session_id", "")
        check(id.isNotEmpty() && answer.isNotBlank())
        sessionId = id
        lines = lines + AssistantLine(true, question) + AssistantLine(false, answer,
            response.text("confirm_id", ""), response.text("steps") == "true")
        retry = null
        if (draft.trim() == question) draft = ""
        if (response.text("changed") == "true") {
            // Keep a successful receipt even if the subsequent dashboard refresh is offline.
            graph.scope.launch {
                if (graph.assistantSession() === session) {
                    try {
                        if (!graph.sync()) graph.requestSync()
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        if (graph.assistantSession() === session) graph.requestSync()
                    }
                }
            }
        }
    }

    fun transcribe(recording: ByteArray, sendNow: Boolean, ip: String) = run("正在转写语音") {
        val encoded = withContext(Dispatchers.Default) { Base64.getEncoder().encodeToString(recording) }
        val data = graph.assistantCall(session, "transcribe", buildJsonObject { put("audio", encoded) })
        val words = data.text("text", "").trim()
        require(words.isNotEmpty()) { "没有识别出内容，请重试" }
        if (sendNow) {
            draft = words
            progress = "正在处理"
            submit(assistantChatRequest(sessionId, words, ip, retry))
        } else {
            draft = if (draft.isBlank()) words else draft.trimEnd() + " " + words
        }
    }
}
