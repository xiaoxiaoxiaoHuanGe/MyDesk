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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dateHeading=DateTimeFormatter.ofPattern("M月d日  EEEE",Locale.CHINA)

@Composable internal fun PaperScheduleTitle(zone:String,now:Instant) {
    val day=now.atZone(ZoneId.of(zone)).format(dateHeading)
    PaperFrontispiece(R.drawable.paper_reminders_dawn,R.drawable.paper_reminders_night,"paper-schedule") {
        Column(Modifier.align(Alignment.CenterStart).fillMaxWidth(if(LocalDensity.current.fontScale>1.22f).84f else .64f)
            .padding(horizontal=16.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(5.dp)) {
            Text("提醒",Modifier.semantics {heading()},style=MaterialTheme.typography.headlineSmall,
                fontFamily=FontFamily.Serif,fontWeight=FontWeight.Bold)
            Text(day,style=MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable internal fun PaperEmptySchedule() {
    Column(Modifier.fillMaxWidth().padding(top=32.dp,bottom=12.dp),
        horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(14.dp)) {
        Image(painterResource(R.drawable.paper_zero_reminder),null,Modifier.size(152.dp).testTag("paper-notebook"))
        Text("暂无提醒",style=MaterialTheme.typography.titleMedium,color=paperStock().muted)
    }
}

@Composable internal fun PaperScheduleFooter(create:()->Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal=14.dp,vertical=7.dp),
        horizontalArrangement=Arrangement.End) { NewReminderButton(create) }
}

@Composable internal fun NewReminderButton(onClick:()->Unit) {
    val stock=paperStock()
    Button(onClick,Modifier.heightIn(min=48.dp).semantics {contentDescription="新建提醒"},
        shape=paperTab,contentPadding=PaddingValues(horizontal=16.dp,vertical=8.dp),
        colors=ButtonDefaults.buttonColors(containerColor=stock.accent,contentColor=deskOnActionColor())) {
        Icon(painterResource(R.drawable.paper_add),null,Modifier.size(19.dp))
        Spacer(Modifier.width(7.dp))
        Text("新建提醒",style=MaterialTheme.typography.labelLarge)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PaperEvent(reminder:Reminder,zone:String,busy:Boolean,focused:Boolean,detail:(()->Unit)?,
                       edit:((Boolean)->Unit)?,now:Instant,first:Boolean,last:Boolean,next:Boolean,dayHeading:String,
                       action:(String,Int)->Unit) {
    val stock=paperStock()
    val paused=reminder.status=="paused"
    val waiting=reminder.status in setOf("pending","snoozed")
    val due=waiting && Instant.parse(reminder.remindAt)<=now
    val soon=next && waiting && !due
    val label=when {
        paused->"已暂停"
        due->"已到时间"
        soon && reminder.status=="snoozed"->"下一条 · 已延后"
        soon->"下一条"
        reminder.status=="snoozed"->"已延后"
        !waiting->status(reminder.status)
        else->""
    }
    val color=when {due->stock.warning; paused->stock.muted; soon->stock.accent; else->stock.blue}
    val time=reminderTime(reminder.remindAt,zone).substringAfter(' ')
    val meta=listOfNotNull(reminder.repeat?.label(),if(reminder.nagMinutes>0)
        "每 ${reminder.nagMinutes} 分钟提醒至完成" else null).joinToString(" · ")
    val scale=LocalDensity.current.fontScale
    val vertical=scale>1.22f || (time.length>5 && scale>1.05f)
    val dash=with(LocalDensity.current) {2.dp.toPx()}
    val line=remember(dash) {PathEffect.dashPathEffect(floatArrayOf(dash,dash))}
    val clock:@Composable ()->Unit = {
        Text(time,Modifier.clip(RoundedCornerShape(5.dp))
            .clickable(enabled=edit!=null && !busy,onClickLabel="修改时间"){edit?.invoke(false)}
            .heightIn(min=48.dp).widthIn(min=48.dp).wrapContentHeight()
            .semantics {contentDescription="修改提醒时间"},
            style=MaterialTheme.typography.titleMedium.copy(fontFeatureSettings="tnum"),
            fontSize=if(time.length>5)15.sp else 18.sp,fontWeight=FontWeight.Bold,color=color)
    }
    val shape=RoundedCornerShape(topStart=if(first)9.dp else 0.dp,topEnd=if(first)9.dp else 0.dp,
        bottomEnd=if(last)9.dp else 0.dp,bottomStart=if(last)9.dp else 0.dp)
    Surface(Modifier.fillMaxWidth().testTag("paper-event-"+reminder.id),
        color=if(soon)stock.slip else stock.page,shape=shape,contentColor=stock.ink,
        border=if(focused) BorderStroke(1.5.dp,stock.blue) else null) {
        Column {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(start=11.dp,end=2.dp),
                verticalAlignment=Alignment.CenterVertically) {
                if(!vertical) Box(Modifier.width(74.dp)) {clock()}
                // A stitched spine, broken at the first and last entries of each day.
                Box(Modifier.width(12.dp).fillMaxHeight().drawBehind {
                    val pen=1.dp.toPx()
                    if(!first) drawLine(stock.rule,Offset(center.x,0f),center,pen,pathEffect=line)
                    if(!last) drawLine(stock.rule,center,Offset(center.x,size.height),pen,pathEffect=line)
                    val side=if(soon || due) 9.dp.toPx() else 6.dp.toPx()
                    drawRect(color,Offset(center.x-side/2,center.y-side/2),Size(side,side))
                })
                Column(Modifier.weight(1f).padding(start=10.dp,top=5.dp,bottom=5.dp)) {
                    if(vertical) clock()
                    Column(Modifier.fillMaxWidth().combinedClickable(enabled=detail!=null,onClick={detail?.invoke()},
                        onLongClickLabel="编辑提醒",onLongClick=if(edit!=null&&!busy) ({edit(true)}) else null)
                        .semantics {contentDescription="查看提醒详情"}.heightIn(min=52.dp).padding(vertical=6.dp),
                        verticalArrangement=Arrangement.spacedBy(3.dp,Alignment.CenterVertically)) {
                        if(label.isNotBlank() && label!=dayHeading)
                            Text(label,style=MaterialTheme.typography.labelMedium,color=color)
                        Text(reminder.title,Modifier.semantics {heading()},style=MaterialTheme.typography.bodyLarge,
                            fontWeight=FontWeight.SemiBold,color=if(paused)stock.muted else stock.ink,
                            maxLines=if(vertical)5 else 3,overflow=TextOverflow.Ellipsis)
                        if(meta.isNotEmpty()) Text(meta,style=MaterialTheme.typography.bodySmall,color=stock.muted)
                    }
                }
                IconButton({action(if(paused)"resume" else "complete",10)},enabled=!busy,
                    modifier=Modifier.size(48.dp).semantics {contentDescription=if(paused)"恢复重复提醒" else "完成提醒"}) {
                    if(busy) CircularProgressIndicator(Modifier.size(19.dp),strokeWidth=2.dp)
                    else if(paused) Icon(painterResource(R.drawable.paper_play),null,Modifier.size(20.dp),tint=stock.blue)
                    else Box(Modifier.size(24.dp).border(1.5.dp,stock.blue,CircleShape))
                }
            }
            if(!last) HorizontalDivider(Modifier.padding(start=if(vertical)33.dp else 107.dp,end=14.dp),color=stock.rule)
        }
    }
}
