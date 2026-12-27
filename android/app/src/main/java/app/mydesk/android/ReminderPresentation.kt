package app.mydesk.android

import androidx.compose.foundation.layout.*
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.Instant

@Composable internal fun DeskStateBadge(label: String,alert: Boolean=false) {
    val colors=MaterialTheme.colorScheme
    val bg=if(alert) colors.errorContainer else if(LocalDeskStyle.current!=DeskStyle.PAPER) colors.primaryContainer else paperStock().slip
    val fg=if(alert) colors.onErrorContainer else if(LocalDeskStyle.current!=DeskStyle.PAPER) colors.onPrimaryContainer else paperStock().accent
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
    detail: (()->Unit)?=null,edit:((Boolean)->Unit)?=null,now:Instant=Instant.now(),
    first:Boolean=true,last:Boolean=true,next:Boolean=false,dayHeading:String="",action: (String,Int)->Unit) {
    if(isPrism()) PrismEvent(reminder,zone,busy,focused,detail,edit,now,first,last,next,dayHeading,action)
    else if(isHarbor()) HarborEvent(reminder,zone,busy,focused,detail,edit,now,first,last,next,action)
    else PaperEvent(reminder,zone,busy,focused,detail,edit,now,first,last,next,dayHeading,action)
}
