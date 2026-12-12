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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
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
    var settings by remember { mutableStateOf(false) }
    var recording by remember { mutableStateOf(false) }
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
        BackHandler(enabled = model.history || full) {
            if (model.history) model.toggleHistory() else full = false
        }
        Column(
            modifier = Modifier.fillMaxWidth().imePadding()
                .then(if (expanded) Modifier.fillMaxHeight() else Modifier.heightIn(max = (height * 0.79f).dp))
                .padding(horizontal = 16.dp).padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(if (model.history) "历史对话" else "MyDesk AI", Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                if (model.history) {
                    IconButton(onClick = { model.clear() }, enabled = !model.busy) {
                        Icon(Icons.Default.Add, "新对话")
                    }
                } else {
                    TextButton(onClick = { model.toggleHistory() }, enabled = !recording && !model.busy) { Text("历史") }
                    if (height >= 550) TextButton(onClick = { full = !full }) {
                        Text(if (full) "收起" else "展开")
                    }
                }
                IconButton(onClick = { settings = true }, enabled = !recording && !model.busy) {
                    Icon(Icons.Default.Settings, "AI 设置")
                }
                IconButton(onClick = close) { Icon(Icons.Default.Close, if (model.history) "返回对话" else "关闭助手") }
            }
            if (model.history) {
                AssistantHistory(model.sessions, model.busy, model::open, Modifier.weight(1f))
            } else {
                AssistantConversation(
                    model,
                    recording = recording,
                    openSteps = { onClose(); onOpenSteps() },
                    modifier = Modifier.weight(1f, fill = expanded)
                )
            }
            if (model.busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(model.progress, style = MaterialTheme.typography.bodySmall)
            } else if (model.error.isNotEmpty()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(model.error, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    if (!model.history) {
                        model.retry?.let { body ->
                            TextButton(onClick = { model.resend(body) }, enabled = !recording) { Text("重试") }
                        }
                    }
                }
            }
            if (!model.history) {
                if (model.lines.isEmpty() && model.draft.isEmpty() && !recording && !model.busy) {
                    AssistantExamples { model.draft = it }
                }
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        DeskTextField(
                            model.draft, { model.draft = it }, modifier = Modifier.fillMaxWidth().testTag("assistant-draft"),
                            placeholder = { Text("输入指令，或使用语音") }, maxLines = if (height < 550) 2 else 4,
                            enabled = !model.busy && !recording
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically) {
                            AssistantVoice(model, ip, startVoice && !model.busy, { startVoice = false }) { recording = it }
                            DeskButton(onClick = { model.send(ip) },
                                enabled = !model.busy && !recording && model.draft.isNotBlank()) { Text("发送") }
                        }
                    }
                }
                if (model.lines.isEmpty() && !recording && height >= 550) {
                    Text("按住说话，松开发送。点按录音，再次点按可编辑文字。", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    if (settings) AssistantSettingsSheet(graph) { settings = false }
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
private fun AssistantConversation(model: AssistantModel, recording: Boolean, openSteps: () -> Unit, modifier: Modifier) {
    val list = rememberLazyListState()
    val last = model.lines.lastIndex
    LaunchedEffect(model.lines, model.progress) {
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
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(if (line.user) 0.9f else 1f),
                    color = if (line.user) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
                    shape = MaterialTheme.shapes.large
                ) {
                    SelectionContainer {
                        Text(line.text, modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            style = MaterialTheme.typography.bodyLarge)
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
