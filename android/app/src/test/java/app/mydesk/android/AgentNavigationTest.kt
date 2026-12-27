package app.mydesk.android

import android.app.Application
import android.content.Intent
import android.os.Looper
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger
import org.robolectric.Shadows.shadowOf
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[32],application=Application::class,qualifiers="w400dp-h900dp")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AgentNavigationTest {
    @get:Rule val compose=createComposeRule()
    private val context get()=RuntimeEnvironment.getApplication()
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val graph by lazy {
        val prefs=PreferenceDataStoreFactory.create(scope=scope) {
            context.cacheDir.resolve("nav-${java.util.UUID.randomUUID()}.preferences_pb")
        }
        AppGraph(context,AppPrefs(context,prefs))
    }

    @After fun cleanup() {
        graph.scope.cancel()
        scope.cancel()
        graph.store.close()
    }

    private fun checkDelta(widget:Boolean, style:DeskStyle=DeskStyle.PAPER) {
        runBlocking { withTimeout(15000) { graph.ready.await() } }
        val task="""{"state":"running","request_id":"request1","session_id":"session1","text":"检查状态","progress":"正在检查"}"""
        val phase=AtomicInteger(0)
        val http=OkHttpClient.Builder().addInterceptor { chain ->
            val active=when(phase.get()) {
                1 -> task.replace("正在检查","").dropLast(1)+""","trace":["读取状态"],"reply":"${"执行中，".repeat(80)}"}"""
                2 -> task.replace("running","done").dropLast(1)+""","reply":"检查完成"}"""
                else -> task
            }
            val body=when(chain.request().url.pathSegments.last()) {
                "engine" -> """{"engine":"Codex","provider":"openai","active":$active}"""
                "history" -> """{"messages":[]}"""
                "progress" -> active
                else -> error("unexpected call")
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .message("OK").code(200).body(body.toResponseBody()).build()
        }.build()
        val session=MyDeskApi("https://example.invalid",object:SessionVault {
            override var cookie="fixture"
            override var csrf="fixture"
        },http)
        graph.javaClass.getDeclaredField("client").apply {isAccessible=true}.set(graph,session)
        @Suppress("UNCHECKED_CAST")
        val state=graph.javaClass.getDeclaredField("mutable").apply {isAccessible=true}.get(graph) as MutableStateFlow<HomeState>
        state.value=HomeState(authenticated=true,ready=true,server=session.base,snapshot=buildJsonObject {})
        var launch by mutableStateOf(if(widget) NotificationLaunch(Intent("app.mydesk.android.desktop.delta"),1L) else null)
        var updates by mutableIntStateOf(0)
        var handled=0
        compose.setContent {
            DeskAppTheme(style==DeskStyle.HARBOR,style) {
                Workbench(state.value.copy(snapshot=buildJsonObject {put("generation",updates)}),
                    graph,LocalIpState(),{},{},{},{},{},launch,{handled++;launch=null})
            }
        }
        if(!widget) {
            compose.onNodeWithText("工具").performClick()
            compose.waitForIdle()
            compose.onNodeWithText(DeltaTitle).performScrollTo().performClick()
        }
        compose.onNodeWithText("总利润").assertIsDisplayed()
        fun awaitText(text:String) {
            compose.waitUntil(15000) {
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(600))
                compose.onAllNodesWithText(text,substring=true).fetchSemanticsNodes().isNotEmpty()
            }
        }
        val close=compose.onNodeWithContentDescription("关闭 MyAgent")
        fun open() {
            compose.onNodeWithText("MyAgent").performClick()
            awaitText("停止")
            close.assertIsDisplayed()
        }
        open()
        close.performClick()
        compose.waitForIdle()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        open()
        val initialTop=close.getUnclippedBoundsInRoot().top
        phase.set(1)
        awaitText("已完成 1 步")
        repeat(3) {
            compose.runOnIdle { updates++ }
            compose.onNodeWithText("停止").assertIsDisplayed()
        }
        val runningTop=close.assertIsDisplayed().getUnclippedBoundsInRoot().top
        phase.set(2)
        awaitText("检查完成")
        compose.onNodeWithText("停止").assertDoesNotExist()
        compose.onNodeWithContentDescription("发送").assertIsDisplayed()
        assertEquals(initialTop,close.assertIsDisplayed().getUnclippedBoundsInRoot().top)
        // The receipt in a conversation row also has an expand/collapse button.
        val outsideConversation = !hasAnyAncestor(hasScrollToIndexAction())
        compose.onNode(hasContentDescription("展开") and outsideConversation).performClick()
        compose.onNode(hasContentDescription("收起") and outsideConversation).assertIsDisplayed().performClick()
        assertEquals(initialTop,close.assertIsDisplayed().getUnclippedBoundsInRoot().top)
        compose.runOnIdle { assertEquals(if(widget) 1 else 0,handled) }
        close.performClick()
        compose.onNodeWithText("总利润").assertIsDisplayed()
        assertEquals("任务进度更新时窗口位置应保持不变",initialTop,runningTop)
    }

    @Test fun deltaWidgetWithRunningAgent()=checkDelta(true)
    @Test fun deltaToolsWithRunningAgent()=checkDelta(false)
    @Test fun prismDeltaToolsWithRunningAgent()=checkDelta(false,DeskStyle.PRISM)
    @Test fun harborDeltaToolsWithRunningAgent()=checkDelta(false,DeskStyle.HARBOR)
}
