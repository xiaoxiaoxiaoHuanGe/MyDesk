package app.mydesk.android

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonObject

@Composable
internal fun PaperAttentionPanel(hasItems:Boolean,modifier:Modifier,content:@Composable ColumnScope.()->Unit) {
    val stock=paperStock()
    Surface(modifier,shape=RoundedCornerShape(6.dp),color=if(hasItems)stock.slip else stock.page,
        contentColor=stock.ink) {
        Column(Modifier.fillMaxWidth().drawBehind {
            drawRect(if(hasItems)stock.accent else stock.rule, size=Size(3.dp.toPx(),size.height))
        }.padding(horizontal=13.dp,vertical=7.dp),content=content)
    }
}

@Composable
internal fun RowScope.PaperAttentionHeading(items:List<JsonObject>,summary:String,expanded:Boolean,synced:Boolean) {
    val stock=paperStock()
    val first=items.firstOrNull()
    val title=first?.text("title","").orEmpty()
    val angle by animateFloatAsState(if(expanded)90f else 0f,tween(165),label="paperDisclosure")
    Image(painterResource(R.drawable.paper_attention),null,Modifier.size(31.dp))
    Column(Modifier.weight(1f).heightIn(min=48.dp),verticalArrangement=Arrangement.spacedBy(2.dp,Alignment.CenterVertically)) {
        Text("待处理事项",color=if(first==null)stock.ink else stock.accent,
            style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
        if(!expanded && title.isNotBlank()) {
            Text(preview(title),color=stock.ink,style=MaterialTheme.typography.bodyMedium,
                maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        Text(summary,color=stock.muted,style=MaterialTheme.typography.bodySmall)
    }
    if(first!=null) {
        Icon(painterResource(R.drawable.paper_chevron),if(expanded)"收起待处理" else "展开待处理",
            Modifier.size(16.dp).graphicsLayer {rotationZ=angle},tint=stock.accent)
    } else if(synced) Icon(painterResource(R.drawable.paper_done),null,Modifier.size(19.dp),tint=stock.blue)
}

@Composable
internal fun PaperFilters(selected:String,select:(String)->Unit) {
    val stock=paperStock()
    val taskWeight=if(LocalDensity.current.fontScale>1.25f) 1.9f else 1.56f
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().selectableGroup().height(IntrinsicSize.Max),
            verticalAlignment=Alignment.Bottom) {
            listOf("全部","邮件","自动任务","通知").forEach {label->
                val active=label==selected
                val fraction by animateFloatAsState(if(active)1f else 0f,tween(170),label="paperFilter")
                Box(Modifier.weight(if(label=="自动任务")taskWeight else 1f)
                    .heightIn(min=48.dp).fillMaxHeight().selectable(active,role=Role.Tab,onClick={select(label)}),
                    contentAlignment=Alignment.Center) {
                    Spacer(Modifier.matchParentSize().padding(start=2.dp,end=2.dp,top=5.dp)
                        .graphicsLayer { alpha=fraction; translationY=(1f-fraction)*3.dp.toPx() }
                        .background(stock.page,CutCornerShape(topEnd=8.dp)))
                    PaperIndexLabel(label,active,Modifier.padding(top=13.dp,bottom=7.dp)
                        .graphicsLayer {translationY=-fraction*2.dp.toPx()},filter=true)
                    Spacer(Modifier.align(Alignment.BottomCenter).height(2.dp).fillMaxWidth(.70f)
                        .graphicsLayer {scaleX=fraction}.background(stock.accent))
                }
            }
        }
        HorizontalDivider(color=stock.rule)
    }
}

@Composable
internal fun RowScope.PaperMessage(kind:FeedKind,source:String,title:String,subtitle:String,time:String,
                                  unread:Boolean,failed:Boolean,expanded:Boolean) {
    val stock=paperStock()
    val badge=when(kind) {
        FeedKind.MAIL -> R.drawable.paper_mail
        FeedKind.NOTICE -> if(source.equals("MyAgent",true))stock.swallow else R.drawable.paper_bell
        FeedKind.STEPS -> R.drawable.paper_steps
        FeedKind.TASK,FeedKind.CHECKINS -> R.drawable.paper_tasks
    }
    val accent=if(failed)stock.warning else if(unread)stock.blue else stock.muted
    Box(Modifier.size(31.dp),contentAlignment=Alignment.Center) {
        Image(painterResource(badge), null,Modifier.size(if(badge==stock.swallow)31.dp else 28.dp))
        if(unread) Spacer(Modifier.size(8.dp).align(Alignment.TopEnd).background(stock.page,CircleShape)
            .padding(1.dp).background(stock.accent,CircleShape))
    }
    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
        if(LocalDensity.current.fontScale>1.35f) {
            Text(source,style=MaterialTheme.typography.labelMedium,color=accent,maxLines=2,overflow=TextOverflow.Ellipsis)
            Text(time,style=MaterialTheme.typography.labelSmall,color=stock.muted)
        } else Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            Text(source,Modifier.weight(1f),style=MaterialTheme.typography.labelMedium,color=accent,
                maxLines=1,overflow=TextOverflow.Ellipsis)
            Text(time,style=MaterialTheme.typography.labelSmall.copy(fontFeatureSettings="tnum"),color=stock.muted)
        }
        Text(title,style=MaterialTheme.typography.bodyLarge,color=stock.ink,
            fontWeight=if(unread)FontWeight.SemiBold else FontWeight.Normal,maxLines=2,overflow=TextOverflow.Ellipsis)
        if(subtitle.isNotBlank() && subtitle!=title) Text(subtitle,color=stock.muted,
            style=MaterialTheme.typography.bodySmall,maxLines=2,overflow=TextOverflow.Ellipsis)
        if(kind==FeedKind.CHECKINS) Text(if(expanded)"收起" else "展开",
            style=MaterialTheme.typography.labelSmall,color=stock.blue)
    }
}
