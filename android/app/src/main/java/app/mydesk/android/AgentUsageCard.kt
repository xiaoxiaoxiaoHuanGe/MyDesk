package app.mydesk.android

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.*
import java.util.Locale
import kotlin.math.*

private fun JsonObject.number(key:String)=text(key,"").toDoubleOrNull()?.takeIf {it.isFinite() && it>=0}?:0.0
private fun price(value:JsonObject):String {
    val amount=value.number("usd")
    if(value["usd"]==null)return "—"
    if(amount==0.0&&value.number("unknown")>0)return "待核算"
    val formatted=if(amount>0 && amount<.01)shortUsd(amount) else "$"+String.format(Locale.US,"%.2f",amount)
    return formatted+if(value.number("unknown")>0)"*" else ""
}

@Composable internal fun AgentUsageCard(data:JsonObject,onShield:()->Unit) {
    val board=data.obj("dashboard")
    val cost=data.obj("cost")
    val today=cost.obj("today")
    val month=cost.obj("month")
    val colors=MaterialTheme.colorScheme
    val ink=deskActionColor()
    var mode by rememberSaveable {mutableIntStateOf(0)}
    var span by rememberSaveable {mutableIntStateOf(7)}
    var expanded by rememberSaveable {mutableStateOf(false)}
    val period=board.obj(span.toString())
    val choices=listOf("费用趋势","模型调用","模型费用")
    DeskThemePanel(contentPadding=PaddingValues(horizontal=13.dp,vertical=7.dp)){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Text("用量概览",Modifier.weight(1f).semantics {heading()},style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
            IconButton(onShield,Modifier.size(44.dp)){
                if(isPrism()) PrismIcon(PrismArt.GUARD,26.dp,CONTROL)
                else Image(painterResource(if(isHarbor())R.drawable.harbor_guard else R.drawable.paper_guard),
                    CONTROL,Modifier.size(29.dp))
            }
        }
        val values=listOf(
            "今日调用" to (board.text("used",today.text("calls"))+" / "+board.text("limit")),
            "今日费用" to price(today),"本月费用" to price(month))
        val large=LocalDensity.current.fontScale>1.3f
        val toggle=Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
            .clickable(role=Role.Button,onClickLabel=if(expanded)"收起用量明细" else "展开用量明细"){expanded=!expanded}
        if(large){
            Column(toggle){
                values.forEach { (k,v)->Row(Modifier.fillMaxWidth().padding(vertical=5.dp)){
                    Text(k,Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium);Text(v,fontWeight=FontWeight.SemiBold)
                }}
            }
        }else Row(toggle.heightIn(min=49.dp),verticalAlignment=Alignment.CenterVertically){
            values.forEachIndexed {i,(label,value)->
                if(i>0)VerticalDivider(Modifier.height(34.dp),color=colors.outlineVariant)
                Column(Modifier.weight(if(i==0)1.17f else 1f).padding(start=if(i==0)0.dp else 10.dp)) {
                    Text(label,style=MaterialTheme.typography.labelMedium,color=colors.onSurfaceVariant)
                    val small=if(value.length>=10)14.sp else 17.sp
                    Text(value,color=if(i==1)ink else colors.onSurface,style=MaterialTheme.typography.titleMedium,
                        fontWeight=FontWeight.SemiBold,fontSize=small)
                }
            }
        }
        if(expanded){
            for((label,row) in listOf("今日" to today,"本月" to month)){
                Text(label+" · "+row.text("calls","0")+" 次计量 · "+estimateLabel(row),style=MaterialTheme.typography.labelMedium)
                UsageLine(row)
            }
            Text("按模型回传的 Token 估算美元费用，包含后台分析。语音等另计，以服务商账单为准。",
                style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
        }
        if(month.number("unknown")>0||today.number("unknown")>0)Text("* 部分用量尚未计价",style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant)
        HorizontalDivider(Modifier.padding(top=8.dp),color=colors.outlineVariant)
        FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
            Row{
                choices.forEachIndexed {i,t->
                    Column(Modifier.selectable(selected=i==mode,role=Role.Tab){mode=i}
                        .defaultMinSize(minWidth=48.dp,minHeight=44.dp).padding(horizontal=4.dp),
                        verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally){
                        Text(t,style=MaterialTheme.typography.labelMedium,
                            color=if(i==mode)ink else colors.onSurfaceVariant,fontWeight=if(i==mode)FontWeight.Bold else FontWeight.Normal)
                        Spacer(Modifier.padding(top=3.dp).width(21.dp).height(2.dp).background(if(i==mode)ink else Color.Transparent))
                    }
                }
            }
            Row {
                for(n in listOf(7,30)) Box(Modifier.selectable(selected=span==n,role=Role.Tab){span=n}
                    .defaultMinSize(minWidth=44.dp,minHeight=44.dp),contentAlignment=Alignment.Center){
                    Text("$n 天",Modifier.background(if(span!=n) Color.Transparent else if(LocalDeskStyle.current!=DeskStyle.PAPER)colors.primaryContainer else paperStock().slip,
                        RoundedCornerShape(7.dp)).padding(horizontal=5.dp,vertical=6.dp),
                        color=if(span==n)ink else colors.onSurfaceVariant,style=MaterialTheme.typography.labelMedium)
                }
            }
        }
        key(span,mode){
            if(mode==0)CostTrend(period.rows("trend"))
            else ModelBars(period.rows("models"),mode==2)
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable private fun ChartEmpty() {
    Box(Modifier.fillMaxWidth().height(82.dp),contentAlignment=Alignment.Center) {
        Text("这段时间暂无用量",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable private fun CostTrend(days:List<JsonObject>) {
    if(days.none {it.number("calls")>0}){ ChartEmpty();return }
    val surface=MaterialTheme.colorScheme.surface
    val ink=if(LocalDeskStyle.current!=DeskStyle.PAPER)MaterialTheme.colorScheme.primary else paperStock().blue
    val muted=MaterialTheme.colorScheme.onSurfaceVariant
    val line=MaterialTheme.colorScheme.outlineVariant
    val values=days.map {it.number("usd").toFloat()}
    val peak=values.maxOrNull()?:0f
    val step=when{peak<.1f->.01f;peak<1->.1f;peak<6->.5f;peak<30->2f;else->10f}
    val max=3*step*ceil(peak/(3*step)).coerceAtLeast(1f)
    val dateOf:(Int)->String={i->days[i].text("day","").takeLast(5).replace('-','/')}
    val desc=days.joinToString("，"){it.text("day")+" · "+price(it)}
    val large=LocalDensity.current.fontScale>1.3f
    val height=if(large)105.dp else 71.dp
    Row(Modifier.fillMaxWidth().semantics{contentDescription=desc},verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.height(height+16.dp),verticalArrangement=Arrangement.SpaceBetween){
            for(t in 3 downTo 0)Text(String.format(Locale.US,if(step<.1f)"%.2f" else "%.1f",t*max/3),
                fontSize=11.sp,lineHeight=13.sp,color=muted)
        }
        Canvas(Modifier.weight(1f).padding(start=9.dp,end=7.dp).height(height)){
            for(t in 0..3){
                val y=size.height*t/3
                drawLine(line,Offset(0f,y),Offset(size.width,y),1.dp.toPx(),pathEffect=PathEffect.dashPathEffect(floatArrayOf(7f,6f)))
            }
            val points=values.mapIndexed {i,value->
                Offset(if(values.size==1)size.width/2 else size.width*i/values.lastIndex,size.height*(1-value/max))
            }
            val curve=Path()
            points.forEachIndexed {i,p->if(i==0)curve.moveTo(p.x,p.y) else curve.lineTo(p.x,p.y)}
            val area=Path().apply{
                addPath(curve);lineTo(points.last().x,size.height);lineTo(points.first().x,size.height);close()
            }
            drawPath(area,Brush.verticalGradient(listOf(ink.copy(alpha=.22f),ink.copy(alpha=.02f))))
            drawPath(curve,ink,style=Stroke(width=2.dp.toPx(),cap=StrokeCap.Round,join=StrokeJoin.Round))
            points.forEachIndexed {i,p->
                if(points.size<=7 || i==points.lastIndex) {
                    drawCircle(surface,if(i==points.lastIndex)4.dp.toPx() else 3.dp.toPx(),p)
                    drawCircle(ink,if(i==points.lastIndex)4.dp.toPx() else 3.dp.toPx(),p,style=Stroke(1.8.dp.toPx()))
                }
            }
        }
    }
    val count=if(large)3 else if(days.size>7)5 else 7
    Row(Modifier.padding(start=18.dp).fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
        (0 until count).map {it*days.lastIndex/(count-1)}.distinct().forEach {i->
            val label=if(i==days.lastIndex)"今天" else if(i==0||days.size>7)dateOf(i) else dateOf(i).takeLast(2)
            Text(label,fontSize=11.sp,lineHeight=14.sp,color=muted)
        }
    }
}

@Composable private fun ModelBars(models:List<JsonObject>,byCost:Boolean){
    if(models.isEmpty()){ChartEmpty();return}
    val metric=if(byCost)"usd" else "calls"
    val sorted=models.sortedByDescending {it.number(metric)}
    val peak=sorted.first().number(metric).coerceAtLeast(.0000001)
    val c=MaterialTheme.colorScheme
    val ink=if(LocalDeskStyle.current!=DeskStyle.PAPER)c.primary else paperStock().blue
    var chosen by rememberSaveable {mutableStateOf("")}
    var all by rememberSaveable {mutableStateOf(false)}
    sorted.take(if(all)sorted.size else 4).forEachIndexed {index,row->
        val model=row.text("model")
        val custom=model.startsWith("extra_")
        val label=if(custom)model.substringAfter('/') else modelLabel(model)
        val value=if(byCost)price(row) else row.text("calls")+" 次"
        Row(Modifier.fillMaxWidth().clickable(role=Role.Button,onClickLabel="查看用量明细"){
            chosen=if(chosen==model)"" else model
        }.heightIn(min=34.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Text(label,Modifier.weight(.9f),style=MaterialTheme.typography.labelMedium,maxLines=2,overflow=TextOverflow.Ellipsis)
            Box(Modifier.weight(1.78f).height(8.dp).clip(RoundedCornerShape(4.dp)).background(c.surfaceContainerHighest)){
                val ratio=(row.number(metric)/peak).toFloat().coerceIn(0f,1f)
                Box(Modifier.fillMaxWidth(ratio).fillMaxHeight().clip(RoundedCornerShape(4.dp))
                    .background(ink.copy(alpha=(1f-.13f*index).coerceAtLeast(.5f))))
            }
            Text(value,style=MaterialTheme.typography.labelMedium)
        }
        if(chosen==model) {
            Text(if(custom)label else pickerLabel(model),style=MaterialTheme.typography.titleSmall)
            Text("平均耗时 "+row.text("seconds","—").let{if(it=="—")it else it+" 秒"}+" · 完成率 "+
                row.text("rate","—").let{if(it=="—")it else it+"%"},style=MaterialTheme.typography.bodySmall)
            UsageLine(row)
            Text(estimateLabel(row),style=MaterialTheme.typography.bodySmall,color=c.onSurfaceVariant)
        }
    }
    if(sorted.size>4)TextButton({all=!all}){Text(if(all)"收起" else "全部 "+sorted.size+" 个模型")}
}
