package app.mydesk.android

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// The same inks are used for Compose surfaces and RemoteViews, including explicit theme overrides.
@Immutable
internal class PaperStock(val night: Boolean) {
    val desk = if(night) Color(0xFF211F1D) else Color(0xFFF5F3ED)
    val page = if(night) Color(0xFF2D2A27) else Color(0xFFFFFEF9)
    val ink = if(night) Color(0xFFF2EDE3) else Color(0xFF2B302F)
    val muted = if(night) Color(0xFFC7BFB2) else Color(0xFF5C625F)
    val blue = if(night) Color(0xFFABD3DE) else Color(0xFF345C70)
    val accent = if(night) Color(0xFFEDB475) else Color(0xFF8C432C)
    val warning = if(night) Color(0xFFFF9B96) else Color(0xFFA12C31)
    val rule = if(night) Color(0xFF554E47) else Color(0xFFDDD8CB)
    val slip = if(night) Color(0xFF40332B) else Color(0xFFF6EBDB)
    val swallow = if(night) R.drawable.paper_nav_agent_night else R.drawable.paper_nav_agent
}

private val morning = PaperStock(false)
private val reading = PaperStock(true)

@Composable
internal fun paperStock(): PaperStock = paperStock(MaterialTheme.colorScheme.background.luminance()<.3f)

internal fun paperStock(dark:Boolean): PaperStock = if(dark) reading else morning

@Composable
internal fun PaperHeader(title: String, text: String, credit: String, onQuote: (() -> Unit)?, busy: Boolean,
                         notices: (()->Unit)?, unread: Boolean, footer: (@Composable ()->Unit)?) {
    val stock=paperStock()
    val large=LocalDensity.current.fontScale>1.2f
    val ink=if(stock.night) Color(0xFFFFF2DE) else Color(0xFF292C30)
    val sheet=if(stock.night) Color(0xFF251F1C) else Color(0xFFF9EEDC)
    val art=if(stock.night) R.drawable.paper_home_night else R.drawable.paper_home_dawn
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))) {
        Box(Modifier.fillMaxWidth().heightIn(min=127.dp)) {
            Image(painterResource(art),null,Modifier.matchParentSize()
                .testTag(if(stock.night)"paper-night" else "paper-dawn"),
                alignment=BiasAlignment(1f,if(stock.night).12f else .28f),contentScale=ContentScale.Crop)
            // The text column can grow for long verses. Keep an opaque reading area over the ridge.
            val wide=large || text.length>24 || credit.length>28
            val backdrop=remember(wide,sheet) {
                val wash=if(stock.night) .46f else .12f
                if(wide) Brush.horizontalGradient(0f to sheet.copy(alpha=.95f), .74f to sheet.copy(alpha=.88f),
                    1f to sheet.copy(alpha=0f))
                else Brush.horizontalGradient(0f to sheet.copy(alpha=wash), .61f to sheet.copy(alpha=wash),
                    .73f to sheet.copy(alpha=0f))
            }
            Spacer(Modifier.matchParentSize().background(backdrop))
            var clipped by remember(text,credit) {mutableStateOf(false)}
            var sourceClipped by remember(text,credit) {mutableStateOf(false)}
            Column(Modifier.align(Alignment.TopStart).fillMaxWidth(if(wide).79f else .61f)
                .padding(start=15.dp,top=12.dp,bottom=10.dp)) {
                Text(title,Modifier.semantics {heading()},fontFamily=FontFamily.Serif,fontWeight=FontWeight.Bold,
                    fontSize=24.sp,lineHeight=30.sp,color=ink)
                val tap=if(onQuote==null)Modifier else Modifier.clickable(enabled=!busy,role=Role.Button,
                    onClickLabel="换一句诗词",onClick=onQuote)
                val reveal=remember { Animatable(1f) }
                var lastQuote by remember { mutableStateOf(text) }
                LaunchedEffect(text) {
                    if(text!=lastQuote) {
                        lastQuote=text
                        reveal.snapTo(0f)
                        reveal.animateTo(1f,tween(180))
                    }
                }
                Column(Modifier.fillMaxWidth().then(tap).heightIn(min=48.dp).padding(top=6.dp)
                    .graphicsLayer {
                        alpha=.72f+.28f*reveal.value
                        translationY=(1f-reveal.value)*2.dp.toPx()
                    },
                    verticalArrangement=Arrangement.spacedBy(3.dp)) {
                    Text(text,color=ink,fontSize=15.sp,lineHeight=22.sp,fontFamily=FontFamily.Serif,
                        minLines=2,maxLines=2,overflow=TextOverflow.Ellipsis,onTextLayout={clipped=it.hasVisualOverflow})
                    Text(credit,color=ink.copy(alpha=.88f),fontSize=11.sp,lineHeight=16.sp,
                        maxLines=1,overflow=TextOverflow.Ellipsis,onTextLayout={sourceClipped=it.hasVisualOverflow})
                }
            }
            if(clipped || sourceClipped) FullVerseButton(text,credit,Modifier.align(Alignment.BottomEnd))
            if(notices!=null) Box(Modifier.align(Alignment.TopEnd).padding(top=3.dp,end=4.dp)) {
                IconButton(notices) {
                    Box(Modifier.size(33.dp).background(stock.page.copy(alpha=.91f),CircleShape),
                        contentAlignment=Alignment.Center) {
                        Image(painterResource(R.drawable.paper_bell),"通知",Modifier.size(23.dp))
                    }
                }
                if(unread) Box(Modifier.align(Alignment.TopEnd).padding(top=7.dp,end=8.dp)
                    .size(8.dp).background(Color(0xFFB83D2A),CircleShape))
            }
        }
        if(footer!=null) {
            Box(Modifier.fillMaxWidth().background(stock.page).border(
                1.dp,stock.rule,RoundedCornerShape(bottomStart=10.dp,bottomEnd=10.dp))) {footer()}
        }
    }
}

