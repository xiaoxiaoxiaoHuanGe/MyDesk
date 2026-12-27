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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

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

private fun paperColors(dark:Boolean): ColorScheme {
    val stock=paperStock(dark)
    val sheet=if(dark) darkColorScheme(
        primaryContainer=Color(0xFF2B4148),onPrimaryContainer=Color(0xFFD5F2F6),
        secondary=Color(0xFFD6C2B0),onSecondary=Color(0xFF3A3027),
        secondaryContainer=Color(0xFF483D32),onSecondaryContainer=Color(0xFFF8E9D8),
        surfaceVariant=Color(0xFF403B36),outline=Color(0xFFADA396),
        surfaceContainerLowest=Color(0xFF1D1B19),surfaceContainerLow=Color(0xFF282522),
        surfaceContainer=stock.page,surfaceContainerHigh=Color(0xFF34302C),
        surfaceContainerHighest=Color(0xFF403B36)
    ) else lightColorScheme(
        primaryContainer=Color(0xFFDEEBEE),onPrimaryContainer=Color(0xFF1C3F4D),
        secondary=Color(0xFF655B4F),onSecondary=Color.White,
        secondaryContainer=Color(0xFFEDE6D9),onSecondaryContainer=Color(0xFF40382E),
        surfaceVariant=Color(0xFFEBE7DE),outline=Color(0xFF837B70),
        surfaceContainerLowest=Color.White,surfaceContainerLow=Color(0xFFF9F7F0),
        surfaceContainer=Color(0xFFF0ECE3),surfaceContainerHigh=Color(0xFFEBE7DE),
        surfaceContainerHighest=Color(0xFFE3DED2)
    )
    return sheet.copy(
        primary=stock.blue,onPrimary=if(dark)stock.desk else Color.White,
        secondaryContainer=stock.slip,onSecondaryContainer=stock.accent,
        tertiary=stock.accent,onTertiary=if(dark)stock.desk else Color.White,
        tertiaryContainer=stock.slip,onTertiaryContainer=stock.ink,
        background=stock.desk,onBackground=stock.ink,surface=stock.page,onSurface=stock.ink,
        onSurfaceVariant=stock.muted,outlineVariant=stock.rule,error=stock.warning,
        surfaceTint=stock.blue
    )
}

internal fun deskColors(dark:Boolean)=paperColors(dark)

internal val LocalDeskStyle = staticCompositionLocalOf { DeskStyle.PAPER }
@Composable internal fun isHarbor() = LocalDeskStyle.current == DeskStyle.HARBOR

@Composable internal fun DeskAppTheme(dark:Boolean,style:DeskStyle=DeskStyle.PAPER,content:@Composable ()->Unit) {
    val colors=remember(dark,style) {styleColors(style,dark)}
    CompositionLocalProvider(LocalDeskStyle provides style) {
        MaterialTheme(colorScheme=colors,typography=deskTypography,shapes=deskShapes) {
            Surface(Modifier.fillMaxSize(),color=colors.background,content=content)
        }
    }
}

@Composable internal fun FullVerseButton(verse:String,credit:String,modifier:Modifier) {
    var open by remember(verse) { mutableStateOf(false) }
    val colors=MaterialTheme.colorScheme
    TextButton({open=true},modifier=modifier.padding(end=4.dp,bottom=1.dp),
        colors=ButtonDefaults.textButtonColors(containerColor=colors.surface.copy(alpha=.94f)),
        contentPadding=PaddingValues(horizontal=10.dp,vertical=6.dp)) {
        Text("全文",style=MaterialTheme.typography.labelMedium)
    }
    if(open)AlertDialog(onDismissRequest={open=false},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(14.dp)) {
            Text(verse,style=MaterialTheme.typography.bodyLarge)
            if(credit.isNotBlank())Text(credit,style=MaterialTheme.typography.bodySmall)
        }
    },confirmButton={TextButton({open=false}){Text("关闭")}})
}

@Composable internal fun DeskHeader(
    title:String,subtitle:String,connected:Boolean?=null,quoteCredit:String="",onQuoteClick:(()->Unit)?=null,
    quoteBusy:Boolean=false,footer:(@Composable ()->Unit)?=null,
    onNotifications:(()->Unit)?=null,notificationDot:Boolean=false
) {
    if(isPrism() && (onNotifications!=null || connected==null)) {
        PrismHeader(title,subtitle,quoteCredit,onQuoteClick,quoteBusy,onNotifications,notificationDot,footer)
        return
    }
    if (onNotifications != null) {
        if (isHarbor()) HarborHeader(title,subtitle,quoteCredit,onQuoteClick,quoteBusy,onNotifications,notificationDot,footer)
        else PaperHeader(title,subtitle,quoteCredit,onQuoteClick,quoteBusy,onNotifications,notificationDot,footer)
        return
    }
    if(!isHarbor() && connected==null) {
        PaperHeader(title,subtitle,quoteCredit,onQuoteClick,quoteBusy,null,false,footer)
        return
    }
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
                Text(title,Modifier.fillMaxWidth().semantics {heading()},textAlign=TextAlign.Center,
                    style=MaterialTheme.typography.headlineSmall.copy(fontSize=21.sp),color=colors.onSurface)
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
                Text("外观主题",Modifier.weight(1f).semantics {heading()},style=MaterialTheme.typography.titleMedium)
                IconButton(onClose) {DeskSymbol(Icons.Default.Close,R.drawable.harbor_close,"关闭")}
            }
            Column(Modifier.fillMaxWidth().selectableGroup(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                for (option in DeskStyle.entries) {
                    val chosen=option==state.style
                    val colors=MaterialTheme.colorScheme
                    Surface(
                        modifier=Modifier.fillMaxWidth().clip(deskPanelShape()).selectable(
                            selected=chosen, role=Role.RadioButton, onClick={ graph.setStyle(option) }),
                        shape=deskPanelShape(), color=colors.surfaceContainer,
                        border=androidx.compose.foundation.BorderStroke(
                            if(chosen) 1.5.dp else 1.dp, if(chosen) colors.primary else colors.outlineVariant)
                    ) {
                        Row(Modifier.padding(10.dp),verticalAlignment=Alignment.CenterVertically,
                            horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                            val preview=if(option==DeskStyle.PRISM) PrismArt.BANNER.resource(!chosen || prismDark())
                                else if(option==DeskStyle.HARBOR) R.drawable.harbor_home_night
                                else if(chosen && paperStock().night) R.drawable.paper_home_night else R.drawable.paper_home_dawn
                            Image(painterResource(preview),null,Modifier.size(82.dp,50.dp).clip(RoundedCornerShape(11.dp)),
                                contentScale=ContentScale.Crop,alignment=Alignment.CenterEnd)
                            Text(option.title,Modifier.weight(1f),style=MaterialTheme.typography.titleSmall)
                            RadioButton(selected=chosen,onClick=null)
                        }
                    }
                }
            }
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                val modes=if(state.style==DeskStyle.PRISM)
                    listOf("system" to "跟随系统","light" to "原光","dark" to "深空")
                    else listOf("system" to "跟随系统","light" to "浅色","dark" to "深色")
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
