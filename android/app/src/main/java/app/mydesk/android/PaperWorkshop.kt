package app.mydesk.android

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*

internal fun paperStationArt(place:String)=when(place) {
    "技术中心" -> R.drawable.paper_df_tech
    "工作台" -> R.drawable.paper_df_bench
    "制药台" -> R.drawable.paper_df_med
    "防具台" -> R.drawable.paper_df_armor
    else -> R.drawable.paper_delta
}

@Composable
internal fun PaperWorkshop(board:DeltaBoard,busy:Boolean,refresh:()->Unit,
                           select:(String)->Unit,copy:(String,String)->Unit) {
    val stock=paperStock()
    val scale=LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxSize().background(stock.desk)) {
        val stack=scale>1.22f || maxWidth<328.dp
        Column(Modifier.fillMaxSize().testTag("paper-workshop").verticalScroll(rememberScrollState())
            .padding(horizontal=14.dp).padding(top=4.dp,bottom=20.dp),
            verticalArrangement=Arrangement.spacedBy(11.dp)) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(stock.page)) {
                PaperFrontispiece(R.drawable.paper_delta_dawn,R.drawable.paper_delta_night,"paper-press",wide=stack) {
                    Column(Modifier.align(Alignment.CenterStart).fillMaxWidth(if(stack).83f else .65f)
                        .padding(start=15.dp,top=11.dp,bottom=11.dp),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                        Text("总利润",style=MaterialTheme.typography.titleSmall)
                        if(board.items.isEmpty()) Text("暂无行情",style=MaterialTheme.typography.titleLarge)
                        else {
                            val loss=if(stock.night)Color(0xFFFFBCB4) else Color(0xFF882027)
                            Profit(board.total,if(board.total<0)loss else stock.ink,31.sp)
                            Text("哈夫币",style=MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(start=15.dp,end=3.dp),verticalAlignment=Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {DeltaStamp(board.time,board.stale)}
                    IconButton(refresh,enabled=!busy,modifier=Modifier.semantics {contentDescription="刷新行情与密码"}) {
                        if(busy) CircularProgressIndicator(Modifier.size(19.dp),strokeWidth=2.dp)
                        else Icon(painterResource(R.drawable.paper_refresh),null,Modifier.size(20.dp),tint=stock.blue)
                    }
                }
            }
            if(board.items.isNotEmpty()) {
                PaperSectionTitle("制造推荐","单批利润",Modifier.padding(top=2.dp))
                // One specimen case, four individually selectable compartments.
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(stock.page)) {
                    board.items.chunked(if(stack)1 else 2).forEachIndexed {i,pair->
                        if(i>0) HorizontalDivider(color=stock.rule)
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max)) {
                            pair.forEachIndexed {j,item->
                                if(j>0) VerticalDivider(color=stock.rule)
                                PaperStation(item,stack,Modifier.weight(1f).fillMaxHeight()) {select(item.place)}
                            }
                        }
                    }
                }
            }
            Column(Modifier.fillMaxWidth().clip(paperTab).background(stock.page).padding(12.dp),
                verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(7.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    Image(painterResource(R.drawable.paper_password),null,Modifier.size(25.dp))
                    Text("每日密码",Modifier.semantics {heading()},style=MaterialTheme.typography.titleSmall,color=stock.ink)
                }
                DeltaStamp(board.codeTime,board.oldCodes)
                val cols=when {scale>1.7f->1;stack->2;else->3}
                for(row in board.codes.chunked(cols)) {
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                        for((name,code) in row) {
                            Column(Modifier.weight(1f).clip(RoundedCornerShape(4.dp)).background(stock.desk)
                                .clickable(enabled=!board.oldCodes,onClickLabel="复制$name 密码"){copy(name,code)}
                                .heightIn(min=57.dp).padding(horizontal=3.dp,vertical=5.dp),
                                horizontalAlignment=Alignment.CenterHorizontally,
                                verticalArrangement=Arrangement.spacedBy(3.dp,Alignment.CenterVertically)) {
                                Text(name,color=stock.muted,style=MaterialTheme.typography.labelMedium)
                                Text(code,color=if(board.oldCodes)stock.muted else stock.blue,
                                    style=MaterialTheme.typography.titleMedium.copy(fontFeatureSettings="tnum",letterSpacing=1.sp))
                            }
                        }
                        repeat(cols-row.size) {Spacer(Modifier.weight(1f))}
                    }
                }
            }
            Text("来源 g.aitags.cn · 制造推荐榜 · 北京时间",
                style=MaterialTheme.typography.labelSmall,color=stock.muted)
        }
    }
}

@Composable private fun Profit(amount:Long,color:Color,size:TextUnit) {
    BasicText(coins(amount),style=MaterialTheme.typography.titleLarge.copy(color=color,fontWeight=FontWeight.Bold,
        fontSize=size,lineHeight=1.2.em,fontFeatureSettings="tnum"),
        maxLines=1,autoSize=TextAutoSize.StepBased(minFontSize=11.sp,maxFontSize=size))
}

@Composable
private fun PaperStation(item:DeltaItem,stack:Boolean,modifier:Modifier,open:()->Unit) {
    val stock=paperStock()
    val slot=modifier.testTag("paper-station-"+item.place)
        .clickable(role=Role.Button,onClickLabel="查看详情与等级",onClick=open).padding(horizontal=12.dp,vertical=11.dp)
    val mark:@Composable ()->Unit = {
        Image(painterResource(paperStationArt(item.place)),null,Modifier.size(if(stack)52.dp else 34.dp))
    }
    val station:@Composable ()->Unit = {
        Column(Modifier.fillMaxWidth()) {
            Text(item.place,color=stock.muted,style=MaterialTheme.typography.labelMedium)
            Text("${item.level}级",color=stock.muted,style=MaterialTheme.typography.labelSmall)
        }
    }
    val product:@Composable ()->Unit = {
        Text(item.name,color=stock.ink,fontWeight=FontWeight.SemiBold,style=MaterialTheme.typography.bodyLarge)
    }
    val profit:@Composable ()->Unit = {Profit(item.total,if(item.total<0)stock.warning else stock.blue,21.sp)}
    if(stack) Row(slot,verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(14.dp)) {
        mark()
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            station()
            product()
            profit()
        }
    } else Column(slot,verticalArrangement=Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(9.dp)) {
            mark()
            Box(Modifier.weight(1f)){station()}
        }
        product()
        Spacer(Modifier.weight(1f))
        profit()
    }
}
