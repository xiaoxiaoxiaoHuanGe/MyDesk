package app.mydesk.android

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.time.Instant
import kotlin.math.roundToInt

internal const val SERVER_PAGE="主机状态"
internal const val SERVICE_PAGE="全部服务"

internal class MonitorIndex {
    var hosts by mutableStateOf<List<JsonObject>>(emptyList())
    var error by mutableStateOf(false)
    var checked by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var now by mutableStateOf(Instant.now())
    var last=0L

    fun find(server:JsonObject):JsonObject? {
        val name=server.text("name","").removeSuffix("服务器").trim()
        val id=server.text("id","")
        val exact=hosts.singleOrNull {it.text("id","")==id && id.isNotBlank()}
        if(exact!=null)return exact
        if(name.isEmpty())return null
        return hosts.singleOrNull {it.text("name","").removeSuffix("服务器").trim()==name}
    }
}

@Composable internal fun rememberMonitorIndex(graph:AppGraph,visible:Boolean):MonitorIndex {
    val session=graph.assistantSession()
    val owner=LocalLifecycleOwner.current
    val state=remember(session){ MonitorIndex() }
    LaunchedEffect(visible,session,owner) {
        if(!visible)return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while(isActive) {
                state.now=Instant.now()
                if(session!=null && state.now.epochSecond-state.last>=60) {
                    state.busy=true
                    try {
                        val response=graph.assistantCall(session,"manage",buildJsonObject {put("op","monitor")})
                        state.hosts=response.rows("hosts")
                        state.error=false
                        state.last=state.now.epochSecond
                    } catch(c:CancellationException){throw c}
                    catch(_:Exception){state.error=true}
                    finally {state.busy=false;state.checked=true}
                }
                delay(15000)
            }
        }
    }
    return state
}

private fun JsonObject.isOlder(now:Instant,seconds:Long):Boolean {
    val at=runCatching {Instant.parse(text("updated_at",""))}.getOrNull()?:return false
    return at.plusSeconds(seconds)<now
}
internal fun staleSample(server:JsonObject,feed:JsonObject,now:Instant,offline:Boolean):Boolean =
    offline || server.text("stale")=="true" || (server.text("provider")!="agent" && feed.text("stale")=="true") ||
        server.isOlder(now,if(server.text("provider")=="agent")180 else 300)

internal fun inventoryCurrent(inventory:JsonObject?,index:MonitorIndex):Boolean =
    !index.error && inventory!=null && inventory.text("fresh")=="true" &&
        !inventory.isOlder(index.now,210) && inventory.text("inventory","") !in setOf("failed","stale","error")

internal fun serviceIssue(item:JsonObject):Boolean =
    item.text("status")=="down" || (item.text("days_left","").toIntOrNull()?:Int.MAX_VALUE)<=14

private fun serviceLabel(s:JsonObject,fresh:Boolean):String=when {
    !fresh->"旧数据"
    s.text("status")=="unknown"->"待核实"
    s.text("status")=="down"->if(s.text("expected")=="stopped")"意外运行" else "异常"
    s.text("expected")=="stopped" && s.text("actual")=="已停止"->"按计划停止"
    s.text("days_left","").toIntOrNull()!=null->"证书剩余 "+s.text("days_left")+" 天"
    s.text("status")=="up"->"正常"
    else->"待核实"
}

private fun stateLabel(server:JsonObject,stale:Boolean):String = when {
    server.text("status")=="down"->"离线"
    server.text("status")=="unknown" && server.text("provider")=="agent"->if(server.text("updated_at","").isEmpty()) "等待首次上报" else "等待上报"
    stale->"数据过期"
    server.text("error","").isNotBlank()->"采集异常"
    server.text("retrying")=="true"->"正在重试"
    server.text("status")=="up"->"在线"
    else->"待核实"
}

private val fields=listOf("cpu" to "CPU","ram" to "内存","disk" to "磁盘")

