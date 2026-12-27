package app.mydesk.android

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*

@Composable
internal fun PaperAgentTitle(model:AssistantModel,enabled:Boolean,modifier:Modifier) {
    val stock=paperStock()
    val engine=model.engine
    val fallback=if(engine.text("provider")=="deepseek")"DeepSeek" else "OpenAI"
    val title=if(model.history)"历史对话" else "MyAgent"
    val hasPicker=!model.history
    val picked=listOf(modelLabel(engine.text("model",fallback)),effortName(engine.text("effort","")))
        .filter {it.isNotBlank()}.joinToString(" · ")
    val action=if(hasPicker)Modifier.clickable(enabled=enabled,role=Role.Button,
        onClickLabel="切换本次对话模型"){model.enginePanel=true} else Modifier
    BoxWithConstraints(modifier.heightIn(min=46.dp).then(action),contentAlignment=Alignment.CenterStart) {
        val stacked=maxWidth<174.dp || LocalDensity.current.fontScale>1.1f || picked.length>10
        val name:@Composable ()->Unit = {
            BasicText(title,Modifier.semantics {heading()},maxLines=1,
                style=MaterialTheme.typography.titleLarge.copy(color=stock.ink,
                    fontWeight=FontWeight.Bold,fontFamily=FontFamily.Serif),
                autoSize=TextAutoSize.StepBased(10.sp,21.sp))
        }
        val picker:@Composable ()->Unit = {
            if(hasPicker) Row(Modifier.clip(paperTab).background(stock.slip).padding(horizontal=7.dp,vertical=4.dp),
                horizontalArrangement=Arrangement.spacedBy(4.dp),verticalAlignment=Alignment.CenterVertically) {
                Text(picked,Modifier.weight(1f,fill=false),maxLines=1,overflow=TextOverflow.Ellipsis,
                    style=MaterialTheme.typography.labelMedium,color=stock.accent)
                Icon(painterResource(R.drawable.paper_chevron),"切换本次对话模型",
                    Modifier.size(13.dp).rotate(90f),tint=stock.accent)
            }
        }
        if(stacked) Column(verticalArrangement=Arrangement.spacedBy(3.dp)) {name();picker()}
        else Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)) {
            name()
            picker()
        }
    }
}

@Composable
internal fun PaperAgentWelcome(modifier:Modifier) {
    val stock=paperStock()
    BoxWithConstraints(modifier.fillMaxWidth(),contentAlignment=Alignment.Center) {
        // When the keyboard leaves little height the composer takes precedence.
        val picture=if(maxHeight==Dp.Infinity)158.dp else (maxHeight-54.dp).coerceIn(0.dp,158.dp)
        Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(13.dp)) {
            if(picture>=45.dp) Image(painterResource(if(stock.night)R.drawable.paper_agent_night else R.drawable.paper_agent_dawn),
                null,Modifier.size(picture).testTag(if(stock.night)"paper-agent-night" else "paper-agent-dawn"))
            Text("今天想做什么？",style=MaterialTheme.typography.titleMedium,fontFamily=FontFamily.Serif,
                fontWeight=FontWeight.Bold,color=stock.ink)
        }
    }
}

@Composable
internal fun PaperPrompts(examples:List<Pair<String,String>>,select:(String)->Unit) {
    val art=listOf(R.drawable.paper_steps,R.drawable.paper_nav_reminder,R.drawable.paper_mail,R.drawable.paper_tasks)
    val stock=paperStock()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val icons=maxWidth>=303.dp && LocalDensity.current.fontScale<=1.15f
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            examples.forEachIndexed {index,(label,example)->
                Row(Modifier.weight(1f).clip(paperTab).background(stock.page).clickable(role=Role.Button){select(example)}
                    .heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(5.dp,Alignment.CenterHorizontally)) {
                    if(icons) Image(painterResource(art[index]),null,Modifier.size(23.dp))
                    PaperIndexLabel(label,false)
                }
            }
        }
    }
}

