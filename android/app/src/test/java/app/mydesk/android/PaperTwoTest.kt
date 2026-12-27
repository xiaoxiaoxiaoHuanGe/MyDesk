package app.mydesk.android

import android.app.Application
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[32],application=Application::class,qualifiers="w361dp-h794dp")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PaperTwoTest {
    @get:Rule val compose=createComposeRule()
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private var graph:AppGraph?=null
    private fun openGraph():AppGraph {
        val ctx=RuntimeEnvironment.getApplication()
        val prefs=PreferenceDataStoreFactory.create(scope=scope) {
            ctx.cacheDir.resolve("paper-${java.util.UUID.randomUUID()}.preferences_pb")
        }
        val app=AppGraph(ctx,AppPrefs(ctx,prefs))
        graph=app
        runBlocking { withTimeout(15000) {app.ready.await()} }
        return app
    }

    @After fun close() {
        graph?.let {it.scope.cancel();it.store.close()}
        scope.cancel()
    }

    @Test fun nightArtHasItsOwnSwallowAndHarborKeepsItsResources() {
        var dark by mutableStateOf(false)
        var style by mutableStateOf(DeskStyle.PAPER)
        var quotes=0
        var notices=0
        var agent=0
        compose.setContent {
            DeskAppTheme(dark,style) {
                Column {
                    DeskHeader("MyDesk","明月松间照，清泉石上流。",quoteCredit="王维",onQuoteClick={quotes++},
                        onNotifications={notices++},notificationDot=true)
                    DeskMainTabs(DeskPage.WORKBENCH,{},onAssistant={agent++})
                }
            }
        }
        compose.onNodeWithTag("paper-dawn",true).assertIsDisplayed()
        compose.onNodeWithText("明月松间照，清泉石上流。").performClick()
        compose.onNodeWithContentDescription("通知").performClick()
        compose.runOnIdle {dark=true}
        compose.onNodeWithTag("paper-night",true).assertIsDisplayed()
        compose.onNodeWithTag("paper-swallow-night",true).assertIsDisplayed()
        compose.onNodeWithText("MyAgent").performClick()
        assertEquals(listOf(1,1,1),listOf(quotes,notices,agent))
        compose.runOnIdle {style=DeskStyle.HARBOR}
        compose.onNodeWithTag("harbor-night",true).assertIsDisplayed()
        compose.onNodeWithTag("paper-swallow-night",true).assertDoesNotExist()
        compose.onNodeWithTag("paper-night",true).assertDoesNotExist()
    }

    @Test fun paperCountsEachItemOnceAndKeepsOnlyRealActions() {
        val items=listOf(
            """{"kind":"notice","id":"q","title":"新消息","message":"内容"}""",
            """{"kind":"reminder","id":"r","title":"核对样张","message":"到期"}""",
            """{"kind":"task","id":"t","title":"检查任务","message":"待处理","ack_token":"tok"}"""
        ).map{deskJson.parseToJsonElement(it).jsonObject}
        var done=""
        var ack=""
        compose.setContent {DeskAppTheme(true){
            Column {WorkbenchAttentionCard(items,true,onAcknowledge={ack=it.text("ack_token","")},
                completeReminder={done=it.text("id")},compactSummary=true) {}}
        }}
        compose.onNodeWithText("1 条新消息 · 1 项提醒 · 1 个待确认").assertIsDisplayed()
        compose.onNodeWithText("待处理事项").performClick()
        compose.onNodeWithTag("complete-reminder-r").performClick()
        compose.onNodeWithText("已知晓").performClick()
        assertEquals("r",done)
        assertEquals("tok",ack)
    }

    @Test fun narrowToolsKeepSeparateActionsAndStaleMarketLabels() {
        val board=DeltaBoard(stations.map {DeltaItem(it,"试样",3,12345,120)},emptyList(),"","",true,false)
        val events=mutableListOf<String>()
        var large by mutableStateOf(false)
        var dark by mutableStateOf(false)
        var stale by mutableStateOf(true)
        compose.setContent {
            val screen=androidx.compose.ui.platform.LocalDensity.current
            val density=androidx.compose.ui.unit.Density(screen.density,if(large)1.6f else 1f)
            CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides density) {
                DeskAppTheme(dark) {
                    Box {
                        Column(Modifier.width(if(large)330.dp else 288.dp).verticalScroll(rememberScrollState())) {
                            PaperFeaturedTools("进行中 · 目标 10000 步",board.copy(stale=stale),
                                {events.add("steps")},{events.add("delta")})
                        }
                    }
                }
            }
        }
        fun checkActions() {
            val steps=compose.onNodeWithTag("paper-steps")
            val delta=compose.onNodeWithTag("paper-delta")
            val first=steps.getUnclippedBoundsInRoot()
            val second=delta.getUnclippedBoundsInRoot()
            assertTrue(first.bottom <= second.top && first.left == second.left)
            compose.onNodeWithText("进行中 · 目标 10000 步").assertIsDisplayed()
            compose.onNodeWithText("49,380 哈夫币",substring=true).assertIsDisplayed()
            steps.performClick()
            delta.performClick()
        }
        checkActions()
        compose.onNodeWithText("旧数据",substring=true).assertIsDisplayed()
        compose.runOnIdle {large=true;dark=true;stale=false}
        checkActions()
        compose.onNodeWithText("旧数据",substring=true).assertDoesNotExist()
        assertEquals(listOf("steps","delta","steps","delta"),events)
    }

    @Test @Config(qualifiers="w320dp-h820dp",fontScale=2f)
    fun largeTypeKeepsEveryIndexLabelAndActionOnScreen() {
        var filter by mutableStateOf("全部")
        var page by mutableIntStateOf(DeskPage.WORKBENCH)
        var visits=0
        compose.setContent {
            DeskAppTheme(true) {
                Column {
                    Box(Modifier.padding(horizontal=14.dp)) {PaperFilters(filter) {filter=it}}
                    PaperTabs(page,{page=it},Modifier) {visits++}
                }
            }
        }
        for(label in listOf("全部","邮件","自动任务","通知","工作台","提醒","MyAgent","工具")) {
            val lines=mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(label,useUnmergedTree=true).assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) {it(lines)}
            val text=lines.single()
            assertFalse(label,text.hasVisualOverflow)
            assertEquals(label,1,text.lineCount)
            compose.onNodeWithText(label).assertHasClickAction().performClick()
        }
        compose.runOnIdle {
            assertEquals("通知",filter)
            assertEquals(DeskPage.TOOLS,page)
            assertEquals(1,visits)
        }
    }

    @Test fun paperToolsPairAndMessageFilters() {
        val app=openGraph()
        val snapshot=deskJson.parseToJsonElement("""{
            "daily_quote":{"text":"行到水穷处，坐看云起时。","author":"王维","date":"today"},
            "inbox":{"recent":[{"id":"notice","title":"示例通知","source_name":"MyAgent","received_at":"2026-01-01T00:00:00Z"}]},
            "feeds":{"mail":{"data":{"items":[{"sender":"纸间工作室","subject":"样书打样","body":"私密正文","received_at":"2026-01-01T01:00:00Z"}]}}}
        }""").jsonObject
        compose.setContent {
            DeskAppTheme(false) {
                Workbench(HomeState(ready=true,authenticated=true,connected=true,realtimeStatus=RealtimeStatus.CONNECTED,snapshot=snapshot),
                    app,LocalIpState(),{},{},{},{},{},null,{})
            }
        }
        compose.onNodeWithText("样书打样").assertIsDisplayed()
        compose.onNodeWithText("私密正文").assertDoesNotExist()
        compose.onNodeWithText("邮件").performClick()
        compose.onNodeWithText("示例通知").assertDoesNotExist()
        compose.onNodeWithText("全部").performClick()
        compose.onNodeWithText("示例通知").assertIsDisplayed()
        compose.onNode(hasText("工具") and hasClickAction()).performClick()
        val a=compose.onNodeWithTag("paper-steps").assertIsDisplayed().getUnclippedBoundsInRoot()
        val b=compose.onNodeWithTag("paper-delta").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(a.top==b.top && a.right<b.left)
        compose.onNodeWithContentDescription("外观主题").assertIsDisplayed()
        compose.onNodeWithContentDescription("设置").assertIsDisplayed()
        compose.onNodeWithText(DeltaTitle).performClick()
        compose.onNodeWithText("总利润").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("自动任务").performClick()
        compose.onNodeWithText("共 0 个任务").assertIsDisplayed()
    }
}