@Composable
internal fun PaperIp(state:LocalIpState,refresh:()->Unit,openDetails:()->Unit) {
    val stock=paperStock()
    val result=state.preferredExit
    val color=when {
        state.busy -> stock.accent
        result==null -> stock.warning
        else -> stock.blue
    }
    Row(Modifier.fillMaxWidth().padding(start=13.dp,end=5.dp),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        FlowRow(Modifier.weight(1f).clickable(onClickLabel="查看出口详情",onClick=openDetails)
            .heightIn(min=48.dp).padding(vertical=6.dp),horizontalArrangement=Arrangement.spacedBy(9.dp),
            verticalArrangement=Arrangement.spacedBy(2.dp,Alignment.CenterVertically),
            itemVerticalAlignment=Alignment.CenterVertically) {
            if(result!=null) {
                Text("本机 IP",color=stock.muted,style=MaterialTheme.typography.labelMedium)
                Text(result.location.ifBlank {result.endpoint.label},style=MaterialTheme.typography.bodySmall,color=stock.muted)
                Text(result.ip,color=stock.ink,fontWeight=FontWeight.SemiBold,
                    style=MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings="tnum"))
            } else Text(if(state.busy)"正在检测出口 IP…" else "出口 IP 暂不可用",
                color=color,style=MaterialTheme.typography.bodySmall)
        }
        IconButton(onClick=refresh,enabled=!state.busy,modifier=Modifier.size(48.dp,40.dp)) {
            Icon(painterResource(R.drawable.paper_refresh),"重新检测出口 IP",Modifier.size(19.dp),
                tint=if(state.busy)stock.muted else color)
        }
    }
}

@Composable
internal fun PaperIndexLabel(text:String,active:Boolean,modifier:Modifier=Modifier,filter:Boolean=false) {
    val stock=paperStock()
    val style=if(filter) MaterialTheme.typography.titleSmall else MaterialTheme.typography.labelMedium
    // Keep each short index label intact when the user enlarges the system font.
    val autoSize=if(LocalDensity.current.fontScale>1.25f)
        TextAutoSize.StepBased(minFontSize=8.sp,maxFontSize=style.fontSize,stepSize=.5.sp) else null
    BasicText(text,modifier,style=style.copy(color=if(active)stock.accent else stock.muted,
        fontWeight=if(active)FontWeight.Bold else FontWeight.Medium),maxLines=1,autoSize=autoSize)
}

@Composable
internal fun PaperTabs(selected:Int,onSelect:(Int)->Unit,modifier:Modifier,onAssistant:()->Unit) {
    val stock=paperStock()
    Surface(modifier.fillMaxWidth(),color=stock.page) {
        Column(Modifier.navigationBarsPadding()) {
            HorizontalDivider(color=stock.rule)
            Row(Modifier.fillMaxWidth().padding(horizontal=6.dp).selectableGroup(),
                verticalAlignment=Alignment.CenterVertically) {
                @Composable fun RowScope.item(page:Int?,label:String,normal:Int,chosen:Int=normal) {
                    val active=selected==page
                    val lift by animateFloatAsState(if(active)1f else 0f,tween(170),label="paperIndex")
                    val action=if(page==null) Modifier.clickable(role=Role.Button,onClick=onAssistant)
                        else Modifier.selectable(active,role=Role.Tab) { onSelect(page) }
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(6.dp)).then(action)
                        .padding(bottom=6.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                        Box(Modifier.width(56.dp).height(46.dp),contentAlignment=Alignment.Center) {
                            Box(Modifier.matchParentSize().graphicsLayer {alpha=lift}
                                .background(stock.slip,CutCornerShape(bottomEnd=9.dp)))
                            Spacer(Modifier.align(Alignment.TopCenter).size(25.dp,2.dp)
                                .graphicsLayer {scaleX=lift}.background(stock.accent))
                            val swallowTag=if(page==null) Modifier.testTag(if(stock.night)"paper-swallow-night" else "paper-swallow-day") else Modifier
                            Image(painterResource(if(active)chosen else normal),null,swallowTag
                                .size(if(page==null)39.dp else 33.dp).graphicsLayer {
                                    translationY=(1f-lift)*1.8.dp.toPx()
                                })
                        }
                        PaperIndexLabel(label,active)
                    }
                }
                item(DeskPage.WORKBENCH,"工作台",R.drawable.paper_nav_home,R.drawable.paper_nav_home_active)
                item(DeskPage.REMINDERS,"提醒",R.drawable.paper_nav_reminder,R.drawable.paper_nav_reminder_active)
                item(null,"MyAgent",stock.swallow)
                item(DeskPage.TOOLS,"工具",R.drawable.paper_nav_tools,R.drawable.paper_nav_tools_active)
            }
        }
    }
}
