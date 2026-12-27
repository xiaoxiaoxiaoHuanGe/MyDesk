package app.mydesk.android

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@Composable
internal fun PaperToolsTitle(appearance:()->Unit,settings:()->Unit) {
    val stock=paperStock()
    Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically) {
        IconButton(appearance) { Image(painterResource(R.drawable.paper_palette),"外观主题",Modifier.size(31.dp)) }
        Text("工具",Modifier.weight(1f).semantics { heading() },style=MaterialTheme.typography.headlineSmall,
            textAlign=TextAlign.Center,color=stock.ink)
        IconButton(settings) {
            Image(painterResource(R.drawable.paper_settings),"设置",Modifier.size(31.dp))
        }
    }
}

@Composable
internal fun PaperFeaturedTools(steps:String,board:DeltaBoard,openSteps:()->Unit,openDelta:()->Unit) {
    val stock=paperStock()
    val delta=when {
        board.items.isEmpty() -> "暂无制造行情"
        else -> (if(board.stale) "旧数据 · " else "")+"总利润\n"+coins(board.total)+" 哈夫币"
    }
    Surface(Modifier.fillMaxWidth(),color=stock.page,shape=RoundedCornerShape(9.dp)) {
        BoxWithConstraints {
            val stack=maxWidth<306.dp || LocalDensity.current.fontScale>1.24f
            @Composable fun feature(step:Boolean, modifier: Modifier) {
                val name=if(step) "微信步数" else DeltaTitle
                val art=if(step) R.drawable.paper_steps else R.drawable.paper_delta
                val value=if(step)steps else delta
                val alert=!step && board.items.isNotEmpty() && (board.stale || board.total<0)
                val area=modifier.testTag(if(step)"paper-steps" else "paper-delta")
                    .clickable(role=Role.Button,onClick=if(step)openSteps else openDelta)
                    .padding(horizontal=9.dp,vertical=13.dp)
                val label: @Composable (Modifier)->Unit = { m->
                    Column(m,verticalArrangement=Arrangement.spacedBy(4.dp),
                        horizontalAlignment=if(stack) Alignment.Start else Alignment.CenterHorizontally) {
                        Text(name,color=stock.ink,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
                        Text(value,color=if(alert)stock.warning else stock.muted,
                            style=MaterialTheme.typography.bodySmall.copy(fontFeatureSettings="tnum"),
                            textAlign=if(stack)TextAlign.Start else TextAlign.Center)
                    }
                }
                if(stack) Row(area,verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                    Image(painterResource(art),null,Modifier.size(80.dp))
                    label(Modifier.weight(1f))
                } else Column(area,horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Image(painterResource(art),null,Modifier.size(99.dp))
                    label(Modifier.fillMaxWidth())
                }
            }
            if(stack) Column {
                feature(true, Modifier.fillMaxWidth())
                HorizontalDivider(Modifier.padding(horizontal=14.dp),color=stock.rule)
                feature(false, Modifier.fillMaxWidth())
            } else Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max)) {
                feature(true,Modifier.weight(1f).fillMaxHeight())
                // The spine belongs to the spread, not to either touch target.
                Box(Modifier.width(7.dp).fillMaxHeight().background(stock.desk),contentAlignment=Alignment.Center) {
                    VerticalDivider(color=stock.rule)
                    Column(verticalArrangement=Arrangement.spacedBy(66.dp)) {
                        repeat(2) {Box(Modifier.size(7.dp,2.dp).background(stock.accent))}
                    }
                }
                feature(false,Modifier.weight(1f).fillMaxHeight())
            }
        }
    }
}

@Composable
internal fun PaperToolsIndex(content:@Composable ColumnScope.()->Unit) {
    val stock=paperStock()
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(stock.page),content=content)
}

@Composable
internal fun PaperTool(art:Int,title:String,detail:String,warning:Boolean=false,
                       last:Boolean=false,open:()->Unit) {
    val stock=paperStock()
    Row(Modifier.fillMaxWidth().clickable(role=Role.Button,onClick=open).heightIn(min=65.dp)
        .padding(horizontal=13.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(11.dp)) {
        Image(painterResource(art),null,Modifier.size(36.dp))
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
            Text(title,color=stock.ink,style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
            Text(detail,color=if(warning)stock.warning else stock.muted,style=MaterialTheme.typography.bodySmall)
        }
        Icon(painterResource(R.drawable.paper_chevron),null,Modifier.size(14.dp),tint=stock.muted)
    }
    if(!last) HorizontalDivider(Modifier.padding(start=60.dp,end=14.dp),color=stock.rule)
}
