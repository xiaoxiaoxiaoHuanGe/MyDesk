package app.mydesk.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull


private data class AgentConfirmation(
    val title: String, val detail: String, val action: String, val body: JsonObject
)

private fun managementBody(op: String, id: String = "", fields: JsonObjectBuilder.() -> Unit = {}) =
    buildJsonObject {
        put("op", op)
        if (id.isNotBlank()) put("id", id)
        fields()
    }

@Composable
internal fun AgentManagementPage(
    zone: String,
    operationId: String,
    navigate: (String) -> Unit,
    open: (String) -> Unit,
    page:String=if(operationId.isBlank())CONTROL else OP_DETAIL,
    request: suspend (JsonObject) -> JsonObject
) {
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<JsonObject?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var feedback by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<AgentConfirmation?>(null) }
    var memory by remember { mutableStateOf("") }

    fun submit(body: JsonObject) {
        val writing = body.text("op") != "status"
        if (busy || writing && (state?.text("online") != "true" || error.isNotBlank())) return
        busy = true
        feedback = ""
        error = ""
        scope.launch {
            try {
                val result = request(body)
                require(result.text("online") in setOf("true", "false")) { "请升级服务器后使用自动处理功能" }
                state = result
                feedback = result.text("message", "")
                if (body.text("op") == "remember") memory = ""
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                error = when {
                    failure is ApiError && failure.status in listOf(404, 405) -> "请升级服务器后使用自动处理功能"
                    writing -> assistantError(failure) + "。请刷新核对结果。"
                    else -> assistantError(failure)
                }
            } finally {
                busy = false
            }
        }
    }
    fun refresh() = submit(managementBody("status"))
    LaunchedEffect(page,operationId) { refresh() }
    pending?.let { item ->
        AlertDialog(onDismissRequest = { pending = null }, title = { Text(item.title) },
            text = { Text(item.detail, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton({ pending = null; submit(item.body) }, enabled = !busy) { Text(item.action) } },
            dismissButton = { TextButton({ pending = null }) { Text("取消") } })
    }
    Column(Modifier.fillMaxSize().padding(horizontal=16.dp)) {
        if(busy && state==null)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(error.isNotBlank() || state?.text("online")=="false") {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text(error.ifBlank {"服务离线"},Modifier.weight(1f),color=MaterialTheme.colorScheme.error)
                TextButton(::refresh,enabled=!busy){Text("刷新")}
            }
        }
        if(feedback.isNotBlank()) Text(feedback,style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary)
        val data=state ?: return@Column
        val enabled=data.text("online")=="true" && !busy && error.isBlank()
        val paused=data.text("paused")!="false"
        val events=data.rows("events")
        val policies=data.rows("policies")
        LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(vertical=12.dp),
            verticalArrangement=Arrangement.spacedBy(14.dp)) {
            when(page) {
                CONTROL -> {
                    item {
                        DeskCard("自动操作") {
                            Text(if(paused)"已暂停" else "已启用",Modifier.padding(vertical=8.dp),
                                color=MaterialTheme.colorScheme.primary)
                            val label=if(paused)"恢复自动操作" else "暂停自动操作"
                            DeskOutlinedButton({
                                pending=AgentConfirmation(label+"？",
                                    if(paused)"恢复已授权的自动操作。"
                                    else "取消等待中的自动请求，暂停新的自动操作。已经发出的操作仍会核对结果。",
                                    if(paused)"确认恢复" else "确认暂停",
                                    managementBody("settings"){put("paused",!paused)})
                            },Modifier.fillMaxWidth(),enabled=enabled && data.text("paused") in setOf("true","false")){Text(label)}
                        }
                    }
                    item {WorkbenchLink("已授权的操作",policies.count{it.text("enabled")=="true"}.toString()+" 项 · 查看或撤销"){navigate(POLICIES)}}
                }
                POLICIES -> {
                    val granted=policies.filter {it.text("enabled")=="true"}
                    if(granted.isEmpty())item { Text("暂无已授权的自动操作") }
                    items(granted,key={it.text("id")}){policy->AgentPolicyCard(policy,enabled){pending=it}}
                }
                OP_DETAIL -> {
                    val shown=events.filter {it.text("id")==operationId}
                    if(shown.isEmpty())item { Text("请求已结束或已移出近期记录") }
                    items(shown,key={it.text("id")}){event->
                        AgentEventCard(event,zone,enabled,paused,true,open){pending=it}
                    }
                }
                MEMORY->{
                    item {
                        DeskThemePanel {
                            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                                Text("自动记忆",Modifier.weight(1f),style=MaterialTheme.typography.titleSmall)
                                Switch(checked=data.text("memory_enabled","false")=="true",enabled=enabled && "memory_enabled" in data,
                                    onCheckedChange={on->submit(managementBody("memory_enabled"){put("enabled",on)})})
                            }
                            Text("对话后提炼偏好与决定，手动记录优先。整理会使用模型额度。",
                                style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    item {
                        DeskThemePanel {
                            DeskTextField(memory,{memory=it},Modifier.fillMaxWidth(),enabled=enabled,
                                label={Text("添加偏好或别名")},supportingText={Text("请勿保存密码、验证码或登录信息")},
                                isError=memory.trim().length>300,maxLines=4)
                            DeskButton({
                                pending=AgentConfirmation("保存到 MyAgent？",memory.trim(),"确认保存",
                                    managementBody("remember"){put("text",memory.trim())})
                            },Modifier.fillMaxWidth(),enabled=enabled && memory.trim().length in 1..300){Text("添加记忆")}
                        }
                    }
                    items(data.rows("memories"),key={it.text("id")}){row->
                        val id=row.text("id","")
                        var editing by remember(row){mutableStateOf(false)}
                        var value by remember(row){mutableStateOf(row.text("text"))}
                        DeskThemePanel {
                            Text(if(row.text("auto")=="true")"自动 · "+row.text("kind","记忆") else "手动",
                                style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(6.dp))
                            if(editing)DeskTextField(value,{value=it},Modifier.fillMaxWidth(),maxLines=6,
                                isError=value.trim().length !in 1..300,label={Text("编辑记忆")})
                            else Text(row.text("text"))
                            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){
                                if(editing){
                                    TextButton({editing=false;value=row.text("text")}){Text("取消")}
                                    TextButton({submit(managementBody("edit_memory",id){put("text",value.trim())})},
                                        enabled=enabled && id.isNotBlank() && value.trim().length in 1..300){Text("保存为手动记忆")}
                                }else{
                                    TextButton({editing=true},enabled=enabled && id.isNotBlank()){Text("编辑")}
                                    TextButton({pending=AgentConfirmation("删除这条记忆？",row.text("text"),"确认删除",
                                        managementBody("forget",id))},enabled=enabled && id.isNotBlank()){Text("删除")}
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AgentPolicyCard(policy:JsonObject,enabled:Boolean,confirm:(AgentConfirmation)->Unit) {
    val id=policy.text("id","")
    val name=policy.text("name")
    val detail=policy.text("detail","")
    DeskCard(name) {
        Text(detail)
        DeskOutlinedButton({confirm(AgentConfirmation("撤销授权 · "+name,
            "将停止此项自动操作，已发出的操作无法撤回。","确认撤销",managementBody("policy",id){put("enabled",false)}))},
            enabled=enabled && id.isNotBlank()){Text("撤销授权")}
    }
}

@Composable
private fun AgentEventCard(
    event: JsonObject, zone: String, enabled: Boolean, paused: Boolean, focused: Boolean,
    open: (String) -> Unit, confirm: (AgentConfirmation) -> Unit
) {
    val id = event.text("id", "")
    val approval = event.text("approval") == "true"
    val detail = event.text("detail", "")
    val title = event.text("title")
    val url = event.text("url", "").toHttpUrlOrNull()?.takeIf {
        it.isHttps && it.encodedUsername.isEmpty() && it.encodedPassword.isEmpty()
    }
    var expanded by rememberSaveable(id) { mutableStateOf(focused || approval) }
    var verify by remember(id, url) { mutableStateOf(false) }
    DeskCard(title, headerAction = { DeskStateBadge(event.text("status"), approval) }) {
        Text(date(event.text("created_at"), zone), style = MaterialTheme.typography.bodySmall)
        if (approval || expanded) {
            SelectionContainer { Text(detail) }
            if (id.isNotBlank()) Text("编号 $id", style = MaterialTheme.typography.bodySmall)
        } else if (detail.isNotBlank()) {
            Text(detail, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (approval && id.isNotBlank()) {
                TextButton({
                    confirm(AgentConfirmation("拒绝 · $title", detail, "确认拒绝", managementBody("reject", id)))
                }, enabled = enabled) { Text("拒绝") }
                DeskButton({
                    confirm(AgentConfirmation("允许本次操作？", "$title\n$detail\n\n只批准这一次请求，发出后无法撤回。",
                        "确认执行", managementBody("approve", id)))
                }, enabled = enabled && !paused && detail.isNotBlank()) { Text("允许本次") }
            } else {
                TextButton({ expanded = !expanded }) { Text(if (expanded) "收起" else "详情") }
            }
            if (url != null) TextButton({ verify = true }) { Text("重新授权") }
        }
    }
    if (verify && url != null) {
        AlertDialog(onDismissRequest = { verify = false }, title = { Text("前往 ${url.host}？") },
            text = { Text("请核实这是该服务的官方网站。只在官网完成验证，切勿把验证码发送给 MyAgent。") },
            confirmButton = { TextButton({ verify = false; open(url.toString()) }) { Text("前往验证") } },
            dismissButton = { TextButton({ verify = false }) { Text("取消") } })
    }
}
