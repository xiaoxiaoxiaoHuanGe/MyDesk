package app.mydesk.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

internal fun inboxReadMatches(row: JsonObject,payload: JsonObject): Boolean =
    payload["through_seq"]?.jsonPrimitive?.longOrNull?.let {row.text("seq").toLongOrNull()?.let {seq->seq<=it}==true} ?: payload["ids"]?.jsonArray?.any {it.jsonPrimitive.content==row.text("id")}==true

@Composable internal fun RecentInbox(snapshot: JsonObject,open: (String?)->Unit) {
    val inbox=snapshot.obj("inbox")
    if(inbox.rows("recent").isEmpty()&&inbox.rows("sources").isEmpty())return
    DeskCard("最近通知",headerAction={DeskStateBadge("${inbox.text("unread","0")} 未读")}) {
        inbox.rows("recent").forEach {row->InboxMessageCard(row,snapshot.text("timezone","Asia/Shanghai"),compact=true) {open(row.text("id"))}}
        DeskOutlinedButton({open(null)},modifier=Modifier.fillMaxWidth()) {Text("查看全部")}
    }
}
private const val INBOX_SIZE=20
private const val AGENT_INBOX="00000000000000000000000000000001"

internal data class InboxWindow(val rows:List<JsonObject>,val number:Int,val pages:Int,val inbox:Int,
                               val archive:Int,val anchor:Long?,val cached:Boolean=false)

internal fun offlineInbox(rows:List<JsonObject>,source:String,archived:Boolean,number:Int):InboxWindow {
    val scoped=rows.filter {source.isEmpty() || it.text("source_id")==source}
        .sortedByDescending {it.text("seq").toLongOrNull()?:0}
    val (old,current)=scoped.partition {it.text("archived_at","").isNotBlank()}
    val visible=if(archived)old else current
    val pages=maxOf(1,(visible.size+INBOX_SIZE-1)/INBOX_SIZE)
    val page=number.coerceIn(1,pages)
    return InboxWindow(visible.drop((page-1)*INBOX_SIZE).take(INBOX_SIZE),page,pages,current.size,old.size,null,true)
}

