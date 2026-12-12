package app.mydesk.android

import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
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
    val glass=LocalDeskSkin.current=="glass"
    val placement=if(glass) modifier.navigationBarsPadding().padding(horizontal=14.dp,vertical=8.dp)
        .clip(RoundedCornerShape(32.dp)) else modifier
    NavigationBar(modifier=placement,containerColor=colors.surface.copy(alpha=if(glass) .86f else 1f),
        tonalElevation=0.dp,windowInsets=if(glass) WindowInsets(0,0,0,0) else NavigationBarDefaults.windowInsets) {
        val pages=listOf(DeskPage.WORKBENCH,DeskPage.REMINDERS,null,DeskPage.TOOLS)
        val titles=listOf("工作台","提醒","MyAgent","工具")
        pages.forEachIndexed {index,page->
            NavigationBarItem(selected=selectedPage==page,onClick={if(page==null) onAssistant() else onSelect(page)},
                colors=NavigationBarItemDefaults.colors(selectedIconColor=colors.onSecondaryContainer,
                    selectedTextColor=colors.primary,indicatorColor=colors.secondaryContainer),
                label={Text(titles[index],maxLines=1,overflow=TextOverflow.Ellipsis)},
                icon={when(page) {
                    DeskPage.WORKBENCH->Icon(Icons.Default.Home,null)
                    DeskPage.REMINDERS->Icon(Icons.AutoMirrored.Filled.List,null)
                    DeskPage.TOOLS->Icon(painterResource(R.drawable.desk_tools),null)
                    else->Icon(painterResource(R.drawable.desk_assist),null)
                }})
        }
    }
}