@Composable internal fun ServerOverview(snapshot:JsonObject,zone:String,index:MonitorIndex,
                                        offline:Boolean,open:(String)->Unit,setup:()->Unit) {
    val feed=snapshot.obj("feeds").obj("servers")
    val data=feed.obj("data")
    val servers=data.rows("items").distinctBy {it.text("id")}
    val colors=MaterialTheme.colorScheme
    val updated=feed.text("updated_at","")
    val title=when {
        offline->"离线 · 上次同步"
        feed.text("stale")=="true"->"部分采样已过期"
        updated.isNotBlank()->date(updated,zone)+" 更新"
        else->""
    }
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal=3.dp),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            if(isPrism())PrismIcon(PrismArt.SERVER,22.dp)
            else Image(painterResource(if(isHarbor())R.drawable.harbor_servers else R.drawable.paper_servers),null,Modifier.size(25.dp))
            Text("服务器",Modifier.semantics { heading() },style=MaterialTheme.typography.titleMedium)
            EditEntry("管理服务器接入",setup)
            Spacer(Modifier.weight(1f))
            if(title.isNotBlank()) Text(title,color=colors.onSurfaceVariant,style=MaterialTheme.typography.labelSmall)
        }
        Surface(Modifier.fillMaxWidth().testTag("host-overview"),shape=deskPanelShape(),color=colors.surface) {
            BoxWithConstraints {
                val stacked=LocalDensity.current.fontScale>1.20f || maxWidth<300.dp
                Column(Modifier.fillMaxWidth()) {
                    if(servers.isEmpty()) {
                        if(snapshot.obj("configured").text("servers")!="true")
                            TextButton(setup,Modifier.fillMaxWidth().heightIn(min=48.dp)) { Text("添加服务器") }
                        else Text(data.text("error","").ifBlank {"等待服务器数据"},Modifier.padding(14.dp))
                    } else {
                        if(data.text("error","").isNotBlank()) Text("监控暂不可用 · 以下为上次数据",
                            Modifier.padding(12.dp),color=colors.error,style=MaterialTheme.typography.bodySmall)
                        if(!stacked) Row(Modifier.fillMaxWidth().background(colors.surfaceContainer)
                            .padding(horizontal=12.dp,vertical=6.dp)) {
                            Text("主机",Modifier.weight(2.7f),style=MaterialTheme.typography.labelMedium,color=colors.onSurfaceVariant)
                            for((_,label) in fields) Text(label,Modifier.weight(1f),style=MaterialTheme.typography.labelMedium,
                                color=colors.onSurfaceVariant,textAlign=TextAlign.End)
                        }
                        servers.forEachIndexed {i,server->
                            val id=server.text("id")
                            val stale=staleSample(server,feed,index.now,offline) || data.text("error","").isNotBlank()
                            val status=stateLabel(server,stale)
                            val host=index.find(server)
                            val warnings=if(!offline && inventoryCurrent(host,index)) host?.rows("services").orEmpty().filter(::serviceIssue) else emptyList()
                            if(i>0) HorizontalDivider(Modifier.padding(horizontal=12.dp),color=colors.outlineVariant)
                            Column(Modifier.fillMaxWidth().testTag("host-row-"+id).clickable(role=Role.Button){open(id)}
                                .heightIn(min=60.dp).padding(horizontal=12.dp,vertical=10.dp),
                                verticalArrangement=Arrangement.spacedBy(7.dp,Alignment.CenterVertically)) {
                                val identity:@Composable ()->Unit={
                                    Column(verticalArrangement=Arrangement.spacedBy(2.dp)) {
                                        FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp),itemVerticalAlignment=Alignment.CenterVertically) {
                                            Text(server.text("name"),style=MaterialTheme.typography.titleSmall,
                                                fontWeight=FontWeight.SemiBold,maxLines=2,overflow=TextOverflow.Ellipsis)
                                            Text(status,style=MaterialTheme.typography.labelSmall,
                                                color=if(status=="在线") colors.primary else colors.error)
                                        }
                                        val ip=server.text("ip","")
                                        if(ip.isNotEmpty()) Text(ip,color=colors.onSurfaceVariant,style=MaterialTheme.typography.bodySmall)
                                    }
                                }
                                if(stacked)identity()
                                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                                    if(!stacked)Box(Modifier.weight(2.7f)){identity()}
                                    for((k,label) in fields){
                                        val number=(server[k] as? JsonPrimitive)?.doubleOrNull?.takeIf {it.isFinite() && it>=0 && it<=100}
                                        val value=if(status=="在线" && !stale && number!=null)"${number.roundToInt()}%" else "—"
                                        Column(Modifier.weight(1f),horizontalAlignment=if(stacked)Alignment.Start else Alignment.End) {
                                            if(stacked) Text(label,color=colors.onSurfaceVariant,style=MaterialTheme.typography.labelSmall)
                                            Text(value,Modifier.semantics {contentDescription="$label $value"},
                                                style=MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings="tnum"),
                                                fontWeight=FontWeight.SemiBold)
                                        }
                                    }
                                }
                                if(warnings.isNotEmpty()) {
                                    val first=warnings.first()
                                    Text(first.text("name")+" · "+serviceLabel(first,true)+
                                        (if(warnings.size>1)" 等 ${warnings.size} 项" else ""),
                                        color=colors.error,style=MaterialTheme.typography.bodySmall,maxLines=2,overflow=TextOverflow.Ellipsis)
                                } else if(status!="在线" && server.text("updated_at","").isNotBlank()) {
                                    Text("上次采样 "+date(server.text("updated_at"),zone),
                                        style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable internal fun ServiceSummary(host:JsonObject?,index:MonitorIndex,zone:String,connected:Boolean,
                                        showServices:()->Unit) {
    val fresh=connected && inventoryCurrent(host,index)
    val rows=host?.rows("services").orEmpty()
    val issues=rows.filter(::serviceIssue)
    val unknown=rows.count{it.text("status")=="unknown"}
    DeskThemePanel {
        Text(when {
            !connected->"当前离线，服务状态待核实"
            index.error->"巡检暂不可用"
            host==null && index.busy->"正在读取服务状态…"
            host==null->"暂无该主机的服务巡检"
            !fresh->"服务采样过期，等待更新"
            rows.isEmpty()->"暂无服务清单"
            issues.isNotEmpty()->"${issues.size} 项异常"
            unknown>0->"$unknown 项待核实"
            else->"当前无待处理异常"
        },style=MaterialTheme.typography.titleSmall,color=if(fresh && issues.isNotEmpty())
            MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
        if(fresh) issues.take(3).forEach {s->
            Text(s.text("name")+" · "+serviceLabel(s,true),Modifier.padding(top=6.dp),
                style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.error)
        }
        if(host!=null && host.text("updated_at","").isNotBlank()) Text("巡检时间 "+date(host.text("updated_at"),zone),
            Modifier.padding(top=6.dp),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        if(rows.isNotEmpty()){
            HorizontalDivider(Modifier.padding(top=11.dp))
            Row(Modifier.fillMaxWidth().clickable(onClick=showServices).heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically) {
                Text("全部服务",Modifier.weight(1f),color=MaterialTheme.colorScheme.primary)
                Text("${rows.size} 项",style=MaterialTheme.typography.labelMedium)
                FiveChevron()
            }
        }
    }
}

@Composable internal fun ServiceIndex(host:JsonObject?,fresh:Boolean) {
    val all=host?.rows("services").orEmpty()
    var search by rememberSaveable(host?.text("id")){mutableStateOf("")}
    var filter by rememberSaveable(host?.text("id")){mutableStateOf("全部")}
    val list=rememberLazyListState()
    val rows=remember(search,filter,all,fresh) {
        all.filter {
            it.text("name").contains(search.trim(),ignoreCase=true) && when(filter) {
                "异常"->fresh && serviceIssue(it)
                "正常"->fresh && !serviceIssue(it) && it.text("status")=="up"
                "待核实"->!fresh || it.text("status")=="unknown"
                else->true
            }
        }.sortedByDescending {fresh && serviceIssue(it)}
    }
    LaunchedEffect(search,filter){list.scrollToItem(0)}
    Column(Modifier.fillMaxSize().padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(9.dp)) {
        DeskTextField(search,{search=it},Modifier.fillMaxWidth(),singleLine=true,label={Text("搜索服务或站点")})
        FlowRow(horizontalArrangement=Arrangement.spacedBy(7.dp),itemVerticalAlignment=Alignment.CenterVertically) {
            listOf("全部","异常","正常","待核实").forEach {k->FilterChip(filter==k,{filter=k},label={Text(k)})}
            Text("${rows.size} 项",style=MaterialTheme.typography.labelSmall)
        }
        if(!fresh) Text("上次服务清单 · 当前状态未知",color=MaterialTheme.colorScheme.error)
        if(rows.isEmpty()) Text("暂无匹配项",Modifier.padding(top=12.dp))
        LazyColumn(Modifier.fillMaxSize(),state=list,contentPadding=PaddingValues(bottom=18.dp)) {
            items(rows) {item->
                Row(Modifier.fillMaxWidth().heightIn(min=50.dp).padding(vertical=10.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text(item.text("name"),Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium)
                    Text(serviceLabel(item,fresh),color=if(fresh && serviceIssue(item))MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.labelMedium)
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable internal fun FiveChevron(){
    Icon(painterResource(if(isHarbor())R.drawable.harbor_chevron else R.drawable.paper_chevron),null,
        Modifier.padding(start=5.dp).size(14.dp),tint=MaterialTheme.colorScheme.onSurfaceVariant)
}
