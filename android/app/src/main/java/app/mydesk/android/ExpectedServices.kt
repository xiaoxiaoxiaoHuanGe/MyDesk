package app.mydesk.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonObject

/** No chat bubble, notification or copy action for a verified silent check. */
@Composable
internal fun SilentCheckReceipt(line: AssistantLine) {
    var expanded by rememberSaveable(line.evidence) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment=Alignment.End) {
        TextButton(onClick={expanded=!expanded}) {
            Text("静默完成 · 执行记录", style=MaterialTheme.typography.labelMedium)
        }
        if (expanded) DeskCard("") {
            SelectionContainer {
                Text(line.evidence.ifBlank { "已按要求静默完成" }, style=MaterialTheme.typography.bodySmall)
            }
            line.usage?.let { UsageLine(it) }
        }
    }
}

@Composable
internal fun ExpectedServiceCard(rule: JsonObject, enabled: Boolean, change: (String) -> Unit) {
    val stopped=rule.text("expected")=="stopped"
    val status=rule.text("status")
    val color=when(status) {
        "match" -> MaterialTheme.colorScheme.primary
        "mismatch" -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    DeskCard("") {
        Text(rule.text("host_name")+" · "+rule.text("name"), style=MaterialTheme.typography.titleSmall)
        Text((if(stopped)"应停止" else "应运行")+" · "+rule.text("actual","等待采样")+
            when(status) { "match" -> " · 符合预期"; "mismatch" -> " · 异常"; else -> " · 待核实" },
            color=color,style=MaterialTheme.typography.bodyMedium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.SpaceBetween) {
            TextButton(onClick={change(if(stopped)"running" else "stopped")},
                enabled=enabled && status!="unknown") { Text(if(stopped)"改为应运行" else "改为应停止") }
            TextButton(onClick={change("default")},enabled=enabled) { Text("撤销规则") }
        }
    }
}
