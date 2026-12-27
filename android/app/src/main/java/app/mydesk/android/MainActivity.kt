package app.mydesk.android

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.delay
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.compose.ui.platform.LocalContext
import kotlinx.serialization.json.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class MainActivity: ComponentActivity() {
    private val localIpModel by lazy {ViewModelProvider(this)[LocalIpViewModel::class.java]}
    private var notificationLaunch by mutableStateOf<NotificationLaunch?>(null)
    private var launchSequence=0L
    private fun readNotification(intent: Intent) {
        if(desktopAction(intent)!=null || intent.hasExtra("reminder_id") || intent.hasExtra("event_id") || intent.getBooleanExtra("open_workbench",false))
            notificationLaunch=NotificationLaunch(Intent(intent),++launchSequence)
    }
    private val notifyPermission=registerForActivityResult(ActivityResultContracts.RequestPermission()) { graph.perform("background:permission") { graph.scheduler.reconcile(); if(graph.state.value.authenticated) graph.sync() } }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState); enableEdgeToEdge()
        if(savedInstanceState == null || !savedInstanceState.getBoolean("notification_handled",true)) readNotification(intent)
        setContent {
            val state by graph.state.collectAsStateWithLifecycle()
            val localIp by localIpModel.state.collectAsStateWithLifecycle()
            val dark=state.theme == "dark" || (state.theme == "system" && isSystemInDarkTheme())
            LaunchedEffect(localIp,state.authenticated) {
                if(state.authenticated) DeskWidget.saveIp(graph,localIp)
            }
            SideEffect {
                WindowCompat.getInsetsController(window,window.decorView).apply {
                    isAppearanceLightStatusBars=!dark
                    isAppearanceLightNavigationBars=!dark
                }
            }
            DeskAppTheme(dark, state.style) {
                Box(Modifier.fillMaxSize()) {
                    if (!state.authenticated) LoginScreen(state) { server,user,password -> graph.perform("login") { graph.login(server,user,password) } }
                    else Workbench(state,graph,localIp,localIpModel::refresh,notify={ if (Build.VERSION.SDK_INT >= 33) notifyPermission.launch(Manifest.permission.POST_NOTIFICATIONS) else openNotifications() },
                        exact={ if(Build.VERSION.SDK_INT >= 31) startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:$packageName"))) },
                        settings={openNotifications()},open={ url -> openUrl(url) },notificationLaunch=notificationLaunch,onNotificationHandled={notificationLaunch=null})
                }
            }
        }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); readNotification(intent) }
    override fun onSaveInstanceState(outState: Bundle) {outState.putBoolean("notification_handled",notificationLaunch == null);super.onSaveInstanceState(outState)}
    override fun onStart() { super.onStart(); localIpModel.enter(); graph.startForeground(); graph.perform("background:schedule") { graph.ready.await(); graph.scheduler.reconcile() } }
    override fun onStop() { if(!isChangingConfigurations) localIpModel.leave(); graph.stopForeground(); super.onStop() }
    private fun openNotifications() { startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,packageName)) }
    private fun openUrl(url: String) { val uri=Uri.parse(url); if (uri.scheme in setOf("https","http")) startActivity(Intent(Intent.ACTION_VIEW,uri)) }
}

