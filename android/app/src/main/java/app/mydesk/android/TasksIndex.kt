package app.mydesk.android

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import java.time.Instant
import java.time.ZoneId
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*

internal data class RunPage(val id:String="",val filter:String="all",val page:Int=1,val total:Int=0,
                            val pages:Int=0,val anchor:Long?=null,val items:List<JsonObject> = emptyList())

internal data class RunQuery(val task:String,val page:Int,val filter:String,val anchor:Long?)
internal class TaskPages(private val query:suspend (JsonObject)->JsonObject):ViewModel() {
    // Session-local pages, keyed by identity and watermark. Never use a page from a previous login.
    private val cache=object:LinkedHashMap<RunQuery,RunPage>(12,.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<RunQuery,RunPage>?)=size>12
    }
    var state by mutableStateOf(RunPage())
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf("")
        private set
    private var request:Job?=null
    private var serial=0
    private var failed:RunQuery?=null

    fun open(id:String,filter:String="all",page:Int=1,anchor:Long?=null) {
        load(RunQuery(id,page,filter,anchor))
    }
    fun retry() {failed?.let(::load)}
    fun close() {serial++;request?.cancel();busy=false;error="";failed=null}
    private fun load(q:RunQuery) {
        close()
        val generation=serial
        if(q.task!=state.id)state=RunPage(id=q.task,filter=q.filter,page=q.page)
        cache[q]?.let {state=it;return}
        busy=true
        request=viewModelScope.launch {
            try {
                val data=query(buildJsonObject {
                    put("task_id",q.task);put("page",q.page);put("status",q.filter)
                    q.anchor?.let {put("anchor",it)}
                })
                if(generation!=serial)return@launch
                val rows=data.rows("items")
                val count=data.text("total").toInt()
                val page=data.text("page").toInt()
                val pages=data.text("pages").toInt()
                val stamp=data.text("anchor").toLong()
                require(data.text("task_id")==q.task && data.text("status")==q.filter && count>=0 &&
                    pages==(count+19)/20 && page in 1..maxOf(1,pages) && stamp>=0 && (q.anchor==null || stamp==q.anchor) &&
                    rows.size==minOf(20,count-(page-1)*20) && rows.map{it.text("id")}.distinct().size==rows.size &&
                    rows.all { it.text("task_id")==q.task && (it.text("id").toLongOrNull()?:0) in 1L..stamp })
                state=RunPage(q.task,q.filter,page,count,pages,stamp,rows)
                cache[q.copy(page=page,anchor=stamp)]=state
            } catch(c:CancellationException){throw c}
            catch(e:Exception){
                if(generation==serial){
                    failed=q
                    error=if(e is ApiError)e.message?:"无法获取执行记录" else "暂时无法更新，已保留当前记录"
                }
            } finally {if(generation==serial)busy=false}
        }
    }
}

internal suspend fun AppGraph.queryTaskPage(payload:JsonObject):JsonObject =
    inboxRequest("/api/command","POST",buildJsonObject {put("action","task/page");put("payload",payload)})

@Composable private fun listRound(i:Int,last:Int):Modifier {
    val radius=when{isPrism()->14.dp;isHarbor()->18.dp;else->8.dp}
    val top=if(i==0)radius else 0.dp
    val bottom=if(i==last)radius else 0.dp
    return Modifier.clip(RoundedCornerShape(top,top,bottom,bottom))
}

private fun shortRunDate(stamp:String,zone:String):String {
    if(stamp.isBlank())return "尚未执行"
    val now=Instant.now()
    val day=runCatching {Instant.parse(stamp).atZone(ZoneId.of(zone)).toLocalDate()}.getOrNull()
    val formatted=date(stamp,zone)
    return if(day!=null && now.atZone(ZoneId.of(zone)).toLocalDate()==day)formatted.substringAfter(" ") else formatted
}

private fun taskColorKey(item:JsonObject)=when(item.text("status")) {
    "success"->0
    "running"->1
    else->2
}

