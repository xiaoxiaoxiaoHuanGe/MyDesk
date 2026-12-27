package app.mydesk.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.*
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.*

internal fun reminderEdit(item:Reminder,title:String,at:Instant?,rule:ReminderRepeat?,series:Boolean,nag:Int):JsonObject =
    buildJsonObject {
        if(title.trim()!=item.title)put("title",title.trim())
        if(nag!=item.nagMinutes)put("nag_minutes",nag)
        if(at!=null)put("time",at.toString())
        if(series) {
            val time=at?.atZone(ZoneId.of(rule?.timezone ?: "UTC"))
            val updated=if(time==null)rule else rule?.copy(hour=time.hour,minute=time.minute)
            put("repeat",updated?.let {deskJson.encodeToJsonElement(ReminderRepeat.serializer(),it)} ?: JsonNull)
        }
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun ReminderEditor(item:Reminder,timezone:String,full:Boolean,busy:Boolean,
    close:()->Unit,save:(JsonObject)->Unit) {
    val zone=ZoneId.of(item.repeat?.timezone ?: timezone)
    val original=Instant.parse(item.remindAt).atZone(zone)
    var now by remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(Unit) {while(true){now=Instant.now();kotlinx.coroutines.delay(1000)}}
    val today=now.atZone(zone).toLocalDate()
    var epoch by rememberSaveable {mutableLongStateOf(maxOf(today,original.toLocalDate()).toEpochDay())}
    var hour by rememberSaveable {mutableIntStateOf(original.hour)}
    var minute by rememberSaveable {mutableIntStateOf(original.minute)}
    var title by rememberSaveable {mutableStateOf(item.title)}
    var interval by rememberSaveable {mutableStateOf(item.nagMinutes.takeIf {it>0}?.toString().orEmpty())}
    var days by rememberSaveable {mutableStateOf(item.repeat?.days.orEmpty())}
    var monthly by rememberSaveable {mutableStateOf(item.repeat?.dayOfMonth)}
    var series by rememberSaveable {mutableStateOf(false)}
    var calendar by remember {mutableStateOf(false)}
    var cycle by remember {mutableStateOf(false)}
    var adjusted by rememberSaveable {mutableStateOf(false)}
    var reset by remember {mutableIntStateOf(0)}
    val date=LocalDate.ofEpochDay(epoch)
    val local=date.atTime(hour,minute)
    val target=local.atZone(zone)
    val whenChanged=adjusted && target.toInstant()!=original.toInstant()
    val ruleChanged=days.sorted()!=item.repeat?.days.orEmpty().sorted() || monthly!=item.repeat?.dayOfMonth
    val updateRule=ruleChanged || (series && item.repeat!=null && whenChanged)
    val rule=if(monthly!=null || days.isNotEmpty()) ReminderRepeat(days,hour,minute,zone.id,dayOfMonth=monthly) else null
    val at=if(whenChanged)target.toInstant() else null
    val nag=if(interval.isBlank())0 else interval.toIntOrNull() ?: -1
    val patch=reminderEdit(item,title,at,rule,updateRule,nag)
    val next=if(updateRule && rule!=null)rule.next(at?.minusNanos(1) ?: now) else at ?: original.toInstant()
    val timeValid=(!whenChanged || (target.toLocalDateTime()==local && target.toInstant()>now)) &&
        !(item.status=="paused" && rule==null && next<=now)
    val valid=patch.isNotEmpty() && timeValid && title.trim().length in 1..200 && nag in 0..1440
    val fmt=DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(zone)
    DeskModalSheet(close,dragDismissEnabled=false) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(horizontal=18.dp,vertical=10.dp),
            verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text(if(full)"编辑提醒" else "修改时间",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                IconButton(close){
                    if(isHarbor()) Icon(painterResource(R.drawable.harbor_close),"关闭编辑",Modifier.size(20.dp))
                    else Icon(painterResource(R.drawable.paper_close),"关闭编辑",Modifier.size(20.dp))
                }
            }
            if(full) DeskTextField(title,{if(it.length<=200)title=it},label={Text("提醒事项")},singleLine=true,modifier=Modifier.fillMaxWidth())
            else Text(item.title,style=MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp),verticalAlignment=Alignment.CenterVertically) {
                listOf("今天","明天","后天").forEachIndexed {index,label->
                    val day=today.plusDays(index.toLong())
                    DeskThemeChip(label,date==day,{epoch=day.toEpochDay();adjusted=true},Modifier.weight(1f))
                }
                IconButton({calendar=true}){
                    if(isHarbor()) androidx.compose.foundation.Image(painterResource(R.drawable.harbor_calendar),"选择日期",Modifier.size(29.dp))
                    else androidx.compose.foundation.Image(painterResource(R.drawable.paper_calendar),"选择日期",Modifier.size(29.dp))
                }
            }
            key(reset) {
                DeskReminderTimePicker(today,0,hour,minute,!busy,{},{hour=it;adjusted=true},{minute=it;adjusted=true},showDate=false)
            }
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                for(m in listOf(10,30,60)) DeskThemeChip(if(m==60)"+1 小时" else "+$m 分钟",false,{
                    val value=Instant.now().atZone(zone).plusMinutes(m.toLong()).withSecond(0).withNano(0)
                    epoch=value.toLocalDate().toEpochDay();hour=value.hour;minute=value.minute;adjusted=true;reset++
                },Modifier.weight(1f))
            }
            if(full) {
                TextButton({cycle=true},Modifier.fillMaxWidth()){
                    Text("重复周期",Modifier.weight(1f));Text(rule?.label() ?: "仅一次")
                }
                DeskTextField(interval,{if(it.length<=4 && it.all(Char::isDigit))interval=it},
                    Modifier.fillMaxWidth(),label={Text("持续提醒直到完成")},placeholder={Text("留空关闭")},
                    suffix={Text("分钟")},singleLine=true,isError=nag !in 0..1440,
                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number))
            }
            if(item.repeat!=null && !ruleChanged && whenChanged) {
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    DeskThemeChip("仅修改本次",!series,{series=false},Modifier.weight(1f))
                    DeskThemeChip("本次及以后",series,{series=true},Modifier.weight(1f))
                }
            }
            Text(if(!timeValid)"请选择未来的有效时间" else (if(ruleChanged)"更新周期 · " else "")+fmt.format(next)+" · "+zone.id,
                style=MaterialTheme.typography.bodySmall,color=if(timeValid)MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
            DeskButton({save(patch)},Modifier.fillMaxWidth(),enabled=valid&&!busy){Text("保存修改")}
            Spacer(Modifier.height(6.dp))
        }
    }
    if(calendar) {
        val picker=rememberDatePickerState(initialSelectedDateMillis=epoch*86400000L)
        DatePickerDialog(onDismissRequest={calendar=false},confirmButton={
            TextButton({epoch=picker.selectedDateMillis!!/86400000L;adjusted=true;calendar=false},
                enabled=(picker.selectedDateMillis ?: 0)>=today.toEpochDay()*86400000L){Text("确定")}
        },dismissButton={TextButton({calendar=false}){Text("取消")}}) {
            DatePicker(picker,showModeToggle=false,title=null)
        }
    }
    if(cycle) ReminderRepeatPicker(days,{cycle=false},{days=it},dayOfMonth=monthly,onMonthChange={monthly=it},suggestedDay=date.dayOfMonth)
}
