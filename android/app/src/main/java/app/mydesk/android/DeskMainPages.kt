package app.mydesk.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.mergeDescendants
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal object DeskPage {
    const val WORKBENCH=0
    const val REMINDERS=1
    const val TOOLS=2
    const val COUNT=3
    val titles=listOf("MyDesk","提醒","工具")
}

@Composable internal fun DeskMainPages(state: PagerState,modifier: Modifier=Modifier,
    userScrollEnabled: Boolean=true,content: @Composable (Int)->Unit) {
    HorizontalPager(state=state,modifier=modifier,key={it},beyondViewportPageCount=1,
        userScrollEnabled=userScrollEnabled) {page->content(page)}
}

@Composable internal fun DeskMainTabs(selectedPage:Int,onSelect:(Int)->Unit,modifier:Modifier=Modifier,onAssistant:()->Unit={}) {
    val skin=LocalDeskSkin.current
    val colors=MaterialTheme.colorScheme
    val glass=skin=="glass"
    val dockShape=when(skin) {
        "air" -> RoundedCornerShape(topStart=24.dp,topEnd=24.dp)
        "iris" -> RoundedCornerShape(topStart=25.dp,topEnd=25.dp,bottomEnd=9.dp,bottomStart=25.dp)
        "glass" -> RoundedCornerShape(28.dp)
        "ink" -> RoundedCornerShape(topStart=15.dp,topEnd=15.dp)
        else -> RoundedCornerShape(topStart=20.dp,topEnd=20.dp)
    }
    val dockColor=when(skin) {
        "glass" -> Color(0xFF102844).copy(alpha=.96f)
        "ink" -> Color(0xFF102B25)
        "iris" -> Color(0xFFF1ECF8)
        "air" -> Color(0xFFF8FCFF)
        else -> Color(0xFFFAF4EA)
    }
    val dockBorder=when(skin) {
        "glass" -> BorderStroke(1.dp,Color(0xFF56DFFF).copy(alpha=.48f))
        "ink" -> BorderStroke(1.dp,Color(0xFF7DBA98).copy(alpha=.24f))
        else -> deskPanelBorder(skin)
    }
    val outer=if(glass) modifier.navigationBarsPadding().padding(horizontal=13.dp,vertical=7.dp)
        .shadow(8.dp,dockShape) else modifier.navigationBarsPadding()
    Surface(modifier=outer.fillMaxWidth(),shape=dockShape,color=dockColor,border=dockBorder,tonalElevation=0.dp) {
        Row(Modifier.fillMaxWidth().height(66.dp).padding(horizontal=5.dp,vertical=4.dp),
            horizontalArrangement=Arrangement.spacedBy(2.dp),verticalAlignment=Alignment.CenterVertically) {
            val pages=listOf(DeskPage.WORKBENCH,DeskPage.REMINDERS,null,DeskPage.TOOLS)
            val titles=listOf("工作台","提醒","MyAgent","工具")
            pages.forEachIndexed {index,page->
                val selected=selectedPage==page
                val activate={if(page==null) onAssistant() else onSelect(page)}
                val activeColor=when(skin) {
                    "paper" -> Color(0xFF67452F)
                    "air" -> Color(0xFF1677D2)
                    "iris" -> Color(0xFF7547BD)
                    "glass" -> Color(0xFF19C7F2)
                    else -> Color(0xFF3BB77B)
                }
                val inactive=if(glass || skin=="ink") Color(0xFFC8D9D2) else colors.onSurfaceVariant
                val itemShape=when(skin) {
                    "iris" -> RoundedCornerShape(topStart=15.dp,topEnd=15.dp,bottomEnd=5.dp,bottomStart=15.dp)
                    "glass" -> RoundedCornerShape(17.dp)
                    "ink" -> RoundedCornerShape(12.dp)
                    else -> RoundedCornerShape(17.dp)
                }
                Box(Modifier.weight(1f).fillMaxHeight().clip(itemShape)
                    .selectable(selected,role=Role.Tab,onClick=activate).semantics(mergeDescendants=true) {},
                    contentAlignment=Alignment.Center) {
                    if(selected && skin=="glass") Box(Modifier.fillMaxSize(.94f).clip(itemShape)
                        .background(Brush.linearGradient(listOf(Color(0xFF087DAF),Color(0xFF16D7F6))))
                        .border(1.dp,Color(0xFF8CEEFF),itemShape))
                    else if(selected && skin=="ink") Box(Modifier.fillMaxSize(.94f).clip(itemShape)
                        .background(Color(0xFF236B4D)))
                    else if(selected && skin=="air") Box(Modifier.fillMaxSize(.94f).clip(itemShape)
                        .background(Color(0xFFE4F1FD)))
                    else if(selected && skin=="iris") Box(Modifier.fillMaxSize(.94f).clip(itemShape)
                        .background(Color(0xFFE5D9F5)))
                    Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(2.dp)) {
                        val tint=if(selected) activeColor else inactive
                        when(page) {
                            DeskPage.WORKBENCH->Icon(Icons.Default.Home,null,Modifier.size(22.dp),tint=tint)
                            DeskPage.REMINDERS->Icon(Icons.AutoMirrored.Filled.List,null,Modifier.size(22.dp),tint=tint)
                            DeskPage.TOOLS->Icon(painterResource(R.drawable.desk_tools),null,Modifier.size(22.dp),tint=tint)
                            else->Icon(painterResource(R.drawable.desk_assist),null,Modifier.size(22.dp),tint=tint)
                        }
                        Text(titles[index],maxLines=1,overflow=TextOverflow.Ellipsis,
                            style=MaterialTheme.typography.labelSmall,color=tint)
                    }
                }
            }
        }
    }
}
