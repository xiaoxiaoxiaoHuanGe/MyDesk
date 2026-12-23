package app.mydesk.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ArrowDropDown
import java.util.Locale
import java.time.Instant
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.*

private val serverResources=listOf("cpu" to "CPU","ram" to "内存","disk" to "磁盘")

private fun JsonObject.serverSampleFailed()=text("retrying")=="true" || text("error","").isNotBlank() ||
    (text("provider")=="agent" && text("status")!="up")

@Composable private fun ServerAddress(server: JsonObject) {
    val ip=server.text("ip","")
    if(ip.isNotBlank()) Text(ip,style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable private fun AgentLastReport(server: JsonObject,zone: String) {
    val time=server.text("updated_at","")
    val label=when {
        time.isNotBlank() -> "上次上报 ${date(time,zone)}"
        server.text("status")=="down" -> "尚未收到上报"
        else -> return
    }
    Text(label,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable private fun ServerStatus(server: JsonObject) {
    val state=server.text("status")
    val agent=server.text("provider")=="agent"
    val label=when {
        agent && state=="down" -> "离线"
        agent && state=="unknown" -> if(server.text("updated_at","").isBlank()) "等待首次上报" else "等待上报"
        server.text("error","").isNotBlank() -> if(server.text("provider")=="local") "采集异常" else "连接异常"
        server.text("retrying")=="true" -> "正在重试"
        else -> status(state)
    }
    DeskStateBadge(label,if(agent) state=="down" else server.serverSampleFailed() || state=="down" || state=="unknown")
}

@Composable internal fun ServerCard(snapshot: JsonObject,zone: String,ask: ((String)->Unit)? = null) {
    val feed=snapshot.obj("feeds").obj("servers")
    val data=feed.obj("data")
    val servers=data.rows("items")
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    DeskCard("服务器",headerAction={FeedUpdatedAt(feed,zone)}) {
        when {
            snapshot.obj("configured").text("servers") != "true" -> Text("请在设置中添加或启用服务器监控。")
            data["error"] != null -> Text(data.text("error"))
            servers.isEmpty() -> Text("等待服务器数据")
            else -> servers.forEach { server ->
                Surface(onClick={selectedId=server.text("id")},shape=deskPanelShape(),color=deskPanelColor(),border=deskPanelBorder(),shadowElevation=deskPanelElevation().dp,modifier=Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                            Text(server.text("name"),Modifier.weight(1f),style=MaterialTheme.typography.titleSmall)
                            ServerStatus(server)
                        }
                        ServerAddress(server)
                        val agent=server.text("provider")=="agent"
                        val failed=server.serverSampleFailed()
                        if(failed && !agent) {
                            val error=server.text("error","")
                            if(error.isNotBlank()) Text(error,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            val time=server.text("updated_at","")
                            Text(if(time.isBlank()) "尚未成功采集" else "上次成功 ${date(time,zone)}",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        } else if(!failed) {
                            FlowRow(horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                                for((key,label) in serverResources) Text("$label ${serverMetric(server[key],"%")}",style=MaterialTheme.typography.bodySmall)
                            }
                            if(agent || server.text("provider")=="local") {
                                val network=server.obj("network")
                                FlowRow(horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                                    Text("上传 ${serverByteCount(network["sent_bytes_per_second"],true)}",style=MaterialTheme.typography.bodySmall)
                                    Text("下载 ${serverByteCount(network["received_bytes_per_second"],true)}",style=MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                        if(agent) AgentLastReport(server,zone)
                    }
                }
            }
        }
    }
    selectedId?.let {id ->
        val current=servers.firstOrNull {it.text("id")==id}
        if(current!=null) ServerDetail(current,zone,ask) {selectedId=null}
        else LaunchedEffect(id) {selectedId=null}
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun ServerDetail(server: JsonObject,zone: String="Asia/Shanghai",ask: ((String)->Unit)? = null,onClose: ()->Unit) {
    val agent=server.text("provider")=="agent"
    val hostMetrics=agent || server.text("provider")=="local"
    val failed=server.serverSampleFailed()
    val updated=server.text("updated_at","")
    DeskModalSheet(onDismissRequest=onClose,sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=24.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text("服务器详情",Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
                IconButton(onClose,modifier=Modifier.size(48.dp)) {Icon(Icons.Default.Close,"关闭服务器详情")}
            }
            Surface(shape=deskPanelShape(),color=deskPanelColor(),border=deskPanelBorder(),shadowElevation=deskPanelElevation().dp,modifier=Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    Text(server.text("name"),style=MaterialTheme.typography.headlineSmall,maxLines=2,overflow=TextOverflow.Ellipsis)
                    ServerAddress(server)
                    FlowRow(Modifier.fillMaxWidth(),itemVerticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                        ServerStatus(server)
                        serverProviderNames[server.text("provider")]?.let {Text(it,style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                    }
                    val error=server.text("error","")
                    if(error.isNotBlank()) Text(error,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
                    if(agent) AgentLastReport(server,zone)
                    else if(failed) Text(if(updated.isBlank()) "尚未成功采集" else "上次成功采集 ${date(updated,zone)}",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (ask != null) DeskOutlinedButton({ onClose(); ask(serverQuestion(server.text("name"))) }, Modifier.fillMaxWidth()) {
                Text("询问 MyAgent")
            }
            if(failed && updated.isBlank()) return@Column
            Text(if(agent && failed) "资源占用 · 上次上报" else "资源占用",style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Surface(shape=deskPanelShape(),color=deskPanelColor(),border=deskPanelBorder(),shadowElevation=deskPanelElevation().dp,modifier=Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(18.dp)) {
                    for((key,label) in serverResources) {
                        Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                            ServerDetailValue(label,serverMetric(server[key],"%"))
                            val value=(server[key] as? JsonPrimitive)?.doubleOrNull?.takeIf {it.isFinite()}
                            if(value!=null) LinearProgressIndicator(progress={value.coerceIn(0.0,100.0).toFloat()/100f},modifier=Modifier.fillMaxWidth().height(6.dp).clip(MaterialTheme.shapes.small),trackColor=MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
            }
            Text(if(agent && failed) "其他指标 · 上次上报" else "其他指标",style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Surface(shape=deskPanelShape(),color=deskPanelColor(),border=deskPanelBorder(),shadowElevation=deskPanelElevation().dp,modifier=Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
                        Text("负载 · 1 / 5 / 15 分钟",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(serverMetric(server["load"]),style=MaterialTheme.typography.bodyLarge)
                    }
                    HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
                    val network=server["network"]
                    if(hostMetrics) {
                        val traffic=server.obj("network")
                        ServerDetailValue("上传速度",serverByteCount(traffic["sent_bytes_per_second"],true))
                        ServerDetailValue("下载速度",serverByteCount(traffic["received_bytes_per_second"],true))
                    }
                    if(network is JsonObject && ("sent_bytes" in network || "received_bytes" in network)) {
                        ServerDetailValue("累计上传",serverByteCount(network["sent_bytes"]))
                        ServerDetailValue("累计下载",serverByteCount(network["received_bytes"]))
                    } else if(!hostMetrics) ServerDetailValue("网络指标",serverMetric(network))
                    if(hostMetrics || server["uptime"] !in listOf(null,JsonNull)) ServerDetailValue("运行时间",serverUptime(server["uptime"]))
                    if(!hostMetrics || server["temperature"] !in listOf(null,JsonNull)) {
                        val temperature=if(server.text("provider","")=="1panel" && server["temperature"] in listOf(null,JsonNull)) "接口未提供" else serverMetric(server["temperature"]," °C")
                        ServerDetailValue("温度",temperature)
                    }
                }
            }
            if(!failed && !agent) Text("更新于 ${date(updated,zone)}",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable private fun ServerDetailValue(label: String,value: String) {
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(label,Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value,Modifier.weight(1f),style=MaterialTheme.typography.bodyLarge,fontWeight=FontWeight.Medium,textAlign=TextAlign.End)
    }
}

private fun serverByteCount(value: JsonElement?,perSecond: Boolean=false): String {
    val primitive=value as? JsonPrimitive ?: return "未采集"
    if(primitive.isString) return "未采集"
    var count=primitive.doubleOrNull?.takeIf {it.isFinite() && it>=0} ?: return "未采集"
    val units=listOf("B","KiB","MiB","GiB","TiB","PiB","EiB")
    var unit=0
    while(count>=1024 && unit<units.lastIndex) {count/=1024;unit++}
    return String.format(Locale.ROOT,"%.2f %s",count,units[unit])+if(perSecond) "/s" else ""
}

private fun serverUptime(value: JsonElement?): String {
    val raw=value as? JsonPrimitive ?: return "未采集"
    if(raw.isString) return "未采集"
    val seconds=raw.doubleOrNull?.takeIf {it.isFinite() && it>=0}?.toLong() ?: return "未采集"
    val minutes=seconds/60%60
    val hours=seconds/3600%24
    return when {
        seconds>=86400 -> "${seconds/86400} 天 $hours 小时 $minutes 分钟"
        seconds>=3600 -> "$hours 小时 $minutes 分钟"
        seconds>=60 -> "$minutes 分钟"
        else -> "$seconds 秒"
    }
}

private fun serverMetric(value: JsonElement?,suffix: String=""): String=when(value) {
    is JsonPrimitive -> value.doubleOrNull?.takeIf {it.isFinite()}?.let {String.format(Locale.ROOT,"%.2f",it)+suffix} ?: "未知"
    is JsonArray -> if(value.isNotEmpty() && value.all {(it as? JsonPrimitive)?.doubleOrNull?.isFinite() == true}) value.joinToString(" / ") {serverMetric(it)} else "未知"
    else -> "未知"
}

@Composable internal fun NetworkCard(snapshot: JsonObject,zone: String) {
    val feed=snapshot.obj("feeds").obj("network")
    val data=feed.obj("data")
    DeskCard("网络",headerAction={FeedUpdatedAt(feed,zone)}) {
        when {
            snapshot.obj("configured").text("network") != "true" -> Text("网络检测尚未启用")
            data["error"] != null -> Text(data.text("error"))
            data.isEmpty() -> Text("等待网络检测")
            else -> {
                Text("Internet · ${when(data.text("online")) { "true"->"在线"; "false"->"异常"; else->"未知" }}")
                Text("Ping ${data.text("ping")} ms · 公网 IP ${data.text("public_ip")}")
                data.rows("nodes").forEach { node ->
                    val method=if(node.text("method")=="https") "HTTPS" else "Ping"
                    val state=when(node.text("online")) {"true"->"可达"; "false"->"不可达"; else->"未知"}
                    val latency=node.text("ping","").let {if(it.isBlank()) "" else " $it ms"}
                    Text("${node.text("name")} · $state · $method$latency")
                }
            }
        }
        Text("检测位置：运行 MyDesk 的电脑或服务器",style=MaterialTheme.typography.bodySmall)
    }
}

@Composable internal fun StepsCard(snapshot: JsonObject,busy: Boolean,command: (String,JsonObject)->Unit,openPlan: (Boolean)->Unit={}) {
    var steps by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var release by remember { mutableStateOf(false) }
    val job=snapshot.obj("wxstep")
    val active=job.text("status") in setOf("dispatching","queued","running","tracking_error")
    DeskCard("手动提交") {
        if(snapshot.obj("configured").text("github") != "true") Text("步数尚未配置，在设置中连接步数工作流。")
        if(job.isNotEmpty()) StepsResult(job)
        if(job.text("status") == "tracking_error") TextButton({release=true}) {Text("检查后结束本地跟踪")}
        val submit: ()->Unit={runCatching {InputRules.steps(steps)}.onSuccess {command("wxstep/submit",buildJsonObject {put("steps",it)})}.onFailure {error=it.message ?: "步数无效"};Unit}
        DeskTextField(steps,{steps=it; error=""},label={Text("目标步数")},
            supportingText={Text(if(error.isNotEmpty()) error else "30000 步以内，且不能低于当前微信运动步数")},isError=error.isNotEmpty(),singleLine=true,
            enabled=!busy && !active,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),modifier=Modifier.fillMaxWidth(),
            trailingIcon={DeskButton(submit,modifier=Modifier.padding(end=8.dp).semantics {contentDescription="提交步数"},
                enabled=steps.isNotBlank() && !busy && !active && snapshot.obj("configured").text("github") == "true") {Text("提交")}})


    }
    if(release) AlertDialog(onDismissRequest={release=false},title={Text("结束本地跟踪？")},text={Text("请先在 GitHub Actions 确认本次任务。此操作不会取消 GitHub 上的任务。")},confirmButton={TextButton({release=false; command("wxstep/release",buildJsonObject {put("confirmed",true)})}) {Text("已检查，结束跟踪")}},dismissButton={TextButton({release=false}) {Text("取消")}})
}

@Composable internal fun MailCard(snapshot: JsonObject,zone: String,onOpen: ((JsonObject)->Unit)?=null) {
    val feed=snapshot.obj("feeds").obj("mail")
    val data=feed.obj("data")
    var selected by rememberSaveable {mutableStateOf("")}
    var choosing by remember {mutableStateOf(false)}
    val accounts=data.rows("accounts")
    val account=accounts.firstOrNull {it.text("id")==selected}
    val sortedMails=(if(account!=null) account.rows("items") else data.rows("items")).sortedByDescending {
        runCatching {Instant.parse(it.text("received_at",""))}.getOrDefault(Instant.MIN)
    }
    val mails=if(account==null) sortedMails.take(3) else sortedMails
    DeskCard("最近邮件",headerAction={
        if(accounts.isNotEmpty()) Box {
            TextButton({choosing=true},modifier=Modifier.heightIn(min=48.dp),contentPadding=PaddingValues(horizontal=8.dp)) {
                Text("选择邮箱",style=MaterialTheme.typography.labelLarge)
                Icon(Icons.Default.ArrowDropDown,null,modifier=Modifier.padding(start=4.dp).size(18.dp))
            }
            DropdownMenu(choosing,{choosing=false},modifier=Modifier.heightIn(max=320.dp)) {
                DropdownMenuItem(text={Text("全部邮箱")},onClick={selected="";choosing=false})
                accounts.forEach {row->DropdownMenuItem(text={Text(row.text("name"))},onClick={selected=row.text("id");choosing=false})}
            }
        }
    }) {
        when {
            snapshot.obj("configured").text("mail") != "true" -> Text("Gmail 尚未接入，配置 IMAP 后查看最近邮件。")
            data["error"] != null -> Text(data.text("error"))
            data.isEmpty() -> Text("等待邮件同步")
            else -> {
                val failures=if(account!=null) listOf(account).filter {it["error"]!=null} else accounts.filter {it["error"]!=null}
                failures.forEach {row->Text("${row.text("name")} · ${row.text("error")}",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)}
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
                    Text(if(account==null) "全部邮箱 · 最近 3 封" else "${account.text("name")} · 收件箱",modifier=Modifier.weight(1f).padding(end=8.dp),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                    Surface(shape=MaterialTheme.shapes.small,color=MaterialTheme.colorScheme.primaryContainer) {
                        val unread=(account ?: data).text("unread","未知")
                        Text(if(unread=="null" || account?.get("error")!=null) "未读未知" else "$unread 未读${if(account==null && data.text("unread_complete","true")=="false") " · 部分邮箱" else ""}",modifier=Modifier.padding(horizontal=10.dp,vertical=5.dp),style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                }
                mails.forEach {mail ->
                    Surface(onClick={onOpen?.invoke(mail)},enabled=onOpen!=null,
                        shape=deskPanelShape(),color=deskPanelColor(),border=deskPanelBorder(),shadowElevation=deskPanelElevation().dp,modifier=Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                            Text(mail.text("subject"),fontWeight=if(mail.text("unread") == "true") FontWeight.SemiBold else FontWeight.Normal,
                                style=MaterialTheme.typography.bodyLarge,maxLines=2,overflow=TextOverflow.Ellipsis)
                            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                                Text(mail.text("sender"),modifier=Modifier.weight(1f),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                                Text(date(mail.text("received_at"),zone),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1)
                            }
                            if(account==null) {
                                val owner=accounts.firstOrNull {it.text("id")==mail.text("account_id","")}
                                val source=listOf(mail.text("account_name",owner?.text("name","") ?: ""),
                                    mail.text("account_email",owner?.text("username","") ?: "")).filter {it.isNotBlank()}.distinct().joinToString(" · ")
                                if(source.isNotBlank()) Surface(shape=MaterialTheme.shapes.small,color=MaterialTheme.colorScheme.surfaceContainerHigh) {
                                    Text(source,modifier=Modifier.padding(horizontal=8.dp,vertical=4.dp),style=MaterialTheme.typography.labelSmall,
                                        color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
                if(mails.isEmpty() && failures.isEmpty()) Text("收件箱暂无邮件")
            }
        }
        if(feed["updated_at"] != null) Text("更新于 ${date(feed.text("updated_at"),zone)}",style=MaterialTheme.typography.bodySmall)
    }
}

@Composable internal fun IntegrationSettings(settings: JsonObject?,busy: Boolean,save: (JsonObject,()->Unit)->Unit,serverError: String="",checkTask: (String)->Unit={},feedback: String=serverError,checkService: (String,String)->Unit={_,_->},
    issueAgentCommand: (suspend (String)->String)?=null) {
    var section by rememberSaveable {mutableStateOf("")}
    DeskCard("外部服务接入") {
        val githubCount=(if(settings?.obj("github")?.isNotEmpty()==true) 1 else 0)+(settings?.obj("github_tasks")?.size ?: 0)
        DeskSettingRow("GitHub 任务",if(githubCount>0) "已添加 $githubCount 项 · 单独管理" else "添加微信步数与自动任务",{section="github_all"},enabled=settings!=null && !busy,icon=SettingsGlyphs.GitHub)
        for((key,name) in listOf("gmail_accounts" to "Gmail 邮件","server_sources" to "服务器监控")) {
            val count=settings?.obj(key)?.size ?: 0
            HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
            DeskSettingRow(name,if(count>0) "已添加 $count 项 · 单独管理" else "添加多个接入",{section=key},enabled=settings!=null && !busy,
                icon=if(key=="gmail_accounts") SettingsGlyphs.Mail else SettingsGlyphs.Server)
        }
    }
    if(section.isNotEmpty() && settings!=null) {
        if(section=="github_all") GitHubTaskSettings(settings,busy,save,onClose={section=""},checkTask=checkTask,feedback=feedback)
        else MultiServiceSettings(section=="gmail_accounts",settings,busy,save,onClose={section=""},feedback=feedback,check=checkService,issueAgentCommand=issueAgentCommand)
    }
}

@Composable private fun FeedUpdatedAt(feed: JsonObject,zone: String) {
    if(feed["updated_at"]!=null) Text("${if(feed.text("stale")=="true") "已过期 · " else "更新于 "}${date(feed.text("updated_at"),zone)}",
        style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
}
