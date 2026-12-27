package app.mydesk.android

import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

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

@Composable internal fun DeskMainTabs(selectedPage:Int,onSelect:(Int)->Unit,modifier:Modifier=Modifier,observer:AssistantModel?=null,onAssistant:()->Unit={}) {
    if (isPrism()) PrismTabs(selectedPage,onSelect,modifier,onAssistant,observer)
    else if (isHarbor()) HarborTabs(selectedPage, onSelect, modifier, onAssistant)
    else PaperTabs(selectedPage, onSelect, modifier, onAssistant)
}
