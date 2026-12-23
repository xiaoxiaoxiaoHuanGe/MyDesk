package app.mydesk.android

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonObject

internal fun taskStatus(task: JsonObject): String {
    val state = task.text("status")
    val message = task.text("message", "")
    return when {
        state == "success" && message.contains("通知失败") -> "已成功 · 通知失败"
        state == "success" && (message.startsWith("签到成功") || message.startsWith("今日已签到")) -> "签到成功"
        state != "success" && listOf("等待授权", "需要重新授权", "登录已失效", "登录失效").any(message::contains) -> "等待授权"
        state == "unknown" || state == "tracking_error" -> "结果待核实"
        else -> status(state)
    }
}

@Composable internal fun TaskDetail(task: JsonObject,zone: String,onClose: ()->Unit,history: ()->Unit,ask: ((String)->Unit)? = null) {
    AlertDialog(onDismissRequest=onClose,title={Text(task.text("task_name"))},text={LazyColumn(verticalArrangement=Arrangement.spacedBy(10.dp)) {
        item {Text("状态：${taskStatus(task)}")}
        item {Text(task.text("message"))}
        item {Text("最近执行：${date(task.text("timestamp",""),zone)}")}
        if(task.text("source","").isNotBlank()) item {Text("来源：${task.text("source")}")}
        if (ask != null) item {
            TextButton({ ask("请只读核对自动任务「${task.text("task_name").take(100)}」的业务结果、通知和后续处理。") }) { Text("询问 MyAgent") }
        }
    }},confirmButton={TextButton(history) {Text("查看此任务历史")}},dismissButton={TextButton(onClose) {Text("关闭")}})
}
