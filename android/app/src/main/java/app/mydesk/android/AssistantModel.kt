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
import kotlinx.serialization.json.jsonPrimitive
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
    val voiceSeconds: Int = 0,
    val waveform: String = "",
    val timeline:List<RunEntry> = emptyList(),
    val turn:String = "",
    val limited:Boolean = false,
    val archivedView:Boolean = false,
    val providerSetup:JsonObject? = null
)

private fun JsonObject.assistantLine(key: String) = AssistantLine(
    user = text("role") == "user",
    providerSetup = this["provider_setup"] as? JsonObject,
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
    voiceSeconds = text("voice_seconds","").toIntOrNull() ?: 0,
    waveform = text("waveform",""),
    timeline=runEntries(), turn=text("request_id",""), limited=text("timeline_limited","")=="true"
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
    private var defaults by mutableStateOf(JsonObject(emptyMap()))
    val globalSettings get()=defaults
    var pendingProvider by mutableStateOf<JsonObject?>(null)

    suspend fun preferences(action:String,body:JsonObject):JsonObject {
        check(active()) {"登录状态已更新"}
        val value=call(action,body)
        if(!active())throw CancellationException("登录状态已更新")
        if(action=="engine"){
            val existing=selection?:if(hasSession && engine.text("model","").isNotBlank())
                buildJsonObject {for(k in listOf("provider","model","effort")) engine[k]?.let {put(k,it)}} else null
            defaults=JsonObject(value-"active")
            applyChoice(existing)
        }else if(body.text("op")!="status") refresh()
        return value
    }
    suspend fun reloadPreferences()=preferences("engine",buildJsonObject {put("op","status")})
    private var selection:JsonObject?=null
    var screenHint:JsonObject?=null
    val scopedModels get()=defaults["conversation_models"] is JsonObject
    val conversationKey get()=sessionId
    private fun applyChoice(choice:JsonObject?) {
        selection=choice
        if(choice==null) {
            if(defaults.isNotEmpty())engine=defaults
            return
        }
        val provider=choice.text("provider")
        val menu=defaults.obj("conversation_models")[provider] as? JsonArray
        engine=JsonObject(defaults+choice+buildMap {
            if(menu!=null)put("models",menu)
            put("engine",JsonPrimitive(when(provider){
                "openai"->"Codex"
                "deepseek"->"DeepSeek"
                else->defaults.rows("options").firstOrNull{it.text("id")==provider}?.text("name","其他厂商")?:"其他厂商"
            }))
        })
    }

    fun chooseConversation(provider:String,model:String,effort:String) {
        if(busy || !scopedModels)return
        val catalog=defaults.obj("conversation_models").rows(provider).firstOrNull {it.text("id")==model}
        if(catalog==null || (catalog["efforts"] as? JsonArray).orEmpty().none{it.jsonPrimitive.content==effort} ||
            defaults.rows("options").none {it.text("id")==provider && it.text("configured")=="true"}) {
            error="模型或线路不可用，请在设置中检查连接"
            return
        }
        if(provider!=engine.text("provider") && hasSession) {
            val typed=draft
            clear()
            draft=typed
        }
        applyChoice(buildJsonObject {put("provider",provider);put("model",model);put("effort",effort)})
        enginePanel=false
        error=""
    }

    private fun historyLines(rows:List<JsonObject>):List<AssistantLine> = rows.flatMap {row->
        val line=row.assistantLine("text").copy(archivedView=row.rows("timeline").isNotEmpty())
        val additions=(row["amendments"] as? JsonArray).orEmpty().mapNotNull {
            (it as? JsonPrimitive)?.content?.let {body->AssistantLine(true,body)}
        }
        additions+line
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
    private var watchingTurn = false
    var prismPhase by mutableStateOf(PrismPhase.Idle)
        private set
    var voicePeak by mutableStateOf(0)

    // The navigation and the sheet share the same job. No background worker or second poller.
    fun observeTurn(visible: Boolean) {
        watchingTurn = visible
        if(!visible)dismissFeedback(prismPhase)
        if (visible && !attached && !busy && live != null) {
            connectEngine()
            attached = false
        }
    }

    // Hold terminal feedback only while a Prism surface is actually observing.
    // Its display duration belongs to the UI, not the voice / request job.
    private fun indicate(phase: PrismPhase) {
        prismPhase = if (phase.transient && !watchingTurn) PrismPhase.Idle else phase
    }

    fun dismissFeedback(expected:PrismPhase) {
        if (expected.transient && prismPhase==expected) prismPhase=PrismPhase.Idle
    }

    var enginePanel by mutableStateOf(false)
    private var useDsh = false
    val supportsTasks get() = scopedModels || engine.text("engine") in setOf("Codex","DSH","DeepSeek")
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
                if (live != null) indicate(PrismPhase.Disconnected)
                else if (prismPhase == PrismPhase.Gathering) indicate(PrismPhase.Failed)
            } finally {
                progress = ""
            }
        }
    }

    fun clear() {
        indicate(PrismPhase.Idle)
        voicePeak = 0
        history = false
        sessionId = ""
        lines = emptyList()
        draft = ""
        error = ""
        failedRequest = null
        voiceDraft = null
        attachment = null
        applyChoice(null)
        enginePanel = false
        pendingProvider=null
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
            defaults = JsonObject(info-"active")
            applyChoice(selection)
            val row = info["active"] as? JsonObject ?: live ?: return@run
            val id = row.text("session_id", "")
            if (id.isBlank()) return@run
            val historyData = call("history", buildJsonObject { put("session_id", id) })
            val messages=historyData.rows("messages")
            applyChoice(row["selection"] as? JsonObject ?: historyData["selection"] as? JsonObject)
            sessionId = id
            history = false
            if (info["active"] !is JsonObject) {
                lines = historyLines(messages)
                live = null
                indicate(PrismPhase.Idle)
                return@run
            }
            val same=messages.any { it.text("request_id","")==row.text("request_id") }
            if(same) { // A turn may finish between the engine and history reads.
                lines=historyLines(messages)
                live=null
                indicate(PrismPhase.Idle)
            } else follow(row,historyLines(messages)+row.assistantLine("text").copy(user=true,timeline=emptyList()))
        }
    }

    fun selectProvider(provider: String) = run("正在切换") {
        val result = call("engine", buildJsonObject { put("op","select");put("provider",provider) })
        val typed = draft
        clear()
        draft = typed
        defaults = result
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
        if(action=="amend" && looksLikeCredential(supplement)){error="请勿在补充指令中发送密钥";return}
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
        val entries=TurnProgress()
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
            val silent = state=="done" && data.text("outcome","")=="silent"
            val approval=state=="approval" || (pending &&
                (message.contains("以下为完整 Bash 程序") || data.text("approval_id","").isNotBlank()))
            val public=if(approval)"" else message
            val timeline=entries.accept(data,public,pending)
            val reply=data.assistantLine("reply").copy(text=public,timeline=timeline)
            lines=currentBase + updates + if(!silent && public.isBlank() && timeline.isEmpty() && reply.images.isEmpty())
                emptyList() else listOf(reply)
            live=if (pending) data else null
            indicate(data.turnPhase())
            if (!pending) {
                (data["cost"] as? JsonObject)?.let { defaults=JsonObject(defaults+("cost" to it)) }
                applyChoice(data["selection"] as? JsonObject ?: selection)
                if(state=="done" && reply.providerSetup!=null)pendingProvider=reply.providerSetup
                if (data.text("changed")=="true") refresh()
                return
            }
            // A running task may have no status text between streamed updates.
            progress=data.text("progress","").ifBlank { "正在处理" }
            if (!attached && !watchingTurn) return
            delay(when { !attached -> 1800L; state=="approval" -> 1200L; else -> 550L })
            if (!attached && !watchingTurn) return
            try {
                val frame=call("progress",target)
                check(frame.text("request_id")==first.text("request_id") && frame.text("session_id")==sessionId)
                data=frame
                failures=0
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                indicate(PrismPhase.Disconnected)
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
        applyChoice(data["selection"] as? JsonObject)
        lines = historyLines(data.rows("messages"))
    }

    fun send(ip: String) {
        if (busy || draft.isBlank()) return
        if(looksLikeCredential(draft)){error="请到模型厂商与代理中安全填写密钥，不要发送到对话。";return}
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
            if(scopedModels) selection?.let {
                put("conversation_model",it.text("model"))
                put("conversation_effort",it.text("effort"))
            }
            screenHint?.let {put("screen",it)}
            if (!keepDraft) attachment?.let { put("attachment",it) }
        } else request
        val question = request.text("text", if (request.text("replace") == "true") "替换为新计划" else "保留原计划")
        val previous = lines
        val sentDraft = draft.takeIf { "text" in request && !keepDraft }
        failedRequest = null
        voiceDraft = null
        if (sentDraft != null) draft = ""
        val filename = (payload["attachment"] as? JsonObject)?.text("name", "")
        lines = previous + if (voice) AssistantLine(true, "", voiceId=request.text("request_id"), voiceSeconds=request.text("voice_seconds").toInt(), waveform=request.text("waveform","")) else AssistantLine(true, if (filename.isNullOrBlank()) question else "$question\n📎 $filename")

        indicate(PrismPhase.Gathering)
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
        indicate(if(response.text("confirm_id","").isNotEmpty()) PrismPhase.Approval else PrismPhase.Complete)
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

    fun sendVoice(recording: ByteArray, ip: String, seconds: Int, waveform: String) =
        run("正在理解语音") {
            val encoded = withContext(Dispatchers.Default) { Base64.getEncoder().encodeToString(recording) }
            submit(buildJsonObject {
                put("request_id", java.util.UUID.randomUUID().toString())
                if (sessionId.isNotBlank()) put("session_id", sessionId)
                put("audio", encoded)
                put("voice_seconds", seconds.coerceIn(1,60))
                put("waveform", waveform)
                if (ip.isNotBlank()) put("ip", ip.take(1000))
            }, keepDraft = true)
        }
}
