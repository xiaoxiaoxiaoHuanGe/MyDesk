package app.mydesk.android

import android.content.ClipData
import android.content.ClipboardManager
import android.os.PersistableBundle
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.URI
import java.time.Instant

internal fun agentInstallCommand(server: String,code: String): String {
    val origin=server.trimEnd('/')
    require(origin.matches(Regex("""https://[A-Za-z0-9.:\[\]-]+""")))
    val uri=URI.create(origin)
    require(!uri.host.isNullOrBlank() && (uri.port==-1 || uri.port in 1..65535) && !origin.endsWith(':'))
    require(code.matches(Regex("[A-Za-z0-9_-]{43}")))
    return "curl -fsS --proto '=https' '$origin/api/agent/install.sh' | bash -s -- '$origin' '$code'"
}

internal suspend fun AppGraph.issueAgentCommand(id: String): String {
    val server=state.value.server
    val result=inboxRequest("/api/agent/issue","POST",buildJsonObject {put("id",id)})
    check(server==state.value.server && Instant.parse(result.text("expires_at")).isAfter(Instant.now()))
    return agentInstallCommand(server,result.text("code",""))
}

@Composable internal fun AgentInstallation(id: String,busy: Boolean,issue: suspend (String)->String) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var requesting by remember(id) {mutableStateOf(false)}
    var feedback by remember(id) {mutableStateOf("")}
    Text("在目标服务器上以 root 执行。命令 10 分钟内有效，仅可使用一次。重新安装会替换原有凭据。",
        style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    DeskOutlinedButton({
        requesting=true
        feedback=""
        scope.launch {
            try {
                // Keep the one-use code out of composable state, text, saved settings and logs.
                val clip=ClipData.newPlainText("MyDesk Agent",issue(id))
                clip.description.extras=PersistableBundle().apply {putBoolean("android.content.extra.IS_SENSITIVE",true)}
                checkNotNull(context.getSystemService(ClipboardManager::class.java)).setPrimaryClip(clip)
                feedback="已复制一次性安装命令"
            } catch(cancel: CancellationException) {
                throw cancel
            } catch(_: Exception) {
                feedback="未能复制安装命令，请检查服务器连接后重试。"
            } finally {
                requesting=false
            }
        }
    },enabled=!busy && !requesting,modifier=Modifier.fillMaxWidth()) {Text(if(requesting) "正在生成…" else "生成并复制安装命令")}
    if(feedback.isNotBlank()) Text(feedback,style=MaterialTheme.typography.bodySmall)
}
