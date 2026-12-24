package app.mydesk.android

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.io.IOException
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

internal val deskShapes=Shapes(extraSmall=RoundedCornerShape(8.dp),small=RoundedCornerShape(12.dp),
    medium=RoundedCornerShape(16.dp),large=RoundedCornerShape(22.dp),extraLarge=RoundedCornerShape(28.dp))
internal val deskTypography=Typography(
    headlineSmall=TextStyle(fontSize=25.sp,lineHeight=34.sp,fontWeight=FontWeight.SemiBold),
    titleMedium=TextStyle(fontSize=18.sp,lineHeight=26.sp,fontWeight=FontWeight.SemiBold),
    titleSmall=TextStyle(fontSize=15.sp,lineHeight=22.sp,fontWeight=FontWeight.Medium),
    bodyLarge=TextStyle(fontSize=16.sp,lineHeight=25.sp),
    bodyMedium=TextStyle(fontSize=14.sp,lineHeight=22.sp),
    bodySmall=TextStyle(fontSize=12.sp,lineHeight=19.sp),
    labelLarge=TextStyle(fontSize=14.sp,lineHeight=20.sp,fontWeight=FontWeight.Medium))

private fun paperColors(dark: Boolean)=if(dark) darkColorScheme(
    primary=Color(0xFFBCCBDD),onPrimary=Color(0xFF243344),primaryContainer=Color(0xFF354355),onPrimaryContainer=Color(0xFFE1E8F0),
    secondary=Color(0xFFC9C4BD),onSecondary=Color(0xFF33312D),secondaryContainer=Color(0xFF46433E),onSecondaryContainer=Color(0xFFEAE5DE),
    tertiary=Color(0xFFD5C4B3),onTertiary=Color(0xFF3D3025),tertiaryContainer=Color(0xFF534336),onTertiaryContainer=Color(0xFFF0E3D6),
    background=Color(0xFF181A1E),onBackground=Color(0xFFEAE7E2),surface=Color(0xFF22252A),onSurface=Color(0xFFEAE7E2),
    surfaceVariant=Color(0xFF35383D),onSurfaceVariant=Color(0xFFC8C6C2),outline=Color(0xFF96938D),outlineVariant=Color(0xFF44464B),
    surfaceContainer=Color(0xFF282B30),surfaceContainerLow=Color(0xFF22252A),surfaceContainerHigh=Color(0xFF303338),surfaceContainerHighest=Color(0xFF35383D)
) else lightColorScheme(
    primary=Color(0xFF526274),onPrimary=Color.White,primaryContainer=Color(0xFFE2E8EF),onPrimaryContainer=Color(0xFF293749),
    secondary=Color(0xFF655F57),onSecondary=Color.White,secondaryContainer=Color(0xFFEAE5DE),onSecondaryContainer=Color(0xFF39342E),
    tertiary=Color(0xFF756350),onTertiary=Color.White,tertiaryContainer=Color(0xFFF0E5D8),onTertiaryContainer=Color(0xFF493A2D),
    background=Color(0xFFF5F3EF),onBackground=Color(0xFF292D32),surface=Color(0xFFFFFEFB),onSurface=Color(0xFF292D32),
    surfaceVariant=Color(0xFFEAE6E0),onSurfaceVariant=Color(0xFF5D6065),outline=Color(0xFF7C7E82),outlineVariant=Color(0xFFD8D4CD),
    surfaceContainer=Color(0xFFEEEBE5),surfaceContainerLow=Color(0xFFF6F3EE),surfaceContainerHigh=Color(0xFFE8E5DF),surfaceContainerHighest=Color(0xFFE2DFD9)
)

internal fun deskColors(dark:Boolean)=paperColors(dark)

@Composable internal fun DeskAppTheme(dark:Boolean,content:@Composable ()->Unit) {
    val colors=remember(dark) {deskColors(dark)}
    MaterialTheme(colorScheme=colors,typography=deskTypography,shapes=deskShapes) {
        Surface(Modifier.fillMaxSize(),color=colors.background,content=content)
    }
}

