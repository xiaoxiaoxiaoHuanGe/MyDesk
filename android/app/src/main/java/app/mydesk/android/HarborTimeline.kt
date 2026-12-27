package app.mydesk.android

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal fun timelineRows(items: List<Reminder>) = items.sortedWith(
    compareBy<Reminder> { it.status == "paused" }.thenBy { Instant.parse(it.remindAt) }
)

internal fun nextReminderId(ordered: List<Reminder>, now: Instant) = ordered.firstOrNull {
    it.status in setOf("pending", "snoozed") && Instant.parse(it.remindAt) > now
}?.id

@Composable
internal fun HarborReminderHeader(zone: String, now: Instant) {
    val night=MaterialTheme.colorScheme.background.luminance()<.3f
    val ink=if(night) Color(0xFFEDF6F8) else Color(0xFF112E3B)
    val date=now.atZone(ZoneId.of(zone)).format(DateTimeFormatter.ofPattern("M月d日  EEEE",java.util.Locale.CHINA))
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).heightIn(min=104.dp)) {
        Image(painterResource(if(night) R.drawable.harbor_reminders_night else R.drawable.harbor_reminders_dawn),
            null, Modifier.matchParentSize().testTag("harbor-tide"), alignment=BiasAlignment(1f,0f),
            contentScale=ContentScale.Crop)
        Column(Modifier.align(Alignment.CenterStart).fillMaxWidth(.63f).padding(16.dp),
            verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Text("提醒",Modifier.semantics {heading()},style=MaterialTheme.typography.headlineSmall,color=ink)
            Text(date,style=MaterialTheme.typography.bodyMedium,color=ink)
        }
    }
}

@Composable
internal fun HarborDayLabel(day: String, count: Int) {
    val c=MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(start=3.dp,end=6.dp,top=19.dp,bottom=8.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        Text(day,Modifier.semantics {heading()},color=c.onBackground,style=MaterialTheme.typography.titleMedium)
        HorizontalDivider(Modifier.weight(1f),color=c.outlineVariant)
        Text("$count 项",color=c.onSurfaceVariant,style=MaterialTheme.typography.labelMedium)
    }
}

