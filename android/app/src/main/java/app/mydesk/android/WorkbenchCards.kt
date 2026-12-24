package app.mydesk.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable internal fun ConnectionStatus(connected: Boolean) {
    if(connected) return
    val dark=MaterialTheme.colorScheme.background.luminance() < 0.3f
    val yellow=if(dark) Color(0xFFE0BC68) else Color(0xFF8C6518)
    Surface(shape=MaterialTheme.shapes.small,color=yellow.copy(alpha=0.10f)) {
        Row(Modifier.padding(horizontal=8.dp,vertical=6.dp),horizontalArrangement=Arrangement.spacedBy(5.dp),verticalAlignment=Alignment.CenterVertically) {
            Icon(Icons.Default.Warning,contentDescription=null,modifier=Modifier.size(15.dp),tint=yellow)
            Text("未连接",style=MaterialTheme.typography.bodySmall,color=yellow)
        }
    }
}

@Composable internal fun WorkbenchAttentionCard(attention: List<kotlinx.serialization.json.JsonObject>,hasSnapshot: Boolean,
    busy: Boolean=false,onAcknowledge: (kotlinx.serialization.json.JsonObject)->Unit={},
    completeReminder: ((kotlinx.serialization.json.JsonObject)->Unit)?=null,
    canComplete: (kotlinx.serialization.json.JsonObject)->Boolean={true},
    compactSummary:Boolean=false,
    onOpen: (kotlinx.serialization.json.JsonObject)->Unit={}) {
    val palette=MaterialTheme.colorScheme
    val skin=LocalDeskSkin.current
    var expanded by remember(attention,compactSummary) { mutableStateOf(attention.isNotEmpty() && !compactSummary) }
    val newMessages=attention.count {it.text("kind") in setOf("mail","notice","inbox")}
    val confirmations=attention.count {it.text("ack_token").isNotBlank()}
    val summary=buildList {
        if(newMessages>0) add("$newMessages 条新消息")
        if(confirmations>0) add("$confirmations 个待确认")
        if(isEmpty() && attention.isNotEmpty()) add("${attention.size} 项待处理")
        if(isEmpty() && attention.isEmpty()) add(if(hasSnapshot) "暂无待处理事项" else "等待首次同步")
    }.joinToString(" · ")
    DeskThemePanel(modifier=Modifier.fillMaxWidth().testTag("attention-card"),
        contentPadding=PaddingValues(horizontal=13.dp,vertical=11.dp)) {
        Row(Modifier.fillMaxWidth().clickable(enabled=attention.isNotEmpty()) {expanded=!expanded},
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(11.dp)) {
            val tile=when(skin) {
                "paper" -> Color(0xFFE7D5BE)
                "air" -> Color(0xFFD4EAFE)
                "iris" -> Color(0xFFE3D5F5)
                "glass" -> Color(0xFF205C86)
                else -> Color(0xFF28664E)
            }
            Surface(shape=CircleShape,color=tile,modifier=Modifier.size(38.dp)) {
                Box(contentAlignment=Alignment.Center) {
                    Icon(Icons.Default.Notifications,null,tint=if(skin=="glass"||skin=="ink") Color.White else palette.primary,
                        modifier=Modifier.size(19.dp))
                }
            }
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                Text("待处理事项",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
                Text(summary,style=MaterialTheme.typography.bodySmall,color=palette.onSurfaceVariant,maxLines=1,
                    overflow=TextOverflow.Ellipsis)
            }
            if(attention.isNotEmpty()) Icon(Icons.AutoMirrored.Filled.ArrowForward,null,
                Modifier.size(19.dp).then(if(expanded) Modifier.rotate(90f) else Modifier),
                tint=palette.onSurfaceVariant)
            else Icon(Icons.Default.Check,null,Modifier.size(20.dp),tint=Color(0xFF35B978))
        }
        if(expanded) {
            HorizontalDivider(Modifier.padding(vertical=8.dp),color=palette.outlineVariant.copy(alpha=.65f))
            attention.forEachIndexed {index,entry->
                if(index>0) Spacer(Modifier.height(5.dp))
                val reminder=entry.text("kind")=="reminder"
                Row(Modifier.fillMaxWidth().clickable {onOpen(entry)}.padding(vertical=5.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(9.dp)) {
                    Icon(if(reminder) Icons.Default.Notifications else Icons.Default.Warning,null,
                        Modifier.size(17.dp),tint=if(reminder) palette.primary else palette.error)
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                        Text(if(entry.text("kind")=="steps") entry.text("title").replaceFirst("微信步数","步数") else entry.text("title"),
                            style=MaterialTheme.typography.titleSmall)
                        Text(if(entry.text("kind")=="steps" && entry.text("message")=="failure") "提交失败" else entry.text("message"),
                            style=MaterialTheme.typography.bodySmall,color=palette.onSurfaceVariant)
                        if(entry.text("ack_token","").isNotBlank()) FlowRow(Modifier.fillMaxWidth(),
                            horizontalArrangement=Arrangement.End) {
                            TextButton({onOpen(entry)},enabled=!busy) {Text("查看原因")}
                            FilledTonalButton({onAcknowledge(entry)},enabled=!busy) {Text("已知晓")}
                        }
                    }
                    if(reminder && completeReminder!=null) FilledTonalIconButton(
                        onClick={completeReminder(entry)},enabled=!busy && canComplete(entry),
                        modifier=Modifier.testTag("complete-reminder-"+entry.text("id"))) {
                        Icon(Icons.Default.Check,contentDescription="完成提醒："+entry.text("title"))
                    }
                }
            }
        }
    }
}
@Composable internal fun WorkbenchTaskCard(tasks: List<kotlinx.serialization.json.JsonObject>,zone: String,detail: (kotlinx.serialization.json.JsonObject)->Unit,history: ()->Unit) {
    DeskCard("自动任务") {
        if(tasks.isEmpty()) Text("暂无执行记录",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
        tasks.forEach {task ->
            Surface(onClick={detail(task)},shape=deskPanelShape(),color=deskPanelColor(),border=deskPanelBorder(),shadowElevation=deskPanelElevation().dp,modifier=Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                        Text(task.text("task_name"),modifier=Modifier.weight(1f),style=MaterialTheme.typography.titleSmall,maxLines=2,overflow=TextOverflow.Ellipsis)
                        DeskStateBadge(taskStatus(task), task.text("status") in setOf("failed", "warning", "unknown", "tracking_error") || task.text("message", "").contains("通知失败"))
                    }
                    if(task.text("task_id","").startsWith("github.")) {
                        val parts=task.text("message","").split(" · ").filter {it.isNotBlank() && it != "签到成功" && !it.matches(Regex("成功 \\d+ / 失败 \\d+ / 已签到 \\d+"))}
                        FlowRow(horizontalArrangement=Arrangement.spacedBy(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                            parts.forEach {part -> Text(part,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                        }
                    } else if(task.text("message","").isNotBlank()) Text(task.text("message"),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=2,overflow=TextOverflow.Ellipsis)
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                        Text(date(task.text("timestamp",""),zone),modifier=Modifier.weight(1f),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        Icon(Icons.AutoMirrored.Filled.ArrowForward,contentDescription=null,modifier=Modifier.size(16.dp),tint=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        DeskOutlinedButton(history,modifier=Modifier.fillMaxWidth()) {Text("查看全部历史")}
    }
}
