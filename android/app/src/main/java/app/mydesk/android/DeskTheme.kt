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
import androidx.compose.material.icons.filled.Settings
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

internal val LocalDeskSkin=compositionLocalOf { "paper" }
internal val deskSkins=listOf("paper","air","iris","glass","ink")
internal fun deskSkinTitle(skin:String) = when(skin) {
    "air" -> "晴空"
    "iris" -> "鸢尾"
    "glass" -> "浮光"
    "ink" -> "松间"
    else -> "暖白"
}

private data class Palette(
    val accent:Color, val onAccent:Color, val accentSoft:Color, val background:Color,
    val sheet:Color, val text:Color, val muted:Color, val border:Color, val detail:Color
)

internal fun deskColors(dark:Boolean,skin:String="paper"):ColorScheme {
    val base=paperColors(dark)
    val p=when(skin) {
        "air" -> if(dark) Palette(Color(0xFF94C3FF),Color(0xFF12283E),Color(0xFF254971),
            Color(0xFF111922),Color(0xFF202C39),Color(0xFFEDF6FF),Color(0xFFB3C6D9),Color(0xFF354659),Color(0xFF96E7E3))
        else Palette(Color(0xFF185FBB),Color.White,Color(0xFFDAEAFF),Color(0xFFEFF4FA),Color.White,
            Color(0xFF14283B),Color(0xFF50667B),Color(0xFFDDE8F1),Color(0xFF156372))
        "iris" -> if(dark) Palette(Color(0xFFD1BAFF),Color(0xFF302053),Color(0xFF493576),
            Color(0xFF191721),Color(0xFF2D273B),Color(0xFFF1EBFF),Color(0xFFC9C2D9),Color(0xFF4B455A),Color(0xFFF6BCDE))
        else Palette(Color(0xFF5B4199),Color.White,Color(0xFFE6DBFF),Color(0xFFF7F4FF),Color(0xFFF0ECFB),
            Color(0xFF241E36),Color(0xFF56506A),Color(0xFFCEC4DF),Color(0xFF6E365E))
        "glass" -> if(dark) Palette(Color(0xFFACC8FF),Color(0xFF182744),Color(0xFF384F83),
            Color(0xFF171D30),Color(0xFF202840),Color(0xFFF1F5FF),Color(0xFFC1CCE6),Color(0xFF455069),Color(0xFF95E5E2))
        else Palette(Color(0xFF264DA7),Color.White,Color(0xFFDCE6FF),Color(0xFFEDF2FB),Color(0xFFFCFDFF),
            Color(0xFF151C31),Color(0xFF4E5C76),Color(0xFFCCD6EC),Color(0xFF146766))
        "ink" -> if(dark) Palette(Color(0xFFA6D6BD),Color(0xFF102E24),Color(0xFF314E45),
            Color(0xFF131F1D),Color(0xFF1F302D),Color(0xFFEDF5ED),Color(0xFFBED0C7),Color(0xFF3C5149),Color(0xFFF7AB84))
        else Palette(Color(0xFF245A50),Color(0xFFFFFEF8),Color(0xFFD8E7DD),Color(0xFFF0F2EA),Color(0xFFFFFEF9),
            Color(0xFF142F2B),Color(0xFF4E625D),Color(0xFFD1DED0),Color(0xFFA7492C))
        else -> return base
    }
    return base.copy(
        primary=p.accent,onPrimary=p.onAccent,primaryContainer=p.accentSoft,onPrimaryContainer=p.text,
        secondary=p.accent,onSecondary=p.onAccent,secondaryContainer=p.accentSoft,onSecondaryContainer=p.text,
        tertiary=p.detail,onTertiary=p.onAccent,tertiaryContainer=lerp(p.sheet,p.detail,0.15f),onTertiaryContainer=p.text,
        background=p.background,onBackground=p.text,surface=p.sheet,onSurface=p.text,
        surfaceVariant=lerp(p.sheet,p.accentSoft,.65f),onSurfaceVariant=p.muted,outline=lerp(p.muted,p.border,.28f),
        outlineVariant=p.border,surfaceTint=p.accent,inversePrimary=p.accentSoft,inverseSurface=p.text,
        inverseOnSurface=p.sheet,surfaceContainerLowest=p.sheet,surfaceContainerLow=lerp(p.sheet,p.accentSoft,.25f),
        surfaceContainer=lerp(p.sheet,p.accentSoft,.4f),surfaceContainerHigh=lerp(p.sheet,p.accentSoft,.55f),
        surfaceContainerHighest=lerp(p.sheet,p.accentSoft,.78f),surfaceDim=lerp(p.sheet,p.border,.5f),
        surfaceBright=p.sheet
    )
}

