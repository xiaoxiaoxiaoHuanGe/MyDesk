package app.mydesk.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.Instant

@Composable internal fun DeskStateBadge(label: String,alert: Boolean=false) {
    val colors=MaterialTheme.colorScheme
    val bg=if(alert) colors.errorContainer else Color(0xFFE9D8C4)
    val fg=if(alert) colors.onErrorContainer else Color(0xFF704A32)
    Surface(shape=MaterialTheme.shapes.small,color=bg) {
        Text(label,modifier=Modifier.padding(horizontal=9.dp,vertical=5.dp),style=MaterialTheme.typography.labelSmall,color=fg)
    }
}

internal fun reminderStatusLabel(reminder: Reminder): String=when {
    reminder.status=="paused" -> "已暂停"
    reminder.status in setOf("pending","snoozed") && runCatching {Instant.parse(reminder.remindAt) <= Instant.now()}.getOrDefault(false) -> "已到时间"
    reminder.status == "pending" -> "待提醒"
    else -> status(reminder.status)
}

internal fun reminderTime(value: String,zone: String,fullDate: Boolean=false): String=runCatching {
    val time=Instant.parse(value).atZone(java.time.ZoneId.of(zone))
    val pattern=(if(fullDate) "yyyy-MM-dd" else "MM-dd")+if(time.second != 0) " HH:mm:ss" else " HH:mm"
    time.format(java.time.format.DateTimeFormatter.ofPattern(pattern))
}.getOrDefault("尚未同步")

internal fun dayLabel(instant:Instant,zone:String,now:Instant):String {
    val tz=ZoneId.of(zone)
    val today=now.atZone(tz).toLocalDate()
    val date=instant.atZone(tz).toLocalDate()
    return when(date) {
        today->"今天"
        today.plusDays(1)->"明天"
        else->date.format(DateTimeFormatter.ofPattern(if(today.year==date.year)"MM月dd日" else "yyyy年MM月dd日"))
    }
}

internal fun reminderGroup(item:Reminder,zone:String,now:Instant)=if(item.status=="paused")"已暂停"
    else dayLabel(Instant.parse(item.remindAt),zone,now)

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable internal fun ReminderCard(reminder: Reminder,zone: String,busy: Boolean,focused: Boolean=false,
    detail: (()->Unit)?=null,edit:((Boolean)->Unit)?=null,now:Instant=Instant.now(),action: (String,Int)->Unit) {
    val colors=MaterialTheme.colorScheme
    val at=Instant.parse(reminder.remindAt)
    val paused=reminder.status=="paused"
    val tint=when {
        paused->colors.onSurfaceVariant
        at<=now->colors.error
        at<=now.plusSeconds(1800)->if(colors.surface==deskColors(true).surface)Color(0xFFF1BC76) else Color(0xFFA25718)
        else->colors.onSurface
    }
    val time=reminderTime(reminder.remindAt,zone).substringAfter(' ')
    Surface(Modifier.fillMaxWidth(),shape=deskPanelShape(),color=deskPanelColor(),
        border=if(focused) BorderStroke(1.dp,colors.primary) else deskPanelBorder(),shadowElevation=deskPanelElevation().dp) {
        Row(Modifier.padding(start=14.dp,end=5.dp,top=8.dp,bottom=8.dp),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(9.dp)) {
            Text(time,Modifier.clip(MaterialTheme.shapes.small).clickable(enabled=edit!=null&&!busy,onClickLabel="修改时间"){edit?.invoke(false)}
                .heightIn(min=48.dp).wrapContentHeight().semantics {contentDescription="修改提醒时间"},
                style=MaterialTheme.typography.titleMedium,color=tint,fontWeight=FontWeight.SemiBold,maxLines=1)
            Column(Modifier.weight(1f).combinedClickable(enabled=detail!=null,onClick={detail?.invoke()},
                onLongClick=if(edit!=null&&!busy) ({edit(true)}) else null,onLongClickLabel="编辑提醒")
                .semantics {contentDescription="查看提醒详情"}.heightIn(min=48.dp),verticalArrangement=Arrangement.Center) {
                Text(reminder.title,Modifier.semantics {heading()},style=MaterialTheme.typography.bodyLarge,
                    fontWeight=FontWeight.Medium,maxLines=2,overflow=TextOverflow.Ellipsis)
                val meta=listOfNotNull(reminder.repeat?.let {"↻ "+it.label()},
                    if(reminder.nagMinutes>0)"每 ${reminder.nagMinutes} 分钟提醒至完成" else null)
                if(meta.isNotEmpty())Text(meta.joinToString(" · "),style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant)
            }
            IconButton({action(if(paused)"resume" else "complete",10)},enabled=!busy,modifier=Modifier.size(48.dp)) {
                if(paused) Icon(Icons.Default.Check,"恢复重复提醒")
                else Box(Modifier.size(23.dp).border(1.6.dp,if(busy)colors.outlineVariant else colors.tertiary,CircleShape)
                    .semantics {contentDescription="完成提醒"})
            }
        }
    }
}
