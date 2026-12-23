package app.mydesk.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonObject
import java.time.Instant
import java.time.ZoneId

internal enum class FeedKind(val category: String) {
    MAIL("邮件"), TASK("自动任务"), CHECKINS("自动任务"), STEPS("自动任务"), NOTICE("通知")
}

internal data class FeedEntry(
    val kind: FeedKind,
    val id: String,
    val timestamp: Instant,
    val rows: List<JsonObject>
) {
    val category get() = kind.category
}

private fun JsonObject.whenReceived(key:String) =
    runCatching { Instant.parse(text(key,"")) }.getOrDefault(Instant.MIN)

private fun readingKey(prefix:String,vararg parts:String):String {
    val data=parts.joinToString("|") { "${it.length}:$it" }
    return prefix+sha256(data.toByteArray())
}

internal fun mailSeenKey(mail:JsonObject) = readingKey("mail",mail.text("account_id"),
    mail.text("account_email"),mail.text("uidvalidity"),mail.text("id"),mail.text("received_at"))

internal fun taskSeenKey(task:JsonObject) = readingKey("task",task.text("task_id"),task.text("event_id"),
    task.text("timestamp"),task.text("status"),task.text("message"))

internal fun workbenchFeed(snapshot:JsonObject): List<FeedEntry> {
    val feed=mutableListOf<FeedEntry>()
    val mail=snapshot.obj("feeds").obj("mail").obj("data")
    val allMail=mail.rows("accounts").flatMap { it.rows("items") }.ifEmpty { mail.rows("items") }
    for (item in allMail.distinctBy(::mailSeenKey)) {
        feed.add(FeedEntry(FeedKind.MAIL,mailSeenKey(item),item.whenReceived("received_at"),listOf(item)))
    }
    for (row in snapshot.obj("inbox").rows("recent")) {
        feed.add(FeedEntry(FeedKind.NOTICE,"notice:"+row.text("id"),row.whenReceived("received_at"),listOf(row)))
    }
    val zone=runCatching { ZoneId.of(snapshot.text("timezone")) }.getOrDefault(ZoneId.systemDefault())
    val attention=snapshot.rows("attention")
    val waiting=attention.filter { it.text("kind")=="task" }.map { it.text("id") }.toSet()
    val batches=linkedMapOf<String,MutableList<JsonObject>>()
    for(task in snapshot.rows("tasks")) {
        if(task.text("task_id") in waiting) continue
        val time=task.whenReceived("timestamp")
        val checkin=task.text("checkin")=="true" || task.text("task_name").contains("签到")
        if(checkin && time!=Instant.MIN) {
            val day=time.atZone(zone).toLocalDate().toString()
            batches.getOrPut(day){mutableListOf()}.add(task)
        } else {
            feed.add(FeedEntry(FeedKind.TASK,taskSeenKey(task),time,listOf(task)))
        }
    }
    for((day,items) in batches) {
        val sorted=items.sortedByDescending { it.whenReceived("timestamp") }
        feed.add(FeedEntry(FeedKind.CHECKINS,"checkins:$day",sorted.first().whenReceived("timestamp"),sorted))
    }
    val job=snapshot.obj("wxstep")
    val run=snapshot.obj("wxstep_plan").obj("run")
    val active=run.text("status") in setOf("waiting","running","paused")
    val step=if(active) run else job
    if(step.isNotEmpty() && attention.none { it.text("kind")=="steps" }) {
        val stamp=if(active) run.whenReceived("started_at") else job.whenReceived("created_at")
        val id=readingKey("steps",step.text("id"),step.text("status"))
        feed.add(FeedEntry(FeedKind.STEPS,id,stamp,listOf(step)))
    }
    return feed.sortedByDescending { it.timestamp }
}

@Composable internal fun messageSurface(): Color = deskPanelColor()

@Composable internal fun FeedFilters(selected:String,select:(String)->Unit) {
    val skin=LocalDeskSkin.current
    val glass=skin=="glass"
    Row(Modifier.fillMaxWidth().then(if(glass) Modifier
        .clip(RoundedCornerShape(17.dp)).background(Color(0xFF0B2540).copy(alpha=.74f))
        .border(1.dp,Color(0xFF3ECDF2).copy(alpha=.22f),RoundedCornerShape(17.dp)).padding(4.dp) else Modifier),
        horizontalArrangement=Arrangement.spacedBy(if(glass) 4.dp else 6.dp)) {
        for(label in listOf("全部","邮件","自动任务","通知")) {
            DeskThemeChip(label,selected==label,{select(label)},
                modifier=Modifier.weight(if(label=="自动任务") 1.5f else 1f))
        }
    }
}

