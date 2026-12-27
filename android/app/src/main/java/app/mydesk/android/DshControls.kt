package app.mydesk.android

import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
internal fun EnginePanel(
    data:JsonObject,busy:Boolean,error:String,request:(JsonObject)->Unit,openAi:()->Unit,providerModel:AssistantModel?=null
) {
    var edit by remember {mutableStateOf(false)}
    var lines by remember {mutableStateOf(false)}
    var key by remember { mutableStateOf("") }
    val options=data.rows("options")
    val ds=options.firstOrNull{it.text("id")=="deepseek"}
    val configured=ds?.text("configured")=="true"
    val route=data.obj("routes")
    var validating by remember {mutableStateOf(false)}
    LaunchedEffect(busy,data,error) {
        if(validating && !busy){
            validating=false
            if(error.isEmpty() && configured) {key="";edit=false}
        }
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom=16.dp),
        verticalArrangement=Arrangement.spacedBy(12.dp)){
        DeskThemePanel {
            val ready=options.any{it.text("id")=="openai"&&it.text("configured")=="true"}
            DeskSettingRow("OpenAI",if(ready)"已配置 · 地址、密钥与代理" else "添加连接",openAi,!busy,SettingsGlyphs.Password)
            HorizontalDivider(Modifier.padding(vertical=6.dp))
            DeskSettingRow("DeepSeek",if(configured)"已配置 · 更新密钥" else "添加连接",{edit=!edit;key=""},!busy,SettingsGlyphs.Password)
            if(edit){
                Spacer(Modifier.height(10.dp))
                DeskTextField(key,{key=it},Modifier.fillMaxWidth(),label={Text("DeepSeek API Key")},
                    visualTransformation=PasswordVisualTransformation(),singleLine=true,enabled=!busy,
                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password))
                Spacer(Modifier.height(10.dp))
                DeskButton({
                    validating=true
                    request(buildJsonObject {
                        put("op","save_deepseek");put("model",ds?.text("model","deepseek-flash")?:"deepseek-flash")
                        put("api_key",key.trim())
                    })
                },enabled=!busy && key.isNotBlank()){Text("验证并保存")}
            }
        }
        if(route.isNotEmpty()) DeskThemePanel {
            DeskSettingRow("OpenAI 线路",if(route.text("outage")=="true")"暂时不可用" else route.text("current"),
                {lines=!lines},!busy,SettingsGlyphs.Network)
            if(lines) {
                route.rows("paths").forEach { path->
                    Row(Modifier.fillMaxWidth().padding(vertical=8.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        Text(path.text("name"),Modifier.weight(1f),style=MaterialTheme.typography.bodySmall)
                        Text(path.text("ms","").let {if(it.isBlank()) "未连通" else "$it ms"},style=MaterialTheme.typography.labelMedium)
                    }
                }
                IconButton({request(buildJsonObject {put("op","probe")})},enabled=!busy) {
                    if(isPrism())PrismIcon(PrismArt.REFRESH,20.dp,"重新检测")
                    else Icon(painterResource(if(isHarbor())R.drawable.harbor_refresh else R.drawable.paper_refresh),
                        "重新检测",Modifier.size(20.dp))
                }
            }
        }
        if(providerModel!=null)ProviderExtras(providerModel,options,busy,request)
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

internal fun JsonObject.approvalSummary():Pair<String,String> {
    val reply=text("reply","")
    fun field(prefix:String)=reply.lineSequence().firstOrNull { it.startsWith(prefix) }?.removePrefix(prefix)?.trim().orEmpty()
    return when(text("progress","")) {
        "生产脚本审批" -> ("北京 · "+field("目标：")).takeIf {field("目标：").isNotBlank()}.orEmpty() to
            ("管理员权限 · "+field("影响：").ifBlank { "可能影响线上服务和文件。" })
        "DSH 原生工具审批","Codex 原生工具审批" -> field("目标：").ifBlank { "允许 MyAgent 在北京主机上执行额外操作？" } to
            field("影响：").ifBlank { "可访问服务账号的文件，无管理员权限。" }
        else -> reply to ""
    }
}

@Composable
internal fun DshRunControls(data:JsonObject,busy:Boolean,action:(String,Boolean,String)->Unit) =
    DshRunControls(data,busy,data.turnPhase(),action)

@Composable
internal fun DshRunControls(data:JsonObject,busy:Boolean,phase:PrismPhase,action:(String,Boolean,String)->Unit) {
    var writing by remember { mutableStateOf(false) }
    var addition by remember { mutableStateOf("") }
    val awaiting=data.text("state")=="approval"
    val decisionId=data.text("approval_id","")
    if(awaiting) {
        val summary=data.approvalSummary()
        key(decisionId) {
            Column(Modifier.prismControlSurface().fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                if(isPrism()) Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(9.dp)) {
                    PrismCore(PrismPhase.Approval,30.dp)
                    Text("等待批准",style=MaterialTheme.typography.titleSmall)
                } else if(isHarbor()) Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    Image(painterResource(R.drawable.harbor_agent_review),null,Modifier.size(33.dp))
                    Text("等待批准",style=MaterialTheme.typography.titleSmall,color=MaterialTheme.colorScheme.tertiary)
                } else PaperTaskMark(review=true)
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
    if(trace.isNotEmpty() && data.runEntries().isEmpty()) {
        DeskThemeChip("已完成 "+trace.size+" 步 · "+trace.last().substringBefore(" · ")+"  ›",false,{details=true},
            modifier=Modifier.fillMaxWidth())
        if(details) AlertDialog(onDismissRequest={details=false},shape=deskPanelShape(),containerColor=deskPanelColor(),
            titleContentColor=MaterialTheme.colorScheme.onSurface,textContentColor=MaterialTheme.colorScheme.onSurfaceVariant,title={Text("任务记录")},
            text={ Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
                trace.forEachIndexed { i,line -> Text((i+1).toString()+"  "+line,style=MaterialTheme.typography.bodyMedium) }
            } },confirmButton={TextButton({details=false}){Text("返回")}})
    }
    Row(Modifier.prismControlSurface().fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            if(isPrism())PrismCore(phase,36.dp)
            else if(isHarbor()) Image(painterResource(R.drawable.harbor_agent_busy),"任务进行中",Modifier.size(32.dp).harborBeacon())
            else PaperTaskMark(review=false)
            Box(Modifier.weight(1f)){LiveRunStatus(data)}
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