@Composable private fun ResultLabel(item:JsonObject) {
    val colors=MaterialTheme.colorScheme
    val message=when(item.text("status")){
        "success"->"成功"
        "unknown"->"待核实"
        "warning"->"部分异常"
        else->status(item.text("status"))
    }
    Text(message,style=MaterialTheme.typography.labelMedium,color=when(taskColorKey(item)){
        0->colors.primary
        1->colors.tertiary
        else->colors.error
    })
}

@Composable internal fun PageControls(page:Int,pages:Int,busy:Boolean,select:(Int)->Unit) {
    if(pages<2)return
    val harbor=isHarbor()
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.SpaceBetween) {
        IconButton({select(page-1)},enabled=!busy && page>1) {
            Icon(painterResource(if(harbor)R.drawable.harbor_back else R.drawable.paper_back),"上一页",Modifier.size(21.dp))
        }
        Text("$page / $pages",style=MaterialTheme.typography.bodyMedium)
        IconButton({select(page+1)},enabled=!busy && page<pages) {
            Icon(painterResource(if(harbor)R.drawable.harbor_chevron else R.drawable.paper_chevron),"下一页",Modifier.size(19.dp))
        }
    }
}

@Composable internal fun TasksIndex(tasks:List<JsonObject>,zone:String,list:LazyListState,pageIndex:Int,
                        select:(Int)->Unit,past:List<JsonObject>,includePast:Boolean,
                        onScope:(Boolean)->Unit,open:(String)->Unit) {
    val pastIds=remember(past){past.map {it.text("task_id")}.toSet()}
    val items=remember(tasks,past,includePast){
        (if(includePast) tasks+past else tasks).distinctBy {it.text("task_id")}
            .sortedByDescending {it.text("timestamp","")}
    }
    val count=items.mapNotNull { it.text("run_count","").toLongOrNull() }.takeIf{it.size==items.size}?.sum()
    val pages=(items.size+19)/20
    val page=pageIndex.coerceIn(1,maxOf(1,pages))
    val slice=items.drop((page-1)*20).take(20)
    val colors=MaterialTheme.colorScheme
    val scope=rememberCoroutineScope()
    Column(Modifier.fillMaxSize().padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
            val caption="共 ${items.size} 个任务"
            if(past.isEmpty()) Text(caption,Modifier.padding(vertical=7.dp),style=MaterialTheme.typography.titleSmall)
            else Box {
                var expanded by remember {mutableStateOf(false)}
                TextButton({expanded=true},modifier=Modifier.testTag("task-scope")) {
                    Text(caption,style=MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.width(6.dp))
                    if(isHarbor())HarborDropdown() else PaperDropdown()
                }
                DropdownMenu(expanded,{expanded=false}) {
                    for(include in listOf(false,true))DropdownMenuItem(
                        text={Text(if(include)"包含已停用任务" else "当前任务")},
                        onClick={expanded=false;onScope(include);scope.launch {list.scrollToItem(0)}})
                }
            }
            count?.let {Text("保留 $it 次执行",color=colors.onSurfaceVariant,style=MaterialTheme.typography.bodySmall)}
        }
        if(items.isEmpty()) Text("暂无自动任务",style=MaterialTheme.typography.bodyMedium)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(),state=list,contentPadding=PaddingValues(bottom=12.dp)) {
            itemsIndexed(slice,key={_,row->row.text("task_id")}) {i,row->
                val number=row.text("run_count","").toLongOrNull()
                val stamp=row.text("timestamp","")
                val time=shortRunDate(stamp,zone)
                val large=LocalDensity.current.fontScale>1.16f || androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp<327
                val name=row.text("task_name","").ifBlank {row.text("task_id")}
                val title:@Composable (Modifier)->Unit={m->
                    Text(name,m,style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold,
                        maxLines=if(large)3 else 1,overflow=TextOverflow.Ellipsis)
                }
                Column(Modifier.fillMaxWidth().then(listRound(i,slice.lastIndex)).background(colors.surface)
                    .clickable(role=Role.Button){open(row.text("task_id"))}
                    .heightIn(min=57.dp).padding(horizontal=11.dp,vertical=9.dp),
                    verticalArrangement=Arrangement.spacedBy(4.dp,Alignment.CenterVertically)){
                    if(large) title(Modifier)
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                        horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        if(!large)title(Modifier.weight(1f))
                        if(row.text("task_id") in pastIds)
                            Text("已停用",style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant)
                        else ResultLabel(row)
                        Text(time,style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant)
                        if(number!=null)Text("$number 次",style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant)
                        FiveChevron()
                    }
                }
                if(i!=slice.lastIndex) HorizontalDivider(color=colors.outlineVariant)
            }
        }
        PageControls(page,pages,false) {select(it);scope.launch {list.scrollToItem(0)}}
    }
}

