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
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Base64

internal suspend fun AppGraph.assistantCall(
    session: MyDeskApi, action: String, body: JsonObject = buildJsonObject { }
): JsonObject {
    if (assistantSession() !== session) throw CancellationException("登录状态已更新")
    val payload=if(action=="engine")JsonObject(body+("runtime_protocol" to JsonPrimitive(2))) else body
    return inboxRequest("/api/assistant/$action", "POST", payload)
}

internal data class AssistantLine(
    val user: Boolean,
    val text: String,
    val confirmation: String = "",
    val steps: Boolean = false,
    val evidence: String = "",
    val operationId: String = "",
    val report: String = "",
    val usage: JsonObject? = null,
    val model: String = "",
    val elapsedMs:Long?=null,
    val outcome:String="",
    val images:List<String> = emptyList(),
    val effort: String = "",
    val voiceId: String = "",
    val voiceSeconds: Int = 0
)

private fun JsonObject.assistantLine(key: String) = AssistantLine(
    user = text("role") == "user",
    text = text(key, ""),
    confirmation = text("confirm_id", ""),
    steps = text("steps") == "true",
    evidence = text("evidence", ""),
    operationId = text("operation_id", ""),
    report = text("report", ""),
    usage = this["usage"] as? JsonObject,
    model = text("model",""),
    elapsedMs=text("elapsed_ms","").toLongOrNull(),
    outcome=text("outcome",""),
    images=(this["images"] as? JsonArray).orEmpty().mapNotNull {
        (it as? JsonPrimitive)?.content?.takeIf(pictureId::matches)
    }.distinct(),
    effort = text("effort",""),
    voiceId = text("voice_id",""),
    voiceSeconds = text("voice_seconds","").toIntOrNull() ?: 0
)

private fun AppGraph.refreshAfterAssistantChange(session: MyDeskApi) {
    // Keep a successful receipt even if the subsequent dashboard refresh is offline.
    scope.launch {
        if (assistantSession() === session) {
            try {
                if (!sync()) requestSync()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (assistantSession() === session) requestSync()
            }
        }
    }
}