@Composable
internal fun PaperReply(line:AssistantLine,model:AssistantModel,pending:Boolean,recording:Boolean,
                        onOperation:(String)->Unit) {
    val stock=paperStock()
    Surface(Modifier.fillMaxWidth().testTag("paper-reply"),shape=RoundedCornerShape(9.dp),
        color=stock.page,contentColor=stock.ink) {
        Column(Modifier.padding(start=13.dp,end=13.dp,top=10.dp,bottom=6.dp),
            verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                Image(painterResource(stock.swallow),null,Modifier.size(30.dp))
                Text("MyAgent",style=MaterialTheme.typography.labelLarge,color=stock.blue)
            }
            RunTimeline(line,pending)
            if(line.text.isNotBlank()) SelectionContainer {
                Text(line.text,style=MaterialTheme.typography.bodyLarge,color=stock.ink)
            }
            // Keep images out of the disclosure animation so opening a receipt never reloads a picture.
            line.images.forEach {id->key(id){AgentPicture(id,model)}}
            if(!pending) {
                HorizontalDivider(color=stock.rule)
                AssistantReceipt(line,!recording,onOperation)
            }
        }
    }
}

@Composable internal fun Modifier.paperResize():Modifier =
    if(isHarbor())harborResize() else animateContentSize(tween(175))

@Composable
internal fun PaperReceiptActions(summary:String,hasDetails:Boolean,expanded:Boolean,toggle:()->Unit,
                                 copied:Boolean,copy:()->Unit,usage:(()->Unit)?) {
    val stock=paperStock()
    val angle by animateFloatAsState(if(expanded)-90f else 90f,tween(170),label="receiptFold")
    val details:@Composable (Modifier)->Unit = {modifier->
        if(summary.isNotEmpty()) Text(summary,modifier.then(
            if(usage==null) Modifier else Modifier.clickable(onClickLabel="查看用量",onClick=usage))
            .heightIn(min=34.dp).wrapContentHeight(),style=MaterialTheme.typography.labelSmall.copy(
                fontFeatureSettings="tnum"),color=stock.muted)
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scale=LocalDensity.current.fontScale
        val stacked=summary.isNotEmpty() && (maxWidth.value < 146f*scale + summary.length*6f*scale)
        Column {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                if(hasDetails) Box(Modifier.heightIn(min=44.dp).clickable(role=Role.Button,onClick=toggle),
                    contentAlignment=Alignment.CenterStart) {
                    Row(Modifier.background(stock.slip,paperTab).padding(horizontal=8.dp,vertical=7.dp),
                        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                        Icon(painterResource(R.drawable.paper_layers),null,Modifier.size(16.dp),tint=stock.accent)
                        Text("执行记录",style=MaterialTheme.typography.labelMedium,color=stock.accent)
                        Icon(painterResource(R.drawable.paper_chevron),if(expanded)"收起" else "展开",
                            Modifier.size(13.dp).rotate(angle),tint=stock.accent)
                    }
                }
                if(!stacked && summary.isNotEmpty()) details(Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
                IconButton(copy,Modifier.size(44.dp)) {
                    Icon(painterResource(if(copied)R.drawable.paper_done else R.drawable.paper_copy),
                        if(copied)"已复制" else "复制正文",Modifier.size(20.dp),tint=if(copied)stock.blue else stock.muted)
                }
            }
            if(stacked) details(Modifier.fillMaxWidth())
        }
    }
}

@Composable internal fun PaperTaskMark(review:Boolean) {
    val stock=paperStock()
    if(review) Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(9.dp)) {
        Image(painterResource(R.drawable.paper_agent_review),null,Modifier.size(37.dp).testTag("paper-review"))
        Text("等待批准",style=MaterialTheme.typography.titleSmall,color=stock.accent)
    } else {
        // Only a live run creates this animation. The resting swallow and launcher stay still.
        val active=rememberInfiniteTransition(label="flight")
        val lift by active.animateFloat(0f,1f,infiniteRepeatable(tween(920),RepeatMode.Reverse),label="flightLift")
        Image(painterResource(R.drawable.paper_agent_busy),"任务进行中",
            Modifier.size(36.dp).testTag("paper-flight").graphicsLayer {
                translationY=(.5f-lift)*3.dp.toPx()
                rotationZ=2f-4f*lift
            })
    }
}
