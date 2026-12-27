package app.mydesk.android

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable internal fun LocalIpCard(state:LocalIpState,zone:String,onRefresh:()->Unit,modifier:Modifier=Modifier) {
    val colors=MaterialTheme.colorScheme
    val current=state.preferredExit?.endpoint?.id
    val exits=state.exits.sortedBy {when(it.endpoint.id) {"google"->0;"domestic"->1;else->2}}
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal=3.dp),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(9.dp)) {
            if(isPrism())PrismIcon(PrismArt.IP,28.dp)
            else Image(painterResource(if(isHarbor())R.drawable.harbor_ip else R.drawable.paper_ip),null,Modifier.size(32.dp))
            Text("本机 IP",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
            IconButton(onRefresh,enabled=!state.busy) {
                if(isPrism())PrismIcon(PrismArt.REFRESH,20.dp,"刷新")
                else Icon(painterResource(if(isHarbor())R.drawable.harbor_refresh else R.drawable.paper_refresh),
                    "刷新",Modifier.size(21.dp),tint=colors.primary)
            }
        }
        Spacer(Modifier.height(10.dp))
        Surface(Modifier.fillMaxWidth(),color=colors.surface,shape=deskPanelShape(),border=deskPanelBorder()) {
            Column(Modifier.padding(horizontal=15.dp)) {
                exits.forEachIndexed {i,result->
                    if(i>0) HorizontalDivider(color=colors.outlineVariant)
                    LocalIpExitRow(result,current==result.endpoint.id,onRefresh,!state.busy)
                }
            }
        }
        Text("当前设备"+(state.updatedAt?.let {" · 更新于 "+date(it.toString(),zone)}?:""),
            Modifier.padding(start=5.dp,top=14.dp,bottom=12.dp),style=MaterialTheme.typography.bodySmall,
            color=colors.onSurfaceVariant)
    }
}

@Composable private fun LocalIpExitRow(result:IpExitResult,active:Boolean,retry:()->Unit,enabled:Boolean) {
    val colors=MaterialTheme.colorScheme
    val success=result.status==IpExitStatus.SUCCESS
    val error=result.status in setOf(IpExitStatus.FAILED,IpExitStatus.TIMEOUT)
    val label:@Composable ()->Unit={
        Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
            FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),itemVerticalAlignment=Alignment.CenterVertically) {
                Text(result.endpoint.label,style=MaterialTheme.typography.titleSmall)
                if(active) Text("当前",color=colors.primary,style=MaterialTheme.typography.labelMedium)
            }
            if(success)Text(result.location.ifBlank {"归属地未知"},style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
            else Text(when(result.status){IpExitStatus.TIMEOUT->"超时";IpExitStatus.FAILED->"查询失败";else->"查询中"},
                style=MaterialTheme.typography.bodySmall,color=if(error)colors.error else colors.onSurfaceVariant)
        }
    }
    val value:@Composable ()->Unit={
        if(success) Text(result.ip.ifBlank {"—"},style=MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings="tnum"),
            fontWeight=FontWeight.SemiBold,color=colors.onSurface)
        else if(error) TextButton(retry,enabled=enabled) {Text("重试")}
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical=13.dp)) {
        if(maxWidth<276.dp || LocalDensity.current.fontScale>1.15f || result.ip.length>16)
            Column(verticalArrangement=Arrangement.spacedBy(6.dp)){label();value()}
        else Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(9.dp),
            verticalAlignment=Alignment.CenterVertically) {
            Box(Modifier.weight(1f)){label()}
            value()
        }
    }
}
