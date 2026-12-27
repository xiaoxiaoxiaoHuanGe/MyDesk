package app.mydesk.android

import android.app.Application
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.*
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class, qualifiers = "w360dp-h790dp")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HarborThemeTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val store by lazy {
        PreferenceDataStoreFactory.create(scope = scope) {
            context.cacheDir.resolve("harbor-${UUID.randomUUID()}.preferences_pb")
        }
    }
    private val graph by lazy { AppGraph(context, AppPrefs(context, store)) }

    @After fun cleanup() {
        graph.scope.cancel()
        graph.store.close()
        scope.cancel()
    }

    private fun selected(label: String) {
        compose.waitUntil(8000) {
            compose.onAllNodes(hasText(label) and isSelected()).fetchSemanticsNodes().size == 1
        }
    }

    @Test fun paperSurvivesHarborSelectionWithIndependentModes() {
        runBlocking {
            AppPrefs(context, store).theme("light")
            withTimeout(15000) { graph.ready.await() }
        }
        compose.setContent {
            val state by graph.state.collectAsState()
            DeskAppTheme(state.theme == "dark", state.style) {
                DeskAppearanceSheet(graph, state) {}
            }
        }
        compose.onNodeWithText("暖白 · Paper").assertIsDisplayed()
        compose.onNodeWithText("灯港 · Harbor").assertIsDisplayed().performClick()
        selected("灯港 · Harbor")
        selected("深色")
        compose.onNodeWithText("跟随系统").performClick()
        selected("跟随系统")
        compose.onNodeWithText("暖白 · Paper").performClick()
        selected("暖白 · Paper")
        selected("浅色")
        compose.onNodeWithText("灯港 · Harbor").performClick()
        selected("灯港 · Harbor")
        selected("跟随系统")
        assertEquals("system", runBlocking { AppPrefs(context, store).flow.first().theme })
        assertEquals(DeskStyle.HARBOR, runBlocking { AppPrefs(context, store).flow.first().style })
        assertFalse(graph.state.value.busy)
    }

    @Test fun oldPreferencesOpenPaperAndKeepTheirOriginalMode() = runBlocking {
        val prefs = AppPrefs(context, store)
        assertEquals(DeskStyle.PAPER, prefs.flow.first().style)
        assertEquals("system", prefs.flow.first().theme)
        prefs.theme("light")
        prefs.style(DeskStyle.HARBOR)
        assertEquals("dark", prefs.flow.first().theme)
        prefs.theme("system")
        prefs.initialize()
        assertEquals(DeskStyle.HARBOR, prefs.flow.first().style)
        prefs.style(DeskStyle.PAPER)
        assertEquals("light", prefs.flow.first().theme)
    }

    @Test fun harborMaintainsContrastOnBothSurfaces() {
        listOf(false, true).forEach { dark ->
            val c = harborColors(dark)
            assertNotEquals(deskColors(dark).background, c.background)
            listOf(c.surface,c.background).forEach { bg ->
                listOf(c.onSurface,c.onSurfaceVariant,c.primary,c.tertiary,c.error).forEach { ink ->
                    val a = bg.luminance()
                    val b = ink.luminance()
                    assertTrue((maxOf(a,b)+.05f)/(minOf(a,b)+.05f) >= 4.5f)
                }
            }
        }
    }

    @Test fun heroSupportsBothModesQuoteAndNotificationAndRevertsToPaper() {
        var dark by mutableStateOf(true)
        var style by mutableStateOf(DeskStyle.HARBOR)
        var quotes = 0
        var notices = 0
        val line = "海上生明月，天涯共此时。"
        compose.setContent {
            DeskAppTheme(dark, style) {
                DeskHeader("MyDesk", line, quoteCredit="张九龄 · 望月怀远",
                    onQuoteClick={quotes++},onNotifications={notices++},notificationDot=true)
            }
        }
        compose.onNodeWithTag("harbor-night",true).assertIsDisplayed()
        compose.onNodeWithText(line).assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("通知").performClick()
        assertEquals(1,quotes)
        assertEquals(1,notices)
        compose.runOnIdle {dark=false}
        compose.onNodeWithTag("harbor-dawn",true).assertIsDisplayed()
        compose.runOnIdle {style=DeskStyle.PAPER}
        compose.onNodeWithTag("harbor-dawn",true).assertDoesNotExist()
        compose.onNodeWithText(line).assertIsDisplayed()
    }

    @Test fun liveNavigationKeepsThePageAndThemedToolsReachDelta() {
        runBlocking { withTimeout(15000) {graph.ready.await()} }
        val snapshot = deskJson.parseToJsonElement("""{
            "daily_quote":{"text":"海日生残夜，江春入旧年。","author":"王湾","date":"today"},
            "inbox":{"recent":[{"id":"one","title":"有新动态","source_name":"通知中心","received_at":"2026-01-01T00:00:00Z"}]},
            "feeds":{"mail":{"data":{"items":[{"sender":"港口值班室","subject":"潮汐表","uid":"1","received_at":"2026-01-01T01:00:00Z"}]}}}
        }""").jsonObject
        compose.setContent {
            val state by graph.state.collectAsState()
            DeskAppTheme(state.theme=="dark",state.style) {
                Workbench(state.copy(authenticated=true,snapshot=snapshot,connected=true,realtimeStatus=RealtimeStatus.CONNECTED),
                    graph, LocalIpState(), {},{},{},{},{},null,{})
            }
        }
        compose.onNodeWithText("工具").performClick()
        compose.onNodeWithContentDescription("外观主题").assertIsDisplayed()
        compose.onNodeWithContentDescription("设置").performClick()
        compose.onNodeWithText("外观主题").performClick()
        compose.onNodeWithText("灯港 · Harbor").performClick()
        selected("深色")
        compose.onNodeWithContentDescription("关闭").performClick()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithTag("harbor-steps").assertIsDisplayed()
        val a=compose.onNodeWithTag("harbor-steps").getUnclippedBoundsInRoot()
        val b=compose.onNodeWithTag("harbor-delta").getUnclippedBoundsInRoot()
        assertEquals(a.top,b.top)
        assertTrue(a.right<b.left)
        compose.onNodeWithText(DeltaTitle).performClick()
        compose.onNodeWithText("总利润").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("自动任务").performClick()
        compose.onNodeWithText("共 ",substring=true).assertExists()
        compose.onNodeWithText("工作台").performClick()
        compose.onNodeWithTag("harbor-night",true).assertIsDisplayed()
        compose.onNodeWithText("潮汐表").assertIsDisplayed()
        compose.onNodeWithText("邮件").performClick()
        compose.onNodeWithText("有新动态").assertDoesNotExist()
        compose.onNodeWithText("全部").performClick()
        compose.onNodeWithText("有新动态").assertIsDisplayed()
    }

    @Test fun missingAcknowledgementTokenDoesNotAddAPhantomConfirmation() {
        val items=listOf(
            deskJson.parseToJsonElement("""{"kind":"notice","title":"新消息"}""").jsonObject,
            deskJson.parseToJsonElement("""{"kind":"reminder","title":"带雨伞"}""").jsonObject,
            deskJson.parseToJsonElement("""{"kind":"task","title":"核对结果","ack_token":"demo"}""").jsonObject
        )
        compose.setContent {
            DeskAppTheme(true,DeskStyle.HARBOR) {
                WorkbenchAttentionCard(items,true,compactSummary=true)
            }
        }
        compose.onNodeWithText("1 条新消息 · 1 项提醒 · 1 个待确认").assertIsDisplayed()
        compose.onNodeWithText("待处理事项").performClick()
        compose.onAllNodesWithText("已知晓").assertCountEquals(1)
    }

    @Test @Config(fontScale=1.6f,qualifiers="w320dp-h780dp")
    fun largeTextStacksFeaturedToolsAndKeepsStaleLabel() {
        var steps=0
        var delta=0
        val board=DeltaBoard(stations.map { DeltaItem(it,"测试",3,12345,120) },emptyList(),"","",true,false)
        compose.setContent {
            DeskAppTheme(false,DeskStyle.HARBOR) {
                Column { HarborFeaturedTools("目标 8,000 步",board,{steps++},{delta++}) }
            }
        }
        val a=compose.onNodeWithTag("harbor-steps")
        val b=compose.onNodeWithTag("harbor-delta")
        assertTrue(a.getUnclippedBoundsInRoot().bottom < b.getUnclippedBoundsInRoot().top)
        compose.onNodeWithText("旧数据",substring=true).assertIsDisplayed()
        compose.onNodeWithText("49,380 哈夫币",substring=true).assertIsDisplayed()
        a.performClick()
        b.performClick()
        assertEquals(1, steps)
        assertEquals(1, delta)
    }
}
