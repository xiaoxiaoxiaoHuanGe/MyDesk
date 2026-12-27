package app.mydesk.android

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun HarborAgentTitle(model: AssistantModel, enabled: Boolean, modifier: Modifier) {
    val c=MaterialTheme.colorScheme
    val provider=model.engine.text("provider","openai")
    val name=modelLabel(model.engine.text("model",if(provider=="deepseek")"DeepSeek" else "OpenAI"))
    val strength=effortName(model.engine.text("effort",""))
    val active=if(!model.history) listOf(name,strength).filter { it.isNotBlank() }.joinToString(" · ") else ""
    BoxWithConstraints(modifier.heightIn(min=44.dp),contentAlignment=Alignment.CenterStart) {
        val stacked=maxWidth<173.dp || LocalDensity.current.fontScale>1.08f || active.length>10
        val titleBlock: @Composable ()->Unit = {
            Text(if(model.history)"历史对话" else "MyAgent",Modifier.semantics { heading() },
                fontSize=19.sp,lineHeight=24.sp,fontWeight=FontWeight.SemiBold,maxLines=1,
                overflow=TextOverflow.Ellipsis,color=c.onBackground)
        }
        val picker: @Composable ()->Unit = {
            if (active.isNotBlank()) {
                Row(Modifier.clip(CircleShape).background(c.primaryContainer)
                    .clickable(enabled=enabled){model.enginePanel=true}.padding(horizontal=9.dp,vertical=5.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                    Text(active,Modifier.weight(1f,fill=false),color=c.onPrimaryContainer,
                        style=MaterialTheme.typography.labelMedium,maxLines=1,overflow=TextOverflow.Ellipsis)
                    Icon(painterResource(R.drawable.harbor_chevron),"切换本次对话模型",
                        Modifier.size(12.dp).rotate(90f),tint=c.onPrimaryContainer)
                }
            }
        }
        if (stacked) Column(verticalArrangement=Arrangement.spacedBy(3.dp)) {titleBlock();picker()}
        else Row(horizontalArrangement=Arrangement.spacedBy(7.dp),verticalAlignment=Alignment.CenterVertically) {
            titleBlock()
            picker()
        }
    }
}

@Composable
internal fun HarborAgentWelcome(modifier: Modifier) {
    val c=MaterialTheme.colorScheme
    val night=c.background.luminance()<.3f
    Column(modifier.fillMaxWidth().testTag("harbor-agent-welcome").padding(vertical=12.dp),
        horizontalAlignment=Alignment.CenterHorizontally,
        verticalArrangement=Arrangement.spacedBy(17.dp,Alignment.CenterVertically)) {
        Image(painterResource(if(night) R.drawable.harbor_agent_night else R.drawable.harbor_agent_dawn),
            null,Modifier.size(115.dp))
        Text("今天想做什么？",style=MaterialTheme.typography.titleMedium,
            fontWeight=FontWeight.SemiBold,color=c.onBackground)
    }
}

@Composable
internal fun HarborPrompts(examples: List<Pair<String,String>>, select: (String)->Unit) {
    val art=listOf(R.drawable.harbor_steps,R.drawable.harbor_nav_reminder,
        R.drawable.harbor_mail,R.drawable.harbor_tasks)
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(7.dp)) {
        examples.forEachIndexed { index,(label,example) ->
            Surface(onClick={select(example)},modifier=Modifier.weight(1f),
                color=MaterialTheme.colorScheme.surface,shape=RoundedCornerShape(15.dp)) {
                Row(Modifier.heightIn(min=44.dp),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(5.dp,Alignment.CenterHorizontally)) {
                    if (LocalDensity.current.fontScale<=1.18f)
                        Image(painterResource(art[index]), null,Modifier.size(21.dp))
                    Text(label,style=MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
internal fun HarborReply(line: AssistantLine, model: AssistantModel, pending: Boolean, recording: Boolean,
                         onOperation: (String)->Unit) {
    val c=MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().testTag("harbor-reply"), color=c.surface,shape=RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(horizontal=14.dp,vertical=11.dp),
            verticalArrangement=Arrangement.spacedBy(9.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                Image(painterResource(R.drawable.harbor_nav_agent),null,Modifier.size(25.dp))
                Text("MyAgent",style=MaterialTheme.typography.labelLarge, color=c.primary)
            }
            RunTimeline(line,pending)
            if(line.text.isNotBlank()) SelectionContainer {
                Text(line.text,style=MaterialTheme.typography.bodyLarge,color=c.onSurface)
            }
            line.images.forEach { id-> androidx.compose.runtime.key(id) { AgentPicture(id,model) } }
            if(!pending) {
                HorizontalDivider(color=c.outlineVariant.copy(alpha=.65f))
                AssistantReceipt(line,!recording,onOperation)
            }
        }
    }
}

@Composable
internal fun HarborReceiptActions(summary: String, hasDetails: Boolean, expanded: Boolean,
                                 toggle: ()->Unit, copied: Boolean, copy: ()->Unit, usage: (() -> Unit)?) {
    val c=MaterialTheme.colorScheme
    val info: @Composable (Modifier)->Unit = {modifier->
        if(summary.isNotBlank()) Text(summary, modifier.then(
            if(usage==null)Modifier else Modifier.clickable(onClickLabel="查看用量",onClick=usage)
        ).padding(vertical=5.dp),style=MaterialTheme.typography.labelSmall,color=c.onSurfaceVariant)
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val split = (maxWidth.value-150f) < summary.length*6.3f*LocalDensity.current.fontScale
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                if(hasDetails) {
                    Row(Modifier.clip(RoundedCornerShape(12.dp)).background(c.primaryContainer)
                        .clickable(onClick=toggle).padding(horizontal=8.dp,vertical=8.dp),
                        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                        Icon(painterResource(R.drawable.harbor_layers),null,Modifier.size(15.dp),tint=c.onPrimaryContainer)
                        Text("执行记录",style=MaterialTheme.typography.labelMedium,color=c.onPrimaryContainer)
                        Icon(painterResource(R.drawable.harbor_chevron),if(expanded)"收起" else "展开",
                            Modifier.size(12.dp).rotate(if(expanded)-90f else 90f), tint=c.onPrimaryContainer)
                    }
                }
                if (!split && summary.isNotBlank()) info(Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
                IconButton(onClick=copy,modifier=Modifier.size(40.dp)) {
                    Icon(painterResource(if(copied)R.drawable.harbor_done else R.drawable.harbor_copy),
                        if(copied)"已复制" else "复制正文",Modifier.size(19.dp),tint=if(copied)c.primary else c.onSurfaceVariant)
                }
            }
            if(split) info(Modifier.fillMaxWidth())
        }
    }
}
