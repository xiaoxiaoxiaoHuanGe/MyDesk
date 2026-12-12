package app.mydesk.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun ReminderRepeatPicker(
    days:List<Int>,onDismiss:()->Unit,onSelect:(List<Int>)->Unit,allowOnce:Boolean=true,
    dayOfMonth:Int?=null,onMonthChange:((Int?)->Unit)?=null,suggestedDay:Int=1
) {
    var chosen by rememberSaveable {mutableStateOf(days)}
    var monthly by rememberSaveable {mutableStateOf(dayOfMonth!=null)}
    var dayText by rememberSaveable {mutableStateOf((dayOfMonth?:suggestedDay).toString())}
    val monthDay=dayText.toIntOrNull()?.takeIf {it in 1..31}
    val sheet=rememberModalBottomSheetState(skipPartiallyExpanded=true)
    DeskModalSheet(onDismissRequest=onDismiss,sheetState=sheet,modifier=Modifier.semantics {paneTitle="重复频率"}) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Text("重复频率",style=MaterialTheme.typography.titleLarge)
            FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                val options=listOf("每天" to (1..7).toList(),"周一至周五" to (1..5).toList(),"周末" to listOf(6,7))
                (if(allowOnce) listOf("仅一次" to emptyList<Int>())+options else options).forEach {(label,values)->
                    FilterChip(selected=!monthly&&chosen.sorted()==values,onClick={monthly=false;chosen=values},label={Text(label)},modifier=Modifier.heightIn(min=48.dp))
                }
                if(onMonthChange!=null) FilterChip(selected=monthly,onClick={monthly=true},label={Text("每月")},modifier=Modifier.heightIn(min=48.dp))
            }
            if(monthly) {
                DeskTextField(dayText,{if(it.length<=2&&it.all(Char::isDigit)) dayText=it},
                    label={Text("每月几日")},suffix={Text("日")},singleLine=true,
                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),isError=monthDay==null,
                    supportingText={Text(if(monthDay==null) "请输入 1 到 31" else "当月没有这一天时，改在当月最后一天提醒")},
                    modifier=Modifier.fillMaxWidth())
                TextButton({monthly=false}) {Text("改为每周重复")}
            } else {
                Text("自定义星期",style=MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    listOf("周一","周二","周三","周四","周五","周六","周日").forEachIndexed {index,label->
                        val day=index+1
                        FilterChip(selected=day in chosen,onClick={chosen=if(day in chosen) chosen-day else (chosen+day).sorted()},label={Text(label)},modifier=Modifier.heightIn(min=48.dp))
                    }
                }
                Text("周一至周五不包含节假日及调休判断",style=MaterialTheme.typography.bodySmall)
            }
            DeskButton({
                onMonthChange?.invoke(if(monthly) monthDay else null)
                onSelect(if(monthly) emptyList() else chosen)
                onDismiss()
            },enabled=if(monthly) monthDay!=null else allowOnce||chosen.isNotEmpty(),modifier=Modifier.fillMaxWidth()) {Text("确定")}
        }
    }
}
