package app.mydesk.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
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
    val skin=LocalDeskSkin.current
    val colors=MaterialTheme.colorScheme
    val bg=if(alert) colors.errorContainer else when(skin) {
        "paper" -> Color(0xFFE9D8C4)
        "air" -> Color(0xFFDCEEFF)
        "iris" -> Color(0xFFE5D9F5)
        "glass" -> Color(0xFF1B567B)
        else -> Color(0xFF285D46)
    }
    val fg=if(alert) colors.onErrorContainer else when(skin) {
        "paper" -> Color(0xFF704A32)
        "air" -> Color(0xFF1768B2)
        "iris" -> Color(0xFF7045B1)
        "glass","ink" -> Color(0xFFC2F0FF)
        else -> colors.onPrimaryContainer
    }
    Surface(shape=when(skin) {"glass"->RoundedCornerShape(9.dp);"ink"->RoundedCornerShape(7.dp);else->MaterialTheme.shapes.small},color=bg) {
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

@Composable internal fun ReminderCard(reminder: Reminder,zone: String,busy: Boolean,focused: Boolean=false,detail: (()->Unit)?=null,action: (String,Int)->Unit) {
    val skin=LocalDeskSkin.current
    val shape=deskPanelShape(skin)
    Surface(Modifier.fillMaxWidth(),shape=shape,color=deskPanelColor(skin),
        border=if(focused) BorderStroke(1.dp,MaterialTheme.colorScheme.primary) else deskPanelBorder(skin),
        shadowElevation=deskPanelElevation(skin).dp) {
        Column(Modifier.padding(horizontal=16.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
                FlowRow(Modifier.weight(1f),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(4.dp),itemVerticalAlignment=Alignment.CenterVertically) {
                    DeskStateBadge(reminderStatusLabel(reminder))
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.DateRange,contentDescription=null,modifier=Modifier.size(18.dp),tint=MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(reminderTime(reminder.remindAt,zone),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                }
                if(detail != null) IconButton(detail,modifier=Modifier.size(48.dp)) {Icon(Icons.AutoMirrored.Filled.ArrowForward,contentDescription="查看提醒详情")}
                IconButton({action(if(reminder.status=="paused") "resume" else "complete",10)},enabled=!busy,modifier=Modifier.size(48.dp)) {Icon(Icons.Default.Check,contentDescription=if(reminder.status=="paused") "恢复重复提醒" else "完成提醒")}
            }
            Text(reminder.title,modifier=Modifier.fillMaxWidth().semantics {heading()},style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.SemiBold,maxLines=2,overflow=TextOverflow.Ellipsis)
            reminder.repeat?.let {Text(it.label(),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
        }
    }
}