@Composable private fun LoginScreen(state: HomeState,onLogin: (String,String,String)->Unit) {
    var server by rememberSaveable(state.server) { mutableStateOf(state.server) }
    var user by rememberSaveable { mutableStateOf("mydesk") }
    var password by remember { mutableStateOf("") }
    LazyColumn(Modifier.fillMaxSize().imePadding().safeDrawingPadding(),contentPadding=PaddingValues(24.dp),verticalArrangement=Arrangement.spacedBy(18.dp)) {
        item { Spacer(Modifier.height(24.dp)); DeskHeader("MyDesk","我的工作台 · 让今天的事情，清晰一点。") }
        item { DeskTextField(server,{server=it},label={Text("服务器地址")},placeholder={Text("https://电脑地址:8443")},singleLine=true,modifier=Modifier.fillMaxWidth(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Uri)) }
        item { DeskTextField(user,{user=it},label={Text("用户名")},singleLine=true,modifier=Modifier.fillMaxWidth()) }
        item { DeskTextField(password,{password=it},label={Text("密码")},singleLine=true,visualTransformation=PasswordVisualTransformation(),modifier=Modifier.fillMaxWidth(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password)) }
        item { DeskButton(onClick={onLogin(server,user,password)},enabled=state.ready && "login" !in state.operations && server.isNotBlank() && password.isNotEmpty(),modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) { Text(if("login" in state.operations) "正在登录…" else "登录 MyDesk") } }
        item { if (state.message.isNotEmpty()) Text(state.message,color=MaterialTheme.colorScheme.error); Text("连接你的 MyDesk 服务，账号与电脑工作台共用。",style=MaterialTheme.typography.bodySmall) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun Workbench(state: HomeState,graph: AppGraph,localIp: LocalIpState,refreshLocalIp: ()->Unit,notify: ()->Unit,exact: ()->Unit,settings: ()->Unit,open: (String)->Unit,notificationLaunch: NotificationLaunch?,onNotificationHandled: ()->Unit) {
    val harbor = isHarbor()
    val prism = isPrism()
    val pagerState=rememberPagerState(pageCount={DeskPage.COUNT})
    val tab=pagerState.settledPage
    val pageScope=rememberCoroutineScope()
    val listStates=listOf(rememberLazyListState(),rememberLazyListState(),rememberLazyListState())
    val settingsList=rememberLazyListState()
    val historyList=rememberLazyListState()
    val taskStates=androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    var showSettings by rememberSaveable {mutableStateOf(false)}
    var section by rememberSaveable {mutableStateOf("")}
    var appearance by rememberSaveable {mutableStateOf(false)}
    var assistant by rememberSaveable {mutableStateOf(false)}
    var operationId by rememberSaveable { mutableStateOf("") }
    var voice by rememberSaveable {mutableStateOf(false)}
    var showSteps by rememberSaveable {mutableStateOf(false)}
    var newReminder by rememberSaveable {mutableStateOf(false)}
    var filter by rememberSaveable { mutableStateOf("全部") }
    var mailbox by rememberSaveable { mutableStateOf("") }
    var showIp by rememberSaveable {mutableStateOf(false)}
    val settingsModel: SettingsViewModel=viewModel(key="settings:${state.server}",factory=remember(graph) {viewModelFactory {initializer {SettingsViewModel(graph)}}})
    val settingsState by settingsModel.state.collectAsStateWithLifecycle()
    val apiSession=graph.assistantSession()
    val indicator=if (prism && apiSession!=null) assistantViewModel(graph,apiSession) else null
    if(indicator!=null) PrismObservation(indicator)
    val runPages=remember(apiSession) {TaskPages(graph::queryTaskPage)}
    DisposableEffect(runPages) { onDispose {runPages.close()} }
    LaunchedEffect(showSettings,state.server) {if(showSettings) settingsModel.reload()}
    var history by rememberSaveable {mutableStateOf(false)}
    var historyTask by rememberSaveable {mutableStateOf<String?>(null)}
    var taskPage by rememberSaveable {mutableIntStateOf(1)}
    var includePast by rememberSaveable {mutableStateOf(false)}
    val machineScroll=rememberScrollState()
    var selectedHost by rememberSaveable {mutableStateOf("")}
    val monitors=rememberMonitorIndex(graph,section==SERVICE_PAGE || section==SERVER_PAGE ||
        (tab==DeskPage.TOOLS && !showSettings && section.isEmpty()))
    var pendingScroll by remember {mutableStateOf<NotificationTarget?>(null)}
    var checkingItems by remember { mutableIntStateOf(0) }
    var refreshingIp by remember { mutableStateOf(false) }
    LaunchedEffect(localIp.busy) { if (!localIp.busy) refreshingIp=false }
    val refreshIp = { refreshingIp=true; refreshLocalIp() }
    var focusMessage by remember {mutableStateOf("")}
    var focusedReminder by rememberSaveable {mutableStateOf("")}
    var editing by remember {mutableStateOf<Pair<Reminder,Boolean>?>(null)}
    var reminderNow by remember {mutableStateOf(Instant.now())}
    val reminderOrder=remember(state.reminders) {
        timelineRows(state.reminders)
    }
    LaunchedEffect(tab) {
        while(tab==DeskPage.REMINDERS) {
            reminderNow=Instant.now()
            delay(60000-System.currentTimeMillis()%60000)
        }
    }
    var detailReminderId by rememberSaveable {mutableStateOf<String?>(null)}
    var businessDetail by remember {mutableStateOf<Pair<NotificationSection,JsonObject>?>(null)}
    var attentionDestination by remember {mutableStateOf<JsonObject?>(null)}
    fun editSource(sectionName:String,target:String="") {
        if(settingsState.busy)return
        settingsModel.reload(fresh=true)
        attentionDestination=buildJsonObject {
            put("type","settings");put("section",sectionName);put("id",target)
        }
    }
    var stepsSection by rememberSaveable {mutableIntStateOf(0)}
    var stepsNavigation by rememberSaveable {mutableIntStateOf(0)}
    var openedMail by remember {mutableStateOf<JsonObject?>(null)}
    AppUpdatePrompt(graph)
    var inboxOpen by rememberSaveable {mutableStateOf(false)}
    var inboxReference by rememberSaveable {mutableStateOf<String?>(null)}
    var sourcesOpen by rememberSaveable {mutableStateOf(false)}
    var logout by remember { mutableStateOf(false) }
    val snapshot=state.snapshot ?: buildJsonObject { }
    val timezone=snapshot.text("timezone","Asia/Shanghai")
    val serverFeed=snapshot.obj("feeds").obj("servers")
    val servers=serverFeed.obj("data").rows("items")
    val host=servers.firstOrNull {it.text("id")==selectedHost}
    val oldTasks=snapshot.rows("past_tasks")
    val historyRow=(snapshot.rows("tasks")+oldTasks).firstOrNull {it.text("task_id")==historyTask}
    var beforeOperation by rememberSaveable {mutableStateOf("")}
    var reopenConversation by rememberSaveable {mutableStateOf(false)}
    fun openManagement(id:String) {
        businessDetail=null
        reopenConversation=assistant
        beforeOperation=section
        assistant=false
        voice=false
        operationId=id
        section=OP_DETAIL
    }
    fun openServer(id:String){
        if(id!=selectedHost)pageScope.launch {machineScroll.scrollTo(0)}
        selectedHost=id
        section=SERVER_PAGE
    }
    fun selectSetting(name:String) {
        if(name=="外观主题")appearance=true
        else {showSettings=true;section=name}
    }
    val contextHint=when {
        section==SERVER_PAGE || section==SERVICE_PAGE->host?.let {row->
            buildJsonObject {
                put("page","server");put("id",selectedHost)
                put("host",row.text("name"));put("status",if(staleSample(row,serverFeed,monitors.now,!state.connected))"stale" else row.text("status"))
                put("sampled_at",row.text("updated_at",""))
                if(!staleSample(row,serverFeed,monitors.now,!state.connected))for(k in listOf("cpu","ram","disk"))
                    row[k]?.let{put(k,it)}
            }
        }
        history->historyRow?.let {row->buildJsonObject {
            put("page","task");put("id",row.text("task_id"));put("task",row.text("task_name"))
            put("status",row.text("status"));put("sampled_at",row.text("timestamp",""))
        }}
        showSettings->null
        else->when {
            section=="自动任务"->"tasks"
            section=="网络监控"->"network"
            section==DeltaTitle->"delta"
            showSteps->"steps"
            tab==DeskPage.REMINDERS->"reminders"
            else->null
        }?.let {buildJsonObject { put("page",it) }}
    }
    val feed=remember(state.snapshot) {workbenchFeed(snapshot)}
    val mailData=snapshot.obj("feeds").obj("mail").obj("data")
    val accounts=mailData.rows("accounts")
    LaunchedEffect(accounts,mailbox) {
        if(mailbox.isNotBlank() && accounts.none {it.text("id")==mailbox}) mailbox=""
    }
    fun openSteps() {
        section=""
        stepsSection=2
        stepsNavigation++
        showSteps=true
        history=false
        showSettings=false
    }
    fun closeSecondary() {
        section=""
        history=false
        showSettings=false
        showSteps=false
        pendingScroll=null
        businessDetail=null
        detailReminderId=null
        focusMessage=""
        focusedReminder=""
    }
    fun goBack() {
        when {
            section==OP_DETAIL -> {
                section=beforeOperation;operationId=""
                if(reopenConversation){assistant=true;reopenConversation=false}
            }
            history -> history=false
            section.isNotEmpty() -> section=sectionParent(section)
            else -> closeSecondary()
        }
    }
    BackHandler(history || showSettings || showSteps || section.isNotEmpty()) { goBack() }
    LaunchedEffect(notificationLaunch,state.snapshot) {
        val request=notificationLaunch ?: return@LaunchedEffect
        val intent=request.intent
        val shortcut=desktopAction(intent)
        if(state.snapshot==null && (intent.hasExtra("event_reference") || intent.hasExtra("reminder_id"))) return@LaunchedEffect
        closeSecondary()
        newReminder=false
        editing=null
        assistant=false
        appearance=false
        inboxOpen=false
        sourcesOpen=false
        openedMail=null
        attentionDestination=null
        showIp=false
        val target=NotificationNavigation.target(intent,snapshot)
        val page=when {
            shortcut=="new_reminder" || shortcut=="reminders" -> DeskPage.REMINDERS
            shortcut=="steps" || shortcut=="delta" -> DeskPage.TOOLS
            shortcut!=null -> DeskPage.WORKBENCH
            target.section==NotificationSection.REMINDERS -> DeskPage.REMINDERS
            target.section in setOf(NotificationSection.STEPS,NotificationSection.SERVERS,NotificationSection.TASKS,NotificationSection.NETWORK) -> DeskPage.TOOLS
            else -> DeskPage.WORKBENCH
        }
        pagerState.scrollToPage(page)
        filter=when {
            shortcut=="mail" || target.section==NotificationSection.MAIL -> "邮件"
            shortcut=="notice" || target.section==NotificationSection.INBOX -> "通知"
            else -> "全部"
        }
        mailbox=""
        if(shortcut!=null) {
            when(shortcut) {
                "delta"->section=DeltaTitle
                "agent"->{voice=false;assistant=true}
                "voice"->{voice=isTrustedVoiceShortcut(graph.context,intent);assistant=true}
                "ip"->showIp=true
                "steps"->openSteps()
                "new_reminder"->newReminder=true
            }
            // Both detail pages detach the tools list. Don't wait for it to be laid out.
            if(shortcut!="steps" && shortcut!="delta") listStates[page].scrollToItem(if(shortcut=="mail"||shortcut=="notice") 2 else 0)
        } else {
            when(target.section) {
                NotificationSection.REMINDERS->{
                    focusedReminder=target.reference
                    val row=state.reminders.firstOrNull {it.id==target.reference}
                    if(row!=null && intent.getBooleanExtra("edit_time",false)) editing=row to false
                    else detailReminderId=target.reference
                }
                NotificationSection.STEPS->openSteps()
                NotificationSection.SERVERS->snapshot.obj("feeds").obj("servers").obj("data").rows("items")
                    .firstOrNull {it.text("id")==target.reference}?.let {openServer(it.text("id"))}
                NotificationSection.TASKS->{
                    section="自动任务"
                    snapshot.rows("tasks").firstOrNull {it.text("task_id")==target.reference}
                        ?.let {historyTask=it.text("task_id");history=true}
                }
                NotificationSection.NETWORK->section="网络监控"
                NotificationSection.INBOX->{inboxReference=target.reference;inboxOpen=true}
                else->Unit
            }
            if(!showSteps && section.isEmpty()) pendingScroll=target
        }
        onNotificationHandled()
    }
    LaunchedEffect(pendingScroll,tab,state.reminders,harbor) {
        val target=pendingScroll ?: return@LaunchedEffect
        val destination=when(target.section) {
            NotificationSection.REMINDERS->DeskPage.REMINDERS
            NotificationSection.TASKS,NotificationSection.SERVERS,NotificationSection.NETWORK->DeskPage.TOOLS
            else->DeskPage.WORKBENCH
        }
        if(tab!=destination) return@LaunchedEffect
        val index=when(target.section) {
            NotificationSection.REMINDERS->reminderOrder.indexOfFirst {it.id==target.reference}.let {
                if(it<0) {focusMessage="该提醒已被处理或尚未同步";0} else it+1
            }
            NotificationSection.TASKS,NotificationSection.MAIL,NotificationSection.INBOX->2
            NotificationSection.SERVERS->3
            NotificationSection.NETWORK->4
            else->0
        }
        // Both themes group the utility links after the header and featured tools.
        listStates[tab].scrollToItem(if(tab==DeskPage.TOOLS) index.coerceAtMost(2) else index)
        pendingScroll=null
    }
    if(appearance) DeskAppearanceSheet(graph,state) {appearance=false}
    if(assistant) AssistantSheet(graph,localIp,voice,screen=contextHint,onOperation=::openManagement,
        onOpenSteps={assistant=false;openSteps()}) {assistant=false;voice=false}
    if(showIp) DeskModalSheet({showIp=false}) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal=16.dp,vertical=12.dp)) {
            LocalIpCard(localIp,timezone,refreshIp)
        }
    }
    if(inboxOpen) InboxSheet(graph,snapshot,{inboxOpen=false;inboxReference=null},inboxReference){sourcesOpen=true}
    if(sourcesOpen) NotificationSourcesSheet(graph,{sourcesOpen=false;graph.requestSync()})
    openedMail?.let {mail->MailDetailSheet(graph,mail,timezone,open) {openedMail=null}}
    val detailReminder=state.reminders.firstOrNull {it.id == detailReminderId}
    val command: (String,JsonObject)->Unit={action,payload->
        val key=when {
            action.startsWith("delta/")->"delta"
            action.startsWith("wxstep/")->"steps"
            action=="reminder/repeat"->"reminder:"+payload.text("id")
            else->action
        }
        graph.perform(key) { graph.command(action,payload) }
    }
    val context=LocalContext.current
    val feedback=focusMessage.ifBlank {state.message.ifBlank {state.notice}}
    LaunchedEffect(feedback) {
        if(feedback.isBlank()) return@LaunchedEffect
        Toast.makeText(context,feedback,Toast.LENGTH_SHORT).show()
        when {
            focusMessage==feedback->focusMessage=""
            state.message==feedback->graph.dismissMessage(feedback)
            else->graph.dismissNotice(feedback)
        }
    }
    if(newReminder) {
        val creating="new-reminder" in state.operations
        DeskModalSheet(onDismissRequest={if(!creating) newReminder=false}) {
            Column(Modifier.verticalScroll(rememberScrollState()).imePadding().padding(16.dp)) {
                Text("新建提醒",style=MaterialTheme.typography.titleLarge)
                fun submit(title:String,time:String,repeat:ReminderRepeat?) {
                    pageScope.launch {
                        var success=false
                        graph.perform("new-reminder") {
                            graph.command("reminder/create",buildJsonObject {
                                put("title",title);put("time",time)
                                if(repeat!=null) put("repeat",deskJson.encodeToJsonElement(ReminderRepeat.serializer(),repeat))
                            })
                            success=true
                        }.join()
                        if(success) {
                            newReminder=false
                            focusMessage="已创建提醒"
                        }
                    }
                }
                ReminderForm(creating,timezone,createRepeat={title,time,repeat->submit(title,time,repeat)}) {title,time->submit(title,time,null)}
            }
        }
    }
    val primary=!showSettings && !history && !showSteps && section.isEmpty()
    Scaffold(containerColor=Color.Transparent,bottomBar={
        Column {
            if(state.queued>0 || state.realtimeStatus!=RealtimeStatus.CONNECTED) Surface(color=MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(Modifier.fillMaxWidth().padding(horizontal=20.dp,vertical=6.dp)) {
                    if(state.realtimeStatus!=RealtimeStatus.CONNECTED) Text(state.realtimeStatus.label,style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    if(state.queued>0) Text("${state.queued} 项操作待同步 · 联网后自动同步",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            DeskMainTabs(if(showSettings) -1 else pagerState.currentPage,onSelect={index->
                closeSecondary()
                pageScope.launch { pagerState.animateScrollToPage(index) }
            },observer=if(assistant) null else indicator,onAssistant={voice=false;assistant=true})
        }
    }) { padding ->
        val content=Modifier.fillMaxSize().padding(padding).imePadding()
        if(!primary) {
            Column(content) {
                val title=when {
                    section==OP_DETAIL->OP_DETAIL
                    history->historyRow?.text("task_name","")?.ifBlank {"执行记录"} ?: "执行记录"
                    section==SERVER_PAGE->host?.text("name","")?.ifBlank {"服务器"} ?: "服务器"
                    showSteps->"微信步数"
                    section.isNotEmpty()->section
                    else->"设置"
                }
                val edit=when {
                    history || section==OP_DETAIL -> null
                    showSteps -> "管理微信步数接入" to {editSource("github","wxstep")}
                    section=="自动任务" -> "管理自动任务" to {editSource("github")}
                    section=="网络监控" -> "管理网络监控目标" to {editSource("network")}
                    else -> null
                }
                SubpageTitle(title,::goBack,edit)
                if(section==OP_DETAIL) {
                    key(operationId) {
                        if(apiSession!=null) AgentManagementPage(timezone,operationId,{},open,OP_DETAIL) {body->
                            graph.assistantCall(apiSession,"manage",body).also {if(body.text("op")!="status")graph.requestSync()}
                        }
                    }
                } else if(showSteps) {
                    StepsPage(snapshot,"steps" in state.operations,"",stepsSection,{stepsSection=it},command,
                        graph::loadStepHistory,open,navigationKey=stepsNavigation,showTitle=false)
                } else if(history) {
                    historyTask?.let {taskId->
                        taskStates.SaveableStateProvider(taskId) {TaskExecutions(runPages,taskId,timezone)}
                    }
                } else if(section=="自动任务") {
                    TasksIndex(snapshot.rows("tasks"),timezone,historyList,taskPage,{taskPage=it},
                        past=oldTasks,includePast=includePast,onScope={includePast=it;taskPage=1}) {
                        historyTask=it;history=true
                    }
                } else if(section==DeltaTitle) {
                    DeltaPage(snapshot,"delta" in state.operations,!state.connected,command)
                } else if(section==SERVER_PAGE || section==SERVICE_PAGE) {
                    if(host==null) Text("该主机已移除或尚未同步",Modifier.padding(16.dp))
                    else {
                        val inventory=monitors.find(host)
                        if(section==SERVICE_PAGE) ServiceIndex(inventory,state.connected && inventoryCurrent(inventory,monitors))
                        else Column(Modifier.fillMaxSize().verticalScroll(machineScroll).padding(horizontal=16.dp,vertical=10.dp),
                            verticalArrangement=Arrangement.spacedBy(12.dp)){
                            ServiceSummary(inventory,monitors,timezone,state.connected){section=SERVICE_PAGE}
                            ServerFacts(host,timezone,stale=staleSample(host,serverFeed,monitors.now,!state.connected),showName=false)
                        }
                    }
                } else {
                    val detailList=key(section) {rememberLazyListState()}
                    LazyColumn(Modifier.fillMaxSize(),state=if(section.isEmpty())settingsList else detailList,
                        contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
                        when(section) {
                          "网络监控"->item {NetworkCard(snapshot,timezone){node->editSource("network",node)}}
                          ACCOUNT->{
                            item { AccountSettingsCard(state.server,state.deviceName,settingsState.busy || "account" in state.operations,state.syncing,
                                sync=null,logout={logout=true},
                                rename=settingsModel::renameDevice,changePassword={current,password->graph.perform("account") {graph.changePassword(current,password)}},
                                error=if(settingsState.failed) settingsState.message else "",passwordError=state.message) }
                            item { BackupSettings(graph,{settingsModel.reload()},enabled=!settingsState.busy) }
                          }
                          NOTIFY_SETTINGS->{
                            item { NotificationSettings(graph,state,notify,exact,settings) }
                            item { BackgroundReceiveSettings(graph,state,notify,settings) }
                          }
                          ABOUT->{
                            item {AppUpdateSettings(graph)}
                            updateHistory()
                          }
                          else->settingsHome(state,::selectSetting)
                        }
                    }
                }
            }
        } else DeskMainPages(pagerState,content,
            userScrollEnabled=businessDetail==null && detailReminder==null && attentionDestination==null && !logout) {page->
            val paperPage=!harbor && !prism
            Column(Modifier.fillMaxSize().then(if(paperPage) Modifier.background(paperStock().desk) else Modifier)) {
                val workbench=page==DeskPage.WORKBENCH
                val daily=state.previewVerse ?: snapshot.obj("daily_quote")
                val credit=listOf(daily.text("author",""),daily.text("source",""),"一言").filter {it.isNotBlank()}.distinct().joinToString(" · ")
                val itemGap=when {
                    workbench -> 0.dp
                    page==DeskPage.REMINDERS -> 0.dp
                    paperPage -> 14.dp
                    else -> 14.dp
                }
                val side=16.dp
                val timeline=page==DeskPage.REMINDERS
                val listArea=if(timeline) Modifier.weight(1f).fillMaxWidth() else Modifier.fillMaxSize()
                LazyColumn(listArea,state=listStates[page],
                    contentPadding=PaddingValues(start=side,end=side,top=14.dp,
                        bottom=if(timeline) 6.dp else 16.dp),
                    verticalArrangement=Arrangement.spacedBy(itemGap)) {
                    item(key="header") {
                        if(workbench) DeskHeader("MyDesk",daily.text("text","").ifBlank {"把今天的事情，安静地安排好。"},
                            quoteCredit=if(daily.text("date","").isBlank() && daily.text("url","").isBlank()) "" else credit,
                            onQuoteClick=graph::nextVerse,quoteBusy="quote/next" in state.operations,
                            onNotifications={inboxReference=null;inboxOpen=true},
                            notificationDot=snapshot.obj("inbox").text("unread","0").toIntOrNull()?.let {it>0}==true,
                            footer={IpSummary(localIp,refreshIp) {showIp=true}})
                        else if(prism && timeline) PrismSchedule(timezone,reminderNow)
                        else if(harbor && page==DeskPage.REMINDERS) HarborReminderHeader(timezone,reminderNow)
                        else if(timeline) PaperScheduleTitle(timezone,reminderNow)
                        else PageTitle(page,{appearance=true},{showSettings=true})
                    }
                    when(page) {
                        DeskPage.REMINDERS->{
                            val groups=reminderOrder.groupBy {reminderGroup(it,timezone,reminderNow)}
                            val nextId=nextReminderId(reminderOrder,reminderNow)
                            groups.forEach { (day,rows) ->
                                items(rows,key={"reminder:"+it.id}) {reminder->
                                    val first=reminder.id==rows.first().id
                                    if(first && !paperPage) HarborDayLabel(day,rows.size)
                                    else if(first) PaperSectionTitle(day,"${rows.size} 项",
                                        Modifier.padding(start=3.dp,end=4.dp,top=16.dp,bottom=8.dp))
                                    ReminderCard(reminder,timezone,state.editingReminder(reminder.id),reminder.id==focusedReminder,
                                        detail={detailReminderId=reminder.id},edit={editing=reminder to it},now=reminderNow,
                                        first=first,last=reminder.id==rows.last().id,next=reminder.id==nextId,
                                        dayHeading=day) {
                                        action,minutes->graph.perform("reminder:"+reminder.id) {graph.action(reminder,action,minutes)}
                                    }
                                }
                            }
                            if(state.reminders.isEmpty()) item {
                                if(prism) PrismEmptySchedule()
                                else if(harbor) HarborEmptySchedule()
                                else PaperEmptySchedule()
                            }
                        }
                        DeskPage.WORKBENCH->{
                            val now=Instant.now()
                            val remindersById=state.reminders.filter {reminder->
                                reminder.status in setOf("pending","snoozed") &&
                                    runCatching {Instant.parse(reminder.remindAt)<=now}.getOrDefault(false)
                            }.associateBy {it.id}
                            val entries=snapshot.rows("attention").filter {entry->
                                !state.acknowledging(entry.text("ack_token","")) &&
                                    (entry.text("kind")!="reminder" || entry.text("id") in remindersById)
                            }
                            item {
                                Spacer(Modifier.height(10.dp))
                                WorkbenchAttentionCard(entries,state.snapshot != null,
                                onAcknowledge={entry->graph.acknowledge(entry.text("ack_token",""))},
                                completeReminder={entry->remindersById[entry.text("id")]?.let {graph.perform("reminder:"+it.id) {graph.action(it,"complete")}}},
                                canComplete={entry->entry.text("id") in remindersById && !state.editingReminder(entry.text("id"))},compactSummary=true) {entry->
                                pageScope.launch {
                                    checkingItems++
                                    try {
                                        graph.sync()
                                        val fresh=graph.state.value.snapshot ?: snapshot
                                        val current=fresh.rows("attention").firstOrNull {it.text("kind")==entry.text("kind") && it.text("id")==entry.text("id")}
                                        if(current==null) focusMessage="该事项已处理，已更新列表"
                                        else {
                                            val d=current.obj("destination");val id=d.text("id")
                                            when(d.text("type")) {
                                                "reminder"->detailReminderId=id
                                                "task"->fresh.rows("tasks").firstOrNull {it.text("task_id")==id}?.let {businessDetail=NotificationSection.TASKS to it}
                                                "server"->openServer(id)
                                                "agent_chat"->{voice=false;assistant=true}
                                                "steps"->openSteps()
                                                "myagent"->openManagement(id)
                                                else->{attentionDestination=d;if(d.text("type")=="settings") settingsModel.reload()}
                                            }
                                        }
                                    }catch(cancel: kotlinx.coroutines.CancellationException) {
                                        throw cancel
                                    }catch(error: Exception) {
                                        focusMessage=error.message ?: "连接失败，请重试"
                                    }finally {
                                        checkingItems--
                                    }
                                }
                            } }
                            val feedGap=Modifier.height(if(harbor || prism) 10.dp else 6.dp)
                            item(key="filters") { Spacer(feedGap); FeedFilters(filter) {filter=it;mailbox=""} }
                            val accountFilter=mailbox.takeIf {filter=="邮件"&&it.isNotBlank()}
                            val visible=feed.filter {entry->
                                (filter=="全部" || entry.category==filter) &&
                                    (accountFilter==null || entry.rows.first().text("account_id")==accountFilter)
                            }
                            if(filter=="邮件") item {
                                Spacer(feedGap)
                                MailAccess(accounts,mailbox,{mailbox=it}) { editSource("mail") }
                            }
                            if(filter=="自动任务") item { Spacer(feedGap); DeskOutlinedButton({section="自动任务"},modifier=Modifier.fillMaxWidth()) {Text("查看任务记录")} }
                            if(visible.isEmpty()) item {
                                Spacer(feedGap)
                                Text("暂无消息",
                                    color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.padding(12.dp))
                            }
                            items(visible,key={it.id},contentType={it.kind}) {entry->
                                if (entry === visible.first() && (harbor || prism || filter=="通知" || filter=="自动任务")) Spacer(feedGap)
                                FeedCard(entry,timezone,state.seenMessages,graph::markSeen,{openedMail=it},
                                    {id->inboxReference=id;inboxOpen=true},{businessDetail=NotificationSection.TASKS to it},::openSteps,
                                    first=entry === visible.first(),last=entry === visible.last())
                            }
                        }
                        DeskPage.TOOLS->{
                            val run=snapshot.obj("wxstep_plan").obj("run")
                            val job=snapshot.obj("wxstep")
                            val stepCaption=when {
                                run.text("status") in setOf("waiting","running","paused")->stepPlanLabel(run.text("status"))+" · 目标 "+run.obj("params").text("target")+" 步"
                                job.isNotEmpty()->job.text("steps")+" 步 · "+status(job.text("status"))
                                else->"每日计划与提交记录"
                            }
                            val tasks=snapshot.rows("tasks").distinctBy {it.text("task_id")}
                            val errors=tasks.count {it.text("status") in setOf("failed","warning","unknown")}
                            val network=snapshot.obj("feeds").obj("network")
                            val status=network.obj("data").text("online")
                            val taskInfo=when {
                                tasks.isEmpty()->"暂无任务"
                                errors>0->"${tasks.size} 项 · $errors 项需关注"
                                tasks.all{it.text("status")=="success"}->"${tasks.size} 项 · 最近均成功"
                                else->"${tasks.size} 项"
                            }
                            val networkInfo=when {
                                !state.connected || network.text("stale")=="true"->"上次同步数据"
                                status=="true"->"网络在线"
                                status=="false"->"连接异常"
                                else->"查看节点状态"
                            }
                            val ipInfo=localIp.preferredExit?.let {listOf(it.location,it.ip).filter(String::isNotBlank).joinToString("　")} ?: "查看各线路出口"
                            item(key="featured") {
                                val board=deltaBoard(snapshot,offline=!state.connected)
                                if(prism)PrismFeatured(stepCaption,board,::openSteps){section=DeltaTitle}
                                else if(harbor)HarborFeaturedTools(stepCaption,board,::openSteps){section=DeltaTitle}
                                else PaperFeaturedTools(stepCaption,board,::openSteps){section=DeltaTitle}
                            }
                            item(key="servers"){
                                ServerCard(snapshot,timezone,monitors,!state.connected,::openServer){editSource("servers")}
                            }
                            item(key="utilities"){
                                if(prism) PrismGroup {
                                    PrismSetting("自动任务",taskInfo,last=false,compact=true,alert=errors>0){section="自动任务"}
                                    PrismSetting("网络监控",networkInfo,last=false,compact=true,alert=status=="false"){section="网络监控"}
                                    PrismSetting("本机 IP",ipInfo,compact=true){showIp=true}
                                } else if(harbor) HarborUtilities {
                                    HarborUtility(R.drawable.harbor_tasks,"自动任务",taskInfo,errors>0) {section="自动任务"}
                                    HarborUtility(R.drawable.harbor_network,"网络监控",networkInfo,status=="false") {section="网络监控"}
                                    HarborUtility(R.drawable.harbor_ip,"本机 IP",ipInfo,last=true) {showIp=true}
                                } else PaperToolsIndex {
                                    PaperTool(R.drawable.paper_tasks,"自动任务",taskInfo,errors>0) {section="自动任务"}
                                    PaperTool(R.drawable.paper_network,"网络监控",networkInfo,status=="false") {section="网络监控"}
                                    PaperTool(R.drawable.paper_ip,"本机 IP",ipInfo,last=true) {showIp=true}
                                }
                            }
                        }
                    }
                }
                if(timeline) {
                    if(prism) PrismScheduleFooter { newReminder=true }
                    else if(harbor) HarborScheduleFooter { newReminder=true }
                    else PaperScheduleFooter { newReminder=true }
                }
            }
        }
        val loading=state.busy || refreshingIp || checkingItems>0 ||
            (showSettings && settingsState.busy)
        if(loading && !newReminder && !assistant && !appearance && !showIp) {
            Box(content,contentAlignment=Alignment.BottomCenter) { WorkbenchProgress() }
        }
    }
    attentionDestination?.let {destination->
        val section=destination.text("section");val close={attentionDestination=null}
        val config=settingsState.config
        if(destination.text("type")=="network") AttentionNetworkSheet(snapshot,destination.text("id"),"sync/all" in state.operations,{command("sync/all",buildJsonObject {})},close)
        else if(config!=null) key(section,destination.text("id")) {
            when(section) {
                "mail","servers"->MultiServiceSettings(section=="mail",config,settingsState.busy,settingsModel::save,close,settingsState.message,settingsModel::checkService,destination.text("id").takeIf {it.isNotBlank()},
                    issueAgentCommand=graph::issueAgentCommand)
                "github"->GitHubTaskSettings(config,settingsState.busy,settingsModel::save,close,settingsModel::checkGitHubTask,settingsState.message,destination.text("id").takeIf {it.isNotBlank()})
                "network"->NetworkSettings(config,settingsState.busy,{value,done->
                    settingsModel.save(value){
                        done()
                        if(value.obj("network").text("enabled")=="true")graph.perform("sync/all"){graph.syncAll()}
                    }
                },close,settingsState.message,destination.text("id",""))
                else->AlertDialog(onDismissRequest=close,title={Text("手机通知")},text={Column {NotificationSettings(graph,state,notify,exact,settings)}},confirmButton={TextButton(close) {Text("关闭")}})
            }
        } else AlertDialog(onDismissRequest=close,title={Text("读取接入设置")},text={Text(if(settingsState.failed) settingsState.message else "正在读取…")},confirmButton={TextButton({settingsModel.reload()}) {Text("重试")}},dismissButton={TextButton(close) {Text("关闭")}})
    }
    businessDetail?.let {(_,value)->
        val current=snapshot.rows("tasks").firstOrNull {it.text("task_id")==value.text("task_id")}
        if(current!=null) TaskDetail(current,timezone,onClose={businessDetail=null},history={
            businessDetail=null;historyTask=current.text("task_id","");history=true
        })
        else LaunchedEffect(value) {businessDetail=null;focusMessage="该事项已移除，已更新列表"}
    }
    editing?.let {(item,full)->
        key(item.id,item.revision) {
            ReminderEditor(item,timezone,full,state.editingReminder(item.id),{editing=null}) {patch->
                graph.perform("reminder:"+item.id){graph.editReminder(item,patch)}
                editing=null
            }
        }
    }
    detailReminder?.let {reminder->
        ReminderDetailSheet(reminder,timezone,state.editingReminder(reminder.id),onDismiss={detailReminderId=null},onEdit={detailReminderId=null;editing=reminder to it},onRepeat={repeat->
            command("reminder/repeat",buildJsonObject {put("id",reminder.id);put("revision",reminder.revision);put("repeat",deskJson.encodeToJsonElement(ReminderRepeat.serializer(),repeat))})
            detailReminderId=null
        }) {current,action,minutes->
            detailReminderId=null
            graph.perform("reminder:"+current.id) {graph.action(current,action,minutes)}
        }
    }
    if(logout) AlertDialog(onDismissRequest={logout=false},title={Text("退出 MyDesk？")},text={Text((if(state.queued > 0) "有 ${state.queued} 项操作尚未同步。退出会丢弃这些操作，并清理本机提醒与缓存。" else "退出后将清理本机提醒和缓存。")+"\n\n服务器保存的任务、Token 和其他配置会保留，重新登录后恢复。")},confirmButton={TextButton({logout=false; graph.perform { graph.logout() }}) {Text("退出")}},dismissButton={TextButton({logout=false}) {Text("继续使用")}})
}

@Composable internal fun DeskCard(title: String,headerAction: (@Composable ()->Unit)?=null,content: @Composable ColumnScope.()->Unit) {
    DeskThemePanel(contentPadding=PaddingValues(17.dp)) {
        if(title.isNotBlank()) Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            Text(title,modifier=Modifier.weight(1f).semantics {heading()},style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
            headerAction?.invoke()
        }
        if(title.isNotBlank()) Spacer(Modifier.height(9.dp))
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(9.dp),content=content)
    }
}

@Composable internal fun ReminderForm(busy: Boolean,timezone: String,active: Boolean=true,createRepeat: ((String,String,ReminderRepeat)->Unit)?=null,create: (String,String)->Unit) {
    val zone=remember(timezone) {ZoneId.of(timezone)}
    val initial=remember(timezone) {nextReminderMinute(Instant.now(),zone)}
    var clockMillis by remember(timezone) {mutableLongStateOf(System.currentTimeMillis())}
    var title by rememberSaveable {mutableStateOf("")}
    var dayEpoch by rememberSaveable(timezone) {mutableLongStateOf(initial.toLocalDate().toEpochDay())}
    val initialClock=initial.toLocalTime()
    var hours by rememberSaveable(timezone) {mutableIntStateOf(initialClock.hour)}
    var minutes by rememberSaveable(timezone) {mutableIntStateOf(initialClock.minute)}
    var countdown by rememberSaveable {mutableStateOf(false)}
    var durationHours by rememberSaveable {mutableIntStateOf(0)}
    var durationMinutes by rememberSaveable {mutableIntStateOf(15)}
    var durationSeconds by rememberSaveable {mutableIntStateOf(0)}
    var monthDay by rememberSaveable {mutableStateOf<Int?>(null)}
    var days by rememberSaveable {mutableStateOf(emptyList<Int>())}
    var repeatPicker by remember {mutableStateOf(false)}
    var reset by remember {mutableIntStateOf(0)}
    var manualTime by rememberSaveable(timezone) {mutableStateOf(false)}
    var previouslyActive by rememberSaveable {mutableStateOf(active)}
    LaunchedEffect(active,timezone) {
        if(active && !previouslyActive) {
            val fresh=nextReminderMinute(Instant.now(),zone)
            dayEpoch=fresh.toLocalDate().toEpochDay();hours=fresh.hour;minutes=fresh.minute
            clockMillis=System.currentTimeMillis();manualTime=false;reset++
        }
        previouslyActive=active
    }
    LaunchedEffect(active,timezone) {
        while(active) {
            clockMillis=System.currentTimeMillis()
            kotlinx.coroutines.delay(60_000-clockMillis%60_000)
        }
    }
    val today=Instant.ofEpochMilli(clockMillis).atZone(zone).toLocalDate()
    val selectedDate=java.time.LocalDate.ofEpochDay(dayEpoch.coerceAtLeast(today.toEpochDay()))
    val local=reminderDraftTime(selectedDate.atTime(hours,minutes),manualTime,Instant.ofEpochMilli(clockMillis),zone)
    fun freezeTime() {dayEpoch=local.toLocalDate().toEpochDay();hours=local.hour;minutes=local.minute;manualTime=true}
    val repeat=if(!countdown && (days.isNotEmpty()||monthDay!=null)) ReminderRepeat(days,local.hour,local.minute,timezone,dayOfMonth=monthDay) else null
    val selected=repeat?.next(Instant.ofEpochMilli(clockMillis))?.atZone(zone) ?: local.atZone(zone)
    val duration=durationHours*3600L+durationMinutes*60L+durationSeconds
    val valid=if(countdown) duration > 0 else if(repeat!=null) true else selected.toLocalDateTime() == local && selected.toInstant().isAfter(Instant.ofEpochMilli(clockMillis))
    DeskCard("") {
        DeskTextField(title,{title=it},label={Text("提醒事项（选填）")},placeholder={Text("留空默认为“提醒”")},enabled=!busy,modifier=Modifier.fillMaxWidth())
        key(countdown,reset) {
            if(countdown) DeskCountdownPicker(durationHours,durationMinutes,durationSeconds,!busy,{durationHours=it},{durationMinutes=it},{durationSeconds=it})
            else DeskReminderTimePicker(today,(local.toLocalDate().toEpochDay()-today.toEpochDay()).toInt(),local.hour,local.minute,!busy,
                {freezeTime();dayEpoch=today.plusDays(it.toLong()).toEpochDay()},{freezeTime();hours=it},{freezeTime();minutes=it},showDate=repeat==null)
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
        if(!countdown) TextButton({repeatPicker=true},enabled=!busy,contentPadding=PaddingValues(horizontal=0.dp),modifier=Modifier.weight(1f).heightIn(min=48.dp)) {Text("重复 · ${repeat?.label() ?: "仅一次"}",modifier=Modifier.fillMaxWidth(),maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)}
        Text(if(countdown) {
            if(valid) java.time.LocalTime.of(durationHours,durationMinutes,durationSeconds).format(DateTimeFormatter.ofPattern("HH:mm:ss"))+" 后提醒" else "请选择大于零的倒计时"
        } else if(valid) selected.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) else "请选择未来的有效时间",
            modifier=Modifier.weight(1f),textAlign=androidx.compose.ui.text.style.TextAlign.End,
            style=MaterialTheme.typography.bodySmall,color=if(valid) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
            DeskOutlinedButton({countdown=!countdown},modifier=Modifier.weight(1f),enabled=!busy) {Text(if(countdown) "切换日期" else "切换倒计时")}
            DeskButton({
                val now=Instant.now()
                val name=title.trim().ifBlank {"提醒"}
                val submitTime=if(!manualTime) nextReminderMinute(now,zone) else selected
                if(countdown && duration > 0) create(name,now.plusSeconds(duration).toString())
                else if(repeat!=null && createRepeat!=null) {
                    val rule=if(manualTime) repeat else repeat.copy(hour=submitTime.hour,minute=submitTime.minute)
                    createRepeat(name,rule.next(now).toString(),rule)
                }
                else if(!countdown && selected.toLocalDateTime() == local && submitTime.toInstant().isAfter(now)) create(name,submitTime.toInstant().toString())
                else clockMillis=now.toEpochMilli()
            },modifier=Modifier.weight(1f),enabled=!busy && valid) {Text("创建提醒")}
        }
    }
    if(repeatPicker) ReminderRepeatPicker(days,{repeatPicker=false},{days=it},dayOfMonth=monthDay,onMonthChange={monthDay=it},suggestedDay=local.dayOfMonth)
}

@Composable private fun NotificationSettings(graph: AppGraph,state: HomeState,notify: ()->Unit,exact: ()->Unit,settings: ()->Unit) {
    val context=graph.context
    val manager=context.getSystemService(NotificationManager::class.java)
    val alarms=context.getSystemService(AlarmManager::class.java)
    val notificationsAllowed=manager.areNotificationsEnabled()
    val exactAllowed=Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()
    val channel=manager.getNotificationChannel("reminders")
    val channelReady=(channel?.importance ?: 0) >= NotificationManager.IMPORTANCE_HIGH
    val pushReady=graph.push.configured && state.pushStatus?.get("push_available")?.jsonPrimitive?.booleanOrNull == true &&
        state.pushStatus?.get("token_registered_locally")?.jsonPrimitive?.booleanOrNull == true
    NotificationSettingsCard(notificationsAllowed,exactAllowed,channelReady,pushReady,notify,exact,settings)
}

@Composable internal fun NotificationSettingsCard(notificationsAllowed: Boolean,exactAllowed: Boolean,channelReady: Boolean,pushReady: Boolean,
    notify: ()->Unit,exact: ()->Unit,settings: ()->Unit,appearance: (@Composable ()->Unit)?=null) {
    DeskCard("通知状态") {
        Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            if(isPrism())PrismIcon(PrismArt.BELL,29.dp)
            else if(isHarbor()) androidx.compose.foundation.Image(painterResource(R.drawable.harbor_bell),null,Modifier.size(32.dp))
            else androidx.compose.foundation.Image(painterResource(R.drawable.paper_bell),null,Modifier.size(32.dp))
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                Text("手机通知",style=MaterialTheme.typography.titleSmall)
                Text(when {
                    !notificationsAllowed -> "通知未开启"
                    !exactAllowed -> "准时提醒未授权"
                    !channelReady -> "提醒通知需检查"
                    else -> "定时提醒已就绪"
                },style=MaterialTheme.typography.bodyMedium)
                Text(if(pushReady) "即时告警已连接" else "即时告警未启用",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DeskIconAction("通知设置",Icons.Default.Settings,settings)
        }
        if(!notificationsAllowed) DeskOutlinedButton(notify,modifier=Modifier.fillMaxWidth()) {Text("开启通知")}
        if(!exactAllowed) DeskOutlinedButton(exact,modifier=Modifier.fillMaxWidth()) {Text("允许准时提醒")}
        if(appearance!=null) {
            HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
            appearance()
        }
    }
}

internal fun date(value: String,zone: String): String = runCatching { DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.of(zone)).format(Instant.parse(value)) }.getOrDefault("尚未同步")
internal fun status(value: String) = mapOf("pending" to "等待提醒","snoozed" to "已延后","completed" to "已完成","failed" to "失败","warning" to "需留意","unknown" to "未知","success" to "成功","running" to "执行中","queued" to "排队中","dispatching" to "提交中","tracking_error" to "跟踪异常","up" to "在线","down" to "离线")[value] ?: value


@Composable internal fun WorkbenchProgress() {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(300)
        visible=true
    }
    if(visible) {
        // No input handler on the overlay: taps go to the content underneath.
        Box(Modifier.padding(bottom=16.dp).size(40.dp).shadow(4.dp,CircleShape)
            .background(MaterialTheme.colorScheme.surface,CircleShape).testTag("workbench-progress"),
            contentAlignment=Alignment.Center) {
            CircularProgressIndicator(Modifier.size(22.dp),strokeWidth=2.5.dp)
        }
    }
}

@Composable internal fun PageTitle(page:Int,appearance:()->Unit,settings:()->Unit) {
    if(page==DeskPage.TOOLS) {
        if(isPrism())PrismToolTitle(appearance,settings)
        else if(isHarbor()) HarborToolTitle(appearance,settings) else PaperToolsTitle(appearance,settings)
        return
    }
    Row(Modifier.fillMaxWidth().heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(DeskPage.titles[page],Modifier.weight(1f).semantics {heading()},style=MaterialTheme.typography.headlineSmall,
            textAlign=androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable private fun SubpageTitle(title:String,onBack:()->Unit,edit:Pair<String,()->Unit>?=null) {
    if(title=="设置") {
        if(isPrism())PrismBanner(PrismArt.SETTING,title,back=onBack)
        else if(isHarbor()) HarborSettingsTitle(onBack) else PaperSettingsTitle(onBack)
        return
    }
    Row(Modifier.fillMaxWidth().padding(horizontal=14.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
        IconButton(onBack) {
            DeskSymbol(Icons.AutoMirrored.Filled.ArrowBack,R.drawable.harbor_back,"返回")
        }
        Text(title,Modifier.weight(1f).semantics {heading()},style=MaterialTheme.typography.headlineSmall,
            textAlign=androidx.compose.ui.text.style.TextAlign.Center)
        val mark=when {isPrism()->prismSection(title)?.resource(prismDark());isHarbor()->harborSectionMark(title);else->paperSectionMark(title)}
        if(edit!=null) EditEntry(edit.first,edit.second)
        else if(mark!=null) Box(Modifier.size(48.dp),contentAlignment=Alignment.Center) {
            androidx.compose.foundation.Image(painterResource(mark),null,Modifier.size(31.dp))
        } else Spacer(Modifier.width(48.dp))
    }
}

@Composable internal fun WorkbenchLink(title:String,subtitle:String,onClick:()->Unit) {
    if(isPrism()) {
        PrismGroup { PrismSetting(title,subtitle,click=onClick) }
        return
    }
    if(isHarbor()) {
        HarborSettingsGroup { HarborSetting(title,subtitle,harborSectionMark(title),click=onClick) }
        return
    }
    PaperToolsIndex { PaperSetting(title,subtitle,paperSectionMark(title),onClick=onClick) }
}

@Composable internal fun IpSummary(state:LocalIpState,refresh:()->Unit,openDetails:()->Unit) {
    if(isPrism()) PrismIp(state,refresh,openDetails)
    else if(isHarbor()) HarborIp(state,refresh,openDetails)
    else PaperIp(state,refresh,openDetails)
}
