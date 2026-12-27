package app.mydesk.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable internal fun ConnectionStatus(connected: Boolean) {
    if(connected) return
    val dark=MaterialTheme.colorScheme.background.luminance() < 0.3f
    val yellow=if(dark) Color(0xFFE0BC68) else Color(0xFF8C6518)
    Surface(shape=MaterialTheme.shapes.small,color=yellow.copy(alpha=0.10f)) {
        Row(Modifier.padding(horizontal=8.dp,vertical=6.dp),horizontalArrangement=Arrangement.spacedBy(5.dp),verticalAlignment=Alignment.CenterVertically) {
            Icon(Icons.Default.Warning,contentDescription=null,modifier=Modifier.size(15.dp),tint=yellow)
            Text("未连接",style=MaterialTheme.typography.bodySmall,color=yellow)
        }
    }
}

@Composable internal fun WorkbenchAttentionCard(attention: List<kotlinx.serialization.json.JsonObject>,hasSnapshot: Boolean,
    busy: Boolean=false,onAcknowledge: (kotlinx.serialization.json.JsonObject)->Unit={},
    completeReminder: ((kotlinx.serialization.json.JsonObject)->Unit)?=null,
    canComplete: (kotlinx.serialization.json.JsonObject)->Boolean={true},
    compactSummary:Boolean=false,
    onOpen: (kotlinx.serialization.json.JsonObject)->Unit={}) {
    val palette=MaterialTheme.colorScheme
    val harbor=isHarbor()
    val prism=isPrism()
    var expanded by remember(attention,compactSummary) { mutableStateOf(attention.isNotEmpty() && !compactSummary) }
    // Share one classification rule: a missing token is never a pending confirmation.
    val summary=harborAttentionSummary(attention,hasSnapshot)
    val panel: @Composable (@Composable ColumnScope.() -> Unit) -> Unit = { body ->
        val modifier=Modifier.fillMaxWidth().testTag("attention-card")
        if(harbor || prism) DeskThemePanel(modifier=modifier,contentPadding=PaddingValues(horizontal=13.dp,vertical=11.dp),content=body)
        else PaperAttentionPanel(attention.isNotEmpty(),modifier,body)
    }
    panel {
        Row(Modifier.fillMaxWidth().clickable(enabled=attention.isNotEmpty()) {expanded=!expanded},
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(11.dp)) {
            if(prism) PrismAttention(attention.size,summary,expanded)
            else if(harbor) HarborAttentionHeading(attention.size,summary,expanded,hasSnapshot)
            else PaperAttentionHeading(attention,summary,expanded,hasSnapshot)
        }
        if(expanded) {
            HorizontalDivider(Modifier.padding(vertical=8.dp),color=palette.outlineVariant.copy(alpha=.65f))
            attention.forEachIndexed {index,entry->
                if(index>0) Spacer(Modifier.height(5.dp))
                val reminder=entry.text("kind")=="reminder"
                Row(Modifier.fillMaxWidth().clickable {onOpen(entry)}.padding(vertical=5.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(9.dp)) {
                    if(prism && reminder)PrismIcon(PrismArt.REMINDER,20.dp)
                    else if(prism)Icon(Icons.Default.Warning,null,Modifier.size(17.dp),tint=palette.error)
                    else if (harbor && reminder) androidx.compose.foundation.Image(
                        painterResource(R.drawable.harbor_nav_reminder), null, Modifier.size(20.dp))
                    else if (harbor) Icon(painterResource(R.drawable.harbor_alert),null,Modifier.size(17.dp),tint=palette.error)
                    else if(reminder) androidx.compose.foundation.Image(
                        painterResource(R.drawable.paper_nav_reminder),null,Modifier.size(20.dp))
                    else Icon(painterResource(R.drawable.paper_alert),null,Modifier.size(17.dp),tint=paperStock().warning)
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                        Text(if(entry.text("kind")=="steps") entry.text("title").replaceFirst("微信步数","步数") else entry.text("title"),
                            style=MaterialTheme.typography.titleSmall)
                        Text(if(entry.text("kind")=="steps" && entry.text("message")=="failure") "提交失败" else entry.text("message"),
                            style=MaterialTheme.typography.bodySmall,color=palette.onSurfaceVariant)
                        if(entry.text("ack_token","").isNotBlank()) FlowRow(Modifier.fillMaxWidth(),
                            horizontalArrangement=Arrangement.End) {
                            TextButton({onOpen(entry)},enabled=!busy) {Text("查看原因")}
                            FilledTonalButton({onAcknowledge(entry)},enabled=!busy) {Text("已知晓")}
                        }
                    }
                    if(reminder && completeReminder!=null) FilledTonalIconButton(
                        onClick={completeReminder(entry)},enabled=!busy && canComplete(entry),
                        modifier=Modifier.testTag("complete-reminder-"+entry.text("id"))) {
                        if(harbor) Icon(painterResource(R.drawable.harbor_done),"完成提醒："+entry.text("title"),Modifier.size(20.dp))
                        else Icon(painterResource(R.drawable.paper_done),"完成提醒："+entry.text("title"),Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}
