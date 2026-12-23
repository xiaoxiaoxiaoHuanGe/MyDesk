package app.mydesk.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import java.time.LocalTime
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal const val ManagementTitle = "MyAgent 管理"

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
    ask: (String) -> Unit,
    open: (String) -> Unit,
    request: suspend (JsonObject) -> JsonObject
) {
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<JsonObject?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var feedback by remember { mutableStateOf("") }
    var tab by rememberSaveable(operationId) { mutableStateOf(if (operationId.isEmpty()) "概况" else "记录") }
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
                require(result.text("online") in setOf("true", "false")) { "请升级服务器后使用 MyAgent 管理" }
                state = result
                feedback = result.text("message", "")
                if (body.text("op") == "remember") memory = ""
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                error = when {
                    failure is ApiError && failure.status in listOf(404, 405) -> "请升级服务器后使用 MyAgent 管理"
                    writing -> assistantError(failure) + "。请刷新核对结果。"
                    else -> assistantError(failure)
                }
            } finally {
                busy = false
            }
        }
    }
    fun refresh() = submit(managementBody("status"))
    LaunchedEffect(operationId) { refresh() }
    pending?.let { item ->
        AlertDialog(onDismissRequest = { pending = null }, title = { Text(item.title) },
            text = { Text(item.detail, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton({ pending = null; submit(item.body) }, enabled = !busy) { Text(item.action) } },
            dismissButton = { TextButton({ pending = null }) { Text("取消") } })
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val snapshot = state
            Text(when {
                snapshot == null -> if (busy) "正在读取值守状态" else "暂时无法读取值守状态"
                snapshot.text("online") != "true" -> "服务离线"
                else -> snapshot.text("mode") + " · " + date(snapshot.text("updated_at"), zone)
            }, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(::refresh, enabled = !busy) { Text("刷新") }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        if (feedback.isNotBlank()) Text(feedback, color = MaterialTheme.colorScheme.primary)
        val data = state ?: return@Column
        val online = data.text("online") == "true"
        val enabled = online && !busy && error.isBlank()
        val paused = data.text("paused") != "false"
        val events = data.rows("events")
        val approvals = events.count { it.text("approval") == "true" }
        val policies = data.rows("policies")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("概况", "权限", "记录", "偏好").forEach { label ->
                FilterChip(tab == label, { tab = label; feedback = "" },
                    label = { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Text(label) } },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp))
            }
        }
        Spacer(Modifier.height(12.dp))
        key(tab, operationId) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (tab) {
                    "概况" -> {
                        if (approvals > 0) item {
                            WorkbenchLink("有 $approvals 项操作待确认", "查看目标和影响") { tab = "记录" }
                        }
                        item {
                            DeskCard("自动处理") {
                                Text("已授权 ${policies.count { it.text("enabled") == "true" }} 项 · 今日模型调用 ${data.text("usage")} / ${data.text("budget")} 次")
                                val label = if (paused) "恢复自动操作" else "暂停自动操作"
                                DeskOutlinedButton({
                                    pending = AgentConfirmation(label + "？",
                                        if (paused) "已授权的签到重试、服务恢复和已开启的简报将恢复运行。"
                                        else "暂停派发新操作和简报，取消等待确认和待派发的请求。已派发的操作继续核对结果。",
                                        if (paused) "确认恢复" else "确认暂停",
                                        managementBody("settings") { put("paused", !paused) })
                                }, Modifier.fillMaxWidth(), enabled = enabled && data.text("paused") in setOf("true", "false")) {
                                    Text(label)
                                }
                            }
                        }
                        items(data.rows("hosts")) { host -> AgentHostCard(host, zone, ask) }
                        item {
                            DeskCard("接入范围") {
                                val tools = (data["tools"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                                Text(tools.joinToString(" · ").ifBlank { "尚无接入记录" })
                                TextButton({ ask("北京和洛杉矶现在怎么样？昨晚还有哪些问题需要处理？") }) { Text("询问 MyAgent") }
                            }
                        }
                    }
                    "权限" -> {
                        if (policies.isEmpty()) item { Text("暂无可授权的任务或服务") }
                        items(policies) { policy -> AgentPolicyCard(policy, enabled) { pending = it } }
                    }
                    "记录" -> {
                        if (operationId.isNotEmpty() && events.none { it.text("id") == operationId }) {
                            item { Text("近期记录中未找到该请求，请稍后刷新。") }
                        }
                        if (events.isEmpty() && operationId.isEmpty()) item { Text("暂无事件记录") }
                        items(events.sortedByDescending { it.text("id") == operationId }) { event ->
                            AgentEventCard(event, zone, enabled, paused, event.text("id") == operationId, open) { pending = it }
                        }
                    }
                    "偏好" -> {
                        item { AgentPreferences(data, zone, enabled, ::submit) }
                        item {
                            DeskCard("记忆") {
                                DeskTextField(memory, { memory = it }, Modifier.fillMaxWidth(), enabled = enabled,
                                    label = { Text("添加偏好或别名") },
                                    supportingText = { Text("请勿保存密码、验证码或登录信息") },
                                    isError = memory.trim().length > 300, maxLines = 4)
                                DeskButton({
                                    pending = AgentConfirmation("保存到 MyAgent？", memory.trim(), "确认保存",
                                        managementBody("remember") { put("text", memory.trim()) })
                                }, enabled = enabled && memory.trim().length in 1..300) { Text("添加记忆") }
                            }
                        }
                        items(data.rows("memories")) { row ->
                            DeskCard("") {
                                Text(row.text("text"))
                                TextButton({
                                    pending = AgentConfirmation("删除这条记忆？", row.text("text"), "确认删除",
                                        managementBody("forget", row.text("id")))
                                }, enabled = enabled && row.text("id", "").isNotBlank()) { Text("删除") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AgentHostCard(host: JsonObject, zone: String, ask: (String) -> Unit) {
    var expanded by rememberSaveable(host.text("id")) { mutableStateOf(false) }
    DeskCard(host.text("name"), headerAction = {
        DeskStateBadge(when (host.text("status")) {
            "up" -> "在线"
            "down" -> "离线"
            "stale" -> "采样已过期"
            else -> "待核实"
        }, host.text("status") != "up")
    }) {
        Text(host.text("summary"))
        Text(date(host.text("updated_at"), zone), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        val detail = host.text("detail", "")
        if (expanded && detail.isNotBlank()) SelectionContainer { Text(detail) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (detail.isNotBlank()) TextButton({ expanded = !expanded }) { Text(if (expanded) "收起" else "服务详情") }
            TextButton({ ask(serverQuestion(host.text("name"))) }) { Text("询问 MyAgent") }
        }
    }
}

internal fun serverQuestion(name: String) =
    "请只读检查服务器「${name.take(100)}」的服务状态、近期变更和异常记录，哪些问题仍未解决？"

@Composable
private fun AgentPolicyCard(policy: JsonObject, enabled: Boolean, confirm: (AgentConfirmation) -> Unit) {
    val allowed = policy.text("enabled") == "true"
    val available = policy.text("available") == "true"
    val label = if (allowed) "撤销授权" else "授权"
    val name = policy.text("name")
    val detail = policy.text("detail", "")
    val id = policy.text("id", "")
    DeskCard(name, headerAction = {
        DeskStateBadge(when {
            allowed && !available -> "已授权 · 不可用"
            allowed -> "已授权"
            !available -> "暂不可用"
            else -> "仅观察"
        })
    }) {
        Text(detail)
        if (available || allowed) DeskOutlinedButton({
            val impact = if (allowed) "停止自动处理此项，已发出的操作无法撤回。"
                else "符合以上条件时将自动执行，无需逐次确认。"
            confirm(AgentConfirmation("$label · $name", "$detail\n\n$impact",
                if (allowed) "确认撤销" else "确认授权", managementBody("policy", id) { put("enabled", !allowed) }))
        }, enabled = enabled && id.isNotBlank() && (allowed || detail.isNotBlank())) { Text(label) }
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

@Composable
private fun AgentPreferences(data: JsonObject, zone: String, enabled: Boolean, send: (JsonObject) -> Unit) {
    var brief by rememberSaveable(data.text("brief")) { mutableStateOf(data.text("brief") == "true") }
    var time by rememberSaveable(data.text("brief_time")) { mutableStateOf(data.text("brief_time")) }
    var start by rememberSaveable(data.text("quiet_start")) { mutableStateOf(data.text("quiet_start")) }
    var end by rememberSaveable(data.text("quiet_end")) { mutableStateOf(data.text("quiet_end")) }
    var budget by rememberSaveable(data.text("budget")) { mutableStateOf(data.text("budget")) }
    val limit = budget.toIntOrNull() ?: -1
    val changes = managementBody("settings") {
        if (brief.toString() != data.text("brief")) put("brief", brief)
        if (time != data.text("brief_time")) put("brief_time", time)
        if (start != data.text("quiet_start")) put("quiet_start", start)
        if (end != data.text("quiet_end")) put("quiet_end", end)
        if (limit.toString() != data.text("budget")) put("budget", limit)
    }
    DeskCard("简报与静默时段") {
        Text(zone, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("每日简报", Modifier.weight(1f))
            Switch(brief, { brief = it }, enabled = enabled)
        }
        if (brief) AgentTime("发送时间", time, enabled) { time = it }
        AgentTime("静默开始", start, enabled) { start = it }
        AgentTime("静默结束", end, enabled) { end = it }
        DeskTextField(budget, { budget = it }, Modifier.fillMaxWidth(), enabled = enabled,
            label = { Text("每日模型调用上限") }, supportingText = { Text("今日已使用 ${data.text("usage")} 次，上限可设 1 至 10000 次") },
            singleLine = true, isError = limit !in 1..10000, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        DeskButton({ send(changes) }, enabled = enabled && limit in 1..10000 && changes.size > 1) { Text("保存设置") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AgentTime(label: String, value: String, enabled: Boolean, change: (String) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        TextButton({ editing = true }, enabled = enabled) { Text(value) }
    }
    if (editing) {
        val old = runCatching { LocalTime.parse(value) }.getOrDefault(LocalTime.MIDNIGHT)
        val clock = rememberTimePickerState(initialHour = old.hour, initialMinute = old.minute, is24Hour = true)
        AlertDialog(onDismissRequest = { editing = false }, title = { Text(label) },
            text = { TimeInput(state = clock, modifier = Modifier.fillMaxWidth()) },
            confirmButton = { TextButton({
                change(LocalTime.of(clock.hour, clock.minute).toString())
                editing = false
            }) { Text("确定") } },
            dismissButton = { TextButton({ editing = false }) { Text("取消") } })
    }
}

@Composable
internal fun AgentServerInsights(graph: AppGraph, zone: String, ask: (String) -> Unit, manage: (String) -> Unit) {
    val session = graph.assistantSession() ?: return
    var data by remember(session) { mutableStateOf<JsonObject?>(null) }
    LaunchedEffect(session) {
        try {
            data = graph.assistantCall(session, "manage", managementBody("status"))
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // The legacy server dashboard remains usable when the optional service is absent.
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        data?.let { overview ->
            overview.rows("hosts").forEach { AgentHostCard(it, zone, ask) }
            val events = overview.rows("events").filter { event ->
                event.text("status") !in setOf("已保存", "已生成", "已允许", "已停用")
            }.take(4)
            if (events.isNotEmpty()) DeskCard("最近事件") {
                events.forEach { row ->
                    DeskSettingRow(row.text("title"), row.text("status") + " · " + date(row.text("created_at"), zone),
                        onClick = { manage(row.text("id", "")) })
                }
            }
        }
        DeskOutlinedButton({ ask("请检查北京和洛杉矶服务器的近期变更和异常记录。") }, Modifier.fillMaxWidth()) {
            Text("询问 MyAgent")
        }
    }
}
