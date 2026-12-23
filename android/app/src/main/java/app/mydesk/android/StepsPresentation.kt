package app.mydesk.android

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonObject
import java.text.NumberFormat
import java.util.Locale

/** The server stores one immutable list of cumulative counts for each timed run, including retries. */
@Composable internal fun TimedStepPlan(run:JsonObject) {
    val params=run.obj("params")
    val rounds=run.rows("schedule")
    var expanded by rememberSaveable(run.text("id")) {mutableStateOf(false)}
    Text("目标 ${params.text("target")} 步 · 预计 ${params.text("duration_minutes")} 分钟",
        style=MaterialTheme.typography.bodyMedium)
    val total=if(rounds.isNotEmpty()) " · 共 ${rounds.size} 次" else ""
    Text("从 ${params.text("start")} 步开始 · 随机增量$total",style=MaterialTheme.typography.bodySmall,
        color=MaterialTheme.colorScheme.onSurfaceVariant)
    if(rounds.isEmpty()) return
    TextButton({expanded=!expanded}) {Text(if(expanded) "收起分次安排" else "查看分次安排")}
    if(!expanded) return
    Surface(Modifier.fillMaxWidth(),shape=deskPanelShape(),color=deskPanelColor(),border=deskPanelBorder(),shadowElevation=deskPanelElevation().dp) {
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            for((index,round) in rounds.withIndex()) {
                val steps=round.text("steps").toIntOrNull()
                val previous=rounds.getOrNull(index-1)?.text("steps")?.toIntOrNull()
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    Text(if(index==0) "开始时" else "第 ${round.text("minute")} 分钟",
                        Modifier.weight(1.2f),style=MaterialTheme.typography.bodySmall)
                    Text(if(steps!=null&&previous!=null) "+${steps-previous}" else "起始值",
                        Modifier.weight(.8f),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("${round.text("steps")} 步",Modifier.weight(1f),style=MaterialTheme.typography.labelLarge,
                        textAlign=androidx.compose.ui.text.style.TextAlign.End)
                }
            }
        }
    }
}

@Composable internal fun StepsResult(job: JsonObject,action: (@Composable ColumnScope.()->Unit)?=null) {
    val state=job.text("status")
    val label=when(state) {
        "success"->"提交成功"; "failed"->"提交失败"; "queued"->"排队中"
        "running"->"执行中"; "dispatching"->"提交中"; "tracking_error"->"需要确认"
        else->"状态未知"
    }
    val raw=job.text("message","").trim()
    val detail=when(raw.lowercase(Locale.ROOT)) {
        "","success","failure","completed","in_progress","queued","dispatching","正在提交","github actions 排队中"->""
        "cancelled"->"任务已取消"; "timed_out"->"执行超时"; "skipped"->"任务未执行"
        "neutral"->"任务未确认成功"; else->raw
    }
    val count=job.text("steps","").toIntOrNull()?.let {NumberFormat.getIntegerInstance(Locale.CHINA).format(it)} ?: "—"
    Surface(shape=deskPanelShape(),color=deskPanelColor(),border=deskPanelBorder(),shadowElevation=deskPanelElevation().dp,
        modifier=Modifier.fillMaxWidth().semantics {liveRegion=LiveRegionMode.Polite}) {
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text("最近提交",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement=Arrangement.spacedBy(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    Text(count,style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold)
                    Text("步",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DeskStateBadge(label,state in setOf("failed","tracking_error"))
            }
            if(detail.isNotEmpty()) Text(detail,style=MaterialTheme.typography.bodySmall,
                color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=3,overflow=TextOverflow.Ellipsis)
            action?.invoke(this)
        }
    }
}
