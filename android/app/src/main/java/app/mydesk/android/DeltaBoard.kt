package app.mydesk.android

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.serialization.json.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale

internal const val DeltaTitle="三角洲行动"
internal val stations=listOf("技术中心","工作台","制药台","防具台")
private val china=ZoneId.of("Asia/Shanghai")
private val clock=DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(china)
internal fun coins(n:Long)=String.format(Locale.US,"%,d",n)
internal data class DeltaItem(val place:String,val name:String,val level:Int,val total:Long,val hour:Long)
internal data class DeltaBoard(val items:List<DeltaItem>,val codes:List<Pair<String,String>>,
    val time:String,val codeTime:String,val stale:Boolean,val oldCodes:Boolean) {
    val total get()=items.sumOf {it.total}
    val caption get()=if(items.isEmpty()) "暂无制造行情" else (if(stale)"旧数据 · " else "")+"四台单批 "+coins(total)+" 哈夫币"
}

internal fun deltaBoard(snapshot:JsonObject?,now:Instant=Instant.now(),offline:Boolean=false):DeltaBoard {
    val data=snapshot?.obj("feeds")?.obj("delta")?.obj("data") ?: buildJsonObject {}
    val market=data.obj("market")
    val passwords=data.obj("passwords")
    fun stamp(row:JsonObject)=runCatching {Instant.parse(row.text("at"))}.getOrNull()
    val at=stamp(market)
    val day=stamp(passwords)
    val rows=data.rows("selected")
    val items=stations.mapNotNull { place ->
        val row=rows.singleOrNull {it.text("place")==place} ?: return@mapNotNull null
        DeltaItem(place,row.text("name"),row.text("level").toIntOrNull() ?: return@mapNotNull null,
            row.text("total").toLongOrNull() ?: return@mapNotNull null,row.text("hour").toLongOrNull() ?: return@mapNotNull null)
    }.takeIf {it.size==4}.orEmpty()
    return DeltaBoard(items,passwords.rows("rows").map {it.text("name") to it.text("code")},
        at?.let(clock::format).orEmpty(),day?.let(clock::format).orEmpty(),
        offline || market.text("stale")!="false" || at==null || now>at.plusSeconds(3600),
        offline || passwords.text("stale")!="false" || day?.atZone(china)?.toLocalDate()!=now.atZone(china).toLocalDate())
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun DeltaPage(snapshot:JsonObject,busy:Boolean,offline:Boolean=false,command:(String,JsonObject)->Unit) {
    var now by remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(Unit) {
        while(true) { delay(30000); now=Instant.now() }
    }
    val data=deltaBoard(snapshot,now,offline)
    var selected by remember { mutableStateOf("") }
    val palette=MaterialTheme.colorScheme
    val context=LocalContext.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement=Arrangement.spacedBy(12.dp)) {
        Surface(shape=deskPanelShape(),color=palette.tertiaryContainer,modifier=Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal=18.dp,vertical=14.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text("四台单批总利润",Modifier.weight(1f),style=MaterialTheme.typography.titleSmall)
                    IconButton({command("delta/refresh",buildJsonObject {})},enabled=!busy,modifier=Modifier.size(40.dp)) {
                        if(busy) CircularProgressIndicator(Modifier.size(18.dp),strokeWidth=2.dp)
                        else Icon(Icons.Default.Refresh,"刷新行情与密码")
                    }
                }
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text(if(data.items.isEmpty()) "暂无行情" else coins(data.total),fontSize=32.sp,fontWeight=FontWeight.SemiBold)
                    if(data.items.isNotEmpty())Text("哈夫币",style=MaterialTheme.typography.labelMedium)
                }
                DeltaStamp(data.time,data.stale)
            }
        }
        data.items.chunked(2).forEachIndexed { line,pair ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                pair.forEachIndexed { col,item ->
                    Surface(onClick={selected=item.place},shape=deskPanelShape(),color=palette.surface,
                        border=deskPanelBorder(),modifier=Modifier.weight(1f).fillMaxHeight()) {
                        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment=Alignment.CenterVertically) {
                                val marks=listOf(R.drawable.df_tech,R.drawable.df_bench,R.drawable.df_med,R.drawable.df_armor)
                                Icon(androidx.compose.ui.res.painterResource(marks[line*2+col]),null,Modifier.size(18.dp),tint=palette.tertiary)
                                Spacer(Modifier.width(6.dp))
                                Text(item.place,Modifier.weight(1f),style=MaterialTheme.typography.labelMedium)
                                Text("${item.level}级",style=MaterialTheme.typography.labelSmall,color=palette.onSurfaceVariant)
                            }
                            Text(item.name,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
                            Spacer(Modifier.weight(1f))
                            Text(coins(item.total),fontSize=21.sp,fontWeight=FontWeight.Medium,
                                color=if(item.total<0) palette.error else palette.tertiary)
                        }
                    }
                }
            }
        }
        DeskThemePanel {
            Text("每日密码",style=MaterialTheme.typography.titleMedium)
            DeltaStamp(data.codeTime,data.oldCodes)
            Spacer(Modifier.height(8.dp))
            data.codes.chunked(3).forEach { codes ->
                Row(Modifier.fillMaxWidth()) {
                    for((name,code) in codes) Column(Modifier.weight(1f).clickable(enabled=!data.oldCodes,onClickLabel="复制$name 密码") {
                        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(name,code))
                        if(android.os.Build.VERSION.SDK_INT<33) Toast.makeText(context,"已复制",Toast.LENGTH_SHORT).show()
                    }.padding(vertical=9.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                        Text(name,style=MaterialTheme.typography.labelMedium,color=palette.onSurfaceVariant)
                        Text(code,fontWeight=FontWeight.Medium,fontSize=20.sp,letterSpacing=1.sp)
                    }
                }
            }
        }
        Text("来源 g.aitags.cn · 制造推荐榜 · 北京时间",style=MaterialTheme.typography.labelSmall,color=palette.onSurfaceVariant)
    }
    data.items.find {it.place==selected}?.let { item ->
        DeskModalSheet({selected=""}) {
            Column(Modifier.fillMaxWidth().padding(20.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
                Text(item.place+" · "+item.name,style=MaterialTheme.typography.titleLarge)
                DeltaStamp(data.time,data.stale)
                Text("单批利润  "+coins(item.total)+" 哈夫币",style=MaterialTheme.typography.titleMedium)
                Text("小时利润  "+coins(item.hour)+" 哈夫币 / 小时",color=palette.onSurfaceVariant)
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    for(level in 1..3) DeskThemeChip("${level}级",level==item.level,{
                        if(level!=item.level)command("delta/level",buildJsonObject {put("place",item.place);put("level",level)})
                        selected=""
                    },Modifier.weight(1f),enabled=!busy)
                }
            }
        }
    }
}

@Composable private fun DeltaStamp(time:String,old:Boolean) {
    Text(when {time.isEmpty()->"暂无数据，请刷新";old->"旧数据 · 来源更新于 $time";else->"来源更新于 $time"},
        style=MaterialTheme.typography.labelMedium,
        color=if(old) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
}
