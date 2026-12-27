package app.mydesk.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import androidx.compose.ui.text.font.FontWeight

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun ReminderDetailSheet(reminder: Reminder,zone: String,busy: Boolean,onDismiss: ()->Unit,onRepeat: ((ReminderRepeat)->Unit)?=null,onEdit:((Boolean)->Unit)?=null,onAction: (Reminder,String,Int)->Unit) {
    val sheet=rememberModalBottomSheetState(skipPartiallyExpanded=true)
    val scope=rememberCoroutineScope()
    var editRepeat by remember {mutableStateOf(false)}
    DeskModalSheet(onDismissRequest=onDismiss,sheetState=sheet,modifier=Modifier.semantics {paneTitle="提醒详情"}) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=24.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text("提醒详情",modifier=Modifier.weight(1f).semantics {heading()},style=MaterialTheme.typography.titleMedium)
                if(onEdit!=null) IconButton({onEdit(true)},enabled=!busy){
                    Icon(painterResource(if(isHarbor())R.drawable.harbor_new_chat else R.drawable.paper_edit),"编辑提醒",
                        Modifier.size(21.dp))
                }
                IconButton({scope.launch {sheet.hide();onDismiss()}},modifier=Modifier.size(48.dp)) {
                    if(isHarbor()) Icon(painterResource(R.drawable.harbor_close),"关闭详情",Modifier.size(20.dp))
                    else Icon(painterResource(R.drawable.paper_close),"关闭详情",Modifier.size(20.dp))
                }
            }
            Surface(shape=deskPanelShape(),color=deskPanelColor(),border=deskPanelBorder(),shadowElevation=deskPanelElevation().dp,modifier=Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text(reminder.title,modifier=Modifier.semantics {heading()},style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.SemiBold)
                    HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
                    FlowRow(horizontalArrangement=Arrangement.spacedBy(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp),itemVerticalAlignment=Alignment.CenterVertically) {
                        Text("提醒时间",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        DeskStateBadge(reminderStatusLabel(reminder))
                    }
                    Text(reminderTime(reminder.remindAt,zone,true),Modifier.fillMaxWidth().clickable(enabled=onEdit!=null&&!busy,onClickLabel="修改时间"){onEdit?.invoke(false)}.padding(vertical=8.dp),style=MaterialTheme.typography.bodyLarge)
                    if(reminder.nagMinutes>0) {
                        Text("每 ${reminder.nagMinutes} 分钟提醒，直到完成")
                        TextButton({onAction(reminder,"stop_nag",10)},enabled=!busy){ Text("停止重复") }
                    }
                    reminder.repeat?.let {Text("${it.label()} · ${it.timezone}",style=MaterialTheme.typography.bodyMedium)}
                }
            }
            if(reminder.status!="paused") Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text("稍后提醒",style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    listOf(10 to "10 分钟",30 to "30 分钟",60 to "1 小时").forEach {(minutes,label) ->
                        DeskOutlinedButton({onAction(reminder,"snooze",minutes)},enabled=!busy,
                            modifier=Modifier.semantics {contentDescription="延后 $minutes 分钟"}) {Text(label)}
                    }
                }
            }
            HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
            if(reminder.repeat!=null) {
                DeskOutlinedButton({onAction(reminder,if(reminder.status=="paused") "resume" else "pause",10)},enabled=!busy,modifier=Modifier.fillMaxWidth()) {Text(if(reminder.status=="paused") "恢复重复提醒" else "暂停重复提醒")}
            }
            if(onRepeat!=null) TextButton({if(onEdit!=null)onEdit(true) else editRepeat=true},enabled=!busy) {Text(if(reminder.repeat!=null) "修改重复频率" else "设置重复频率")}
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically) {
                if(reminder.status!="paused") DeskButton({onAction(reminder,"complete",10)},enabled=!busy,modifier=Modifier.weight(1f)) {Text(if(reminder.repeat!=null) "完成本次" else "完成提醒")}
                DeskOutlinedButton({onAction(reminder,"cancel",10)},enabled=!busy,modifier=Modifier.weight(1f)) {Text("取消提醒")}
            }
            Spacer(Modifier.height(8.dp))
        }
    }
    if(editRepeat) {
        val time=java.time.Instant.parse(reminder.remindAt).atZone(java.time.ZoneId.of(zone))
        val rule=reminder.repeat ?: ReminderRepeat(emptyList(),time.hour,time.minute,zone)
        var monthDay by remember(rule) {mutableStateOf(rule.dayOfMonth)}
        ReminderRepeatPicker(rule.days,{editRepeat=false},{days->onRepeat?.invoke(rule.copy(days=days,dayOfMonth=monthDay))},
            allowOnce=false,dayOfMonth=rule.dayOfMonth,onMonthChange={monthDay=it},suggestedDay=time.dayOfMonth)
    }
}
