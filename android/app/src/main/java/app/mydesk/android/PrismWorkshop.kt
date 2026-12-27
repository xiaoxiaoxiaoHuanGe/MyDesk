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

internal fun prismStation(place:String) = when(place) {
    "技术中心"->PrismArt.TECH
    "工作台"->PrismArt.BENCH
    "制药台"->PrismArt.MED
    "防具台"->PrismArt.ARMOR
    else->PrismArt.WORKSHOP
}

@Composable internal fun PrismWorkshop(board:DeltaBoard,busy:Boolean,refresh:()->Unit,
    select:(String)->Unit,copy:(String,String)->Unit) {
    val c=MaterialTheme.colorScheme
    val digits=MaterialTheme.typography.titleMedium.copy(fontFeatureSettings="tnum")
    val large=LocalDensity.current.fontScale>1.2f
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).testTag("prism-workshop")
        .padding(start=15.dp,end=15.dp,top=5.dp,bottom=18.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        DeskThemePanel(contentPadding=PaddingValues(0.dp)) {
            Row(Modifier.fillMaxWidth().padding(start=15.dp,end=12.dp,top=10.dp,bottom=10.dp),
                verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                    Text("总利润",style=MaterialTheme.typography.titleSmall)
                    if(board.items.isEmpty())Text("暂无行情",style=digits)
                    else {
                        val amount=coins(board.total)
                        Text(amount,style=digits,fontSize=if(large || amount.length>9)22.sp else 31.sp,
                            lineHeight=35.sp,color=if(board.total<0)c.error else c.primary)
                        Text("哈夫币",style=MaterialTheme.typography.labelMedium,color=c.onSurfaceVariant)
                    }
                }
                PrismIcon(PrismArt.WORKSHOP,if(large)72.dp else 96.dp)
            }
            HorizontalDivider(color=c.outlineVariant)
            Row(Modifier.fillMaxWidth().padding(start=14.dp),verticalAlignment=Alignment.CenterVertically) {
                Box(Modifier.weight(1f)){ DeltaStamp(board.time,board.stale) }
                IconButton(refresh,enabled=!busy) {
                    if(busy)CircularProgressIndicator(Modifier.size(19.dp),strokeWidth=2.dp)
                    else PrismIcon(PrismArt.REFRESH,20.dp,"刷新行情与密码")
                }
            }
        }
        if(board.items.isNotEmpty()) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text("制造推荐",Modifier.weight(1f).semantics{heading()},style=MaterialTheme.typography.titleMedium)
                Text("单批利润",style=MaterialTheme.typography.labelMedium,color=c.onSurfaceVariant)
            }
            for(row in board.items.chunked(if(large)1 else 2)) {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    for(item in row) Surface(onClick={select(item.place)},
                        modifier=Modifier.weight(1f).fillMaxHeight().testTag("station-"+item.place),
                        color=c.surface,shape=deskPanelShape(),border=deskPanelBorder()) {
                        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(9.dp)) {
                                PrismIcon(prismStation(item.place),32.dp)
                                Column(Modifier.weight(1f)) {
                                    Text(item.place,style=MaterialTheme.typography.titleSmall)
                                    Text("${item.level}级",style=MaterialTheme.typography.labelMedium,color=c.onSurfaceVariant)
                                }
                            }
                            HorizontalDivider(color=c.outlineVariant)
                            Text(item.name,style=MaterialTheme.typography.bodyMedium)
                            Spacer(Modifier.weight(1f))
                            Text(coins(item.total),color=if(item.total<0)c.error else c.primary,style=digits)
                        }
                    }
                }
            }
        }
        DeskThemePanel {
            Text("每日密码",Modifier.semantics{heading()},style=MaterialTheme.typography.titleMedium)
            DeltaStamp(board.codeTime,board.oldCodes)
            val columns=if(large)2 else 3
            board.codes.chunked(columns).forEach {group->
                Row(Modifier.fillMaxWidth().padding(top=7.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    for((name,code) in group) Column(Modifier.weight(1f).clip(deskActionShape()).background(c.surfaceVariant)
                        .clickable(enabled=!board.oldCodes,onClickLabel="复制$name 密码"){copy(name,code)}
                        .heightIn(min=60.dp).padding(6.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                        Text(name,style=MaterialTheme.typography.labelMedium,color=c.onSurfaceVariant)
                        Text(code,style=digits,color=if(board.oldCodes)c.onSurfaceVariant else c.primary)
                    }
                    repeat(columns-group.size){Spacer(Modifier.weight(1f))}
                }
            }
        }
        Text("来源 g.aitags.cn · 制造推荐榜 · 北京时间",style=MaterialTheme.typography.labelSmall,color=c.onSurfaceVariant)
    }
}
