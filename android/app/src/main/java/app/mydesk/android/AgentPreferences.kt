package app.mydesk.android

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow

@Composable internal fun AgentPreferences(data:JsonObject,busy:Boolean,request:(JsonObject)->Unit,configured:Boolean=false,editKey:()->Unit={}) {
    var page by remember {mutableStateOf("")}
    var remove by remember {mutableStateOf<JsonObject?>(null)}
    val image=data["image_config"] as? JsonObject ?: JsonObject(emptyMap())
    val groups=(data["tool_groups"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    val rules=data.rows("rules")
    val sections=listOf(
        "智能助理" to listOf(
            Triple("通知策略",R.drawable.pref_bell,if(data.text("alerts","important")=="important")"仅重要异常" else "全部动态"),
            Triple("长期记忆",R.drawable.pref_brain,"${data.rows("memory").size} 条"),
            Triple("自动化任务",R.drawable.pref_timer,"${data.rows("automations").count{it.text("enabled")=="true"}+data.rows("nags").size} 项")),
        "模型与能力" to listOf(
            Triple("图片生成",R.drawable.pref_picture,image.text("model","flare").replaceFirstChar{it.uppercase()}),
            Triple("模型统计",R.drawable.agent_bars,"近 30 天"),
            Triple("工具目录",R.drawable.pref_tools,"${groups.size} 组")),
        "系统" to listOf(
            Triple("运行环境",R.drawable.pref_server,data.text("runtime_engine",data.text("engine",""))),
            Triple("高级设置",R.drawable.pref_gear,if(data.text("paused")=="true")"已暂停" else "")))
    val colors=MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(),color=colors.surface.copy(alpha=.74f),shape=RoundedCornerShape(14.dp)) {
        Row(Modifier.padding(vertical=11.dp)) {
            for((label,flag) in listOf("北京" to "online","洛杉矶" to "la_online")) {
                val on=data.text(flag)=="true"
                Row(Modifier.weight(1f).padding(start=15.dp),verticalAlignment=Alignment.CenterVertically){
                    Box(Modifier.size(8.dp).background(if(on)Color(0xFF719042) else colors.error,CircleShape))
                    Spacer(Modifier.width(8.dp))
                    Text(label+if(on)"在线" else "未连接",style=MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
    remove?.let { payload->
        AlertDialog(onDismissRequest={remove=null},title={Text("删除这条记录？")},
            confirmButton={TextButton({request(payload);remove=null}){Text("删除")}},
            dismissButton={TextButton({remove=null}){Text("取消")}})
    }
    for((heading,entries) in sections) {
        Text(heading,Modifier.padding(start=4.dp,top=7.dp),style=MaterialTheme.typography.titleSmall,
            fontWeight=FontWeight.SemiBold,color=colors.primary)
        Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(20.dp),color=colors.surface) {
          Column {
            entries.forEachIndexed { index,(title,icon,summary)->
                if(index>0) HorizontalDivider(Modifier.padding(start=58.dp,end=12.dp),color=colors.outlineVariant.copy(alpha=.52f))
                val open=page==title
                Row(Modifier.fillMaxWidth().clickable(enabled=!busy){page=if(open)"" else title}
                    .heightIn(min=54.dp).padding(horizontal=12.dp,vertical=7.dp),verticalAlignment=Alignment.CenterVertically) {
                    Surface(shape=RoundedCornerShape(10.dp),color=colors.primaryContainer.copy(alpha=.72f)){
                        Icon(painterResource(icon),null,Modifier.size(34.dp).padding(7.dp),tint=colors.primary)
                    }
                    Text(title,Modifier.padding(start=12.dp).weight(1f),style=MaterialTheme.typography.bodyLarge,fontWeight=FontWeight.Medium)
                    Text(summary,style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                    Icon(painterResource(R.drawable.agent_down),if(open)"收起" else "展开",Modifier.padding(start=8.dp).size(17.dp).rotate(if(open)180f else 0f),tint=colors.onSurfaceVariant)
                }
                if(open) Column(Modifier.fillMaxWidth().padding(start=16.dp,end=16.dp,bottom=14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        when(page) {
            "通知策略" -> {
                val quiet=data.text("alerts","important")=="important"
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text("仅重要异常",Modifier.weight(1f))
                    Switch(quiet,{request(buildJsonObject {put("op","alerts");put("level",if(it)"important" else "all")})},enabled=!busy)
                }
                Text("个人提醒、正常邮件和消息不受影响。待核实的签到只在工作台保留。",style=MaterialTheme.typography.bodySmall)
            }
            "工具目录" -> groups.forEach { Text(it,style=MaterialTheme.typography.bodyMedium) }
            "高级设置" -> Column {
                if(configured) TextButton(editKey,enabled=!busy){Text("DeepSeek 密钥")}
                for(rule in rules) Row(verticalAlignment=Alignment.CenterVertically) {
                    Text(rule.text("name"),Modifier.weight(1f))
                    TextButton({request(buildJsonObject {put("op","forget_rule");put("id",rule.text("id"))})},enabled=!busy){Text("撤销规则")}
                }
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text("主动分析",Modifier.weight(1f))
                    Switch(data.text("proactive")=="true",{request(buildJsonObject {put("op","proactive");put("enabled",it)})},enabled=!busy)
                }
                Row(verticalAlignment=Alignment.CenterVertically) {
                Text("紧急暂停自动维护",Modifier.weight(1f))
                Switch(data.text("paused")=="true",{request(buildJsonObject {put("op","suspend");put("paused",it)})},enabled=!busy)
            }
            }
            "长期记忆","自动化任务" -> {
                val memo=page=="长期记忆"
                val rows=data.rows(if(memo)"memory" else "automations")
                if(rows.isEmpty()) Text(if(memo)"暂无记忆" else "暂无条件任务",style=MaterialTheme.typography.bodySmall)
                for(row in rows) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text(row.text(if(memo)"body" else "title"),Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium)
                        if(!memo) Switch(row.text("enabled")=="true",{request(buildJsonObject {
                            put("op","automation");put("id",row.text("id"));put("enabled",it)
                        })},enabled=!busy)
                        IconButton({remove=buildJsonObject {
                            put("op",if(memo)"forget" else "automation");put("id",row.text("id"));put("delete",true)
                        }},enabled=!busy){Icon(Icons.Default.Delete,"删除记录")}
                    }
                }
                if(!memo) {
                    for(row in data.rows("nags")) Text(row.text("title")+" · 每 "+row.text("nag_minutes")+" 分钟，直至完成")
                    Text("持续提醒可在提醒详情中停止。",style=MaterialTheme.typography.bodySmall)
                }
            }
            "图片生成" -> {
                val settings=listOf("model" to listOf("flare","sunburst"),"size" to listOf("auto","1024x1024","2560x1440","1440x2560"),"quality" to listOf("auto","low","medium","high"),"n" to listOf("1","2","4"))
                val labels=mapOf("flare" to "Flare","sunburst" to "Sunburst","auto" to "自动","1024x1024" to "1:1","2560x1440" to "16:9","1440x2560" to "9:16","low" to "低","medium" to "中","high" to "高")
                for((key,values) in settings) FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    for(value in values) FilterChip(image.text(key)==value,{
                        request(buildJsonObject {
                            put("op","image_config")
                            for((k,vs) in settings){
                                val v=if(key==k)value else image.text(k,vs.first())
                                if(k=="n")put(k,v.toInt()) else put(k,v)
                            }
                        })
                    },label={Text(labels[value] ?: (value+" 张"))},enabled=!busy)
                }
                Text("单张普通质量自动生成，高清或多张需确认。",style=MaterialTheme.typography.bodySmall)
            }
            "模型统计" -> {
                Text("近 30 天 · 完成率按任务回执计算",style=MaterialTheme.typography.bodySmall)
                for(row in data.rows("stats")) Text(modelLabel(row.text("model"))+" · "+row.text("count")+" 轮 · "+row.text("seconds")+"秒 · "+row.text("rate")+"% · "+estimateLabel(row),style=MaterialTheme.typography.bodySmall)
            }
            "运行环境" -> data.rows("assets").forEach {Text(it.text("name")+" · "+it.text("value"),style=MaterialTheme.typography.bodySmall)}
        }
                }
            }
          }
        }
    }
}
