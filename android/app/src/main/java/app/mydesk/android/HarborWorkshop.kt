package app.mydesk.android

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal fun stationArt(place: String) = when (place) {
    "技术中心" -> R.drawable.harbor_df_tech
    "工作台" -> R.drawable.harbor_df_bench
    "制药台" -> R.drawable.harbor_df_med
    "防具台" -> R.drawable.harbor_df_armor
    else -> R.drawable.harbor_delta
}

@Composable
internal fun HarborWorkshop(board: DeltaBoard, busy: Boolean, refresh: ()->Unit,
                            select: (String)->Unit, copy: (String,String)->Unit) {
    val c=MaterialTheme.colorScheme
    val large=LocalDensity.current.fontScale>1.22f
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=14.dp)
        .padding(top=4.dp,bottom=18.dp).testTag("harbor-workshop"),
        verticalArrangement=Arrangement.spacedBy(12.dp)) {
        WorkshopSummary(board,busy,large,refresh)
        if (board.items.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(horizontal=3.dp),verticalAlignment=Alignment.CenterVertically) {
                Text("制造推荐", Modifier.weight(1f).semantics {heading()},
                    style=MaterialTheme.typography.titleMedium)
                Text("单批利润",style=MaterialTheme.typography.labelMedium,color=c.onSurfaceVariant)
            }
            if (large) {
                board.items.forEach { station ->
                    WorkshopStation(station,true,Modifier.fillMaxWidth()) {select(station.place)}
                }
            } else {
                for (pair in board.items.chunked(2)) {
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max),
                        horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                        pair.forEach { station ->
                            WorkshopStation(station,false,Modifier.weight(1f).fillMaxHeight()) {select(station.place)}
                        }
                    }
                }
            }
        }
        Surface(shape=deskPanelShape(), color=c.surface) {
            Column(Modifier.fillMaxWidth().padding(14.dp),verticalArrangement=Arrangement.spacedBy(7.dp)) {
                Text("每日密码",Modifier.semantics {heading()},style=MaterialTheme.typography.titleMedium)
                DeltaStamp(board.codeTime,board.oldCodes)
                val columns=if(large) 2 else 3
                for (codes in board.codes.chunked(columns)) {
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        for ((name,code) in codes) {
                            Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                                .background(c.surfaceContainer).clickable(enabled=!board.oldCodes,
                                    onClickLabel="复制$name 密码"){copy(name,code)}
                                .heightIn(min=60.dp).padding(6.dp),
                                horizontalAlignment=Alignment.CenterHorizontally,
                                verticalArrangement=Arrangement.spacedBy(3.dp,Alignment.CenterVertically)) {
                                Text(name,style=MaterialTheme.typography.labelMedium,color=c.onSurfaceVariant)
                                Text(code,style=MaterialTheme.typography.titleMedium.copy(fontFeatureSettings="tnum"),
                                    letterSpacing=1.sp,color=if(board.oldCodes)c.onSurfaceVariant else c.primary)
                            }
                        }
                        repeat(columns-codes.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        Text("来源 g.aitags.cn · 制造推荐榜 · 北京时间",style=MaterialTheme.typography.labelSmall,color=c.onSurfaceVariant)
    }
}

@Composable
private fun WorkshopSummary(board: DeltaBoard, busy: Boolean, large: Boolean, refresh: ()->Unit) {
    val c=MaterialTheme.colorScheme
    val night=c.background.luminance()<.3f
    val ink=if(night) Color(0xFFF3FAFC) else Color(0xFF102E3A)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(21.dp)).background(c.surface)) {
        Box(Modifier.fillMaxWidth().heightIn(min=108.dp)) {
            Image(painterResource(if(night)R.drawable.harbor_delta_night else R.drawable.harbor_delta_dawn),
                null,Modifier.matchParentSize(),contentScale=ContentScale.Crop,alignment=BiasAlignment(1f,0f))
            if(large) {
                val tint=if(night) Color(0xFF031827) else Color(0xFFEAF3F6)
                Spacer(Modifier.matchParentSize().background(Brush.horizontalGradient(
                    0f to tint,.8f to tint.copy(alpha=.84f),1f to Color.Transparent)))
            }
            Column(Modifier.align(Alignment.CenterStart).fillMaxWidth(if(large).84f else .68f)
                .padding(start=16.dp,top=12.dp,bottom=12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                Text("总利润",style=MaterialTheme.typography.titleSmall,color=ink)
                if(board.items.isEmpty()) {
                    Text("暂无行情",style=MaterialTheme.typography.titleLarge,color=ink)
                } else {
                    val amount=coins(board.total)
                    Text(amount,style=MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings="tnum"),
                        fontSize=when { large -> 22.sp; amount.length>9 -> 24.sp; else -> 31.sp },
                        fontWeight=FontWeight.Bold,color=if(board.total<0)c.error else ink)
                    Text("哈夫币",style=MaterialTheme.typography.labelMedium,color=ink)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start=15.dp,end=3.dp),verticalAlignment=Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { DeltaStamp(board.time,board.stale) }
            IconButton(onClick=refresh,enabled=!busy) {
                if(busy) CircularProgressIndicator(Modifier.size(19.dp),strokeWidth=2.dp)
                else Icon(painterResource(R.drawable.harbor_refresh),"刷新行情与密码",Modifier.size(21.dp))
            }
        }
    }
}

@Composable
private fun WorkshopStation(item: DeltaItem, large: Boolean, modifier: Modifier, open: ()->Unit) {
    val c=MaterialTheme.colorScheme
    Surface(onClick=open,modifier=modifier.testTag("station-"+item.place),shape=deskPanelShape(),color=c.surface) {
        Column(Modifier.padding(13.dp),verticalArrangement=Arrangement.spacedBy(7.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                Image(painterResource(stationArt(item.place)),null,Modifier.size(if(large)46.dp else 34.dp))
                Column(Modifier.weight(1f)) {
                    Text(item.place,style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
                    Text("${item.level}级",style=MaterialTheme.typography.labelMedium,color=c.onSurfaceVariant)
                }
            }
            HorizontalDivider(color=c.outlineVariant.copy(alpha=.55f))
            Text(item.name,style=MaterialTheme.typography.bodyMedium,fontWeight=FontWeight.Medium)
            if(!large) Spacer(Modifier.weight(1f))
            Text(coins(item.total),fontSize=21.sp,style=MaterialTheme.typography.titleMedium.copy(fontFeatureSettings="tnum"),
                fontWeight=FontWeight.SemiBold,color=if(item.total<0)c.error else c.primary)
        }
    }
}
