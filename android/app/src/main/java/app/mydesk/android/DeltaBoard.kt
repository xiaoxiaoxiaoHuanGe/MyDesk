package app.mydesk.android

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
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
    val harbor=isHarbor()
    fun copyCode(name:String,code:String) {
        if(data.oldCodes) return
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(name,code))
        if(android.os.Build.VERSION.SDK_INT<33) Toast.makeText(context,"已复制",Toast.LENGTH_SHORT).show()
    }
    if(isPrism()) {
        PrismWorkshop(data,busy,refresh={command("delta/refresh",buildJsonObject {})},
            select={selected=it},copy=::copyCode)
    } else if (harbor) {
        HarborWorkshop(data,busy,refresh={command("delta/refresh",buildJsonObject {})},
            select={selected=it},copy=::copyCode)
    } else {
        PaperWorkshop(data,busy,refresh={command("delta/refresh",buildJsonObject {})},
            select={selected=it},copy=::copyCode)
    }
    data.items.find {it.place==selected}?.let { item ->
        DeskModalSheet({selected=""}) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(20.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(13.dp)) {
                    val art=if(isPrism())prismStation(item.place).resource(prismDark()) else if(harbor)stationArt(item.place) else paperStationArt(item.place)
                    androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(art),null,Modifier.size(52.dp))
                    Column(Modifier.weight(1f)) {
                        Text(item.place+" · "+item.level+"级",color=palette.primary,style=MaterialTheme.typography.labelLarge)
                        Text(item.name,style=MaterialTheme.typography.titleLarge)
                    }
                }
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

@Composable internal fun DeltaStamp(time:String,old:Boolean) {
    Text(when {time.isEmpty()->"暂无数据，请刷新";old->"旧数据 · 来源更新于 $time";else->"来源更新于 $time"},
        style=MaterialTheme.typography.labelMedium,
        color=if(old) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
}
