package app.mydesk.android

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal fun harborColors(dark: Boolean) = if (dark) darkColorScheme(
    primary=Color(0xFF78DECD), onPrimary=Color(0xFF003B39),
    primaryContainer=Color(0xFF154C51), onPrimaryContainer=Color(0xFFB3F6EC),
    secondary=Color(0xFFA7CDDF), onSecondary=Color(0xFF133649),
    secondaryContainer=Color(0xFF233F52), onSecondaryContainer=Color(0xFFD9EEF9),
    tertiary=Color(0xFFFFC56D), onTertiary=Color(0xFF422A04),
    tertiaryContainer=Color(0xFF483821), onTertiaryContainer=Color(0xFFFFE3B7),
    background=Color(0xFF091C29), onBackground=Color(0xFFEDF6F8),
    surface=Color(0xFF112E40), onSurface=Color(0xFFEDF6F8),
    surfaceVariant=Color(0xFF1E4051), onSurfaceVariant=Color(0xFFAAC5D1),
    outline=Color(0xFF829FAE), outlineVariant=Color(0xFF315165),
    surfaceContainerLowest=Color(0xFF071722), surfaceContainerLow=Color(0xFF0F2838),
    surfaceContainer=Color(0xFF17384A), surfaceContainerHigh=Color(0xFF1E4155),
    surfaceContainerHighest=Color(0xFF274D62), error=Color(0xFFFF9997),
    inverseSurface=Color(0xFFE1F0F3), inverseOnSurface=Color(0xFF102F3D)
) else lightColorScheme(
    primary=Color(0xFF006A70), onPrimary=Color.White,
    primaryContainer=Color(0xFFCBEEE9), onPrimaryContainer=Color(0xFF074449),
    secondary=Color(0xFF355E75), onSecondary=Color.White,
    secondaryContainer=Color(0xFFD6E8F2), onSecondaryContainer=Color(0xFF193C50),
    tertiary=Color(0xFF925006), onTertiary=Color.White,
    tertiaryContainer=Color(0xFFFFE7C4), onTertiaryContainer=Color(0xFF643C0C),
    background=Color(0xFFE7F0F2), onBackground=Color(0xFF112E3B),
    surface=Color(0xFFFBFEFE), onSurface=Color(0xFF112E3B),
    surfaceVariant=Color(0xFFDCEBEE), onSurfaceVariant=Color(0xFF4C6671),
    outline=Color(0xFF68818B), outlineVariant=Color(0xFFBED3D9),
    surfaceContainerLowest=Color.White, surfaceContainerLow=Color(0xFFF5FAFB),
    surfaceContainer=Color(0xFFEDF6F7), surfaceContainerHigh=Color(0xFFE2EEF1),
    surfaceContainerHighest=Color(0xFFD5E6EB), error=Color(0xFFB32E39),
    inverseSurface=Color(0xFF173341), inverseOnSurface=Color(0xFFEEF7F8)
)

