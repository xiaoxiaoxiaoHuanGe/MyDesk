package app.mydesk.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.*

internal fun modeTitle(id:String) = when(id) {
    "managed" -> "智能托管"
    "manual" -> "手动"
    else -> "观察"
}

@Composable
internal fun EngineTitle(model: AssistantModel, enabled: Boolean, modifier: Modifier=Modifier) {
    val selected=model.engine.text("provider","openai")
    val colors=MaterialTheme.colorScheme
    val chipShape=RoundedCornerShape(17.dp)
    val chipColor=colors.tertiaryContainer
    Row(modifier.heightIn(min=46.dp),verticalAlignment=Alignment.CenterVertically) {
        Text("MyAgent",style=MaterialTheme.typography.titleLarge,maxLines=1)
        Spacer(Modifier.width(5.dp))
        Surface(onClick={model.enginePanel=true},enabled=enabled,shape=chipShape,
            color=chipColor,border=null) {
            Row(Modifier.padding(horizontal=7.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
                Text(modelLabel(model.engine.text("model",if(selected=="deepseek")"DeepSeek" else "OpenAI"))+" · "+effortName(model.engine.text("effort")),
                    style=MaterialTheme.typography.labelMedium,
                    color=colors.primary,
                    maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f,fill=false))
                Icon(androidx.compose.ui.res.painterResource(R.drawable.agent_down),"切换模型与线路检测",Modifier.size(16.dp))
            }
        }
    }
}

@Composable
internal fun EnginePanel(
    data:JsonObject,busy:Boolean,error:String,choose:(String)->Unit,
    request:(JsonObject)->Unit,dismiss:()->Unit
) {
    var advanced by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf(false) }
    var lines by remember { mutableStateOf(false) }
    var key by remember { mutableStateOf("") }
    val options=data.rows("options")
    val ds=options.firstOrNull {it.text("id")=="deepseek"}
    val configured=ds?.text("configured")=="true"
    var model by remember(ds) { mutableStateOf(ds?.text("model","deepseek-flash") ?: "deepseek-flash") }
    val selected=data.text("provider","openai")
    val route=data["routes"] as? JsonObject
    var validating by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    LaunchedEffect(busy,data,error) {
        if(validating && !busy) {
            validating=false
            if(error.isEmpty() && configured) { saved=true;key="";edit=false }
        }
    }
    androidx.compose.runtime.key(edit,advanced) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text(if(edit) "DeepSeek 设置" else if(advanced)"MyAgent 设置" else "模型与线路",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                if(!edit && !advanced) IconButton({advanced=true},enabled=!busy){Icon(Icons.Default.Settings,"设置")}
                IconButton({when {edit->{edit=false;key=""};advanced->advanced=false;else->dismiss()}},enabled=!busy){Icon(Icons.Default.Close,"返回")}
            }
            if(edit) {
                DeskTextField(key,{ key=it },Modifier.fillMaxWidth(),label={Text("DeepSeek API Key")},
                    placeholder={Text(if(configured) "留空沿用已保存的密钥" else "输入密钥")},
                    visualTransformation=PasswordVisualTransformation(),singleLine=true,enabled=!busy,
                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password))
                DeskTextField(model,{model=it},Modifier.fillMaxWidth(),label={Text("DeepSeek 模型")},singleLine=true,enabled=!busy)
                Text("验证时只发送测试消息。保存后仍需手动选择。",style=MaterialTheme.typography.bodySmall)
                DeskButton({
                    validating=true
                    request(buildJsonObject {
                        put("op","save_deepseek")
                        put("model",model.trim())
                        if(key.isNotBlank()) put("api_key",key.trim())
                    })
                },enabled=!busy && model.isNotBlank() && (configured || key.isNotBlank())) { Text("验证并保存") }
            } else {
                if(!advanced) {
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    options.forEach { item ->
                        val id=item.text("id")
                        val ready=item.text("configured")=="true"
                        DeskThemeChip(if(id=="deepseek")"DeepSeek" else "OpenAI",selected==id,{
                            if(!ready && id=="deepseek") {edit=true;saved=false}
                            else if(ready && selected!=id) choose(id)
                        },modifier=Modifier.weight(1f),enabled=!busy && (id=="deepseek" || ready))
                    }
                }
                ModelCostPanel(data,busy,request)
                if(saved) Text("DeepSeek 验证通过，已保存",color=MaterialTheme.colorScheme.primary)
                if(route!=null && route.isNotEmpty()) {
                    HorizontalDivider()
                    DeskSettingRow("OpenAI 线路", if(route.text("outage")=="true") "暂时不可用" else route.text("current"),
                        { lines=!lines },enabled=!busy)
                    if(lines) {
                        route.rows("paths").forEach { r ->
                            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                                Text(r.text("name"),modifier=Modifier.weight(1f),style=MaterialTheme.typography.bodySmall)
                                Text(r.text("ms","").let{ if(it.isEmpty()) "未连通" else "$it ms" },style=MaterialTheme.typography.labelMedium)
                            }
                        }
                        IconButton({request(buildJsonObject { put("op","probe") })},enabled=!busy) { Icon(Icons.Default.Refresh,"重新检测") }
                    }
                }
                } else {
                    AgentPreferences(data,busy,request,configured){edit=true;saved=false}
                }
            }
            if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if(error.isNotEmpty()) Text(error,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
        }
    }
}

