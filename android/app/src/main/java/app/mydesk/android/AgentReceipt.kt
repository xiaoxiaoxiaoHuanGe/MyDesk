package app.mydesk.android

import androidx.compose.foundation.layout.*
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.util.Locale

internal fun shortUsd(amount:Double):String = if(amount>0 && amount<.0001) "<$0.0001" else "$"+String.format(Locale.US,"%.4f",amount)

@Composable internal fun AgentIcon(icon:Int,desc:String,enabled:Boolean=true,onClick:()->Unit) {
    val harbor=isHarbor()
    val art=when(icon) {
        R.drawable.agent_edit -> if(harbor)R.drawable.harbor_new_chat else R.drawable.paper_new_chat
        R.drawable.agent_history -> if(harbor)R.drawable.harbor_history else R.drawable.paper_history
        R.drawable.agent_expand -> if(harbor)R.drawable.harbor_expand else R.drawable.paper_expand
        R.drawable.agent_collapse -> if(harbor)R.drawable.harbor_collapse else R.drawable.paper_collapse
        R.drawable.agent_save -> if(harbor)R.drawable.harbor_save else R.drawable.paper_save
        R.drawable.agent_share -> if(harbor)R.drawable.harbor_share else R.drawable.paper_share
        else -> icon
    }
    IconButton(onClick,Modifier.size(38.dp),enabled=enabled) {
        val tint=MaterialTheme.colorScheme.onSurfaceVariant
        val optical=if(isPrism())when(icon){
            R.drawable.agent_edit->PrismArt.EDIT
            R.drawable.agent_history->PrismArt.HISTORY
            R.drawable.agent_expand->PrismArt.EXPAND
            else->null
        } else null
        if(optical!=null) PrismIcon(optical,20.dp,desc,alpha=if(enabled)1f else .45f)
        else Icon(painterResource(if(isPrism())icon else art),desc,Modifier.size(21.dp),tint=if(!enabled)tint.copy(alpha=.45f) else tint)
    }
}

@Composable private fun DetailRows(line:AssistantLine,elapsed:String) {
    val harbor=isHarbor()
    val entries=listOf(
        Triple(if(harbor) R.drawable.harbor_cube else R.drawable.paper_cube,"模型",modelLabel(line.model).ifBlank {"—"}),
        Triple(if(harbor) R.drawable.harbor_bars else R.drawable.paper_bars,"推理",effortName(line.effort)),
        Triple(if(harbor) R.drawable.harbor_time else R.drawable.paper_time,"耗时",elapsed.ifBlank {"—"}),
        Triple(if(harbor) R.drawable.harbor_coins else R.drawable.paper_coins,"费用",estimateLabel(line.usage))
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
                    Surface(shape=CircleShape,color=if(fail) MaterialTheme.colorScheme.error else if(isPrism()) Color(0xFF0062BC) else if(isHarbor()) Color(0xFF35B978) else Color(0xFF41665E)) {
                        if(fail) Text("!",Modifier.padding(horizontal=5.dp),color=Color.White,style=MaterialTheme.typography.labelSmall)
                        else if(isHarbor()) Icon(painterResource(R.drawable.harbor_done),null,Modifier.size(12.dp),tint=Color.White)
                        else Icon(painterResource(R.drawable.paper_done),null,Modifier.size(14.dp),tint=Color.White)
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
    val colors=MaterialTheme.colorScheme
    var copied by remember(line.text){mutableStateOf(false)}
    var tokens by remember(line.usage){mutableStateOf(false)}
    LaunchedEffect(copied) { if(copied){delay(1400);copied=false} }
    val harbor=isHarbor()
    val separate=line.timeline.isNotEmpty()
    val details=steps.isNotEmpty() || summary.isNotBlank()
    val copy={clipboard.setText(AnnotatedString(line.text));copied=true}
    Surface(Modifier.fillMaxWidth().padding(start=1.dp,end=1.dp,bottom=2.dp).paperResize(),
        shape=RoundedCornerShape(0.dp),
        color=deskPanelColor(),border=null,
        shadowElevation=deskPanelElevation().dp) {
        Column {
            if(separate) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    if(details)TextButton(onClick=toggle,modifier=Modifier.weight(1f),
                        contentPadding=PaddingValues(horizontal=2.dp,vertical=7.dp)) {
                        Text(summary.ifBlank {"查看详情"},Modifier.weight(1f),style=MaterialTheme.typography.labelMedium,
                            color=colors.onSurfaceVariant)
                        Icon(painterResource(if(harbor)R.drawable.harbor_chevron else R.drawable.paper_chevron),
                            if(expanded)"收起详情" else "展开详情",Modifier.size(14.dp).rotate(if(expanded)-90f else 90f))
                    } else Spacer(Modifier.weight(1f))
                    if(line.text.isNotBlank())IconButton(copy,Modifier.size(44.dp)) {
                        val id=if(isPrism() && !copied) R.drawable.agent_copy else if(harbor) {if(copied)R.drawable.harbor_done else R.drawable.harbor_copy}
                            else if(copied)R.drawable.paper_done else R.drawable.paper_copy
                        Icon(painterResource(id),if(copied)"已复制" else "复制正文",Modifier.size(19.dp),tint=colors.primary)
                    }
                }
            } else if(isPrism()) {
                PrismReceipt(summary,details,expanded,toggle,copied,copy,if(usage==null)null else ({tokens=!tokens}))
            } else if(harbor) {
                HarborReceiptActions(summary,details,expanded,toggle,copied,copy,
                    if(usage==null)null else ({tokens=!tokens}))
            } else {
                PaperReceiptActions(summary,details,expanded,toggle,copied,copy,
                    if(usage==null)null else ({tokens=!tokens}))
            }
            if(expanded && details) {
                HorizontalDivider(color=colors.outlineVariant)
                BoxWithConstraints(Modifier.fillMaxWidth().padding(10.dp)) {
                    if(steps.isEmpty()) DetailRows(line,elapsed)
                    else if(maxWidth >= (if(harbor)330.dp else 326.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale)) Row(Modifier.height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.weight(1f)){ Steps(steps,line.outcome) }
                        VerticalDivider()
                        Box(Modifier.weight(1f)){ DetailRows(line,elapsed) }
                    } else Column { Steps(steps,line.outcome);Spacer(Modifier.height(8.dp));DetailRows(line,elapsed) }
                }
            }
            if((tokens || (separate && expanded)) && usage!=null) Column(Modifier.padding(10.dp)){UsageLine(usage);Text("费用 "+estimateLabel(usage),style=MaterialTheme.typography.labelSmall)}
        }
    }
}
