package app.mydesk.android

import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal fun settingArt(icon: ImageVector?): Int? = when(icon) {
    SettingsGlyphs.Mail -> R.drawable.harbor_mail
    SettingsGlyphs.Server -> R.drawable.harbor_servers
    SettingsGlyphs.Backup -> R.drawable.harbor_backup
    SettingsGlyphs.Clock -> R.drawable.harbor_nav_reminder
    SettingsGlyphs.Bell -> R.drawable.harbor_bell
    SettingsGlyphs.Network -> R.drawable.harbor_network
    SettingsGlyphs.GitHub -> R.drawable.harbor_branch
    SettingsGlyphs.Password -> R.drawable.harbor_password
    SettingsGlyphs.Phone -> R.drawable.harbor_device
    Icons.Default.Settings -> R.drawable.harbor_settings
    else -> null
}

@Composable
internal fun SettingSymbol(original: ImageVector, harbor: Int, description: String?, modifier: Modifier=Modifier) {
    if(isHarbor()) Icon(painterResource(harbor),description,modifier.size(21.dp))
    else Icon(original,description,modifier)
}

@Composable
internal fun HarborSettingsTitle(back: ()->Unit) {
    val night=MaterialTheme.colorScheme.background.luminance()<.3f
    val ink=if(night) Color(0xFFF1F9FB) else Color(0xFF112E3B)
    Box(Modifier.fillMaxWidth().padding(horizontal=14.dp).padding(top=10.dp)
        .clip(RoundedCornerShape(21.dp)).heightIn(min=86.dp).testTag("harbor-settings")) {
        Image(painterResource(if(night) R.drawable.harbor_settings_night else R.drawable.harbor_settings_dawn),
            null,Modifier.matchParentSize(),contentScale=ContentScale.Crop,alignment=Alignment.CenterEnd)
        Row(Modifier.align(Alignment.CenterStart).padding(start=5.dp),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(3.dp)) {
            IconButton(back) {Icon(painterResource(R.drawable.harbor_back),"返回",Modifier.size(24.dp),tint=ink)}
            Text("设置",Modifier.semantics {heading()},style=MaterialTheme.typography.headlineSmall,color=ink)
        }
    }
}

@Composable
internal fun HarborSettingsGroup(content: @Composable ColumnScope.()->Unit) {
    Surface(Modifier.fillMaxWidth(),color=MaterialTheme.colorScheme.surface,shape=RoundedCornerShape(20.dp)) {
        Column(content=content)
    }
}

@Composable
internal fun HarborSetting(title: String, summary: String, art: Int?, enabled:Boolean=true,
                           inset:Boolean=false, last:Boolean=true, click:()->Unit) {
    val c=MaterialTheme.colorScheme
    Column {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .clickable(enabled=enabled,role=Role.Button,onClick=click)
            .heightIn(min=if(summary.isBlank())52.dp else 60.dp).padding(horizontal=if(inset)0.dp else 14.dp,vertical=if(summary.isBlank())7.dp else 10.dp)
            .graphicsLayer {alpha=if(enabled)1f else .60f},
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            if (art!=null) Image(painterResource(art),null,Modifier.size(34.dp).testTag("harbor-setting-art"),
                colorFilter=if(art==R.drawable.harbor_network) networkCutout else null)
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(1.dp)) {
                Text(title,style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
                if(summary.isNotBlank()) Text(summary,style=MaterialTheme.typography.bodySmall,color=c.onSurfaceVariant)
            }
            Icon(painterResource(R.drawable.harbor_chevron),null,Modifier.size(15.dp),tint=c.onSurfaceVariant)
        }
        if(!last) HorizontalDivider(Modifier.padding(start=60.dp,end=14.dp),color=c.outlineVariant.copy(alpha=.6f))
    }
}

internal fun harborSectionMark(title:String): Int? = when(title) {
    "服务接入" -> R.drawable.harbor_link
    ACCOUNT,"账号与设备" -> R.drawable.harbor_device
    NOTIFY_SETTINGS,"通知与后台接收" -> R.drawable.harbor_guard
    ABOUT -> R.drawable.harbor_update
    "备份与恢复" -> R.drawable.harbor_backup
    "MyAgent" -> R.drawable.harbor_nav_agent
    CONTROL -> R.drawable.harbor_guard
    "自动任务" -> R.drawable.harbor_tasks
    "服务器" -> R.drawable.harbor_servers
    "网络监控" -> R.drawable.harbor_ip
    else -> null
}

@Composable
internal fun HarborDropdown() {
    Icon(painterResource(R.drawable.harbor_chevron),null,Modifier.size(14.dp).rotate(90f))
}

@Composable
internal fun HarborSheetMark(art:Int) {
    Image(painterResource(art), null, Modifier.padding(end=10.dp).size(32.dp))
}
