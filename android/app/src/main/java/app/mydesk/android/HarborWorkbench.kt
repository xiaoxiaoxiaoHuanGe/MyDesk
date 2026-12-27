package app.mydesk.android

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonObject

private val messageKinds = setOf("mail", "notice", "inbox")

internal fun harborAttentionSummary(items: List<JsonObject>, hasSnapshot: Boolean): String {
    if (items.isEmpty()) return if (hasSnapshot) "暂无待处理事项" else "等待首次同步"
    var messages=0
    var reminders=0
    var confirmations=0
    for (item in items) {
        val kind=item.text("kind")
        when {
            kind=="reminder" -> reminders++
            item.text("ack_token","").isNotBlank() -> confirmations++
            kind in messageKinds -> messages++
        }
    }
    val other=items.size-messages-reminders-confirmations
    return buildList {
        if(messages>0) add("$messages 条新消息")
        if(reminders>0) add("$reminders 项提醒")
        if(confirmations>0) add("$confirmations 个待确认")
        if(other>0) add("$other 项需查看")
    }.joinToString(" · ")
}

@Composable
internal fun HarborIp(state: LocalIpState, refresh: ()->Unit, openDetails: ()->Unit) {
    val c = MaterialTheme.colorScheme
    val result = state.preferredExit
    val dot = when {
        state.busy -> c.tertiary
        result != null -> c.primary
        else -> c.error
    }
    Row(Modifier.fillMaxWidth().padding(start=15.dp,end=3.dp),
        verticalAlignment=Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clickable(onClickLabel="查看出口详情",onClick=openDetails)
            .heightIn(min=48.dp).padding(vertical=5.dp),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(7.dp).background(dot,CircleShape))
            if (result == null) {
                Text(if (state.busy) "正在检测出口 IP…" else "出口 IP 暂不可用",
                    style=MaterialTheme.typography.bodySmall,color=c.onSurfaceVariant)
            } else {
                FlowRow(horizontalArrangement=Arrangement.spacedBy(9.dp)) {
                    Text(result.location.ifBlank { result.endpoint.label },style=MaterialTheme.typography.bodySmall,
                        color=c.onSurfaceVariant)
                    Text(result.ip,style=MaterialTheme.typography.bodySmall,fontWeight=FontWeight.Medium)
                }
            }
        }
        IconButton(onClick=refresh,enabled=!state.busy) {
            Icon(painterResource(R.drawable.harbor_refresh),"重新检测出口 IP",Modifier.size(20.dp))
        }
    }
}

@Composable
internal fun RowScope.HarborAttentionHeading(size: Int, summary: String, expanded: Boolean, hasSnapshot: Boolean) {
    val c=MaterialTheme.colorScheme
    Image(painterResource(R.drawable.harbor_attention), null, Modifier.size(34.dp))
    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(1.dp)) {
        Text("待处理事项",style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
        Text(summary,style=MaterialTheme.typography.bodySmall,color=c.onSurfaceVariant)
    }
    if (size > 0) {
        Text(size.toString(),style=MaterialTheme.typography.headlineSmall,color=c.tertiary)
        Icon(painterResource(R.drawable.harbor_chevron), if (expanded) "收起待处理" else "展开待处理",
            Modifier.size(15.dp).harborDisclosure(expanded), tint=c.onSurfaceVariant)
    } else if (hasSnapshot) {
        Icon(painterResource(R.drawable.harbor_done),null,Modifier.size(21.dp),tint=c.primary)
    }
}

@Composable
internal fun HarborFilters(selected: String, select: (String)->Unit) {
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().selectableGroup()) {
        listOf("全部","邮件","自动任务","通知").forEach { label ->
            val active = label == selected
            Column(Modifier.weight(if(label=="自动任务") 1.45f else 1f)
                .selectable(active,role=Role.Tab,onClick={ select(label) }).heightIn(min=48.dp),
                horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                Text(label, style=MaterialTheme.typography.titleSmall,
                    color=if(active) c.primary else c.onSurfaceVariant,
                    fontWeight=if(active) FontWeight.Bold else FontWeight.Medium)
                Spacer(Modifier.height(6.dp))
                HarborSelectionMark(active,22.dp)
            }
        }
    }
}

@Composable
internal fun RowScope.HarborMessage(kind: FeedKind, source: String, title: String, subtitle: String, time: String,
                           unread: Boolean, failed: Boolean, expanded: Boolean) {
    val c=MaterialTheme.colorScheme
    val art = when(kind) {
        FeedKind.MAIL -> R.drawable.harbor_mail
        FeedKind.NOTICE -> if (source.equals("MyAgent",true)) R.drawable.harbor_nav_agent else R.drawable.harbor_bell
        FeedKind.STEPS -> R.drawable.harbor_steps
        FeedKind.CHECKINS, FeedKind.TASK -> R.drawable.harbor_tasks
    }
    val accent = if(failed)c.error else c.primary
    Box(Modifier.size(34.dp), contentAlignment=Alignment.Center) {
        Image(painterResource(art), null, Modifier.size(32.dp))
        if(unread) Box(Modifier.align(Alignment.TopEnd).size(9.dp).background(c.surface,CircleShape).padding(1.dp)
            .background(accent, CircleShape))
    }
    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            Text(source,Modifier.weight(1f),style=MaterialTheme.typography.labelMedium,
                color=if(unread || failed)accent else c.onSurfaceVariant, maxLines=1,overflow=TextOverflow.Ellipsis)
            Text(time,style=MaterialTheme.typography.labelSmall,color=c.onSurfaceVariant)
        }
        Text(title,style=MaterialTheme.typography.bodyLarge,maxLines=2,overflow=TextOverflow.Ellipsis,
            fontWeight=if(unread) FontWeight.SemiBold else FontWeight.Normal)
        if(subtitle.isNotBlank() && subtitle!=title) Text(subtitle,style=MaterialTheme.typography.bodySmall,
            color=c.onSurfaceVariant,maxLines=2,overflow=TextOverflow.Ellipsis)
        if(kind==FeedKind.CHECKINS) Text(if(expanded)"收起" else "展开",style=MaterialTheme.typography.labelSmall,color=c.primary)
    }
}