internal class AssistantModel(
    private val active: () -> Boolean = { true },
    private val refresh: () -> Unit = {},
    private val call: suspend (String, JsonObject) -> JsonObject
) : ViewModel() {
    var lines by mutableStateOf(emptyList<AssistantLine>())
        private set
    var sessions by mutableStateOf(emptyList<JsonObject>())
        private set
    var archived by mutableStateOf(false)
        private set
    var history by mutableStateOf(false)
        private set
    var draft by mutableStateOf("")
    var progress by mutableStateOf("")
        private set
    var error by mutableStateOf("")
    private var failedRequest by mutableStateOf<JsonObject?>(null)
    private var voiceDraft by mutableStateOf<String?>(null)
    val retry get() = failedRequest?.takeIf {
        "text" !in it || voiceDraft == draft || it.text("text") == draft.trim() && it["attachment"] == attachment
    }
    private var sessionId = ""
        set(value) {
            if(field!=value || value.isEmpty()) pictures.clear()
            field=value
        }
    var engine by mutableStateOf(JsonObject(emptyMap()))
        private set
    var attachment by mutableStateOf<JsonObject?>(null)
    var live by mutableStateOf<JsonObject?>(null)
        private set
    var controlBusy by mutableStateOf(false)
        private set
    var attached = true
    var enginePanel by mutableStateOf(false)
    private var useDsh = false
    val supportsTasks get() = engine.text("engine") in setOf("Codex","DSH","DeepSeek")
    val hasSession get() = sessionId.isNotBlank()
    private var job: Job? = null
    val busy get() = progress.isNotEmpty()

    constructor(graph: AppGraph, session: MyDeskApi) : this(
        active = { graph.assistantSession() === session },
        refresh = { graph.refreshAfterAssistantChange(session) },
        call = { action, body -> graph.assistantCall(session, action, body) }
    ) {
        viewModelScope.launch {
            graph.state.first { !it.authenticated || graph.assistantSession() !== session }
            job?.cancel()
            clear()
            sessions = emptyList()
        }
    }

    private fun run(label: String, block: suspend () -> Unit) {
        if (busy || !active()) return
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
        failedRequest = null
        voiceDraft = null
        attachment = null
        enginePanel = false
        live = null
    }

    fun connectEngine() {
        attached = true
        if (busy) return
        useDsh = true
        run("正在连接") {
            val info = try {
                call("engine", buildJsonObject { put("op", "status") })
            } catch (e: ApiError) {
                if (e.status == 404 || e.status == 400 && e.message.orEmpty().contains("不支持")) {
                    useDsh = false
                    return@run
                }
                throw e
            }
            engine = info
            val row = info["active"] as? JsonObject ?: live ?: return@run
            val id = row.text("session_id", "")
            if (id.isBlank()) return@run
            val messages = call("history", buildJsonObject { put("session_id", id) }).rows("messages")
            sessionId = id
            history = false
            if (info["active"] !is JsonObject) {
                lines = messages.map { it.assistantLine("text") }
                live = null
                return@run
            }
            follow(row, messages.map { it.assistantLine("text") } + row.assistantLine("text").copy(user=true))
        }
    }

    fun selectProvider(provider: String) = run("正在切换") {
        val result = call("engine", buildJsonObject { put("op","select");put("provider",provider) })
        val typed = draft
        clear()
        draft = typed
        engine = result
    }

    fun settings(body: JsonObject, saved: () -> Unit = {}) = run("正在检查") {
        engine = call("engine",body)
        saved()
    }

    val pictures by lazy {
        PictureStore(viewModelScope) { id ->
            require(pictureId.matches(id))
            if(!active()) throw CancellationException("登录状态已更新")
            val sid=sessionId
            val result=call("files",buildJsonObject {put("session_id",sid);put("media",id)})
            if(!active() || sid!=sessionId) throw CancellationException("会话已切换")
            result.text("data","")
        }
    }

    suspend fun files(name: String? = null) = call("files",buildJsonObject {
        put("session_id",sessionId)
        if (name != null) put("name",name)
    })

    fun control(action: String, approve: Boolean = false, supplement: String = "") {
        val current = live ?: return
        if (action=="decision" && (supplement.isBlank() || supplement!=current.text("approval_id"))) {
            error="审批内容已更新，请重新核对"
            return
        }
        if (controlBusy) return
        controlBusy = true
        viewModelScope.launch {
            try {
                val body = buildJsonObject {
                    put("request_id",current.text("request_id"))
                    if (action=="decision") {
                        put("approval_id",current.text("approval_id"));put("approve",approve)
                    }
                    if (action=="amend") {
                        put("amend_id",java.util.UUID.randomUUID().toString());put("text",supplement.trim())
                    }
                }
                call(action,body)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                error = assistantError(e)
            } finally { controlBusy = false }
        }
    }

    private suspend fun follow(first: JsonObject, base: List<AssistantLine>) {
        var data=first
        var failures=0
        sessionId=data.text("session_id")
        val target=buildJsonObject {put("request_id",first.text("request_id"))}
        while (active()) {
            val state=data.text("state")
            val updates=(data["amendments"] as? JsonArray).orEmpty().mapNotNull {
                (it as? JsonPrimitive)?.content?.let { value -> AssistantLine(true,value) }
            }
            val message=data.text("reply","")
            val pending=state in listOf("running","queued","approval")
            val currentBase = if (base.lastOrNull()?.voiceId?.isNotBlank() == true && data.text("voice_id","") == base.last().voiceId)
                base.dropLast(1) + base.last().copy(text=data.text("text","")) else base
            lines=currentBase + updates + if (message.isBlank() || state=="approval" ||
                (pending && (message.contains("以下为完整 Bash 程序") || data.text("approval_id","").isNotBlank())))
                emptyList() else listOf(data.assistantLine("reply"))
            live=if (pending) data else null
            if (!pending) {
                (data["cost"] as? JsonObject)?.let { engine=JsonObject(engine+("cost" to it)) }
                if (data.text("changed")=="true") refresh()
                return
            }
            progress=data.text("progress","正在处理")
            if (!attached) return
            delay(if (state=="approval") 1200 else 550)
            try {
                data=call("progress",target)
                failures=0
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                if (++failures>=4) {
                    error="连接中断，任务可能仍在运行。请重新连接查看。"
                    return
                }
                progress="正在重新连接"
                delay(1000L*failures)
            }
        }
    }

    fun toggleHistory() {
        if (history) {
            history = false
            error = ""
            return
        }
        history = true
        loadHistory(false)
    }

    fun loadHistory(showArchived:Boolean) {
        run("正在加载历史记录") {
            val rows=call("history",buildJsonObject {put("archived",showArchived)}).rows("sessions")
            archived=showArchived
            sessions=rows
        }
    }

    fun archive(ids:Set<String>) = run(if(archived)"正在恢复" else "正在归档") {
        call("archive",buildJsonObject {
            put("ids",JsonArray(ids.map {JsonPrimitive(it)}))
            put("archived",!archived)
        })
        sessions=sessions.filterNot {it.text("id") in ids}
        sessions=call("history",buildJsonObject {put("archived",archived)}).rows("sessions")
    }

    fun open(id: String) = run("正在打开对话") {
        val data = call("history", buildJsonObject { put("session_id", id) })
        check(data.text("session_id", "") == id)
        clear()
        sessionId = id
        lines = data.rows("messages").map { it.assistantLine("text") }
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
        if (request == retry) run("正在重试") { submit(request, keepDraft = voiceDraft == draft) }
    }

    private suspend fun submit(request: JsonObject, keepDraft: Boolean = false) {
        val voice = "audio" in request
        val streaming = voice || (useDsh && "text" in request)
        if (streaming && !supportsTasks) {
            error="请先重新连接 MyAgent"
            return
        }
        val payload = if (streaming && "provider" !in request) buildJsonObject {
            request.forEach { (k,v) -> put(k,v) }
            put("provider",engine.text("provider"))
            if (!keepDraft) attachment?.let { put("attachment",it) }
        } else request
        val question = request.text("text", if (request.text("replace") == "true") "替换为新计划" else "保留原计划")
        val previous = lines
        val sentDraft = draft.takeIf { "text" in request && !keepDraft }
        failedRequest = null
        voiceDraft = null
        if (sentDraft != null) draft = ""
        val filename = (payload["attachment"] as? JsonObject)?.text("name", "")
        lines = previous + if (voice) AssistantLine(true, "", voiceId=request.text("request_id"), voiceSeconds=request.text("voice_seconds").toInt()) else AssistantLine(true, if (filename.isNullOrBlank()) question else "$question\n📎 $filename")

        val response = try {
            call(if (streaming) "start" else "chat", payload).also {
                check(it.text("session_id", "").isNotEmpty() && (if (streaming) it.text("request_id","").isNotBlank()
                    else it.text("reply", "").isNotBlank()))
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            // The server may have accepted the request. Retry the same UUID until the user edits it.
            lines = previous
            if (sentDraft != null && draft.isEmpty()) draft = sentDraft
            if (keepDraft) voiceDraft = draft
            failedRequest = payload
            throw e
        }
        sessionId = response.text("session_id")
        if (streaming) {
            if (!keepDraft) attachment = null
            if (voice) lines = previous + response.assistantLine("text").copy(user=true)
            follow(response,lines)
            return
        }
        lines = lines + response.assistantLine("reply")
        if (response.text("changed") == "true") refresh()
    }

    var playingVoice by mutableStateOf("")
    fun stopVoice(id: String) {
        if (playingVoice == id) playingVoice = ""
    }

    suspend fun voiceBytes(id: String): ByteArray {
        val result = call("files", buildJsonObject {
            put("session_id", sessionId)
            put("voice_id", id)
        })
        return withContext(Dispatchers.Default) { Base64.getDecoder().decode(result.text("audio")) }
    }

    fun transcribe(recording: ByteArray, sendNow: Boolean, ip: String, seconds: Int = 1) =
        run(if (sendNow) "正在理解语音" else "正在转写语音") {
        val encoded = withContext(Dispatchers.Default) { Base64.getEncoder().encodeToString(recording) }
        if (sendNow) {
            submit(buildJsonObject {
                put("request_id", java.util.UUID.randomUUID().toString())
                if (sessionId.isNotBlank()) put("session_id", sessionId)
                put("audio", encoded)
                put("voice_seconds", seconds.coerceIn(1,60))
                if (ip.isNotBlank()) put("ip", ip.take(1000))
            }, keepDraft = true)
        } else {
            val data = call("transcribe", buildJsonObject { put("audio", encoded) })
            val words = data.text("text", "").trim()
            require(words.isNotEmpty()) { "没有识别出内容，请重试" }
            draft = if (draft.isBlank()) words else draft.trimEnd() + " " + words
        }
    }
}