@Composable internal fun DeskHeader(
    title:String,subtitle:String,connected:Boolean?=null,quoteCredit:String="",onQuoteClick:(()->Unit)?=null,
    quoteBusy:Boolean=false,footer:(@Composable ()->Unit)?=null,
    onNotifications:(()->Unit)?=null,notificationDot:Boolean=false
) {
    val colors=MaterialTheme.colorScheme
    val dark=colors.background.luminance()<.3f
    val corners=RoundedCornerShape(20.dp)
    Column(Modifier.fillMaxWidth().clip(corners)) {
        Box(Modifier.fillMaxWidth().heightIn(min=112.dp)) {
            if(!dark) {
                Image(painterResource(R.drawable.mydesk_paper_header),contentDescription=null,
                    contentScale=ContentScale.Crop,modifier=Modifier.matchParentSize())
            }
            Column(Modifier.fillMaxWidth().padding(horizontal=17.dp,vertical=13.dp),
                verticalArrangement=Arrangement.spacedBy(8.dp)) {
                if(onNotifications==null) {
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                        Spacer(Modifier.weight(1f))
                        Text(title,Modifier.semantics {heading()},textAlign=TextAlign.Center,
                            style=MaterialTheme.typography.headlineSmall.copy(fontSize=21.sp),color=colors.onSurface)
                        Spacer(Modifier.weight(1f))
                    }
                } else Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(9.dp)) {
                    DeskThemeMark()
                    Text(title,Modifier.weight(1f).semantics {heading()},
                        style=MaterialTheme.typography.headlineSmall.copy(fontSize=21.sp),
                        color=colors.onSurface,maxLines=1)
                    Box {
                        IconButton(onClick=onNotifications,modifier=Modifier.size(38.dp)) {
                            Icon(Icons.Default.Notifications,"通知",tint=colors.onSurface,modifier=Modifier.size(23.dp))
                        }
                        if(notificationDot) Box(Modifier.align(Alignment.TopEnd).padding(top=5.dp,end=5.dp)
                            .size(8.dp).clip(RoundedCornerShape(50)).background(Color(0xFFE34F54)))
                    }
                }
                if(subtitle.isNotEmpty()) Column(
                    Modifier.fillMaxWidth().then(if(onQuoteClick!=null) Modifier.heightIn(min=38.dp)
                        .clickable(enabled=!quoteBusy,role=Role.Button,onClickLabel="换一句诗词",onClick=onQuoteClick) else Modifier),
                    verticalArrangement=Arrangement.spacedBy(2.dp)) {
                    Text(subtitle,modifier=Modifier.fillMaxWidth(),textAlign=TextAlign.Start,
                        color=colors.onSurface,style=MaterialTheme.typography.bodyMedium,maxLines=2)
                    if(quoteCredit.isNotEmpty()) Text(quoteCredit,modifier=Modifier.fillMaxWidth(),
                        textAlign=TextAlign.Start,color=colors.onSurfaceVariant,style=MaterialTheme.typography.labelSmall)
                }
                if(connected==false) Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.CenterStart) {
                    ConnectionStatus(false)
                }
            }
        }
        if(footer!=null) {
            val footerColor=MaterialTheme.colorScheme.surfaceContainer
            Column(Modifier.fillMaxWidth().background(footerColor)) {
                HorizontalDivider(Modifier.padding(horizontal=14.dp),color=colors.outlineVariant.copy(alpha=.65f))
                footer()
            }
        }
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun DeskAppearanceSheet(graph:AppGraph,state:HomeState,onClose:()->Unit) {
    DeskModalSheet(onDismissRequest=onClose) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=20.dp,vertical=12.dp),
            verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text("暖白 · Paper",Modifier.weight(1f).semantics {heading()},style=MaterialTheme.typography.titleMedium)
                IconButton(onClose) {Icon(Icons.Default.Close,"关闭")}
            }
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                val modes=listOf("system" to "跟随系统","light" to "浅色","dark" to "深色")
                modes.forEachIndexed {index,(key,label)->
                    SegmentedButton(
                        selected=state.theme==key,onClick={graph.setTheme(key)},icon={},
                        shape=SegmentedButtonDefaults.itemShape(index,modes.size)
                    ) {Text(label)}
                }
            }
        }
    }
}
