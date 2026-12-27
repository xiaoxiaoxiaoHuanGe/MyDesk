package app.mydesk.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

internal fun providerTitle(option:JsonObject)=option.text("name","").ifBlank {
    if(option.text("id")=="deepseek")"DeepSeek" else "OpenAI"
}

@Composable private fun ModelCell(label:String,checked:Boolean,modifier:Modifier=Modifier,mark:Boolean=true,click:()->Unit) {
    val palette=MaterialTheme.colorScheme
    val shape=RoundedCornerShape(if(isHarbor())22.dp else 10.dp)
    val selectedColor=if(LocalDeskStyle.current!=DeskStyle.PAPER)palette.primaryContainer else paperStock().slip
    Box(modifier.selectable(selected=checked,role=Role.RadioButton,onClick=click).heightIn(min=44.dp),
        contentAlignment=Alignment.Center) {
        Row(Modifier.fillMaxWidth().heightIn(min=36.dp).clip(shape)
            .background(if(checked)selectedColor else Color.Transparent)
            .then(if(checked)Modifier else Modifier.border(1.dp,palette.outlineVariant,shape))
            .padding(horizontal=5.dp,vertical=6.dp),horizontalArrangement=Arrangement.spacedBy(5.dp,Alignment.CenterHorizontally),
            verticalAlignment=Alignment.CenterVertically) {
            if(checked && mark)Icon(painterResource(if(isHarbor())R.drawable.harbor_done else R.drawable.paper_done),
                null,Modifier.size(14.dp),tint=deskActionColor())
            Text(label,color=if(checked)deskActionColor() else palette.onSurfaceVariant,style=MaterialTheme.typography.labelLarge,
                fontWeight=if(checked)FontWeight.Bold else FontWeight.Medium,maxLines=3,overflow=TextOverflow.Ellipsis)
        }
    }
}

@Composable private fun ProviderChoices(options:List<JsonObject>,selected:String,choose:(String)->Unit) {
    if(options.size<=1)return
    val fixed=options.size==2 && LocalDensity.current.fontScale<1.4f
    Row(Modifier.fillMaxWidth().then(if(fixed)Modifier else Modifier.horizontalScroll(rememberScrollState())),
        horizontalArrangement=Arrangement.spacedBy(8.dp)){
        options.forEach {option->
            val key=option.text("id")
            DeskThemeChip(providerTitle(option),key==selected,{choose(key)},if(fixed)Modifier.weight(1f) else Modifier)
        }
    }
}