private fun shapesFor(skin:String):Shapes=when(skin) {
    "air" -> Shapes(RoundedCornerShape(10.dp),RoundedCornerShape(14.dp),RoundedCornerShape(22.dp),
        RoundedCornerShape(27.dp),RoundedCornerShape(32.dp))
    "iris" -> Shapes(RoundedCornerShape(6.dp),RoundedCornerShape(10.dp),RoundedCornerShape(14.dp),
        RoundedCornerShape(23.dp),RoundedCornerShape(30.dp))
    "glass" -> Shapes(RoundedCornerShape(10.dp),RoundedCornerShape(12.dp),RoundedCornerShape(20.dp),
        RoundedCornerShape(24.dp),RoundedCornerShape(28.dp))
    "ink" -> Shapes(RoundedCornerShape(6.dp),RoundedCornerShape(9.dp),RoundedCornerShape(12.dp),
        RoundedCornerShape(17.dp),RoundedCornerShape(20.dp))
    else -> deskShapes
}

private fun typographyFor(skin:String):Typography=when(skin) {
    "ink" -> deskTypography.copy(
        headlineSmall=deskTypography.headlineSmall.copy(fontFamily=FontFamily.Serif,letterSpacing=.5.sp),
        titleMedium=deskTypography.titleMedium.copy(fontFamily=FontFamily.Serif,letterSpacing=1.sp),
        titleSmall=deskTypography.titleSmall.copy(fontFamily=FontFamily.Serif,fontWeight=FontWeight.SemiBold))
    "air","iris" -> deskTypography.copy(headlineSmall=deskTypography.headlineSmall.copy(
        fontWeight=FontWeight.Medium,letterSpacing=(-.5).sp,fontSize=26.sp))
    "glass" -> deskTypography.copy(titleMedium=deskTypography.titleMedium.copy(letterSpacing=(-.3).sp))
    else -> deskTypography
}

private fun glassBackdrop(dark:Boolean)=Modifier.drawWithCache {
    val spots=listOf(
        Brush.radialGradient(listOf(if(dark) Color(0xFF264678) else Color(0xFFA2CEFB),Color.Transparent),
            center=Offset(size.width*.96f,size.height*.05f),radius=size.maxDimension*.46f),
        Brush.radialGradient(listOf(if(dark) Color(0xFF403963) else Color(0xFFD0C8FA),Color.Transparent),
            center=Offset(0f,size.height*.4f),radius=size.maxDimension*.52f),
        Brush.radialGradient(listOf(if(dark) Color(0xFF204557) else Color(0xFFB5ECED),Color.Transparent),
            center=Offset(size.width,size.height*.95f),radius=size.maxDimension*.41f))
    onDrawBehind {spots.forEach {drawRect(it)}}
}

@Composable internal fun DeskAppTheme(skin:String,dark:Boolean,content:@Composable ()->Unit) {
    val colors=remember(dark,skin) {deskColors(dark,skin)}
    val shapes=remember(skin) {shapesFor(skin)}
    val text=remember(skin) {typographyFor(skin)}
    CompositionLocalProvider(LocalDeskSkin provides skin) {
        MaterialTheme(colorScheme=colors,typography=text,shapes=shapes) {
            Surface(Modifier.fillMaxSize(),color=colors.background) {
                Box(Modifier.fillMaxSize().then(if(skin=="glass") glassBackdrop(dark) else Modifier),
                    propagateMinConstraints=true) {content()}
            }
        }
    }
}