internal fun JsonObject.approvalSummary():Pair<String,String> {
    val reply=text("reply","")
    fun field(prefix:String)=reply.lineSequence().firstOrNull { it.startsWith(prefix) }?.removePrefix(prefix)?.trim().orEmpty()
    return when(text("progress","")) {
        "生产脚本审批" -> ("北京 · "+field("目标：")).takeIf {field("目标：").isNotBlank()}.orEmpty() to
            ("管理员权限 · "+field("影响：").ifBlank { "可能影响线上服务和文件。" })
        "DSH 原生工具审批" -> field("目标：").ifBlank { "允许 MyAgent 在北京主机上执行额外操作？" } to
            field("影响：").ifBlank { "可访问服务账号的文件，无管理员权限。" }
        else -> reply to ""
    }
}

@Composable
internal fun DshRunControls(data:JsonObject,busy:Boolean,action:(String,Boolean,String)->Unit) {
    var writing by remember { mutableStateOf(false) }
    var addition by remember { mutableStateOf("") }
    val awaiting=data.text("state")=="approval"
    val decisionId=data.text("approval_id","")
    if(awaiting) {
        val summary=data.approvalSummary()
        key(decisionId) {
            Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Column(Modifier.fillMaxWidth().heightIn(max=170.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    Text(summary.first,style=MaterialTheme.typography.bodyLarge)
                    if(summary.second.isNotBlank()) Text(summary.second,style=MaterialTheme.typography.bodyMedium,
                        color=MaterialTheme.colorScheme.error)
                }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    DeskOutlinedButton({action("decision",false,decisionId)},Modifier.weight(1f),enabled=!busy && decisionId.isNotBlank()){Text("拒绝")}
                    DeskButton({action("decision",true,decisionId)},Modifier.weight(1f),
                        enabled=!busy && decisionId.isNotBlank() && summary.first.isNotBlank()){Text("允许")}
                }
            }
        }
        return
    }
    val trace=(data["trace"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }
    var details by remember(data.text("request_id")) { mutableStateOf(false) }
    if(trace.isNotEmpty()) {
        DeskThemeChip("已完成 "+trace.size+" 步 · "+trace.last().substringBefore(" · ")+"  ›",false,{details=true},
            modifier=Modifier.fillMaxWidth())
        if(details) AlertDialog(onDismissRequest={details=false},shape=deskPanelShape(),containerColor=deskPanelColor(),
            titleContentColor=MaterialTheme.colorScheme.onSurface,textContentColor=MaterialTheme.colorScheme.onSurfaceVariant,title={Text("任务记录")},
            text={ Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
                trace.forEachIndexed { i,line -> Text((i+1).toString()+"  "+line,style=MaterialTheme.typography.bodyMedium) }
            } },confirmButton={TextButton({details=false}){Text("返回")}})
    }
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(Modifier.size(16.dp),strokeWidth=2.dp)
            Text(data.text("progress","").ifBlank { "正在执行" },Modifier.weight(1f),style=MaterialTheme.typography.bodySmall,
                maxLines=2,overflow=TextOverflow.Ellipsis)
            DeskOutlinedButton({writing=true},enabled=!busy && data.text("state")=="running"){Text("补充")}
            DeskOutlinedButton({action("interrupt",false,"")},enabled=!busy){Text("停止")}
    }
    if(writing) AlertDialog(onDismissRequest={writing=false},shape=deskPanelShape(),containerColor=deskPanelColor(),
        titleContentColor=MaterialTheme.colorScheme.onSurface,textContentColor=MaterialTheme.colorScheme.onSurfaceVariant,title={Text("补充要求")},
        text={DeskTextField(addition,{if(it.length<=600)addition=it},Modifier.fillMaxWidth(),minLines=2,maxLines=6)},
        dismissButton={TextButton({writing=false}){Text("取消")}},
        confirmButton={TextButton({action("amend",false,addition);addition="";writing=false},
            enabled=!busy && addition.isNotBlank()){Text("发送")}})
}
