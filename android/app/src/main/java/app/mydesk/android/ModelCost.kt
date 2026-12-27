package app.mydesk.android

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.*
import java.util.Locale

internal fun effortName(level:String) = when(level) {
    "none" -> "关闭"
    "low" -> "低"
    "medium" -> "中"
    "high" -> "高"
    "xhigh" -> "超高"
    "max" -> "最高"
    else -> "默认"
}
private val versioned=Regex("""(gpt|deepseek)-([v]?\d+(?:\.\d+)*)(?:-)(sol|astra|terra|luna|flash|pro)(?:-\d{4}-\d\d-\d\d)?""")
internal fun modelLabel(model:String):String {
    val name=versioned.matchEntire(model)?.groupValues?.get(3)
        ?:model.removePrefix("deepseek-").takeIf {it=="flash" || it=="pro"} ?:return model
    return name.replaceFirstChar {it.uppercase()}
}
internal fun pickerLabel(model:String):String {
    val parts=versioned.matchEntire(model)?.groupValues ?:return model
    val prefix=if(parts[1]=="gpt") "GPT-" else "DeepSeek "
    return prefix+parts[2].uppercase()+" "+modelLabel(model)
}
internal fun estimateLabel(row:JsonObject?):String {
    val usd=row?.text("usd","")?.toDoubleOrNull() ?: return "待核算"
    val unknown=row.text("unknown","0").toIntOrNull() ?: 0
    return (if(usd>0 && usd<0.000001) "<$0.000001" else "$"+String.format(Locale.US,"%.6f",usd))+
        if(unknown>0)" · ${unknown} 次未计" else ""
}

@Composable internal fun UsageLine(item:JsonObject) {
    Text("输入 "+item.text("input")+" · 缓存 "+item.text("cached")+" · 输出 "+item.text("output"),
        style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable internal fun ModelCostPanel(data:JsonObject,busy:Boolean,request:(JsonObject)->Unit){
    val selected=data.text("model","")
    val choices=data.rows("models")
    val provider=data.text("provider")
    if (choices.isEmpty()) return
    fun change(id:String,level:String) {
        request(buildJsonObject {put("op","tune");put("model",id);put("effort",level);put("provider",provider)})
    }
    FlowRow(horizontalArrangement=Arrangement.spacedBy(7.dp)){
        choices.forEach { item ->
            val id=item.text("id")
            FilterChip(selected==id,{ change(id,item.text("effort")) },
                label={Text(pickerLabel(id))},enabled=!busy)
        }
    }
    val current=choices.firstOrNull {it.text("id")==selected}
    if(current!=null){
        Text("推理强度",style=MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            (current["efforts"] as? JsonArray).orEmpty().forEach { value ->
                val level=value.jsonPrimitive.content
                FilterChip(data.text("effort")==level,{change(selected,level)},enabled=!busy,label={ Text(effortName(level)) })
            }
        }
    }
    if(data["cost"]!=null)UsageSummary(data)
}

@Composable internal fun UsageSummary(data:JsonObject) {
    val cost=data["cost"] as? JsonObject
    var showCost by remember {mutableStateOf(false)}
    if(cost!=null) {
        Surface(onClick={showCost=!showCost},shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surface){
            Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                listOf("today" to "今日","month" to "本月").forEach { (key,label) ->
                    val record=cost[key] as? JsonObject ?: return@forEach
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                        Text(label+" · "+record.text("calls")+" 次",Modifier.weight(1f),style=MaterialTheme.typography.labelMedium)
                        Text(estimateLabel(record),style=MaterialTheme.typography.titleSmall)
                    }
                    if(showCost) UsageLine(record)
                }
                if(showCost) Text("按模型返回的 Token 估算美元费用，含后台分析。语音、联网工具另计，以服务商账单为准。",
                    color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodySmall)
            }
        }
    }
}