@Composable
internal fun HarborEmptySchedule() {
    Column(Modifier.fillMaxWidth().padding(top=42.dp),horizontalAlignment=Alignment.CenterHorizontally,
        verticalArrangement=Arrangement.spacedBy(12.dp)) {
        Image(painterResource(R.drawable.harbor_zero_reminder),null,Modifier.size(132.dp))
        Text("暂无提醒",style=MaterialTheme.typography.titleMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// Reserve a row so that creating a reminder never hides a completion or resume target.
@Composable
internal fun HarborScheduleFooter(create: ()->Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=7.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.End) {
        Button(create,modifier=Modifier.heightIn(min=48.dp).semantics {contentDescription="新建提醒"},
            contentPadding=PaddingValues(horizontal=17.dp,vertical=8.dp)) {
            Icon(painterResource(R.drawable.harbor_add),null,Modifier.size(17.dp))
            Spacer(Modifier.width(7.dp))
            Text("新建提醒",style=MaterialTheme.typography.labelLarge)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HarborEvent(
    reminder: Reminder, zone: String, busy: Boolean, focused: Boolean,
    detail: (() -> Unit)?, edit: ((Boolean) -> Unit)?, now: Instant, first: Boolean,
    last: Boolean, next: Boolean, action: (String,Int)->Unit
) {
    val c=MaterialTheme.colorScheme
    val at=Instant.parse(reminder.remindAt)
    val paused=reminder.status=="paused"
    val waiting=reminder.status in setOf("pending","snoozed")
    val due=waiting && at<=now
    val nextUp=next && waiting && !due
    val ink=when {
        due -> c.error
        nextUp -> c.tertiary
        paused -> c.onSurfaceVariant
        else -> c.primary
    }
    val time=reminderTime(reminder.remindAt,zone).substringAfter(' ')
    val label=when {
        paused -> "已暂停"
        due -> "已到时间"
        nextUp && reminder.status=="snoozed" -> "下一条 · 已延后"
        nextUp -> "下一条"
        reminder.status=="snoozed" -> "已延后"
        !waiting -> status(reminder.status)
        else -> ""
    }
    val info=listOfNotNull(reminder.repeat?.label(),
        if(reminder.nagMinutes>0) "每 ${reminder.nagMinutes} 分钟提醒至完成" else null).joinToString(" · ")
    val large=LocalDensity.current.fontScale>1.25f
    val timeAction=Modifier.clip(MaterialTheme.shapes.small)
        .clickable(enabled=edit!=null && !busy,onClickLabel="修改时间"){edit?.invoke(false)}
        .heightIn(min=48.dp).wrapContentHeight().semantics {contentDescription="修改提醒时间"}
    val clockText: @Composable ()->Unit = {
        Text(time,timeAction,fontSize=if(time.length>5) 14.sp else 17.sp,lineHeight=22.sp,
            fontWeight=FontWeight.SemiBold,color=if(paused || due || nextUp) ink else c.onSurface,
            style=MaterialTheme.typography.titleMedium.copy(fontFeatureSettings="tnum"))
    }
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).testTag("harbor-event-"+reminder.id),
        verticalAlignment=Alignment.CenterVertically) {
        if(!large) Box(Modifier.width(76.dp),contentAlignment=Alignment.CenterStart) {clockText()}
        Box(Modifier.width(22.dp).fillMaxHeight().drawBehind {
            val width=1.5.dp.toPx()
            if(!first) drawLine(c.outlineVariant,Offset(center.x,0f),center,width)
            if(!last) drawLine(c.outlineVariant,center,Offset(center.x,size.height),width)
            drawCircle(c.background,9.dp.toPx())
            if(nextUp || due) drawCircle(ink.copy(alpha=.20f),9.dp.toPx())
            drawCircle(ink,5.dp.toPx())
            if(!due && !nextUp) drawCircle(c.background,3.dp.toPx())
        })
        val shape=RoundedCornerShape(17.dp)
        Surface(Modifier.weight(1f).padding(start=8.dp,top=5.dp,bottom=5.dp),
            color=if(nextUp) c.tertiary.copy(alpha=.08f).compositeOver(c.surface) else c.surface,shape=shape,
            border=if(focused || nextUp) BorderStroke(1.dp,if(focused)c.primary else ink.copy(alpha=.48f)) else null) {
            Row(Modifier.padding(start=13.dp,end=2.dp,top=6.dp,bottom=6.dp),
                verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    if(large) clockText()
                    Column(Modifier.fillMaxWidth().combinedClickable(enabled=detail!=null,
                        onClick={detail?.invoke()},onLongClick=if(edit!=null&&!busy) ({edit(true)}) else null,
                        onLongClickLabel="编辑提醒").heightIn(min=50.dp).padding(vertical=6.dp)
                        .semantics {contentDescription="查看提醒详情"},
                        verticalArrangement=Arrangement.spacedBy(3.dp,Alignment.CenterVertically)) {
                        if(label.isNotEmpty()) Text(label,style=MaterialTheme.typography.labelMedium,color=ink)
                        Text(reminder.title,Modifier.semantics {heading()},style=MaterialTheme.typography.bodyLarge,
                            fontWeight=FontWeight.SemiBold, color=if(paused)c.onSurfaceVariant else c.onSurface,
                            maxLines=3,overflow=TextOverflow.Ellipsis)
                        if(info.isNotBlank()) Text(info,style=MaterialTheme.typography.bodySmall,color=c.onSurfaceVariant)
                    }
                }
                IconButton({action(if(paused)"resume" else "complete",10)}, enabled=!busy,
                    modifier=Modifier.size(48.dp).semantics {contentDescription=if(paused)"恢复重复提醒" else "完成提醒"}) {
                    if(busy) CircularProgressIndicator(Modifier.size(19.dp),strokeWidth=2.dp)
                    else if(paused) Icon(painterResource(R.drawable.harbor_play),null,Modifier.size(20.dp),tint=c.primary)
                    else Box(Modifier.size(25.dp).border(1.5.dp,c.primary,CircleShape))
                }
            }
        }
    }
}
