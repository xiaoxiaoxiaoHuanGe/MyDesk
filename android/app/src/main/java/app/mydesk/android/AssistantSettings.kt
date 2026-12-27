package app.mydesk.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AssistantSettingsSheet(graph: AppGraph, modelOnly:Boolean=false, onClose: () -> Unit) {
    val session = remember(graph) { graph.assistantSession() } ?: return
    val scope = rememberCoroutineScope()
    var config by remember { mutableStateOf(AssistantConfig()) }
    var apiKey by remember { mutableStateOf("") }
    var models by remember { mutableStateOf(emptyList<String>()) }
    var ready by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var savedBase by remember { mutableStateOf("") }
    var savedModel by remember { mutableStateOf("") }

    fun clearFeedback() {
        error = ""
        feedback = ""
    }

    fun call(action: String) {
        if (busy) return
        busy = true
        feedback = ""
        error = ""
        scope.launch {
            try {
                val body = when (action) {
                    "settings" -> buildJsonObject { }
                    "models" -> config.copy(model = config.model.ifBlank { savedModel }).payload(apiKey)
                    else -> config.payload(apiKey)
                }
                val response = graph.assistantCall(session, action, body)
                val data=if(action=="save")graph.assistantCall(session,"settings") else response
                when (action) {
                    "settings", "save" -> {
                        config = AssistantConfig.from(data)
                        savedBase = config.baseUrl
                        savedModel = config.model
                        apiKey = ""
                        ready = true
                        if (action == "save") feedback = "已保存并读回设置"
                    }
                    "models" -> {
                        models = (data["models"] as? JsonArray).orEmpty()
                            .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                            .filter { it.isNotBlank() }.distinct().sorted()
                        if (models.isEmpty()) feedback = "没有可选模型，可手动填写模型名称"
                    }
                    "test" -> feedback = data.text("message", "连接成功")
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                error = assistantError(failure)
            } finally {
                busy = false
            }
        }
    }
    LaunchedEffect(session) { call("settings") }
    DeskModalSheet(onDismissRequest = onClose,secure=true) {
        Column(
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if(isPrism()){PrismIcon(PrismArt.AGENT,32.dp);Spacer(Modifier.width(9.dp))}
                else if(isHarbor()) HarborSheetMark(R.drawable.harbor_nav_agent)
                else PaperSheetMark(paperStock().swallow)
                Text(if(modelOnly)"其他 OpenAI 型号" else "OpenAI 连接", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = onClose) { DeskSymbol(Icons.Default.Close, R.drawable.harbor_close, "关闭 MyAgent 设置") }
            }
            if (busy) CircularProgressIndicator(Modifier.size(22.dp).align(Alignment.CenterHorizontally),strokeWidth=2.dp)
            if (ready) {
                val keyRequired = !config.configured || config.baseUrl.trim().trimEnd('/') != savedBase
                val credentials = apiKey.isNotBlank() || !keyRequired
                if(!modelOnly){
                DeskTextField(
                    config.baseUrl, { config = config.copy(baseUrl = it); clearFeedback() }, modifier = Modifier.fillMaxWidth(),
                    label = { Text("API 地址") }, singleLine = true, enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
                )
                DeskTextField(
                    apiKey, { apiKey = it; clearFeedback() }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                    enabled = !busy, label = { Text("API Key") },
                    placeholder = { Text(when {
                        !config.configured -> "填写服务密钥"
                        keyRequired -> "更换 API 地址，请重新输入密钥"
                        else -> "已保存，留空沿用"
                    }) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation()
                )
                } else DeskTextField(
                    config.model, { config = config.copy(model = it); clearFeedback() }, modifier = Modifier.fillMaxWidth(),
                    label = { Text("模型名称") }, singleLine = true, enabled = !busy,
                    trailingIcon = { TextButton({ call("models") }, enabled = !busy && credentials) { Text("获取模型") } }
                )
                if(!modelOnly) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("使用服务器代理", style = MaterialTheme.typography.titleSmall)
                        if (config.proxy.isNotEmpty()) Text("OpenAI 使用独立线路，自动检测及切换", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = config.proxy.isNotEmpty(), enabled = !busy, onCheckedChange = { enabled ->
                        config = config.copy(proxy = if (enabled) AssistantProxy else "")
                        clearFeedback()
                    })
                }
                Text(if(modelOnly)"设置后用于新对话。" else "连接供文字、语音和图片使用。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val valid = !busy && credentials && config.model.isNotBlank()
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DeskOutlinedButton({ call("test") }, enabled = valid) { Text("测试连接") }
                    DeskButton({ call("save") }, enabled = valid) { Text("保存") }
                }
            } else if (!busy) {
                DeskOutlinedButton({ call("settings") }) { Text("重新加载") }
            }
            if (feedback.isNotEmpty()) Text(feedback, color = MaterialTheme.colorScheme.primary)
            if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
        }
    }
    if (models.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { models = emptyList() },
            title = { Text("选择模型") },
            text = {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 400.dp)) {
                    items(models, key = { it }) { name ->
                        Surface(onClick = {
                            config = config.copy(model = name)
                            models = emptyList()
                        }, shape = MaterialTheme.shapes.medium,
                            color = if (name == config.model) MaterialTheme.colorScheme.secondaryContainer
                                else MaterialTheme.colorScheme.surface) {
                            Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(12.dp),
                                contentAlignment = Alignment.CenterStart) { Text(name) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { models = emptyList() }) { Text("关闭") } }
        )
    }
}
