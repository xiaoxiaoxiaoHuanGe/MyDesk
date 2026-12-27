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
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign

@Composable internal fun PrismHeader(title:String,quote:String,credit:String,next:(()->Unit)?,busy:Boolean,
    notify:(()->Unit)?,unread:Boolean,footer:(@Composable ()->Unit)?) {
    val c=MaterialTheme.colorScheme
    val dark=prismDark()
    DeskThemePanel(contentPadding=PaddingValues(0.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min=124.dp)) {
            val large=LocalDensity.current.fontScale>1.18f || maxWidth<312.dp
            Image(painterResource(PrismArt.BANNER.resource(dark)),null,Modifier.matchParentSize()
                .testTag(if(dark)"prism-night" else "prism-day"),alignment=Alignment.CenterEnd,
                contentScale=ContentScale.FillWidth)
            if(large) Spacer(Modifier.matchParentSize().background(Brush.horizontalGradient(
                0f to c.surface,.7f to c.surface.copy(alpha=.88f),1f to Color.Transparent)))
            var clipped by remember(quote) { mutableStateOf(false) }
            var longCredit by remember(credit) { mutableStateOf(false) }
            Column(Modifier.fillMaxWidth(if(large).81f else .58f).padding(start=15.dp,top=12.dp,bottom=10.dp)) {
                Text(title,Modifier.semantics{heading()},fontSize=24.sp,lineHeight=30.sp,
                    letterSpacing=(-.65).sp,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
                val tap=if(next==null) Modifier else Modifier.clickable(enabled=!busy,onClickLabel="换一句诗词",role=Role.Button,onClick=next)
                Column(Modifier.fillMaxWidth().then(tap).heightIn(min=48.dp).padding(top=5.dp)) {
                    Text(quote,style=MaterialTheme.typography.bodyMedium,minLines=2,maxLines=2,
                        overflow=TextOverflow.Ellipsis,onTextLayout={clipped=it.hasVisualOverflow})
                    Text(credit,Modifier.padding(top=2.dp),style=MaterialTheme.typography.labelSmall,color=c.onSurfaceVariant,
                        maxLines=1,overflow=TextOverflow.Ellipsis,onTextLayout={longCredit=it.hasVisualOverflow})
                }
            }
            if(notify!=null) IconButton(notify,Modifier.align(Alignment.TopEnd)) {
                Box(Modifier.size(32.dp).background(c.surface.copy(alpha=.94f),CircleShape),contentAlignment=Alignment.Center) {
                    PrismIcon(PrismArt.BELL,21.dp,"通知")
                    if(unread) Spacer(Modifier.align(Alignment.TopEnd).padding(2.dp).size(8.dp).background(c.error,CircleShape))
                }
            }
            if(clipped || longCredit)FullVerseButton(quote,credit,Modifier.align(Alignment.BottomEnd))
        }
        if(footer!=null) {HorizontalDivider(color=c.outlineVariant);footer()}
    }
}

@Composable internal fun PrismIp(state:LocalIpState,refresh:()->Unit,details:()->Unit) {
    val c=MaterialTheme.colorScheme
    val result=state.preferredExit
    Row(Modifier.fillMaxWidth().padding(start=14.dp,end=3.dp),verticalAlignment=Alignment.CenterVertically) {
        Row(Modifier.weight(1f).heightIn(min=48.dp).clickable(onClickLabel="查看出口详情",onClick=details),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(9.dp)) {
            Spacer(Modifier.size(7.dp).background(when{state.busy->c.outline;result==null->c.error;else->c.primary},CircleShape))
            if(result==null)Text(if(state.busy)"正在检测出口 IP…" else "出口 IP 暂不可用",style=MaterialTheme.typography.bodySmall)
            else FlowRow(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                Text(result.location.ifBlank {result.endpoint.label},style=MaterialTheme.typography.bodySmall)
                Text(result.ip,style=MaterialTheme.typography.bodySmall,color=c.onSurfaceVariant)
            }
        }
        IconButton(refresh,enabled=!state.busy) {
            if(state.busy)CircularProgressIndicator(Modifier.size(18.dp),strokeWidth=2.dp)
            else PrismIcon(PrismArt.REFRESH,18.dp,"重新检测出口 IP")
        }
    }
}