/** One scroll surface above the same conversation. Global choices never overwrite the live turn. */
@Composable internal fun ConversationPicker(model:AssistantModel,graph:AppGraph?=null) {
    var page by rememberSaveable {mutableStateOf("")}
    val mainScroll=rememberScrollState()
    var openAi by remember {mutableStateOf<Boolean?>(null)}
    val scope=rememberCoroutineScope()
    var busy by remember {mutableStateOf(false)}
    var message by remember {mutableStateOf("")}
    var issue by remember {mutableStateOf("")}
    fun navigate(next:String){page=next;message="";issue=""}
    fun back(){when(page) {
        ""->model.enginePanel=false
        POLICIES->navigate(CONTROL)
        else->navigate("")
    }}
    BackHandler(enabled=page.isNotBlank()){back()}
    fun update(body:JsonObject) {
        if(busy)return
        busy=true;issue="";message=""
        scope.launch {
            try{
                val info=model.preferences("engine",body)
                if(body.text("op")!="status")message=info.text("message","").ifBlank {
                    if(body.text("op")=="probe")"检测完成" else "已保存"
                }
            }catch(cancel:CancellationException){throw cancel}
            catch(e:Exception){issue=assistantError(e)}
            finally{busy=false}
        }
    }
    val reload={update(buildJsonObject {put("op","status")})}
    LaunchedEffect(model){if(!model.busy)reload()}
    if(graph!=null)openAi?.let {mode->AssistantSettingsSheet(graph,mode){openAi=null;reload()}}
    val global=model.globalSettings
    val current=model.engine
    val active=current.text("provider","openai")
    var provider by rememberSaveable(active){mutableStateOf(active)}
    val options=current.rows("options").filter {it.text("configured")=="true"}
    val option=options.firstOrNull {it.text("id")==provider}
    val menu=current.obj("conversation_models").rows(provider)
    val initial=if(provider==active)current.text("model","") else option?.text("model","").orEmpty()
    var picked by rememberSaveable(provider,initial){mutableStateOf(initial)}
    val choice=menu.firstOrNull {it.text("id")==picked}
    val levels=(choice?.get("efforts") as? JsonArray).orEmpty().map {it.jsonPrimitive.content}
    val initialLevel=if(provider==active && picked==current.text("model",""))current.text("effort","") else choice?.text("effort","").orEmpty()
    var strength by rememberSaveable(provider,picked,initialLevel){mutableStateOf(initialLevel)}
    val other=active!=provider && model.hasSession
    val c=MaterialTheme.colorScheme
    if(page.isNotEmpty()){
        Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                IconButton({back()}){ Icon(painterResource(if(isHarbor())R.drawable.harbor_back else R.drawable.paper_back),
                    "返回模型面板",Modifier.size(21.dp)) }
                Text(page,style=MaterialTheme.typography.titleLarge,modifier=Modifier.weight(1f))
            }
            if(page in setOf(CONTROL,POLICIES,MEMORY)){
                key(page){
                    AgentManagementPage(graph?.state?.value?.snapshot?.text("timezone","Asia/Shanghai")?:"Asia/Shanghai",
                        "",::navigate,{},page){model.preferences("manage",it)}
                }
            }else{
                if(message.isNotBlank())Text(message,style=MaterialTheme.typography.bodySmall,color=c.primary)
                if(issue.isNotBlank())Text(issue,color=c.error,style=MaterialTheme.typography.bodySmall)
                if(page==CONNECTIONS)EnginePanel(global,busy,issue,::update,{openAi=false},providerModel=model)
                else if(page==DEFAULTS){
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement=Arrangement.spacedBy(12.dp)) {
                        DeskThemePanel {
                            Text("新对话默认使用",style=MaterialTheme.typography.titleSmall)
                            val currentProvider=global.text("provider","openai")
                            FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                                global.rows("options").forEach {opt->
                                    val k=opt.text("id")
                                    FilterChip(k==currentProvider,{
                                        if(k!=currentProvider)update(buildJsonObject {put("op","select");put("provider",k)})
                                    },label={Text(providerTitle(opt))},enabled=!busy && opt.text("configured")=="true")
                                }
                            }
                            ModelCostPanel(JsonObject(global-"cost"),busy,::update)
                            if(currentProvider=="openai" && options.any {it.text("id")=="openai"})
                                TextButton({openAi=true},enabled=!busy){Text("其他 OpenAI 型号")}
                            if(options.isEmpty())TextButton({navigate(CONNECTIONS)}){Text("先配置连接")}
                        }
                        DeskThemePanel { ImageDefaults(global,busy,::update) }
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }
        }
        return
    }

    Column(Modifier.fillMaxWidth().verticalScroll(mainScroll).padding(bottom=4.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            if(isPrism())PrismIcon(PrismArt.AGENT,29.dp)
            else Image(painterResource(if(isHarbor())R.drawable.harbor_nav_agent else paperStock().swallow),null,Modifier.size(32.dp))
            Text("本次对话",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold)
            TextButton({back()}){Text("返回")}
        }
        if(issue.isNotBlank()){
            Text(issue,color=c.error)
            TextButton(reload,enabled=!busy){Text("重新加载")}
        }
        if(!model.scopedModels||options.isEmpty()){
            if(busy||model.busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            else Text("在「模型厂商与代理」添加可用连接。",style=MaterialTheme.typography.bodyMedium)
        }else {
            ProviderChoices(options,provider){provider=it}
            val large=LocalDensity.current.fontScale>1.28f
            val columns=if(large||menu.any {it.text("id").length>26})1 else 2
            Column {
                menu.chunked(columns).forEach {pair->
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        for(item in pair) {
                            val id=item.text("id")
                            ModelCell(pickerLabel(id),picked==id,Modifier.weight(1f)){picked=id}
                        }
                        if(pair.size<columns)Spacer(Modifier.weight(1f))
                    }
                }
            }
            if(option?.text("custom")=="true")Text(when(choice?.text("tools","")){
                "true"->"已验证工具调用"
                "false"->"仅支持文字对话"
                else->"首次使用时验证工具能力"
            },style=MaterialTheme.typography.bodySmall,color=c.onSurfaceVariant)
            if(levels.size>1)FlowRow(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(2.dp),
                horizontalArrangement=Arrangement.spacedBy(5.dp)){
                Box(Modifier.heightIn(min=44.dp).padding(end=3.dp),contentAlignment=Alignment.Center){
                    Text("推理强度",style=MaterialTheme.typography.labelLarge,fontWeight=FontWeight.SemiBold)
                }
                for(k in levels){
                    ModelCell(effortName(k),strength==k,Modifier.widthIn(min=44.dp).width(if(large)68.dp else 46.dp),mark=false){strength=k}
                }
            }
            if(other)Text("跨厂商会新建对话，原对话保留在历史中。",style=MaterialTheme.typography.bodySmall)
            if(model.error.isNotBlank())Text(model.error,color=c.error)
            val measured=model.lines.filterNot{it.user}.mapNotNull {it.usage}
            val sum=measured.sumOf{it.text("usd","").toDoubleOrNull()?:0.0}
            val partial=measured.any{it.text("unknown","0")!="0"||it.text("usd","").toDoubleOrNull()==null}
            var showTokens by rememberSaveable {mutableStateOf(false)}
            FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,
                verticalArrangement=Arrangement.spacedBy(4.dp)) {
                Box(Modifier.clickable(onClickLabel="本次 Token 用量"){showTokens=!showTokens}
                    .heightIn(min=44.dp).padding(end=5.dp),contentAlignment=Alignment.Center){
                    Text("本次费用  "+when {
                        partial&&sum==0.0->"待核算"
                        else->"≈ "+shortUsd(sum)+(if(partial)"*" else "")
                    },style=MaterialTheme.typography.bodyMedium,color=c.onSurfaceVariant)
                }
                DeskButton({model.chooseConversation(provider,picked,strength)},
                        enabled=!model.busy && !busy && choice!=null && strength in levels){
                    Text(if(other)"切换并新建对话" else "仅用于本次对话")
                }
            }
            if(showTokens){
                UsageLine(buildJsonObject {for(k in listOf("input","cached","output"))
                    put(k,measured.sumOf{it.text(k,"0").toLongOrNull()?:0L})})
                Text("仅统计当前已载入的回复"+if(partial)"，部分费用待核算" else "",style=MaterialTheme.typography.bodySmall)
            }
        }
        AgentUsageCard(global){navigate(CONTROL)}
        AgentQuickLinks(::navigate)
    }
}
