package app.mydesk.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private val chatCredential=Regex("""(?i)(?:\bsk-[a-z0-9_-]{10,}|gh[opsu]_[\w-]{12,}|github_pat_[\w-]{12,}|AKID[\w-]{12,}|bearer\s+\S{12,}|(?:api[_ -]?key|token|密钥|密码|验证码|key|cookie)\s*(?:是|为|=|:|：)\s*[^\s，。]{5,}|/hook/[\w-]{12,})""")
internal fun looksLikeCredential(value:String)=chatCredential.containsMatchIn(value)

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun ProviderSetupDialog(model:AssistantModel,proposed:JsonObject,onClose:()->Unit) {
    val editing=proposed.text("id","")
    var name by remember {mutableStateOf(proposed.text("name",""))}
    var address by remember {mutableStateOf(proposed.text("base_url",""))}
    var key by remember {mutableStateOf("")}
    var modelId by remember {mutableStateOf(proposed.text("model",""))}
    var waiting by remember {mutableStateOf(false)}
    var error by remember {mutableStateOf("")}
    val scope=rememberCoroutineScope()
    val context=LocalContext.current
    val endpoint=address.trim().trimEnd('/').toHttpUrlOrNull()
    val host=endpoint?.takeIf {it.isHttps && it.port==443 && it.username.isEmpty() && it.password.isEmpty()
            && it.query==null && it.fragment==null}?.host
    fun dismiss(){if(!waiting){key="";onClose()}}
    DeskModalSheet(onDismissRequest=::dismiss,dragDismissEnabled=!waiting,secure=true) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
            .padding(horizontal=20.dp,vertical=14.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                Text(if(editing.isEmpty())"添加模型厂商" else "更新厂商连接",style=MaterialTheme.typography.titleLarge)
                DeskTextField(name,{name=it},Modifier.fillMaxWidth(),enabled=!waiting,
                    label={Text("厂商名称")},singleLine=true)
                DeskTextField(address,{value->if(value!=address)key="";address=value},Modifier.fillMaxWidth(),
                    enabled=!waiting&&editing.isBlank(),label={Text("接口地址")},placeholder={Text("https://api.example.com/v1")},
                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Uri),singleLine=true)
                Text(if(host==null)"请填写兼容 OpenAI 的 HTTPS 接口地址。"
                     else "密钥仅发送至 "+host+"。请核对域名，连接测试可能计费。",
                     style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurface)
                DeskTextField(modelId,{modelId=it},Modifier.fillMaxWidth(),enabled=!waiting,singleLine=true,
                    label={Text("模型名称（选填）")},placeholder={Text("留空自动获取")})
                DeskTextField(key,{key=it},Modifier.fillMaxWidth(),enabled=!waiting&&host!=null,singleLine=true,
                    label={Text("厂商专用密钥")},visualTransformation=PasswordVisualTransformation(),
                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password))
                if(waiting)LinearProgressIndicator(Modifier.fillMaxWidth())
                if(error.isNotBlank())Text(error,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp,androidx.compose.ui.Alignment.End)){
            TextButton(::dismiss,enabled=!waiting){Text("取消")}
            DeskButton({
                val reviewed=host?:return@DeskButton
                val body=buildJsonObject {
                    put("op","add_provider");put("confirmed_host",reviewed)
                    put("base_url",address.trim().trimEnd('/'));put("name",name.trim())
                    put("api_key",key.trim());put("model",modelId.trim())
                    if(editing.isNotBlank())put("replace_id",editing)
                }
                waiting=true;error="";key=""
                scope.launch {
                    try{
                        val info=model.preferences("engine",body)
                        android.widget.Toast.makeText(context,info.text("message","已保存厂商连接"),android.widget.Toast.LENGTH_LONG).show()
                        onClose()
                    }catch(cancel:CancellationException){throw cancel}
                    catch(e:Exception){error=assistantError(e)}
                    finally{waiting=false}
                }
            },enabled=!waiting && name.trim().length in 1..32 && host!=null && key.isNotBlank()){
                Text(if(waiting)"正在验证" else "确认并接入")
            }
            }
        }
    }
}

@Composable internal fun ProviderExtras(model:AssistantModel,options:List<JsonObject>,busy:Boolean,request:(JsonObject)->Unit) {
    var editor by remember{mutableStateOf<JsonObject?>(null)}
    var remove by remember{mutableStateOf<JsonObject?>(null)}
    for(opt in options.filter{it.text("custom")=="true"}){
        DeskThemePanel {
            DeskSettingRow(providerTitle(opt),opt.text("base_url"),{editor=opt},!busy,SettingsGlyphs.Network)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){
                TextButton({remove=opt},enabled=!busy){Text("移除连接",color=MaterialTheme.colorScheme.error)}
            }
        }
    }
    DeskOutlinedButton({editor=buildJsonObject{}},Modifier.fillMaxWidth(),enabled=!busy){Text("添加模型厂商")}
    editor?.let{ ProviderSetupDialog(model,it){editor=null} }
    remove?.let{target->
        AlertDialog(onDismissRequest={remove=null},title={Text("移除"+providerTitle(target)+"？")},
            text={Text("将移除厂商连接和专用密钥，保留已有对话。")},
            confirmButton={TextButton({
                request(buildJsonObject{put("op","remove_provider");put("provider",target.text("id"))})
                remove=null
            }){Text("确认移除")}},dismissButton={TextButton({remove=null}){Text("取消")}})
    }
}