@Composable
internal fun HarborHeader(
    title: String, quote: String, credit: String, onQuoteClick: (() -> Unit)?, busy: Boolean,
    onNotifications: () -> Unit, unread: Boolean, footer: (@Composable () -> Unit)?
) {
    val c = MaterialTheme.colorScheme
    val night = c.background.luminance() < .3f
    val artwork = if (night) R.drawable.harbor_home_night else R.drawable.harbor_home_dawn
    val ink = if (night) Color(0xFFF4F8FC) else Color(0xFF102D39)
    val largeText = LocalDensity.current.fontScale > 1.3f
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(c.surface)) {
        Box(Modifier.fillMaxWidth().heightIn(min = 125.dp)) {
            // Both paintings reserve the left half for live type. Keep the lighthouse on the right.
            Image(painterResource(artwork), null,
                Modifier.matchParentSize().testTag(if (night) "harbor-night" else "harbor-dawn"),
                contentScale = ContentScale.Crop, alignment = BiasAlignment(1f,if(night) .26f else .14f))
            if (largeText) {
                val shade = if (night) Color(0xFF061F34) else Color(0xFFE3EEEE)
                Spacer(Modifier.matchParentSize().background(Brush.horizontalGradient(
                    0f to shade.copy(alpha=.94f), .78f to shade.copy(alpha=.82f), 1f to Color.Transparent)))
            }
            var clipped by remember(quote,credit) {mutableStateOf(false)}
            var sourceClipped by remember(quote,credit) {mutableStateOf(false)}
            Column(Modifier.align(Alignment.TopStart).fillMaxWidth(if (largeText) .82f else .61f)
                .padding(start=16.dp, top=12.dp, bottom=10.dp)) {
                Text(title, Modifier.semantics { heading() }, color=ink, fontSize=23.sp,
                    fontWeight=FontWeight.SemiBold, letterSpacing=(-.6).sp, lineHeight=29.sp)
                val click = if (onQuoteClick == null) Modifier else Modifier.clickable(
                    enabled=!busy, role=Role.Button, onClickLabel="换一句诗词", onClick=onQuoteClick)
                Column(Modifier.fillMaxWidth().then(click).heightIn(min=48.dp).padding(top=6.dp).harborReveal(quote),
                    verticalArrangement=Arrangement.spacedBy(3.dp)) {
                    Text(quote, color=ink, fontSize=14.sp, lineHeight=20.sp,
                        minLines=2,maxLines=2,overflow=TextOverflow.Ellipsis,onTextLayout={clipped=it.hasVisualOverflow})
                    Text(credit,color=ink.copy(alpha=.88f),style=MaterialTheme.typography.labelSmall,
                        maxLines=1,overflow=TextOverflow.Ellipsis,onTextLayout={sourceClipped=it.hasVisualOverflow})
                }
            }
            if(clipped || sourceClipped) FullVerseButton(quote,credit,Modifier.align(Alignment.BottomEnd))
            IconButton(onClick=onNotifications,modifier=Modifier.align(Alignment.TopEnd).padding(4.dp)) {
                Box(Modifier.size(34.dp).background(c.surface.copy(alpha=.88f),CircleShape),
                    contentAlignment=Alignment.Center) {
                    Image(painterResource(R.drawable.harbor_bell), "通知", Modifier.size(23.dp))
                    if (unread) Box(Modifier.align(Alignment.TopEnd).padding(3.dp).size(8.dp)
                        .background(Color(0xFFE65548),CircleShape))
                }
            }
        }
        footer?.invoke()
    }
}

@Composable
internal fun HarborTabs(selected: Int, onSelect: (Int)->Unit, modifier: Modifier, onAssistant: ()->Unit) {
    val c = MaterialTheme.colorScheme
    Surface(modifier.fillMaxWidth(), color=c.surface) {
        Column(Modifier.navigationBarsPadding()) {
            HorizontalDivider(color=c.outlineVariant.copy(alpha=.7f))
            Row(Modifier.fillMaxWidth().selectableGroup().padding(horizontal=6.dp),
                verticalAlignment=Alignment.CenterVertically) {
                @Composable fun RowScope.tab(page: Int?, label: String, art: Int, activeArt: Int = art) {
                    val active = page == selected
                    val action = { if (page == null) onAssistant() else onSelect(page) }
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                        .selectable(active,role=if(page==null) Role.Button else Role.Tab,onClick=action)
                        .padding(bottom=5.dp), horizontalAlignment=Alignment.CenterHorizontally) {
                        HarborSelectionMark(active,29.dp)
                        Spacer(Modifier.height(5.dp))
                        Image(painterResource(if(active) activeArt else art), null, Modifier.size(34.dp).harborSelection(active))
                        Spacer(Modifier.height(2.dp))
                        Text(label,style=MaterialTheme.typography.labelMedium, maxLines=1,overflow=TextOverflow.Ellipsis,
                            color=if(active)c.primary else c.onSurfaceVariant,
                            fontWeight=if(active) FontWeight.Bold else FontWeight.Medium)
                    }
                }
                tab(DeskPage.WORKBENCH, "工作台", R.drawable.harbor_nav_home, R.drawable.harbor_nav_home_active)
                tab(DeskPage.REMINDERS, "提醒", R.drawable.harbor_nav_reminder, R.drawable.harbor_nav_reminder_active)
                tab(null, "MyAgent", R.drawable.harbor_nav_agent)
                tab(DeskPage.TOOLS, "工具", R.drawable.harbor_nav_tools, R.drawable.harbor_nav_tools_active)
            }
        }
    }
}