@Composable internal fun PrismTabs(selected:Int,onSelect:(Int)->Unit,modifier:Modifier,onAssistant:()->Unit,
                                  observer:AssistantModel?=null) {
    val c=MaterialTheme.colorScheme
    Surface(modifier.fillMaxWidth(),color=c.surface) {
        Column(Modifier.navigationBarsPadding()) {
            HorizontalDivider(color=c.outlineVariant)
            Row(Modifier.fillMaxWidth().selectableGroup().padding(horizontal=5.dp)) {
                @Composable fun RowScope.tab(page:Int?,label:String,art:PrismArt) {
                    val active=page==selected
                    val lift by animateFloatAsState(if(active)1f else 0f,tween(160),label="prism-selection")
                    val phase=if(page==null && observer!=null)observer.prismPhase else PrismPhase.Idle
                    Column(Modifier.weight(1f).selectable(active,role=if(page==null)Role.Button else Role.Tab) {
                        if(page==null)onAssistant() else onSelect(page)
                    }.padding(bottom=6.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                        Spacer(Modifier.width(27.dp).height(2.dp).graphicsLayer{scaleX=lift}.background(c.primary,CircleShape))
                        Box(Modifier.padding(vertical=5.dp).size(29.dp),contentAlignment=Alignment.Center) {
                            if (phase!=PrismPhase.Idle) PrismCore(phase,29.dp)
                            else PrismIcon(art,26.dp,modifier=Modifier.graphicsLayer {
                                alpha=.78f+.22f*lift
                                translationY=-lift*1.dp.toPx()
                            })
                        }
                        Text(label,color=if(active)c.primary else c.onSurfaceVariant,style=MaterialTheme.typography.labelMedium,
                            fontWeight=if(active)FontWeight.Bold else FontWeight.Medium,maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                }
                tab(DeskPage.WORKBENCH,"工作台",PrismArt.HOME)
                tab(DeskPage.REMINDERS,"提醒",PrismArt.REMINDER)
                tab(null,"MyAgent",PrismArt.AGENT)
                tab(DeskPage.TOOLS,"工具",PrismArt.TOOLS)
            }
        }
    }
}

@Composable internal fun RowScope.PrismAttention(count:Int,summary:String,expanded:Boolean) {
    val c=MaterialTheme.colorScheme
    PrismIcon(PrismArt.ATTENTION,22.dp)
    Column(Modifier.weight(1f)) {
        Text("待处理事项",style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
        if(!expanded || count==0) Text(summary,style=MaterialTheme.typography.bodySmall,color=c.onSurfaceVariant)
    }
    if(count>0) Text("$count 项",Modifier.background(c.primaryContainer,RoundedCornerShape(8.dp))
        .padding(horizontal=9.dp,vertical=4.dp).semantics{stateDescription=if(expanded)"收起待处理" else "展开待处理"},
        color=c.onPrimaryContainer,style=MaterialTheme.typography.labelMedium)
}

@Composable internal fun PrismFilters(selected:String,select:(String)->Unit) {
    val c=MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().selectableGroup(),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
        listOf("全部","邮件","自动任务","通知").forEach { label->
            val active=label==selected
            val fill by animateColorAsState(if(active)c.primaryContainer else Color.Transparent,tween(170),label="filter")
            Box(Modifier.weight(if(label=="自动任务")1.32f else 1f)
                .selectable(active,role=Role.Tab){select(label)}.heightIn(min=48.dp),contentAlignment=Alignment.Center) {
                Text(label,Modifier.fillMaxWidth().background(fill,RoundedCornerShape(10.dp)).padding(vertical=8.dp),
                    textAlign=TextAlign.Center,color=if(active)c.primary else c.onSurfaceVariant,
                    style=MaterialTheme.typography.labelLarge,fontWeight=if(active)FontWeight.Bold else FontWeight.Medium)
            }
        }
    }
}

@Composable internal fun RowScope.PrismMessage(kind:FeedKind,source:String,title:String,subtitle:String,time:String,
    unread:Boolean,failed:Boolean,expanded:Boolean) {
    val c=MaterialTheme.colorScheme
    val art=when(kind) {
        FeedKind.MAIL->PrismArt.MAIL
        FeedKind.NOTICE->if(source.equals("MyAgent",true))PrismArt.AGENT else PrismArt.BELL
        FeedKind.STEPS->PrismArt.STEPS
        FeedKind.TASK,FeedKind.CHECKINS->PrismArt.TASKS
    }
    val accent=if(failed)c.error else c.primary
    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(7.dp)) {
            PrismIcon(art,18.dp)
            Text(source,Modifier.weight(1f),style=MaterialTheme.typography.labelMedium,
                color=accent,maxLines=1,overflow=TextOverflow.Ellipsis)
            if(unread)Spacer(Modifier.size(6.dp).background(accent,CircleShape))
            Text(time,style=MaterialTheme.typography.labelSmall,color=c.onSurfaceVariant)
        }
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)) {
            Text(title,Modifier.weight(1f),style=MaterialTheme.typography.bodyLarge,maxLines=2,
                overflow=TextOverflow.Ellipsis,fontWeight=if(unread) FontWeight.SemiBold else FontWeight.Normal)
            if(kind==FeedKind.CHECKINS)Text(if(expanded)"收起" else "展开",style=MaterialTheme.typography.labelSmall,color=c.primary)
        }
        if(subtitle.isNotBlank() && subtitle!=title)Text(subtitle,style=MaterialTheme.typography.bodySmall,
            color=c.onSurfaceVariant,maxLines=2,overflow=TextOverflow.Ellipsis)
    }
}
