package app.mydesk.android

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal fun paperSettingArt(icon:ImageVector?)=when(icon) {
    SettingsGlyphs.Mail->R.drawable.paper_mail
    SettingsGlyphs.Server->R.drawable.paper_servers
    SettingsGlyphs.Backup->R.drawable.paper_backup
    SettingsGlyphs.Clock->R.drawable.paper_nav_reminder
    SettingsGlyphs.Bell->R.drawable.paper_bell
    SettingsGlyphs.Network->R.drawable.paper_network
    SettingsGlyphs.GitHub->R.drawable.paper_branch
    SettingsGlyphs.Password->R.drawable.paper_password
    SettingsGlyphs.Phone->R.drawable.paper_device
    Icons.Default.Settings->R.drawable.paper_settings
    else->null
}

internal fun paperSectionMark(title:String)=when(title) {
    "外观主题"->R.drawable.paper_palette
    "服务接入"->R.drawable.paper_link
    ACCOUNT,"账号与设备"->R.drawable.paper_device
    NOTIFY_SETTINGS,"通知与后台接收"->R.drawable.paper_guard
    ABOUT->R.drawable.paper_update
    "备份与恢复"->R.drawable.paper_backup
    CONTROL->R.drawable.paper_guard

    "自动任务"->R.drawable.paper_tasks
    "服务器"->R.drawable.paper_servers
    "网络监控"->R.drawable.paper_network
    "微信步数"->R.drawable.paper_steps
    DeltaTitle->R.drawable.paper_delta
    else->null
}

// Preserve the established Harbor handler and keep a functional fallback for future settings.
@Composable internal fun DeskSymbol(original:ImageVector,harbor:Int,description:String?,modifier:Modifier=Modifier) {
    if(isHarbor()) {
        SettingSymbol(original,harbor,description,modifier)
        return
    }
    val mark=when(harbor) {
        R.drawable.harbor_close->R.drawable.paper_close
        R.drawable.harbor_edit->R.drawable.paper_edit
        R.drawable.harbor_delete->R.drawable.paper_delete
        R.drawable.harbor_back->R.drawable.paper_back
        R.drawable.harbor_chevron->R.drawable.paper_chevron
        else->null
    }
    if(mark==null) Icon(original,description,modifier)
    else Icon(painterResource(mark),description,modifier.size(21.dp))
}

@Composable internal fun PaperSettingsTitle(back:()->Unit) {
    PaperFrontispiece(R.drawable.paper_settings_dawn,R.drawable.paper_settings_night,"paper-settings",
        Modifier.padding(horizontal=14.dp).padding(top=10.dp),height=88.dp) {
        Row(Modifier.align(Alignment.CenterStart).padding(start=4.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(3.dp)) {
            IconButton(back) {Icon(painterResource(R.drawable.paper_back),"返回",Modifier.size(23.dp))}
            Text("设置",Modifier.semantics {heading()},fontFamily=FontFamily.Serif,
                style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)
        }
    }
}

@Composable internal fun PaperSetting(title:String,subtitle:String,art:Int?,enabled:Boolean=true,
                                     last:Boolean=true,onClick:()->Unit) {
    val stock=paperStock()
    Row(Modifier.fillMaxWidth().testTag("paper-setting-row")
        .clickable(enabled=enabled,role=Role.Button,onClick=onClick).heightIn(min=if(subtitle.isBlank())52.dp else 64.dp)
        .padding(horizontal=12.dp,vertical=if(subtitle.isBlank())7.dp else 10.dp).graphicsLayer {alpha=if(enabled)1f else .6f},
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        if(art!=null) Image(painterResource(art),null,Modifier.size(if(subtitle.isBlank())31.dp else 36.dp))
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
            Text(title,color=stock.ink,style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
            if(subtitle.isNotEmpty()) Text(subtitle,color=stock.muted,style=MaterialTheme.typography.bodySmall)
        }
        Icon(painterResource(R.drawable.paper_chevron),null,Modifier.size(15.dp),tint=stock.muted)
    }
    if(!last) HorizontalDivider(Modifier.padding(start=if(art==null)12.dp else 60.dp,end=12.dp),color=stock.rule)
}

@Composable internal fun PaperDropdown() {
    Icon(painterResource(R.drawable.paper_chevron),null,Modifier.size(16.dp).rotate(90f))
}

@Composable internal fun PaperSheetMark(art:Int) {
    Image(painterResource(art),null,Modifier.size(35.dp))
    Spacer(Modifier.width(9.dp))
}
