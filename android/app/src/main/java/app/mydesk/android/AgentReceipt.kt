package app.mydesk.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.util.Locale

internal fun shortUsd(amount:Double):String = if(amount>0 && amount<.0001) "<$0.0001" else "$"+String.format(Locale.US,"%.4f",amount)

@Composable internal fun AgentIcon(icon:Int,desc:String,enabled:Boolean=true,onClick:()->Unit) {
    IconButton(onClick,Modifier.size(38.dp),enabled=enabled) {
        Icon(painterResource(icon),desc,Modifier.size(21.dp),tint=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable private fun DetailRows(line:AssistantLine,elapsed:String) {
    val entries=listOf(
        Triple(R.drawable.agent_cube,"模型",modelLabel(line.model).ifBlank {"—"}),
        Triple(R.drawable.agent_bars,"推理",effortName(line.effort)),
        Triple(R.drawable.agent_clock,"耗时",elapsed.ifBlank {"—"}),
        Triple(R.drawable.agent_coins,"费用",estimateLabel(line.usage))
    )
    Column(verticalArrangement=Arrangement.spacedBy(5.dp)){
        for((icon,label,value) in entries) Row(verticalAlignment=Alignment.CenterVertically) {
            Icon(painterResource(icon),null,Modifier.size(14.dp))
            Text(label,Modifier.padding(horizontal=4.dp),style=MaterialTheme.typography.labelSmall)
            Spacer(Modifier.weight(1f))
            Text(value,style=MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable private fun Steps(lines:List<String>,outcome:String) {
    Column(verticalArrangement=Arrangement.spacedBy(5.dp)){
        Text("处理过程 · ${lines.size} 步",style=MaterialTheme.typography.labelMedium,fontWeight=FontWeight.SemiBold)
        lines.forEachIndexed { i,step ->
            val fail=step.contains("失败") || step.contains("未批准") || (i==lines.lastIndex && outcome in listOf("failed","blocked","rejected"))
            Row(Modifier.height(IntrinsicSize.Min)) {
                Column(Modifier.width(17.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                    Surface(shape=CircleShape,color=if(fail) MaterialTheme.colorScheme.error else Color(0xFF35B978)) {
                        if(fail) Text("!",Modifier.padding(horizontal=5.dp),color=Color.White,style=MaterialTheme.typography.labelSmall)
                        else Icon(Icons.Default.Check,null,Modifier.size(15.dp).padding(2.dp),tint=Color.White)
                    }
                    if(i!=lines.lastIndex) VerticalDivider(Modifier.weight(1f))
                }
                SelectionContainer { Text(step,Modifier.padding(start=5.dp),style=MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

@Composable internal fun AgentReceiptBar(line:AssistantLine,expanded:Boolean,toggle:()->Unit) {
    val steps=remember(line.evidence){line.evidence.lines().filter {it.isNotBlank() && !it.contains("todo_write")}.fold(mutableListOf<String>()) {a,s->if(a.lastOrNull()!=s)a.add(s);a}}
    val usage=line.usage?.takeIf {it.text("calls","0")!="0"}
    val elapsed=line.elapsedMs?.let {"${maxOf(1,(it+500)/1000)}秒"}.orEmpty()
    val amount=usage?.text("usd","")?.toDoubleOrNull()
    val summary=listOf(elapsed,modelLabel(line.model),if(line.effort.isBlank())"" else effortName(line.effort),
        if(usage==null)"" else if(amount==null || usage.text("unknown","0")!="0")"待核算" else shortUsd(amount)).filter { it.isNotBlank() }.joinToString(" · ")
    val clipboard=LocalClipboardManager.current
    val skin=LocalDeskSkin.current
    val colors=MaterialTheme.colorScheme
    var copied by remember(line.text){mutableStateOf(false)}
    var tokens by remember(line.usage){mutableStateOf(false)}
    LaunchedEffect(copied) { if(copied){delay(1400);copied=false} }
    Surface(Modifier.fillMaxWidth().padding(start=1.dp,end=1.dp,bottom=2.dp)
        .then(if(skin=="glass") Modifier.shadow(6.dp,deskPanelShape(skin)) else Modifier),
        shape=deskPanelShape(skin),color=deskPanelColor(skin),border=deskPanelBorder(skin),
        shadowElevation=deskPanelElevation(skin).dp) {
        Column {
            Row(Modifier.fillMaxWidth().padding(start=10.dp,end=5.dp,top=5.dp,bottom=4.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                val chipColor=when(skin) {
                    "paper" -> Color(0xFFE9D8C4)
                    "air" -> Color(0xFFD9EDFF)
                    "iris" -> Color(0xFFE4D8F5)
                    "glass" -> Color(0xFF164D72)
                    else -> Color(0xFF245641)
                }
                Surface(onClick=toggle,enabled=steps.isNotEmpty(),
                    shape=when(skin) {"glass"->RoundedCornerShape(10.dp);"ink"->RoundedCornerShape(8.dp);else->RoundedCornerShape(14.dp)},
                    color=chipColor,border=if(skin=="glass") BorderStroke(1.dp,Color(0xFF6BE7FF).copy(alpha=.55f)) else null) {
                    Row(Modifier.padding(horizontal=9.dp,vertical=7.dp),verticalAlignment=Alignment.CenterVertically,
                        horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                        Icon(painterResource(R.drawable.agent_layers),null,Modifier.size(15.dp),
                            tint=if(skin=="glass"||skin=="ink") Color(0xFFBCEFFF) else colors.primary)
                        Text("执行记录",style=MaterialTheme.typography.labelMedium,
                            color=if(skin=="glass"||skin=="ink") Color.White else colors.onSurface)
                        Icon(painterResource(R.drawable.agent_down),if(expanded)"收起" else "展开",
                            Modifier.size(13.dp).rotate(if(expanded)180f else 0f),
                            tint=if(skin=="glass"||skin=="ink") Color.White else colors.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.weight(1f))
                if(summary.isNotBlank()) Text(summary,Modifier.clickable(enabled=usage!=null) {tokens=!tokens}.padding(horizontal=6.dp,vertical=8.dp),
                    style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant,maxLines=1)
                IconButton({clipboard.setText(AnnotatedString(line.text));copied=true},Modifier.size(34.dp)) {
                    if(copied) Icon(Icons.Default.Check,"已复制",Modifier.size(17.dp))
                    else Icon(painterResource(R.drawable.agent_copy),"复制正文",Modifier.size(17.dp))
                }
            }
            if(expanded && steps.isNotEmpty()) {
                HorizontalDivider(color=colors.outlineVariant)
                BoxWithConstraints(Modifier.fillMaxWidth().padding(10.dp)) {
                    if(maxWidth>=251.dp) Row(Modifier.height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.weight(1f)){ Steps(steps,line.outcome) }
                        VerticalDivider()
                        Box(Modifier.weight(1f)){ DetailRows(line,elapsed) }
                    } else Column { Steps(steps,line.outcome);Spacer(Modifier.height(8.dp));DetailRows(line,elapsed) }
                }
            }
            if(tokens && usage!=null) Column(Modifier.padding(10.dp)){UsageLine(usage);Text("费用 "+estimateLabel(usage),style=MaterialTheme.typography.labelSmall)}
        }
    }
}
