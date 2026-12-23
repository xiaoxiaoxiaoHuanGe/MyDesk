package app.mydesk.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.ui.draw.rotate
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.serialization.json.JsonObject

private fun LocalIpState.assistantSummary() = exits.joinToString("；") { result ->
    val detail = when (result.status) {
        IpExitStatus.SUCCESS -> result.ip + " " + result.location.take(100)
        IpExitStatus.TIMEOUT -> "检测超时"
        IpExitStatus.FAILED -> "检测失败"
        IpExitStatus.LOADING -> "检测中"
    }
    result.endpoint.label + " " + detail
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AssistantSheet(
    graph: AppGraph,
    localIp: LocalIpState,
    voiceOnOpen: Boolean = false,
    question: String = "",
    onQuestionHandled: () -> Unit = {},
    onOperation: (String) -> Unit = {},
    onOpenSteps: () -> Unit,
    onClose: () -> Unit
) {
    val session = graph.assistantSession() ?: return
    val model: AssistantModel = viewModel(
        key = "assistant:" + System.identityHashCode(session),
        factory = remember(session) { viewModelFactory { initializer { AssistantModel(graph, session) } } }
    )
    var full by rememberSaveable { mutableStateOf(false) }
    var startVoice by rememberSaveable(voiceOnOpen) { mutableStateOf(voiceOnOpen) }
    var recording by remember { mutableStateOf(false) }
    var suggested by remember(session) { mutableStateOf("") }
    DisposableEffect(model) {
        model.connectEngine()
        onDispose { model.attached = false }
    }
    LaunchedEffect(question, model.busy) {
        if (question.isNotBlank() && !model.busy) {
            if (model.history) model.toggleHistory()
            if (model.draft.isBlank()) model.draft = question else suggested = question
            onQuestionHandled()
        }
    }
    val ip = remember(localIp) { localIp.assistantSummary() }
    val height = LocalConfiguration.current.screenHeightDp
    val expanded = full || model.history || height < 550
    val close = {
        if (model.history) model.toggleHistory() else onClose()
    }
    LaunchedEffect(startVoice, model.busy) {
        if (startVoice && model.history && !model.busy) model.toggleHistory()
    }

    DeskModalSheet(onDismissRequest = onClose, dragDismissEnabled = !recording) {
        BackHandler(enabled = model.history || full || model.enginePanel) {
            if (model.enginePanel) model.enginePanel=false else if (model.history) model.toggleHistory() else full = false
        }
        Column(
            modifier = Modifier.fillMaxWidth().imePadding()
                .then(if (expanded) Modifier.fillMaxHeight() else Modifier.heightIn(max = (height * 0.79f).dp))
                .padding(horizontal = 16.dp).padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if(model.enginePanel) {
                EnginePanel(model.engine,model.busy,model.error,
                    { model.enginePanel=false;model.selectProvider(it) },
                    { body ->model.settings(body) },{model.enginePanel=false})
                return@Column
            }
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                val enabled=!recording && !model.busy
                if(model.isDsh && !model.history) EngineTitle(model,enabled,Modifier.weight(1f))
                else Text(if(model.history)"历史对话" else "MyAgent",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                AgentIcon(R.drawable.agent_edit,"新对话",enabled){model.clear()}
                if(!model.history) {
                    AgentIcon(R.drawable.agent_history,"历史",enabled){model.toggleHistory()}
                    if(height>=550) AgentIcon(if(full) R.drawable.agent_collapse else R.drawable.agent_expand,if(full)"收起" else "展开",!recording){full=!full}
                }
                IconButton(onClick=close,modifier=Modifier.size(36.dp),enabled=!recording){Icon(Icons.Default.Close,if(model.history)"返回对话" else "关闭 MyAgent")}
            }
            HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.55f))
            if (model.history) {
                AssistantHistory(model.sessions, model.busy, model::open, Modifier.weight(1f))
            } else {
                AssistantConversation(
                    model,
                    recording = recording,
                    onOperation = onOperation,
                    openSteps = { onClose(); onOpenSteps() },
                    modifier = Modifier.weight(1f, fill = expanded)
                )
            }
            val activeTask=model.live
            if (activeTask!=null && model.busy) {
                DshRunControls(activeTask,model.controlBusy,model::control)
            } else if (model.busy) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp),strokeWidth=2.dp)
                    Text(model.progress, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (model.error.isNotEmpty()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(model.error, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    if (!model.history) {
                        if (!model.busy && (model.live!=null || !model.isDsh)) {
                            TextButton(model::connectEngine,enabled=!recording){Text("重连")}
                        }
                        model.retry?.let { body ->
                            TextButton(onClick = { model.resend(body) }, enabled = !recording) { Text("重试") }
                        }
                    }
                }
            }
            if (!model.history) {
                if (suggested.isNotBlank()) {
                    DeskSettingRow("使用提问草稿", suggested, { model.draft = suggested; suggested = "" },
                        enabled = !recording && !model.busy)
                }
                if (model.lines.isEmpty() && model.draft.isEmpty() && !recording && !model.busy) {
                    AssistantExamples { model.draft = it }
                }
                model.attachment?.let { file ->
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                        Text(file.text("name"),Modifier.weight(1f),style=MaterialTheme.typography.bodySmall,maxLines=1,
                            overflow=TextOverflow.Ellipsis)
                        TextButton({model.attachment=null},enabled=!model.busy){Text("移除")}
                    }
                }
                if(activeTask==null) Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    if(model.isDsh && !recording) DshAttachments(model,!model.busy)
                    Box(Modifier.weight(1f)) { AssistantVoiceComposer(model, ip, startVoice && !model.busy, { startVoice = false }) { recording = it } }
                }
                if (model.lines.isEmpty() && !recording && height >= 550 && model.attachment==null) {
                    Text("轻点录音，再点转文字 · 按住说话，松开发送", style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun AssistantExamples(select: (String) -> Unit) {
    val templates = listOf(
        "步数" to "帮我设置微信步数，从  步到  步，用  分钟。",
        "提醒" to "明天下午三点提醒我开会",
        "邮件" to "总结一下最近的邮件",
        "签到" to "今天哪些自动签到失败了？"
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        templates.forEach { (label, text) ->
            Surface(onClick = { select(text) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.medium) {
                Box(contentAlignment = Alignment.Center) { Text(label, style = MaterialTheme.typography.labelLarge) }
            }
        }
    }
}

@Composable
private fun AssistantHistory(
    sessions: List<JsonObject>, busy: Boolean, open: (String) -> Unit, modifier: Modifier
) {
    LazyColumn(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!busy && sessions.isEmpty()) item { Text("还没有历史对话") }
        items(sessions, key = { it.text("id") }) { session ->
            DeskSettingRow(session.text("title", "对话"), session.text("updated_at", "").take(10),
                { open(session.text("id")) }, enabled = !busy)
        }
    }
}

@Composable
private fun AssistantConversation(model: AssistantModel, recording: Boolean, onOperation: (String) -> Unit, openSteps: () -> Unit, modifier: Modifier) {
    val list = rememberLazyListState()
    val last = model.lines.lastIndex
    LaunchedEffect(model.lines.size, model.progress) {
        if (last >= 0) list.scrollToItem(last)
    }
    LazyColumn(modifier.fillMaxWidth(), state = list, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (model.lines.isEmpty() && !model.busy) item {
            Text("今天想做什么？", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(4.dp))
        }
        itemsIndexed(model.lines) { index, line ->
            Column(
                Modifier.fillMaxWidth(),
                horizontalAlignment = if (line.user) Alignment.End else Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(if (line.user) 0.9f else 1f),
                    color = if (line.user) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
                    shape = MaterialTheme.shapes.large
                ) {
                    Column {
                        SelectionContainer {
                            Text(line.text,Modifier.padding(horizontal=14.dp,vertical=12.dp),style=MaterialTheme.typography.bodyLarge)
                        }
                        line.images.forEach { id-> key(id){AgentPicture(id,model)} }
                        if(!line.user && !(index==last && model.busy)) AssistantReceipt(line,!recording,onOperation)
                    }
                }
                if (line.steps) TextButton(onClick = openSteps, enabled = !recording) { Text("查看步数计划") }
                if (index == last && !line.user && line.confirmation.isNotBlank()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        DeskOutlinedButton({ model.decide(line.confirmation, false) }, enabled = !model.busy && !recording) {
                            Text("保留原计划")
                        }
                        DeskButton({ model.decide(line.confirmation, true) }, enabled = !model.busy && !recording) {
                            Text("替换为新计划")
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AssistantReceipt(line: AssistantLine, enabled: Boolean, onOperation: (String) -> Unit) {
    var expanded by rememberSaveable(line.evidence) { mutableStateOf(false) }
    var report by remember(line.report) { mutableStateOf(false) }
    if (report) AgentDocument("MyAgent 报告.md",line.report) {report=false}
    AgentReceiptBar(line,expanded){ expanded=!expanded }
    if(line.report.isNotBlank() || line.operationId.isNotBlank()) FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        if (line.report.isNotBlank()) TextButton({report=true},enabled=enabled) { Text("查看报告") }
        if (line.operationId.isNotBlank()) TextButton({ onOperation(line.operationId) }, enabled = enabled) {
            Text("查看进度与结果")
        }
    }
}
