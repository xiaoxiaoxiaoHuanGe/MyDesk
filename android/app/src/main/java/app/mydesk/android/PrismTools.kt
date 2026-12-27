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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign

internal fun prismSettingArt(icon:ImageVector?)=when(icon) {
    SettingsGlyphs.Mail->PrismArt.MAIL
    SettingsGlyphs.Server->PrismArt.SERVER
    SettingsGlyphs.Backup->PrismArt.BACKUP
    SettingsGlyphs.Clock->PrismArt.REMINDER
    SettingsGlyphs.Bell->PrismArt.BELL
    SettingsGlyphs.Network->PrismArt.NETWORK
    SettingsGlyphs.GitHub->PrismArt.TASKS
    SettingsGlyphs.Password->PrismArt.PASSWORD
    SettingsGlyphs.Phone->PrismArt.PHONE
    SettingsGlyphs.Sync->PrismArt.REFRESH
    Icons.Default.Settings->PrismArt.SETTINGS
    else->null
}

internal fun prismSection(title:String)=when(title) {
    "外观主题"->PrismArt.PALETTE
    CONNECTIONS->PrismArt.LINK
    DEFAULTS->PrismArt.CUBE
    MEMORY->PrismArt.MEMORY
    ACCOUNT->PrismArt.ACCOUNT
    NOTIFY_SETTINGS->PrismArt.BELL
    ABOUT->PrismArt.INFO
    "备份与恢复"->PrismArt.BACKUP
    CONTROL,POLICIES->PrismArt.GUARD
    "自动任务"->PrismArt.TASKS
    "服务器",SERVER_PAGE,SERVICE_PAGE->PrismArt.SERVER
    "网络监控"->PrismArt.NETWORK
    "本机 IP"->PrismArt.IP
    "微信步数"->PrismArt.STEPS
    DeltaTitle->PrismArt.WORKSHOP
    else->null
}

@Composable internal fun PrismGroup(rows:@Composable ColumnScope.()->Unit) {
    DeskThemePanel(contentPadding=PaddingValues(vertical=2.dp),content=rows)
}

@Composable internal fun PrismSetting(title:String,subtitle:String,art:PrismArt?=prismSection(title),
    last:Boolean=true,enabled:Boolean=true,alert:Boolean=false,compact:Boolean=false,click:()->Unit) {
    val c=MaterialTheme.colorScheme
    val side=14.dp
    val alpha=if(enabled)1f else .55f
    val stacked=LocalDensity.current.fontScale>1.16f || !compact
    Row(Modifier.fillMaxWidth().testTag("prism-setting-row")
        .clickable(enabled=enabled,role=Role.Button,onClick=click)
        .heightIn(min=if(stacked&&subtitle.isNotBlank())68.dp else 52.dp)
        .padding(horizontal=side,vertical=8.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        if(art!=null)PrismIcon(art,if(compact)22.dp else 26.dp,alpha=alpha)
        val color=(if(alert)c.error else c.onSurfaceVariant).copy(alpha=alpha)
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
            Text(title,color=c.onSurface.copy(alpha=alpha),style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
            if(stacked&&subtitle.isNotBlank())Text(subtitle,style=MaterialTheme.typography.bodySmall,color=color)
        }
        if(!stacked && subtitle.isNotBlank()) Text(subtitle,Modifier.fillMaxWidth(.50f),
            textAlign=TextAlign.End,style=MaterialTheme.typography.bodySmall,color=color)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight,null,Modifier.size(18.dp),tint=c.onSurfaceVariant)
    }
    if(!last) HorizontalDivider(Modifier.padding(start=side,end=side),color=c.outlineVariant)
}

@Composable internal fun PrismBanner(art:PrismArt,title:String,subtitle:String="",back:(()->Unit)?=null) {
    val c=MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth().then(if(back==null)Modifier else Modifier.padding(horizontal=14.dp,vertical=9.dp))
        .clip(deskPanelShape()).background(c.surface).heightIn(min=if(back==null)104.dp else 91.dp)) {
        Image(painterResource(art.resource(prismDark())),null,Modifier.matchParentSize(),
            contentScale=ContentScale.FillWidth,alignment=Alignment.CenterEnd)
        Row(Modifier.align(Alignment.CenterStart).fillMaxWidth(.58f).padding(start=if(back!=null)3.dp else 16.dp)
            .padding(vertical=10.dp),verticalAlignment=Alignment.CenterVertically) {
            if(back!=null)IconButton(back){ Icon(Icons.AutoMirrored.Filled.ArrowBack,"返回",Modifier.size(23.dp)) }
            Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
                Text(title,Modifier.semantics{heading()},style=MaterialTheme.typography.headlineSmall)
                if(subtitle.isNotEmpty())Text(subtitle,style=MaterialTheme.typography.bodySmall,color=c.onSurfaceVariant)
            }
        }
    }
}

@Composable internal fun PrismToolTitle(appearance:()->Unit,settings:()->Unit) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        IconButton(appearance) {PrismIcon(PrismArt.PALETTE,25.dp,"外观主题")}
        Text("工具",Modifier.weight(1f).semantics{heading()},textAlign=TextAlign.Center,
            style=MaterialTheme.typography.headlineSmall)
        IconButton(settings) {PrismIcon(PrismArt.SETTINGS,25.dp,"设置")}
    }
}

@Composable internal fun PrismFeatured(steps:String,board:DeltaBoard,openSteps:()->Unit,openDelta:()->Unit) {
    val c=MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide=maxWidth<306.dp || LocalDensity.current.fontScale>1.25f
        @Composable fun feature(isStep:Boolean,m:Modifier) {
            val art=if(isStep)PrismArt.STEPS else PrismArt.WORKSHOP
            val alert=!isStep && board.items.isNotEmpty() && (board.stale || board.total<0)
            val text=when {
                isStep->steps
                board.items.isEmpty()->"暂无制造行情"
                else->(if(board.stale)"旧数据 · " else "")+"总利润\n"+coins(board.total)+" 哈夫币"
            }
            val label:@Composable (Modifier)->Unit={ area->
                Column(area,verticalArrangement=Arrangement.spacedBy(3.dp),
                    horizontalAlignment=if(wide)Alignment.Start else Alignment.CenterHorizontally) {
                    Text(if(isStep)"微信步数" else DeltaTitle,style=MaterialTheme.typography.titleMedium)
                    Text(text,textAlign=if(wide)TextAlign.Start else TextAlign.Center,
                        style=MaterialTheme.typography.bodySmall.copy(fontFeatureSettings="tnum"),
                        color=if(alert)c.error else c.onSurfaceVariant)
                }
            }
            Surface(onClick=if(isStep)openSteps else openDelta,modifier=m.testTag(if(isStep)"prism-steps" else "prism-delta"),
                shape=deskPanelShape(),border=deskPanelBorder(),color=c.surface) {
                if(wide) Row(Modifier.padding(12.dp),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(16.dp)) {
                    PrismIcon(art,72.dp)
                    label(Modifier.weight(1f))
                } else Column(Modifier.padding(horizontal=6.dp,vertical=12.dp),
                    horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(7.dp)) {
                    PrismIcon(art,99.dp)
                    label(Modifier.fillMaxWidth())
                }
            }
        }
        if(wide)Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
            feature(true,Modifier.fillMaxWidth())
            feature(false,Modifier.fillMaxWidth())
        } else Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            feature(true,Modifier.weight(1f).fillMaxHeight())
            feature(false,Modifier.weight(1f).fillMaxHeight())
        }
    }
}
