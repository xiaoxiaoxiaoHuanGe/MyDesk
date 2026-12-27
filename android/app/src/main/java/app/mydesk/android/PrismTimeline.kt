package app.mydesk.android

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable internal fun PrismSchedule(zone:String,now:Instant) {
    val date=now.atZone(ZoneId.of(zone)).format(DateTimeFormatter.ofPattern("M 月 d 日　E",Locale.CHINA))
    PrismBanner(PrismArt.TIME,"提醒",date)
}

@Composable internal fun PrismEmptySchedule() {
    Column(Modifier.fillMaxWidth().padding(top=44.dp),
        horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)) {
        PrismIcon(PrismArt.CALENDAR,68.dp)
        Text("暂无提醒",style=MaterialTheme.typography.titleMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable internal fun PrismScheduleFooter(create:()->Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=7.dp),horizontalArrangement=Arrangement.End) {
        DeskButton(create,Modifier.semantics{contentDescription="新建提醒"}) {
            Icon(Icons.Default.Add,null,Modifier.size(19.dp))
            Spacer(Modifier.width(6.dp))
            Text("新建提醒")
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable internal fun PrismEvent(
    reminder:Reminder,zone:String,busy:Boolean,focused:Boolean,detail:(()->Unit)?,edit:((Boolean)->Unit)?,
    now:Instant,first:Boolean,last:Boolean,next:Boolean,dayHeading:String,action:(String,Int)->Unit
) {
    val c=MaterialTheme.colorScheme
    val paused=reminder.status=="paused"
    val waiting=reminder.status=="pending" || reminder.status=="snoozed"
    val due=waiting && Instant.parse(reminder.remindAt)<=now
    val upcoming=next && waiting && !due
    val time=reminderTime(reminder.remindAt,zone).substringAfter(' ')
    val accent=when {due->c.error;upcoming->c.primary;else->c.onSurfaceVariant}
    val label=when {
        paused && dayHeading!="已暂停"->"已暂停"
        due->"已到时间"
        upcoming && reminder.status=="snoozed"->"下一条 · 已延后"
        upcoming->"下一条"
        reminder.status=="snoozed"->"已延后"
        !waiting && !paused->status(reminder.status)
        else->null
    }
    val info=listOfNotNull(
        reminder.repeat?.label(),
        if(reminder.nagMinutes>0)"每 ${reminder.nagMinutes} 分钟提醒至完成" else null
    ).joinToString(" · ")
    val stack=LocalDensity.current.fontScale>1.18f || time.length>5
    val clock:@Composable ()->Unit={
        Text(time,Modifier.heightIn(min=48.dp).widthIn(min=48.dp)
            .clickable(enabled=edit!=null&&!busy,onClickLabel="修改时间"){edit?.invoke(false)}
            .wrapContentHeight().semantics{contentDescription="修改提醒时间"},
            style=MaterialTheme.typography.titleSmall.copy(fontFeatureSettings="tnum"),
            fontWeight=FontWeight.SemiBold,color=if(due||paused||upcoming)accent else c.onSurface)
    }
    Row(Modifier.fillMaxWidth().testTag("prism-event-"+reminder.id).height(IntrinsicSize.Min)) {
        if(!stack)Box(Modifier.width(58.dp).padding(top=5.dp)){clock()}
        Box(Modifier.width(19.dp).fillMaxHeight().drawBehind {
            val node=Offset(center.x,29.dp.toPx())
            val wire=Brush.verticalGradient(listOf(c.outlineVariant,c.primary.copy(alpha=.64f),c.outlineVariant))
            if(!first)drawLine(wire,Offset(node.x,0f),node,1.dp.toPx())
            if(!last)drawLine(wire,node,Offset(node.x,size.height),1.dp.toPx())
            drawCircle(c.background,8.dp.toPx(),node)
            if(upcoming || due) drawCircle(Brush.radialGradient(listOf(accent.copy(alpha=.7f),Color.Transparent),
                node,9.dp.toPx()),9.dp.toPx(),node)
            drawCircle(accent,3.4.dp.toPx(),node)
        })
        Surface(Modifier.weight(1f).padding(start=8.dp,top=6.dp,bottom=6.dp),
            shape=deskPanelShape(),color=c.surface,
            border=if(focused || upcoming) BorderStroke(1.dp,c.primary) else deskPanelBorder()) {
            Row(Modifier.padding(start=13.dp,end=2.dp,top=4.dp,bottom=4.dp),verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    if(stack)clock()
                    Column(Modifier.fillMaxWidth().combinedClickable(enabled=detail!=null,onClick={detail?.invoke()},
                        onLongClickLabel="编辑提醒",onLongClick=if(!busy && edit!=null)({edit(true)}) else null)
                        .semantics{contentDescription="查看提醒详情"}.heightIn(min=58.dp).padding(vertical=8.dp),
                        verticalArrangement=Arrangement.spacedBy(4.dp,Alignment.CenterVertically)) {
                        Text(reminder.title,Modifier.semantics{heading()},style=MaterialTheme.typography.bodyLarge,
                            fontWeight=FontWeight.SemiBold,color=if(paused)c.onSurfaceVariant else c.onSurface,
                            maxLines=if(stack)5 else 3,overflow=TextOverflow.Ellipsis)
                        if(label!=null || info.isNotEmpty()) FlowRow(horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                            if(label!=null) Text(label,style=MaterialTheme.typography.bodySmall,color=accent)
                            if(info.isNotEmpty()) Text(info,style=MaterialTheme.typography.bodySmall,color=c.onSurfaceVariant)
                        }
                    }
                }
                IconButton({action(if(paused)"resume" else "complete",10)},enabled=!busy,
                    modifier=Modifier.size(48.dp).semantics {contentDescription=if(paused)"恢复重复提醒" else "完成提醒"}) {
                    if(busy)CircularProgressIndicator(Modifier.size(19.dp),strokeWidth=2.dp)
                    else if(paused)Icon(Icons.Default.PlayArrow,null,tint=c.primary)
                    else Box(Modifier.size(22.dp).border(1.5.dp,c.primary,CircleShape))
                }
            }
        }
    }
}