@Composable internal fun TaskExecutions(model:TaskPages,taskId:String,zone:String) {
    val info=model.state
    val palette=MaterialTheme.colorScheme
    val list=rememberLazyListState()
    var details by remember(taskId) { mutableStateOf<JsonObject?>(null) }
    var savedFilter by rememberSaveable(taskId) {mutableStateOf("all")}
    var savedPage by rememberSaveable(taskId) {mutableIntStateOf(1)}
    var anchor by rememberSaveable(taskId) {mutableStateOf<Long?>(null)}
    DisposableEffect(taskId) {
        model.open(taskId,savedFilter,savedPage,anchor)
        onDispose {model.close()}
    }
    if(info.id!=taskId)return
    LaunchedEffect(info) {
        if(info.anchor!=null) {
            if(info.page!=savedPage || info.filter!=savedFilter || anchor!=null && info.anchor!=anchor)list.scrollToItem(0)
            savedPage=info.page;savedFilter=info.filter;anchor=info.anchor
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(7.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Text(if(info.anchor==null)"执行记录" else "共 ${info.total} 次执行",Modifier.weight(1f),
                style=MaterialTheme.typography.titleSmall)
            IconButton({model.open(taskId,info.filter)},enabled=!model.busy) {
                if(isPrism())PrismIcon(PrismArt.REFRESH,20.dp,"刷新执行记录")
                else Icon(painterResource(if(isHarbor())R.drawable.harbor_refresh else R.drawable.paper_refresh),"刷新执行记录",Modifier.size(20.dp))
            }
        }
        FlowRow(horizontalArrangement=Arrangement.spacedBy(7.dp)) {
            for((key,label) in listOf("all" to "全部","success" to "成功","failed" to "失败","other" to "其他")) {
                FilterChip(info.filter==key,{if(info.filter!=key)model.open(taskId,key,1,info.anchor)},
                    label={Text(label)},enabled=!model.busy)
            }
        }
        if(model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if(model.error.isNotBlank()) Row(verticalAlignment=Alignment.CenterVertically) {
            Text(model.error,Modifier.weight(1f),color=palette.error)
            TextButton({model.retry()}){Text("重试")}
        }
        if(info.anchor!=null && info.total==0)Text("该范围内暂无历史记录",color=palette.onSurfaceVariant)
        LazyColumn(Modifier.weight(1f),state=list,contentPadding=PaddingValues(bottom=12.dp)) {
            itemsIndexed(info.items,key={_,r->r.text("id")}) {i,row->
                Row(Modifier.fillMaxWidth().then(listRound(i,info.items.lastIndex)).background(palette.surface).testTag("execution-"+row.text("id"))
                    .clickable(role=Role.Button){details=row}.heightIn(min=49.dp).padding(horizontal=12.dp,vertical=9.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text(date(row.text("timestamp"),zone),Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium)
                    if(row.text("status")=="success" && row.text("message","").contains("通知失败"))
                        Text("通知未送达",color=palette.error,style=MaterialTheme.typography.labelSmall)
                    ResultLabel(row)
                    FiveChevron()
                }
                if(i<info.items.lastIndex)HorizontalDivider(color=palette.outlineVariant)
            }
        }
        PageControls(info.page,info.pages,model.busy) {model.open(taskId,info.filter,it,info.anchor)}
    }
    details?.let {row->TaskDetail(row,zone,onClose={details=null})}
}
