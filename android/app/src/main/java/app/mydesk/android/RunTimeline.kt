package app.mydesk.android

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.serialization.json.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal data class RunEntry(val seq:Int,val text:String,val kind:String,val status:String,val duration:Long?=null)

internal fun JsonObject.runEntries():List<RunEntry> = rows("timeline").mapNotNull { row->
    val seq=row.text("seq","").toIntOrNull()?.takeIf {it>0} ?: return@mapNotNull null
    val kind=row.text("kind","")
    val text=row.text("text","").trim()
    if(kind !in setOf("note","tool") || text.isEmpty())return@mapNotNull null
    RunEntry(seq,text,kind,row.text("status","done"),row.text("duration_ms","").toLongOrNull())
}.distinctBy {it.seq}.sortedBy {it.seq}

/** A reducer per request, never shared across accounts, turns or session switches. */
internal class TurnProgress {
    private val entries=sortedMapOf<Int,RunEntry>()
    private var draft=""
    private var next=0
    private var hasProtocol=false

    fun accept(data:JsonObject,visible:String,live:Boolean):List<RunEntry> {
        if(data["timeline"] is JsonArray) {
            hasProtocol=true
            data.runEntries().forEach {item->
                val prior=entries[item.seq]
                if(prior==null || prior.status=="running")entries[item.seq]=item
            }
        }
        // An older server only sends a mutable reply. Save that public segment when it switches
        // to an action or a distinct segment. Never treat approval content as an assistant note.
        if(!hasProtocol && draft.isNotBlank() && !visible.startsWith(draft) &&
            (live || data.text("state") in setOf("failed","cancelled"))) {
            entries[++next]=RunEntry(next,draft,"note","done")
        }
        draft=if(live)visible else ""
        return entries.values.toList()
    }
}

@Composable
internal fun RunTimeline(line:AssistantLine,active:Boolean) {
    val items=line.timeline
    if(items.isEmpty())return
    val colors=MaterialTheme.colorScheme
    var folded by rememberSaveable(line.turn,line.archivedView) {mutableStateOf(false)}
    // Active runs never fold themselves. Reopened history starts compact for long traces.
    var opened by rememberSaveable(line.turn,line.archivedView) {mutableStateOf(active || !line.archivedView || items.size<=3)}
    val visible=active || (opened && !folded)
    Column(Modifier.fillMaxWidth().testTag("run-timeline"),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        if(!active) {
            Row(Modifier.fillMaxWidth().clickable(role=Role.Button) {
                if(visible)folded=true else {folded=false;opened=true}
            }.heightIn(min=46.dp),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                Icon(painterResource(if(isHarbor()) R.drawable.harbor_layers else R.drawable.paper_layers),
                    null,Modifier.size(17.dp),tint=colors.primary)
                Text(if(visible)"收起过程" else "查看过程 · ${items.size} 条",style=MaterialTheme.typography.labelMedium,
                    color=colors.primary)
            }
        }
        if(visible) {
            items.forEach {entry->key(entry.seq) {
                if(entry.kind=="note") SelectionContainer {
                    Text(entry.text,style=MaterialTheme.typography.bodyMedium,color=colors.onSurface)
                } else {
                    val icon=when(entry.status) {
                        "running"->if(isHarbor()) R.drawable.harbor_time else R.drawable.paper_time
                        "failed","stopped"->if(isHarbor()) R.drawable.harbor_alert else R.drawable.paper_alert
                        else->if(isHarbor()) R.drawable.harbor_done else R.drawable.paper_done
                    }
                    val tint=if(entry.status=="failed")colors.error else colors.primary
                    val state=when(entry.status) {"running"->"进行中";"failed"->"未完成";"stopped"->"已中止";else->"已返回"}
                    Row(Modifier.fillMaxWidth().padding(vertical=2.dp),verticalAlignment=Alignment.CenterVertically,
                        horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                        Icon(painterResource(icon),null,Modifier.size(15.dp),tint=tint)
                        Text(entry.text,Modifier.weight(1f),style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                        Text(state,style=MaterialTheme.typography.labelSmall,color=tint)
                    }
                }
            }}
            if(line.limited) Text("记录较长，部分过程已省略",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
            if(line.text.isNotBlank()) HorizontalDivider(color=colors.outlineVariant.copy(alpha=.72f))
        }
    }
}

@Composable internal fun LiveRunStatus(data:JsonObject) {
    val start=data.text("started_at","").toLongOrNull()
    var now by remember(data.text("request_id")) { mutableLongStateOf(System.currentTimeMillis()/1000) }
    LaunchedEffect(start) {
        if(start!=null)while(true){delay(1000);now=System.currentTimeMillis()/1000}
    }
    val changed=data.text("last_progress_at","").toLongOrNull()
    val caption=if(start==null)"" else buildString {
        val seconds=(now-start).coerceAtLeast(0)
        append(if(seconds<60)"$seconds 秒" else "${seconds/60} 分 ${seconds%60} 秒")
        if(changed!=null) {
            val instant=Instant.ofEpochSecond(changed)
            append("\n最近进展 ")
            append(DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault()).format(instant))
        }
    }
    Column(verticalArrangement=Arrangement.spacedBy(2.dp)) {
        Text(data.text("progress","").ifBlank { "正在执行" },style=MaterialTheme.typography.bodySmall,maxLines=2,
            overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        if(caption.isNotEmpty())Text(caption,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
