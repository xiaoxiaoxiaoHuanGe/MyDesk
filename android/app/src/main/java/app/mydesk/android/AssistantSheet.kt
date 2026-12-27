package app.mydesk.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.platform.testTag
import kotlinx.serialization.json.JsonObject
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory

private fun LocalIpState.assistantSummary() = exits.joinToString("；") { result ->
    val detail = when (result.status) {
        IpExitStatus.SUCCESS -> result.ip + " " + result.location.take(100)
        IpExitStatus.TIMEOUT -> "检测超时"
        IpExitStatus.FAILED -> "检测失败"
        IpExitStatus.LOADING -> "检测中"
    }
    result.endpoint.label + " " + detail
}

@Composable internal fun assistantViewModel(graph:AppGraph,session:MyDeskApi):AssistantModel =
    viewModel(key = "assistant:" + System.identityHashCode(session),
        factory = remember(session) { viewModelFactory { initializer { AssistantModel(graph, session) } } })

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AssistantSheet(
    graph: AppGraph,
    localIp: LocalIpState,
    voiceOnOpen: Boolean = false,
    question: String = "",
    onQuestionHandled: () -> Unit = {},
    screen:JsonObject?=null,
    onOperation: (String) -> Unit = {},
    onOpenSteps: () -> Unit,
    onClose: () -> Unit
) {
    val session = graph.assistantSession() ?: return
    val model=assistantViewModel(graph,session)
    var full by rememberSaveable { mutableStateOf(false) }
    var startVoice by rememberSaveable(voiceOnOpen) { mutableStateOf(voiceOnOpen) }
    var recording by remember { mutableStateOf(false) }
    var suggested by remember(session) { mutableStateOf("") }
    SideEffect { model.screenHint=screen }
    DisposableEffect(model) {
        model.connectEngine()
        onDispose { model.attached = false;model.screenHint=null }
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

    val harbor=isHarbor()
    model.pendingProvider?.let {proposed->
        ProviderSetupDialog(model,proposed){model.pendingProvider=null}
    }
    DeskModalSheet(onDismissRequest = { if(model.enginePanel)model.enginePanel=false else onClose() }, dragDismissEnabled = !recording,
        containerColor=MaterialTheme.colorScheme.background) {
        BackHandler(enabled = model.history || full || model.enginePanel) {
            if (model.enginePanel) model.enginePanel=false else if (model.history) model.toggleHistory() else full = false
        }
        // Keep the modal's expanded anchor stable as the composer, live controls and
        // streamed replies replace one another, including during the opening animation.
        Column(
            modifier = Modifier.fillMaxWidth().imePadding()
                .then(if (expanded) Modifier.fillMaxHeight() else Modifier.height((height * if(model.enginePanel).93f else .79f).dp))
                .prismChatBackground(model.enginePanel || model.history)
                .padding(horizontal = 16.dp).padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if(model.enginePanel) {
                ConversationPicker(model,graph)
                return@Column
            }
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                val enabled=!recording && !model.busy
                if(isPrism()) PrismAgentTitle(model,!recording,Modifier.weight(1f))
                else if(harbor) HarborAgentTitle(model,!recording,Modifier.weight(1f))
                else PaperAgentTitle(model,!recording,Modifier.weight(1f))
                AgentIcon(R.drawable.agent_edit,"新对话",enabled){model.clear()}
                if(!model.history) {
                    AgentIcon(R.drawable.agent_history,"历史",enabled){model.toggleHistory()}
                    if(height>=550) AgentIcon(if(full) R.drawable.agent_collapse else R.drawable.agent_expand,if(full)"收起" else "展开",!recording){full=!full}
                }
                IconButton(onClick=close,modifier=Modifier.size(36.dp),enabled=!recording){
                    val description=if(model.history)"返回对话" else "关闭 MyAgent"
                    if(isPrism()) PrismIcon(PrismArt.CLOSE,17.dp,description)
                    else if(harbor) Icon(painterResource(R.drawable.harbor_close),description,Modifier.size(19.dp))
                    else Icon(painterResource(R.drawable.paper_close),description,Modifier.size(19.dp))
                }
            }
            HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.55f))
            if (model.history) {
                AssistantHistory(model, Modifier.weight(1f))
            } else {
                AssistantConversation(
                    model,
                    recording = recording,
                    onOperation = onOperation,
                    openSteps = { onClose(); onOpenSteps() },
                    modifier = Modifier.weight(1f)
                )
            }
            val activeTask=model.live
            if (activeTask!=null && model.busy) {
                DshRunControls(activeTask,model.controlBusy,model.prismPhase,model::control)
            } else if (model.busy) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically) {
                    if(isPrism() && model.prismPhase==PrismPhase.Gathering)PrismCore(PrismPhase.Gathering,34.dp)
                    else CircularProgressIndicator(Modifier.size(18.dp),strokeWidth=2.dp)
                    Text(model.progress, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (model.error.isNotEmpty()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(model.error, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    if (!model.history) {
                        if (!model.busy && (model.live!=null || !model.supportsTasks)) {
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
                    if(model.supportsTasks && !recording) DshAttachments(model,!model.busy)
                    Box(Modifier.weight(1f)) { AssistantVoiceComposer(model, ip, startVoice && !model.busy, { startVoice = false }) { recording = it } }
                }
                if (model.lines.isEmpty() && !recording && height >= 550 && model.attachment==null) {
                    Text("轻点录音，再点发送 · 长按说话，松开发送", style = MaterialTheme.typography.bodySmall,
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
    if(isPrism()) PrismPrompts(templates,select)
    else if(isHarbor()) HarborPrompts(templates,select)
    else PaperPrompts(templates,select)
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable internal fun AssistantHistory(model:AssistantModel, modifier: Modifier) {
    val sessions=model.sessions
    val busy=model.busy
    var selected by remember(sessions,model.archived) {mutableStateOf(emptySet<String>())}
    BackHandler(selected.isNotEmpty()) {selected=emptySet()}
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
        if(selected.isEmpty()) {
            DeskThemeChip("最近",!model.archived,{model.loadHistory(false)},enabled=!busy)
            DeskThemeChip("已归档",model.archived,{model.loadHistory(true)},enabled=!busy)
        } else {
            TextButton({selected=emptySet()},enabled=!busy){Text("取消")}
            Text("已选 "+selected.size,Modifier.weight(1f))
            TextButton({selected=sessions.map {it.text("id")}.toSet()},enabled=!busy){Text("全选")}
            TextButton({model.archive(selected)},enabled=!busy){Text(if(model.archived)"恢复" else "归档")}
        }
    }
    LazyColumn(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!busy && sessions.isEmpty()) item { Text(if(model.archived)"暂无归档对话" else "还没有历史对话") }
        items(sessions, key = { it.text("id") }) { session ->
            val id=session.text("id")
            val checked=id in selected
            fun toggle(){selected=if(checked) selected-id else selected+id}
            Surface(shape=deskPanelShape(),border=deskPanelBorder(),
                color=if(checked) MaterialTheme.colorScheme.tertiaryContainer else deskPanelColor()) {
                Row(Modifier.fillMaxWidth().combinedClickable(enabled=!busy,onLongClickLabel="选择对话",
                    onLongClick={toggle()},onClick={if(selected.isEmpty())model.open(id) else toggle()})
                    .padding(14.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    if(selected.isNotEmpty()) Checkbox(checked,null)
                    Column(Modifier.weight(1f)) {
                        Text(session.text("title","对话"),maxLines=2,overflow=TextOverflow.Ellipsis)
                        Text(session.text("updated_at","").take(10),style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
internal fun AssistantConversation(model: AssistantModel, recording: Boolean, onOperation: (String) -> Unit, openSteps: () -> Unit, modifier: Modifier) {
    val list = rememberLazyListState()
    val last = model.lines.lastIndex
    val harbor=isHarbor()
    val stock=paperStock()
    val prism=isPrism()
    val colors=MaterialTheme.colorScheme
    val userColor=when {prism->colors.primaryContainer;harbor->Color(0xFF105D68);else->stock.slip}
    val userShape=if(prism) RoundedCornerShape(16.dp,16.dp,4.dp,16.dp) else if(harbor) RoundedCornerShape(20.dp,20.dp,6.dp,20.dp) else paperTab
    var follow by rememberSaveable(model.conversationKey) {mutableStateOf(true)}
    val connection=remember(model.conversationKey) {
        object:NestedScrollConnection {
            override fun onPreScroll(available:Offset,source:NestedScrollSource):Offset {
                if(source==NestedScrollSource.UserInput && available.y>0f) follow=false
                return Offset.Zero
            }
            override fun onPostScroll(consumed:Offset,available:Offset,source:NestedScrollSource):Offset {
                if(source==NestedScrollSource.UserInput && consumed.y<0f && !list.canScrollForward) follow=true
                return Offset.Zero
            }
        }
    }
    val lastLine=model.lines.lastOrNull()
    // Stop following as soon as a reader drags upwards in the history. Updating an action
    // or a growing final answer must never force a reader back down.
    suspend fun scrollToEnd() {
        if(last<0)return
        if(list.layoutInfo.visibleItemsInfo.lastOrNull()?.index!=last)list.scrollToItem(last)
        list.layoutInfo.visibleItemsInfo.lastOrNull()?.let { item->
            val remaining=item.offset+item.size-list.layoutInfo.viewportEndOffset
            if(remaining>0) list.scrollBy(remaining.toFloat())
        }
    }
    LaunchedEffect(model.conversationKey,last,lastLine?.text,lastLine?.timeline,follow) {
        if(follow && last>=0) {
            withFrameNanos { }
            if(!list.isScrollInProgress)scrollToEnd()
        }
    }
    Box(modifier.fillMaxWidth().nestedScroll(connection)) {
      LazyColumn(Modifier.fillMaxSize().testTag("agent-messages"),state=list,verticalArrangement=Arrangement.spacedBy(14.dp)) {
        if (model.lines.isEmpty() && !model.busy) item {
            if(prism)PrismWelcome(Modifier.fillParentMaxHeight(),model,recording)
            else if(harbor) HarborAgentWelcome(Modifier.fillParentMaxHeight())
            else PaperAgentWelcome(Modifier.fillParentMaxHeight())
        }
        itemsIndexed(model.lines,key={index,line->
            if(line.turn.isBlank())"line-$index" else line.turn+"-"+(if(line.user)"question" else "reply")
        }) { index, line ->
            if (!line.user && line.outcome=="silent" && line.text.isBlank()) {
                if(line.timeline.isNotEmpty())RunTimeline(line.copy(archivedView=true),false)
                SilentCheckReceipt(line)
            } else if (line.user && line.voiceId.isNotBlank()) {
                key(line.voiceId) { VoiceBubble(line, model, if(prism)colors.primaryContainer else if(harbor) userColor else Color(0xFF345565)) }
            } else if(line.user) {
                Row(Modifier.fillMaxWidth().padding(start=if(harbor)0.dp else 32.dp),horizontalArrangement=Arrangement.End) {
                    Surface(
                        modifier=if(harbor) Modifier.fillMaxWidth(.88f) else Modifier,
                        color=userColor,shape=userShape,
                        border=null,
                        shadowElevation=if(harbor)1.dp else 0.dp
                    ) {
                        Column(Modifier.padding(horizontal=14.dp,vertical=12.dp)) {
                            SelectionContainer {
                                Text(line.text,style=MaterialTheme.typography.bodyLarge,color=if(prism)colors.onPrimaryContainer else if(harbor)Color.White else stock.ink)
                            }
                            line.images.forEach { id->key(id){AgentPicture(id,model)} }
                        }
                    }
                }
            } else if(prism) {
                PrismReply(line,model,index==last && model.busy,index==last,recording,onOperation)
            } else if (harbor) {
                HarborReply(line,model,index==last && model.busy,recording,onOperation)
            } else {
                PaperReply(line,model,index==last && model.busy,recording,onOperation)
            }
            if(!line.user)line.providerSetup?.let {setup->
                DeskOutlinedButton({model.pendingProvider=setup},enabled=!model.busy && !recording) {
                    Text("配置模型厂商"+setup.text("name","").takeIf {it.isNotBlank()}?.let {" · "+it}.orEmpty())
                }
            }
            if (line.steps) TextButton(onClick = openSteps, enabled = !recording) { Text("查看步数计划") }
            if (index == last && !line.user && line.confirmation.isNotBlank()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
      if(!follow && last>=0 && list.canScrollForward) {
          FilledTonalButton({follow=true},Modifier.align(Alignment.BottomCenter).padding(bottom=6.dp)) {
              Text("回到最新消息")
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