@Composable internal fun MailboxPicker(accounts:List<JsonObject>,active:String,onSelect:(String)->Unit) {
    var open by remember {mutableStateOf(false)}
    Box {
        TextButton({open=true}) {
            Text(accounts.firstOrNull {it.text("id")==active}?.text("name") ?: "全部邮箱")
            Icon(Icons.Default.ArrowDropDown,null)
        }
        DropdownMenu(open,{open=false}) {
            DropdownMenuItem(text={Text("全部邮箱")},onClick={onSelect("");open=false})
            for(row in accounts) DropdownMenuItem(text={Text(row.text("name"))},onClick={onSelect(row.text("id"));open=false})
        }
    }
}

@Composable internal fun FeedCard(entry:FeedEntry,zone:String,read:Set<String>,onSeen:(List<String>)->Unit,
    openMail:(JsonObject)->Unit,openInbox:(String)->Unit,openTask:(JsonObject)->Unit,openSteps:()->Unit) {
    val row=entry.rows.first()
    val batch=entry.kind==FeedKind.CHECKINS
    val successful=entry.rows.count { it.text("status")=="success" }
    val failed=entry.rows.count { it.text("status") in setOf("failed","warning","tracking_error","paused") }
    val keys=if(batch) entry.rows.map(::taskSeenKey) else listOf(entry.id)
    val unread=when(entry.kind) {
        FeedKind.MAIL->row.text("unread")=="true" && entry.id !in read
        FeedKind.NOTICE->row.text("read_at","").isBlank()
        else->keys.any { it !in read }
    }
    val source=when(entry.kind) {
        FeedKind.MAIL->row.text("sender","").ifBlank {"邮件"}
        FeedKind.NOTICE->row.text("source_name","通知")
        FeedKind.CHECKINS->"自动签到"
        FeedKind.TASK->"自动任务 · "+taskStatus(row)
        FeedKind.STEPS->"微信步数"
    }
    val title=when(entry.kind) {
        FeedKind.MAIL->row.text("subject","").ifBlank {"无主题"}
        FeedKind.NOTICE->row.text("title")
        FeedKind.TASK->row.text("task_name")
        FeedKind.CHECKINS->when {
            successful==entry.rows.size->"已成功签到 $successful 项"
            else->"${entry.rows.size} 项签到 · $successful 项成功"+if(failed>0) " · $failed 项异常" else ""
        }
        FeedKind.STEPS->if(row.obj("params").isEmpty()) "${row.text("steps")} 步 · ${status(row.text("status"))}"
            else stepPlanLabel(row.text("status"))+" · 目标 "+row.obj("params").text("target")+" 步"
    }
    val subtitle=when(entry.kind) {
        FeedKind.MAIL->""
        FeedKind.NOTICE->row.text("summary","")
        FeedKind.CHECKINS->""
        else->row.text("message","")
    }
    val icon=when(entry.kind) {
        FeedKind.MAIL->Icons.Default.Email
        FeedKind.NOTICE->Icons.Default.Notifications
        FeedKind.STEPS->Icons.Default.PlayArrow
        else->if(failed>0) Icons.Default.Warning else Icons.Default.CheckCircle
    }
    var expanded by rememberSaveable(entry.id) { mutableStateOf(false) }
    val skin=LocalDeskSkin.current
    val colors=MaterialTheme.colorScheme
    val tint=if(failed>0) colors.error else colors.primary
    val shape=deskPanelShape(skin)
    Surface(
        modifier=Modifier.fillMaxWidth().then(if(skin=="glass") Modifier.shadow(7.dp,shape) else Modifier),
        shape=shape,color=deskPanelColor(skin),border=deskPanelBorder(skin),
        shadowElevation=deskPanelElevation(skin).dp
    ) {
        Column {
            Row(Modifier.fillMaxWidth().clickable {
                if(entry.kind !in setOf(FeedKind.MAIL,FeedKind.NOTICE)) onSeen(keys)
                when(entry.kind) {
                    FeedKind.MAIL->openMail(row)
                    FeedKind.NOTICE->openInbox(row.text("id"))
                    FeedKind.TASK->openTask(row)
                    FeedKind.CHECKINS->expanded=!expanded
                    FeedKind.STEPS->openSteps()
                }
            }.padding(horizontal=15.dp,vertical=14.dp),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(11.dp)) {
                when(skin) {
                    "paper" -> Surface(shape=CircleShape,color=Color(0xFFE8D8C3),modifier=Modifier.size(34.dp)) {
                        Box(contentAlignment=Alignment.Center){Icon(icon,null,tint=if(failed>0) colors.error else Color(0xFF765137),modifier=Modifier.size(18.dp))}
                    }
                    "air" -> Surface(shape=RoundedCornerShape(13.dp),color=Color(0xFFD9EDFF),modifier=Modifier.size(38.dp)) {
                        Box(contentAlignment=Alignment.Center){Icon(icon,null,tint=Color(0xFF1677D2),modifier=Modifier.size(19.dp))}
                    }
                    "iris" -> Surface(shape=RoundedCornerShape(topStart=15.dp,topEnd=15.dp,bottomEnd=5.dp,bottomStart=15.dp),
                        color=Color(0xFFE6D9F6),modifier=Modifier.size(38.dp)) {
                        Box(contentAlignment=Alignment.Center){Icon(icon,null,tint=Color(0xFF7547BD),modifier=Modifier.size(19.dp))}
                    }
                    "glass" -> Surface(shape=CircleShape,color=Color(0xFF1C5A84),border=BorderStroke(1.dp,Color(0xFF6BE7FF).copy(alpha=.5f)),
                        modifier=Modifier.size(36.dp)) {
                        Box(contentAlignment=Alignment.Center){Icon(icon,null,tint=Color(0xFF9CEEFF),modifier=Modifier.size(18.dp))}
                    }
                    else -> Surface(shape=CircleShape,color=Color(0xFF2C6650),modifier=Modifier.size(36.dp)) {
                        Box(contentAlignment=Alignment.Center){Icon(icon,null,tint=Color(0xFFB8E8C9),modifier=Modifier.size(18.dp))}
                    }
                }
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        Text(source,style=MaterialTheme.typography.labelMedium,
                            color=if(skin=="glass") Color(0xFF83E6FF) else tint,maxLines=1,overflow=TextOverflow.Ellipsis,
                            modifier=Modifier.weight(1f,fill=false))
                        if(unread) Box(Modifier.size(6.dp).background(if(skin=="glass") Color(0xFF4FE4FF) else tint,CircleShape))
                    }
                    Text(title,style=MaterialTheme.typography.bodyLarge,
                        fontWeight=if(unread) FontWeight.Bold else FontWeight.Medium,maxLines=2,overflow=TextOverflow.Ellipsis)
                    if(subtitle.isNotBlank() && subtitle!=title) Text(subtitle,style=MaterialTheme.typography.bodySmall,
                        color=colors.onSurfaceVariant,maxLines=2,overflow=TextOverflow.Ellipsis)
                }
                Column(horizontalAlignment=Alignment.End,verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    Text(date(entry.timestamp.toString(),zone),style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant)
                    if(batch) Text(if(expanded) "收起" else "展开",style=MaterialTheme.typography.labelSmall,color=colors.primary)
                    else Icon(Icons.AutoMirrored.Filled.ArrowForward,null,Modifier.size(17.dp),tint=colors.onSurfaceVariant)
                }
            }
            if(batch && expanded) {
                HorizontalDivider(color=colors.outlineVariant)
                for(task in entry.rows) Row(Modifier.fillMaxWidth().clickable {openTask(task)}
                    .padding(horizontal=16.dp,vertical=11.dp),verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                        Text(task.text("task_name")+" · "+taskStatus(task),style=MaterialTheme.typography.titleSmall)
                        Text(task.text("message",""),style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                    }
                    Icon(Icons.AutoMirrored.Filled.ArrowForward,null,tint=colors.onSurfaceVariant)
                }
            }
        }
    }
}