private fun mountainBackdrop(dark:Boolean)=Modifier.drawWithCache {
    val w=size.width
    val h=size.height
    val hills=List(4) { layer ->
        val points=Path().apply {
            moveTo(0f,h)
            for(x in 0..400) {
                val t=x/400f
                val bank=abs(2*t-1)
                val height=.32f+.1f*sin(25*t+layer*3)+.048f*cos(64*t+layer*6)+.015f*sin(x*.73f+layer)
                lineTo(w*t,h*(.71f+layer*.115f-bank*bank*height))
            }
            lineTo(w,h)
            close()
        }
        val color=if(dark) Color(0xFF79A9A1) else Color(0xFF386C61)
        points to Brush.verticalGradient(listOf(color.copy(alpha=.48f),color.copy(alpha=.11f)),h*.28f,h)
    }
    onDrawBehind {
        drawRect(if(dark) Color(0xFF203833) else Color(0xFFE9F0E7))
        drawCircle(if(dark) Color(0xFFF9DDAE) else Color(0xFFD5815E),size.minDimension*.075f,Offset(w*.75f,h*.34f))
        hills.forEach {(outline,tint)->drawPath(outline,tint)}
    }
}

private fun headerBackdrop(skin:String,dark:Boolean,colors:ColorScheme):Modifier=when(skin) {
    "air" -> Modifier.drawWithCache {
        val bg=Brush.linearGradient(listOf(colors.primaryContainer,colors.surfaceContainerLow))
        onDrawBehind {
            drawRect(bg)
            drawOval(colors.primary.copy(alpha=.09f),Offset(size.width*.27f,-size.height*.55f),Size(size.width*1.12f,size.height*.96f))
            drawOval(colors.tertiary.copy(alpha=.055f),Offset(-size.width*.45f,size.height*.5f),Size(size.width*.96f,size.height))
        }
    }
    "iris" -> Modifier.background(colors.primaryContainer).drawWithCache {
        onDrawBehind {drawCircle(colors.primary.copy(alpha=.09f),size.minDimension*.45f,Offset(size.width*.94f,0f))}
    }
    "glass" -> Modifier.background(Brush.linearGradient(listOf(colors.surface.copy(alpha=.89f),colors.surface.copy(alpha=.48f))))
    "ink" -> mountainBackdrop(dark)
    else -> Modifier.background(if(dark) colors.surfaceContainerHigh else colors.surface)
}