private suspend fun AppGraph.loadInboxWindow(source:String,archived:Boolean,number:Int,anchor:Long?):InboxWindow {
    val url="/api/inbox?limit=$INBOX_SIZE&archived=$archived&page=$number"+
        (if(number>1&&anchor!=null)"&anchor=$anchor" else "")+
        (if(source.isNotBlank())"&source_id=$source" else "")
    val result=inboxRequest(url)
    if("pages" !in result)throw IllegalStateException("请升级通知服务")
    val rows=result.rows("items")
    repo.cacheInbox(rows)
    val pending=store.inboxPending().map {deskJson.parseToJsonElement(it.json).jsonObject}
    val seen=rows.map {row->
        if(pending.any {inboxReadMatches(row,it)}) JsonObject(row+("read_at" to JsonPrimitive("pending"))) else row
    }
    return InboxWindow(seen,result.text("page").toInt(),result.text("pages").toInt(),
        result.text("inbox_count").toInt(),result.text("archive_count").toInt(),result.text("anchor").toLongOrNull())
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun InboxSheet(graph:AppGraph,snapshot:JsonObject,close:()->Unit,initial:String?=null,
                                     onManage:()->Unit={}) {
    val info=snapshot.obj("inbox")
    val scope=rememberCoroutineScope()
    val zone=snapshot.text("timezone","Asia/Shanghai")
    val list=rememberLazyListState()
    var source by rememberSaveable {mutableStateOf("")}
    var archived by rememberSaveable {mutableStateOf(false)}
    var requested by rememberSaveable {mutableIntStateOf(1)}
    var anchor by rememberSaveable {mutableStateOf<Long?>(null)}
    var page by remember {mutableStateOf<InboxWindow?>(null)}
    var detail by remember {mutableStateOf<JsonObject?>(null)}
    var busy by remember {mutableStateOf(false)}
    var loading by remember {mutableStateOf(false)}
    var message by remember {mutableStateOf("")}
    var refresh by remember {mutableIntStateOf(0)}
    var newItems by remember {mutableStateOf(false)}
    fun reset() {
        requested=1;anchor=null;page=null;newItems=false;refresh++
        scope.launch{list.scrollToItem(0)}
    }
    val sources=info.rows("sources")
    LaunchedEffect(sources,source) {
        if(source.isNotEmpty()&&source!=AGENT_INBOX&&sources.none {it.text("id")==source}){
            source="";reset()
        }
    }
    // Keep the arrival boundary fixed on older pages. A newer notification must not displace the row being read.
    LaunchedEffect(source,archived,requested,refresh,info,detail==null) {
        if(detail!=null)return@LaunchedEffect
        if(requested>1&&anchor!=null && (info.text("latest_seq","").toLongOrNull()?:0)>anchor!!)newItems=true
        loading=true
        try {
            val value=graph.loadInboxWindow(source,archived,requested,anchor)
            page=value;anchor=value.anchor
            if(value.number!=requested)requested=value.number
            message=""
        }catch(cancel:CancellationException){throw cancel}
        catch(e:Exception){
            if(page==null||page?.number!=requested) {
                val cached=offlineInbox(graph.store.inboxCache(),source,archived,requested)
                page=cached
                if(cached.number!=requested)requested=cached.number
            }
            message=if(e is ApiError&&e.status==404)"服务器暂未支持通知收件箱"
                    else if(e.message=="请升级通知服务")"请升级通知服务" else "离线缓存 · 总数仅含本机记录"
        }finally{loading=false}
    }
    suspend fun open(id:String) {
        if(busy)return
        busy=true
        try{
            val body=graph.inboxRequest("/api/inbox/$id")
            graph.repo.cacheInbox(listOf(body))
            detail=body;message=""
        }catch(cancel:CancellationException){throw cancel}
        catch(e:Exception) {
            detail=if(e is ApiError&&e.status==404)null else graph.store.inboxMessage(id)
            message=if(detail==null)"通知已清理或尚未缓存" else "显示离线缓存"
        }finally{busy=false}
    }
    LaunchedEffect(initial){if(initial!=null)open(initial)}
    fun leaveDetail(){detail=null;message="";refresh++}
    val selected=detail
    LaunchedEffect(selected?.text("id")){
        if(selected!=null&&selected.text("read_at","").isBlank()){
            try {
                graph.readInbox(buildJsonObject {putJsonArray("ids"){add(selected.text("id"))}})
                if(detail==selected)detail=JsonObject(selected+("read_at" to JsonPrimitive("read")))
            }catch(cancel:CancellationException){throw cancel}
            catch(_:Exception){message="已读状态同步失败，可重试"}
        }
    }
    DeskModalSheet(onDismissRequest={if(detail!=null)leaveDetail() else close()},
        sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)) {
        androidx.activity.compose.BackHandler(enabled=selected!=null&&!busy){leaveDetail()}
        Column(Modifier.fillMaxWidth().fillMaxHeight(.87f).padding(horizontal=16.dp).padding(bottom=10.dp),
            verticalArrangement=Arrangement.spacedBy(8.dp)) {
            InboxSheetHeader(if(selected==null)"通知收件箱" else "通知详情",close,
                back=if(selected==null)null else ::leaveDetail,busy=busy,
                onManage=if(selected==null)onManage else null)
            if(message.isNotEmpty()) InboxHint(message)
            if(busy || (loading && page==null && selected==null))LinearProgressIndicator(Modifier.fillMaxWidth())
            if(selected!=null){
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).fillMaxWidth(),
                    verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    Text(selected.text("title"),style=MaterialTheme.typography.titleMedium)
                    InboxHint(selected.text("source_name")+" · "+date(selected.text("received_at"),zone))
                    HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
                    SelectionContainer {Text(selected.text("body",selected.text("summary")),style=MaterialTheme.typography.bodyLarge)}
                }
                if(selected.text("read_at","").isBlank()&&message.isNotBlank()) TextButton({
                    scope.launch {runCatching {graph.readInbox(buildJsonObject {putJsonArray("ids"){add(selected.text("id"))}})}
                        .onSuccess {leaveDetail()}.onFailure {message="请联网后重试"}}
                }){Text("标为已读")}
                if(info.text("archive_supported")=="true") {
                    val move=selected.text("archived_at","").isBlank()
                    DeskOutlinedButton({scope.launch {
                        busy=true
                        try{
                            graph.inboxRequest("/api/inbox/archive","POST",buildJsonObject {
                                putJsonArray("ids"){add(selected.text("id"))};put("archived",move)
                            })
                            val now=java.time.Instant.now().toString()
                            graph.repo.cacheInbox(listOf(JsonObject(selected+mapOf(
                                "archived_at" to (if(move)JsonPrimitive(now) else JsonNull),"read_at" to JsonPrimitive(now)))))
                            graph.context.getSystemService(android.app.NotificationManager::class.java)
                                .cancel("inbox:"+selected.text("id"),2)
                            graph.requestSync()
                            leaveDetail()
                        }catch(cancel:CancellationException){throw cancel}
                        catch(_:Exception){message="归档状态未确认，请联网后刷新"}
                        finally{busy=false}
                    }},Modifier.fillMaxWidth(),enabled=!busy){Text(if(move)"归档通知" else "移回收件箱")}
                }
            }else{
                val data=page
                val rows=data?.rows.orEmpty()
                fun count(k:String,v:Int?):String=v?.toString()?:if(source.isEmpty())info.text(k,"—") else "—"
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    listOf("收件箱 "+count("inbox_count",data?.inbox),"已归档 "+count("archive_count",data?.archive)).forEachIndexed {i,title->
                        DeskThemeChip(title,archived==(i==1),{
                            if(archived!=(i==1)){archived=i==1;reset()}
                        },Modifier.weight(1f),enabled=!busy)
                    }
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                    val filters=linkedMapOf("" to "全部来源",AGENT_INBOX to "MyAgent")
                    sources.forEach {filters[it.text("id")]=it.text("name")}
                    filters.forEach {(id,name)->FilterChip(source==id,{if(id!=source){source=id;reset()}},label={Text(name)},enabled=!busy)}
                    if(sources.isEmpty())TextButton(onManage){Text("添加来源")}
                }
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
                    TextButton({reset()},enabled=!busy){Text(if(newItems)"查看新通知" else "刷新")}
                    TextButton({scope.launch {
                        busy=true
                        try{
                            graph.readInbox(buildJsonObject {putJsonArray("ids"){rows.forEach {add(it.text("id"))}}})
                            refresh++
                        }catch(cancel:CancellationException){throw cancel}
                        catch(_:Exception){message="标记失败，请重试"}
                        finally{busy=false}
                    }},enabled=!busy&&!loading&&rows.any{it.text("read_at","").isBlank()}){Text("本页已读")}
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(),state=list,verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    if(data!=null&&rows.isEmpty())item {InboxHint(if(archived)"暂无归档通知" else "暂无通知")}
                    items(rows,key={it.text("id")}){row->
                        InboxMessageCard(row,zone) {scope.launch{open(row.text("id"))}}
                    }
                }
                if(data!=null)PageControls(data.number,data.pages,busy || loading){n->
                    requested=n
                    if(n==1){anchor=null;newItems=false}
                    scope.launch {list.scrollToItem(0)}
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun NotificationSourcesSheet(graph: AppGraph,close: ()->Unit) {
    val scope=rememberCoroutineScope();val clipboard=LocalClipboardManager.current
    var sources by remember {mutableStateOf<List<JsonObject>>(emptyList())};var name by rememberSaveable {mutableStateOf("")}
    var cpe by rememberSaveable {mutableStateOf(true)};var busy by remember {mutableStateOf(false)}
    var message by remember {mutableStateOf("")};var path by remember {mutableStateOf("")};var removing by remember {mutableStateOf<JsonObject?>(null)}
    var renaming by remember {mutableStateOf<JsonObject?>(null)};var renamed by remember {mutableStateOf("")}
    var creating by rememberSaveable {mutableStateOf(false)}
    var selectedId by rememberSaveable {mutableStateOf("")}
    var pushReady by remember {mutableStateOf<Boolean?>(null)}
    var rotating by remember {mutableStateOf<JsonObject?>(null)}
    val selected=sources.firstOrNull {it.text("id")==selectedId}
    val zone=graph.state.value.snapshot?.text("timezone","Asia/Shanghai") ?: "Asia/Shanghai"
    fun back() {creating=false;selectedId="";message=""}
    suspend fun refresh() {val result=graph.inboxRequest("/api/notification-sources");sources=result.rows("sources");pushReady=result.text("push_available")=="true"}
    fun perform(operation: suspend ()->Unit) {if(busy)return;scope.launch {busy=true;message="";try {operation();refresh()}catch(error: Exception) {if(error is kotlinx.coroutines.CancellationException)throw error;message=if(error is ApiError && error.status==404) "服务器暂未支持通知接入" else error.message ?: "操作失败"}finally {busy=false}}}
    LaunchedEffect(Unit) {perform {}}
    DeskModalSheet(onDismissRequest={if(!busy)close()},dragDismissEnabled=!busy,sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal=24.dp,vertical=16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            InboxSheetHeader(if(creating) "添加通知来源" else if(selected!=null) "来源详情" else "通知来源",close,back=if(creating||selected!=null) ::back else null,busy=busy)
            if(message.isNotBlank()) Text(message,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(creating) {
                DeskTextField(name,{name=it},label={Text("来源名称")},singleLine=true,enabled=!busy,modifier=Modifier.fillMaxWidth())
                Text("消息类型",style=MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    FilterChip(cpe,{cpe=true},label={Text("CPE 短信")},enabled=!busy)
                    FilterChip(!cpe,{cpe=false},label={Text("通用文本")},enabled=!busy)
                }
                if(cpe) InboxHint("CPE 短信需携带消息 ID")
                DeskButton({perform {path=graph.inboxRequest("/api/notification-sources","POST",buildJsonObject {put("name",name.trim());put("kind",if(cpe) "cpe" else "text")}).text("receive_path");name="";creating=false}},enabled=!busy&&name.isNotBlank(),modifier=Modifier.fillMaxWidth()) {Text("创建来源")}
            } else if(selected!=null) {
                Surface(shape=MaterialTheme.shapes.large,color=MaterialTheme.colorScheme.surfaceContainerLow,modifier=Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Text(selected.text("name"),style=MaterialTheme.typography.titleMedium)
                        InboxHint(if(selected.text("kind")=="cpe") "CPE 短信" else "通用文本")
                        InboxHint(sourceReceivedLabel(selected,zone))
                    }
                }
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    Text("启用来源",Modifier.weight(1f),style=MaterialTheme.typography.bodyLarge)
                    Switch(selected.text("enabled")=="1",{value->perform {graph.inboxRequest("/api/notification-sources/${selected.text("id")}","PATCH",buildJsonObject {put("enabled",value)})}},enabled=!busy,modifier=Modifier.semantics {contentDescription="启用来源"})
                }
                DeskSettingRow("来源名称",selected.text("name"),{renaming=selected;renamed=selected.text("name")},enabled=!busy)
                DeskSettingRow("重置接收地址","旧地址将立即失效",{rotating=selected},enabled=!busy)
                TextButton({removing=selected},enabled=!busy,colors=ButtonDefaults.textButtonColors(contentColor=MaterialTheme.colorScheme.error)) {Text("删除来源")}
            } else {
                if(sources.isEmpty()&&!busy) InboxHint("还没有来源，添加后即可接收消息")
                sources.forEach {row->NotificationSourceCard(row,zone,{selectedId=row.text("id");message=""},enabled=!busy)}
                DeskButton({creating=true;name="";cpe=true;message=""},enabled=!busy,modifier=Modifier.fillMaxWidth()) {Text("添加来源")}
                pushReady?.let {InboxHint(if(it) "后台推送已配置" else "后台推送未配置，消息仍可同步")}
                if(message.isNotEmpty()) TextButton({perform {}},enabled=!busy) {Text("重试")}
            }
            if(path.isNotEmpty()) {
                Surface(shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.primaryContainer,modifier=Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Text("接收地址已生成",style=MaterialTheme.typography.titleSmall,color=MaterialTheme.colorScheme.onPrimaryContainer)
                        Text("地址仅显示一次，请及时复制",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onPrimaryContainer)
                        DeskOutlinedButton({clipboard.setText(AnnotatedString(graph.state.value.server+path))},modifier=Modifier.fillMaxWidth()) {Text("复制接收地址")}
                        TextButton({path=""}) {Text("已保存，隐藏")}
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
    removing?.let {row->AlertDialog(onDismissRequest={removing=null},title={Text("删除来源？")},text={Text("历史消息保留，将停止接收新消息。")},confirmButton={TextButton({removing=null;perform {graph.inboxRequest("/api/notification-sources/${row.text("id")}","DELETE");selectedId=""}}) {Text("删除")}},dismissButton={TextButton({removing=null}) {Text("取消")}})}
    rotating?.let {row->AlertDialog(onDismissRequest={rotating=null},title={Text("重置接收地址？")},text={Text("旧地址立即失效，请同步更新发送方配置。")},confirmButton={TextButton({rotating=null;perform {path=graph.inboxRequest("/api/notification-sources/${row.text("id")}/rotate-secret","POST").text("receive_path")}}) {Text("重置")}},dismissButton={TextButton({rotating=null}) {Text("取消")}})}
    renaming?.let {row->AlertDialog(onDismissRequest={renaming=null},title={Text("来源名称")},text={DeskTextField(renamed,{renamed=it},singleLine=true)},confirmButton={TextButton({renaming=null;perform {graph.inboxRequest("/api/notification-sources/${row.text("id")}","PATCH",buildJsonObject {put("name",renamed.trim())})}},enabled=renamed.isNotBlank()) {Text("保存")}},dismissButton={TextButton({renaming=null}) {Text("取消")}})}
}
