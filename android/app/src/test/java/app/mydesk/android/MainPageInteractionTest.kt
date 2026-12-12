package app.mydesk.android

import android.app.Application
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[32],application=Application::class,qualifiers="w400dp-h900dp",fontScale=1f)
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MainPageInteractionTest {
    @get:Rule val compose=createComposeRule()
    private var settled=0
    private var listIndex=0
    private var listOffset=0
    private val enabled=mutableStateOf(true)

    private fun showPages() {
        compose.setContent {
            MaterialTheme(colorScheme=deskColors(false),shapes=deskShapes,typography=deskTypography) {
                val pager=rememberPagerState(pageCount={DeskPage.COUNT})
                val scope=rememberCoroutineScope()
                val lists=listOf(rememberLazyListState(),rememberLazyListState(),rememberLazyListState())
                val finishedPage=pager.settledPage
                val firstIndex=lists[0].firstVisibleItemIndex
                val firstOffset=lists[0].firstVisibleItemScrollOffset
                SideEffect {settled=finishedPage;listIndex=firstIndex;listOffset=firstOffset}
                Column(Modifier.width(360.dp).height(720.dp)) {
                    DeskMainPages(pager,Modifier.weight(1f).fillMaxWidth().testTag("pages"),enabled.value) {page->
                        LazyColumn(Modifier.fillMaxSize().testTag("list$page"),state=lists[page],contentPadding=PaddingValues(18.dp)) {
                            item {Text("页面$page")}
                            if(page==DeskPage.REMINDERS) item {ReminderForm(false,"Asia/Shanghai",active=finishedPage==DeskPage.REMINDERS) {_,_->fail("UI fixture must not create reminders")}}
                            items(24) {Text("内容$page-$it",Modifier.fillMaxWidth().height(64.dp))}
                        }
                    }
                    DeskMainTabs(pager.currentPage,{scope.launch {pager.animateScrollToPage(it)}})
                }
            }
        }
    }
    private fun swipe(left: Boolean) {
        compose.onNodeWithTag("pages").performTouchInput {if(left) swipeLeft() else swipeRight()}
        compose.waitForIdle()
    }
    private fun assertPage(page: Int) {
        compose.runOnIdle {assertEquals(page,settled)}
        compose.onNodeWithText(listOf("工作台","提醒","工具")[page]).assertIsSelected()
        compose.onNodeWithText("MyAgent").assertExists()
    }

    @Test fun swipesAndBottomNavigationStayInSyncWithoutWrapping() {
        showPages();assertPage(0)
        swipe(false);assertPage(0)
        swipe(true);assertPage(1)
        swipe(true);assertPage(2)
        swipe(true);assertPage(2)
        swipe(false);assertPage(1)
        swipe(false);assertPage(0)
        compose.onNodeWithText("工具").performClick();compose.waitForIdle();assertPage(2)
        compose.onNodeWithText("工作台").performClick();compose.waitForIdle();assertPage(0)
    }

    @Test fun verticalScrollAndReminderDraftSurvivePageChanges() {
        showPages()
        compose.onNodeWithTag("list0").performTouchInput {swipeUp()}
        compose.waitForIdle();assertPage(0)
        var index=0;var offset=0
        compose.runOnIdle {index=listIndex;offset=listOffset;assertTrue(index>0 || offset>0)}
        swipe(true);assertPage(1)
        compose.onNode(hasText("提醒事项（选填）") and hasSetTextAction()).performTextInput("保留提醒草稿")
        val minuteWheel=compose.onNodeWithContentDescription("分钟选择")
        minuteWheel.performSemanticsAction(SemanticsActions.SetProgress) {it(30f)}
        compose.waitForIdle()
        val beforeMinute=minuteWheel.fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        minuteWheel.performTouchInput {swipeUp()}
        compose.waitForIdle();assertPage(1)
        val selectedMinute=minuteWheel.fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        assertNotEquals(beforeMinute,selectedMinute)
        swipe(true);assertPage(2)
        compose.onNodeWithText("工作台").performClick();compose.waitForIdle();assertPage(0)
        compose.runOnIdle {assertEquals(index,listIndex);assertEquals(offset,listOffset)}
        compose.onNodeWithText("提醒").performClick();compose.waitForIdle();assertPage(1)
        compose.onNode(hasSetTextAction() and hasText("保留提醒草稿")).assertExists()
        val nextMinute=java.time.Instant.now().plusSeconds(60).atZone(java.time.ZoneId.of("Asia/Shanghai")).minute
        assertEquals("$nextMinute 分钟",compose.onNodeWithContentDescription("分钟选择").fetchSemanticsNode().config[SemanticsProperties.StateDescription])
    }

    @Test fun disabledSwipingAndShortDragDoNotChangePages() {
        showPages()
        compose.runOnIdle {enabled.value=false}
        swipe(true);assertPage(0)
        compose.onNodeWithText("工具").performClick();compose.waitForIdle();assertPage(2)
        compose.runOnIdle {enabled.value=true}
        compose.onNodeWithTag("pages").performTouchInput {
            swipe(center,center.copy(x=center.x+35f),durationMillis=600)
        }
        compose.waitForIdle();assertPage(2)
    }

    @Test fun reminderTitleOnlyShowsActionsOnTools() {
        val page=mutableIntStateOf(DeskPage.REMINDERS)
        compose.setContent {
            MaterialTheme {
                PageTitle(page.intValue,{},{})
            }
        }
        compose.onNodeWithText("提醒").assertIsDisplayed()
        compose.onNodeWithContentDescription("外观主题").assertDoesNotExist()
        compose.onNodeWithContentDescription("设置").assertDoesNotExist()
        compose.runOnIdle {page.intValue=DeskPage.TOOLS}
        compose.onNodeWithContentDescription("外观主题").assertIsDisplayed()
        compose.onNodeWithContentDescription("设置").assertIsDisplayed()
    }

    @Test fun navigationOpensMyAgentFromEveryPage() {
        var opened=false
        compose.setContent {
            MaterialTheme { DeskMainTabs(DeskPage.REMINDERS,{},onAssistant={opened=true}) }
        }
        compose.onNodeWithText("MyAgent").assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(opened) }
    }

    @Test fun floatingActionOpensReminderAndSpinnerLetsTapsThrough() {
        var added=false
        var tapped=false
        val loading=mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(320.dp).height(360.dp).testTag("body")) {
                    Box(Modifier.fillMaxSize().clickable { tapped=true })
                    Box(Modifier.align(Alignment.BottomEnd)) { NewReminderButton { added=true } }
                    if(loading.value) Box(Modifier.align(Alignment.BottomCenter)) { WorkbenchProgress() }
                }
            }
        }
        compose.onNodeWithContentDescription("新建提醒").performClick()
        compose.runOnIdle {assertTrue(added)}
        compose.mainClock.autoAdvance=false
        try {
            compose.runOnIdle {loading.value=true}
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(180)
            compose.onNodeWithTag("workbench-progress").assertDoesNotExist()
            compose.mainClock.advanceTimeBy(200)
        } finally {
            compose.mainClock.autoAdvance=true
        }
        compose.waitUntil(timeoutMillis=3_000) {
            compose.onNodeWithTag("workbench-progress").isDisplayed()
        }
        val bounds=compose.onNodeWithTag("workbench-progress").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val parent=compose.onNodeWithTag("body").fetchSemanticsNode().boundsInRoot
        assertEquals(parent.center.x,bounds.center.x,1f)
        compose.onNodeWithTag("body").performTouchInput {click(bounds.center-parent.topLeft)}
        compose.runOnIdle {assertTrue(tapped)}
        compose.runOnIdle {loading.value=false}
        compose.onNodeWithTag("workbench-progress").assertDoesNotExist()
    }

    @Test fun acknowledgementIsScopedToOneIncidentWithoutGlobalProgress() {
        val state=HomeState(operations=setOf("ack:abc"))
        assertTrue(state.acknowledging("abc"))
        assertFalse(state.acknowledging("other"))
        assertFalse(state.busy)
        assertFalse(state.editingReminder("r"))
        assertTrue(state.copy(operations=state.operations+"steps").busy)
    }
}