@Composable internal fun DeskHeader(
    title:String,subtitle:String,connected:Boolean?=null,quoteCredit:String="",onQuoteClick:(()->Unit)?=null,
    onAppearance:(()->Unit)?=null,onSettings:(()->Unit)?=null,footer:(@Composable ()->Unit)?=null
) {
    val skin=LocalDeskSkin.current
    val colors=MaterialTheme.colorScheme
    val dark=colors.background.luminance()<.3f
    val corners=when(skin) {
        "iris" -> RoundedCornerShape(30.dp,30.dp,12.dp,30.dp)
        "paper" -> RoundedCornerShape(24.dp)
        else -> MaterialTheme.shapes.large
    }
    val hasActions=onAppearance!=null || onSettings!=null
    Column(Modifier.fillMaxWidth().clip(corners)) {
        Box(Modifier.fillMaxWidth().then(headerBackdrop(skin,dark,colors))) {
            if(!dark && skin=="paper") Image(painterResource(R.drawable.mydesk_paper_header),
                contentDescription=null,contentScale=ContentScale.Crop,modifier=Modifier.matchParentSize())
            Column(Modifier.fillMaxWidth().padding(horizontal=if(hasActions) 8.dp else 22.dp,
                vertical=if(hasActions) 8.dp else 22.dp),verticalArrangement=Arrangement.spacedBy(if(hasActions) 4.dp else 8.dp)) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    if(onAppearance!=null) IconButton(onAppearance) {
                        Icon(painterResource(R.drawable.desk_palette),"外观主题",tint=colors.primary)
                    } else if(hasActions) Spacer(Modifier.width(48.dp))
                    Text(title,modifier=Modifier.weight(1f).semantics {heading()},textAlign=TextAlign.Center,
                        style=MaterialTheme.typography.headlineSmall,color=if(skin=="iris") colors.primary else colors.onSurface)
                    if(onSettings!=null) IconButton(onSettings) {
                        Icon(Icons.Default.Settings,"设置",tint=colors.primary)
                    } else if(hasActions) Spacer(Modifier.width(48.dp))
                }
                if(subtitle.isNotEmpty()) Column(
                    Modifier.fillMaxWidth().then(if(onQuoteClick!=null) Modifier.heightIn(min=48.dp).clickable(onClickLabel="查看一言出处",onClick=onQuoteClick) else Modifier),
                    verticalArrangement=Arrangement.spacedBy(4.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                    Text(subtitle,modifier=Modifier.fillMaxWidth(),textAlign=TextAlign.Center,color=colors.onSurface,
                        style=if(skin=="ink") MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium)
                    if(quoteCredit.isNotEmpty()) Text(quoteCredit,modifier=Modifier.fillMaxWidth(),textAlign=TextAlign.Center,
                        color=if(skin=="ink") colors.onSurface else colors.onSurfaceVariant,style=MaterialTheme.typography.labelSmall)
                }
                if(connected==false) Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center) {ConnectionStatus(false)}
            }
        }
        if(footer!=null) {
            Column(Modifier.fillMaxWidth().background(if(skin=="glass") colors.surface.copy(alpha=.75f) else colors.surfaceContainerLow)) {
                HorizontalDivider(Modifier.padding(horizontal=16.dp),color=colors.outlineVariant)
                footer()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun DeskAppearanceSheet(graph:AppGraph,state:HomeState,onClose:()->Unit) {
    val scope=rememberCoroutineScope()
    var saving by remember {mutableStateOf(false)}
    var error by remember {mutableStateOf(false)}
    DeskModalSheet(onDismissRequest=onClose) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=20.dp,vertical=12.dp),
            verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text("外观主题",Modifier.weight(1f).semantics {heading()},style=MaterialTheme.typography.titleMedium)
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
            if(error) Text("外观设置未能保存，请重试",color=MaterialTheme.colorScheme.error)
            Column(Modifier.fillMaxWidth().selectableGroup(),verticalArrangement=Arrangement.spacedBy(5.dp)) {
                for(skin in deskSkins) {
                    SkinChoice(skin,skin==state.skin) {
                        if(!saving) scope.launch {
                            saving=true
                            try {
                                graph.prefs.skin(skin)
                                onClose()
                            } catch(_:IOException) {
                                error=true
                            } finally {
                                saving=false
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun SkinChoice(skin:String,selected:Boolean,onSelect:()->Unit) {
    val palette=MaterialTheme.colorScheme
    val dark=palette.background.luminance()<.3f
    val sample=remember(skin,dark) {deskColors(dark,skin)}
    val caption=when(skin) {
        "air" -> "轻盈圆角 · 清透蓝"
        "iris" -> "Material 3 · 柔紫与浅莓"
        "glass" -> "半透明层次 · 冰蓝与雾紫"
        "ink" -> "山水留白 · 青黛与朱砂"
        else -> "原有风格 · 暖灰与米白"
    }
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
        .background(if(selected) palette.surfaceContainerHighest else Color.Transparent)
        .selectable(selected,role=Role.RadioButton,onClick=onSelect).padding(horizontal=10.dp,vertical=10.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(65.dp,52.dp).clip(RoundedCornerShape(12.dp)).background(sample.secondaryContainer)
            .then(if(skin=="glass") glassBackdrop(dark) else headerBackdrop(skin,dark,sample)).padding(7.dp)) {
            Box(Modifier.width(23.dp).height(4.dp).background(sample.primary,RoundedCornerShape(4.dp)))
            Column(Modifier.fillMaxWidth().height(22.dp).align(Alignment.BottomStart)
                .background(sample.surface,RoundedCornerShape(if(skin=="iris") 4.dp else 8.dp))
                .padding(6.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                Box(Modifier.fillMaxWidth(.35f).height(3.dp).background(sample.primary))
                Box(Modifier.fillMaxWidth(.82f).height(2.dp).background(sample.onSurfaceVariant))
            }
        }
        Column(Modifier.weight(1f)) {
            Text(deskSkinTitle(skin),style=MaterialTheme.typography.titleSmall)
            Text(caption,color=palette.onSurfaceVariant,style=MaterialTheme.typography.bodySmall)
        }
        if(selected) Icon(Icons.Default.CheckCircle,null,tint=palette.primary)
    }
}

