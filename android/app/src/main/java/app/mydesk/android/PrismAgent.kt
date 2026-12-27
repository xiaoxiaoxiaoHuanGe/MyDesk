package app.mydesk.android

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.ui.draw.paint
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/** Keep one already started turn current while the foreground navigation shows it. */
@Composable internal fun PrismObservation(model:AssistantModel) {
    val lifecycle=LocalLifecycleOwner.current.lifecycle
    val phase=model.prismPhase
    if(phase.transient) LaunchedEffect(model,phase) {
        kotlinx.coroutines.delay(1250)
        model.dismissFeedback(phase)
    }
    DisposableEffect(model,lifecycle) {
        val observer=LifecycleEventObserver {_,event->
            if(event==Lifecycle.Event.ON_START) model.observeTurn(true)
            if(event==Lifecycle.Event.ON_STOP) model.observeTurn(false)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer);model.observeTurn(false) }
    }
}

@Composable internal fun Modifier.prismControlSurface():Modifier {
    if(!isPrism())return this
    val c=MaterialTheme.colorScheme
    return clip(deskPanelShape()).background(c.surface).border(deskPanelBorder(),deskPanelShape())
        .padding(horizontal=9.dp,vertical=7.dp)
}

@Composable internal fun Modifier.prismChatBackground(panel:Boolean):Modifier {
    if(!isPrism() || panel)return this
    return paint(painterResource(PrismArt.CHAT.resource(prismDark())),sizeToIntrinsics=false,
        contentScale=ContentScale.FillBounds,alignment=Alignment.BottomEnd,alpha=.82f)
}

@Composable internal fun PrismAgentTitle(model:AssistantModel,enabled:Boolean,modifier:Modifier) {
    val c=MaterialTheme.colorScheme
    val provider=model.engine.text("provider","openai")
    val name=modelLabel(model.engine.text("model",if(provider=="deepseek")"DeepSeek" else "OpenAI"))
    val label=listOf(name,effortName(model.engine.text("effort",""))).filter(String::isNotBlank).joinToString(" · ")
    BoxWithConstraints(modifier.heightIn(min=44.dp),contentAlignment=Alignment.CenterStart) {
        val title:@Composable ()->Unit={
            Text(if(model.history)"历史对话" else "MyAgent",Modifier.semantics{heading()},
                fontSize=19.sp,lineHeight=24.sp,fontWeight=FontWeight.SemiBold)
        }
        val picker:@Composable ()->Unit={
            if(!model.history) Surface(onClick={model.enginePanel=true},enabled=enabled,shape=deskActionShape(),
                color=c.primaryContainer,contentColor=c.onPrimaryContainer) {
                Row(Modifier.padding(start=9.dp,end=5.dp,top=6.dp,bottom=6.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text(label,Modifier.weight(1f,fill=false),style=MaterialTheme.typography.labelMedium,
                        maxLines=1,overflow=TextOverflow.Ellipsis)
                    Icon(Icons.Default.ArrowDropDown,"切换本次对话模型",Modifier.size(17.dp))
                }
            }
        }
        if(maxWidth<174.dp || LocalDensity.current.fontScale>1.1f || label.length>11)
            Column(verticalArrangement=Arrangement.spacedBy(4.dp)){title();picker()}
        else Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)){title();picker()}
    }
}

@Composable internal fun PrismWelcome(modifier:Modifier,model:AssistantModel,recording:Boolean) {
    val phase=if(recording)PrismPhase.Listening else model.prismPhase
    Column(modifier.fillMaxWidth().testTag("prism-welcome"),horizontalAlignment=Alignment.CenterHorizontally,
        verticalArrangement=Arrangement.spacedBy(12.dp,Alignment.CenterVertically)) {
        PrismCore(phase,144.dp){model.voicePeak}
        Text(if(recording)"正在聆听" else "有什么需要我做的？",style=MaterialTheme.typography.titleMedium,
            textAlign=TextAlign.Center,color=MaterialTheme.colorScheme.onBackground)
    }
}

@Composable internal fun PrismPrompts(items:List<Pair<String,String>>,select:(String)->Unit) {
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(7.dp)) {
        items.forEach { (title,sample)->
            Surface(onClick={select(sample)},modifier=Modifier.weight(1f),
                shape=deskActionShape(),border=deskPanelBorder(),color=deskPanelColor()) {
                Box(Modifier.heightIn(min=44.dp).padding(vertical=5.dp),contentAlignment=Alignment.Center) {
                    Text(title,style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable internal fun PrismReply(line:AssistantLine,model:AssistantModel,pending:Boolean,latest:Boolean,
    recording:Boolean,onOperation:(String)->Unit) {
    val c=MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().testTag("prism-reply"),shape=RoundedCornerShape(5.dp,17.dp,17.dp,17.dp),
        color=c.surface,border=deskPanelBorder()) {
        Column(Modifier.padding(horizontal=14.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(9.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                val phase=if(latest)model.prismPhase else PrismPhase.Idle
                if(phase in setOf(PrismPhase.Complete,PrismPhase.Failed,PrismPhase.Interrupted,PrismPhase.Disconnected))
                    PrismCore(phase,24.dp)
                else PrismIcon(if(pending)PrismArt.ACTIVE else PrismArt.AGENT,24.dp)
                Text("MyAgent",style=MaterialTheme.typography.labelLarge,color=c.primary)
            }
            RunTimeline(line,pending)
            if(line.text.isNotBlank()) SelectionContainer {
                Text(line.text,style=MaterialTheme.typography.bodyLarge,color=c.onSurface)
            }
            line.images.forEach {id->key(id){AgentPicture(id,model)}}
            if(!pending) {
                HorizontalDivider(color=c.outlineVariant)
                AssistantReceipt(line,!recording,onOperation)
            }
        }
    }
}

@Composable internal fun PrismReceipt(summary:String,details:Boolean,expanded:Boolean,toggle:()->Unit,
    copied:Boolean,copy:()->Unit,usage:(()->Unit)?) {
    val c=MaterialTheme.colorScheme
    FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,
        itemVerticalAlignment=Alignment.CenterVertically) {
        if(details) TextButton(onClick=toggle,contentPadding=PaddingValues(horizontal=4.dp)) {
            Text("执行记录",style=MaterialTheme.typography.labelMedium)
            Icon(Icons.Default.ArrowDropDown,if(expanded)"收起" else "展开",Modifier.size(18.dp))
        }
        if(summary.isNotEmpty())Text(summary,Modifier.then(if(usage!=null)Modifier.clickable(
            onClickLabel="查看用量",onClick=usage) else Modifier).heightIn(min=40.dp).wrapContentHeight(),
            style=MaterialTheme.typography.labelSmall,color=c.onSurfaceVariant)
        IconButton(copy,Modifier.size(42.dp)) {
            Icon(painterResource(if(copied)R.drawable.paper_done else R.drawable.paper_copy),
                if(copied)"已复制" else "复制正文",Modifier.size(19.dp),tint=c.primary)
        }
    }
}
