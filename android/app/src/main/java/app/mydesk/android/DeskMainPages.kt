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
    val colors=MaterialTheme.colorScheme
    val dockShape=RoundedCornerShape(topStart=20.dp,topEnd=20.dp)
    val dockColor=colors.surface
    val dockBorder=deskPanelBorder()
    val outer=modifier.navigationBarsPadding()
    Surface(modifier=outer.fillMaxWidth(),shape=dockShape,color=dockColor,border=dockBorder,tonalElevation=0.dp) {
        Row(Modifier.fillMaxWidth().height(66.dp).padding(horizontal=5.dp,vertical=4.dp),
            horizontalArrangement=Arrangement.spacedBy(2.dp),verticalAlignment=Alignment.CenterVertically) {
            val pages=listOf(DeskPage.WORKBENCH,DeskPage.REMINDERS,null,DeskPage.TOOLS)
            val titles=listOf("工作台","提醒","MyAgent","工具")
            pages.forEachIndexed {index,page->
                val selected=selectedPage==page
                val activate={if(page==null) onAssistant() else onSelect(page)}
                val activeColor=colors.tertiary
                val inactive=colors.onSurfaceVariant
                val itemShape=RoundedCornerShape(17.dp)
                Box(Modifier.weight(1f).fillMaxHeight().clip(itemShape)
                    .selectable(selected,role=Role.Tab,onClick=activate).semantics(mergeDescendants=true) {},
                    contentAlignment=Alignment.Center) {
                    if(selected) Box(Modifier.fillMaxSize(.94f).clip(itemShape).background(colors.tertiaryContainer))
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
