package app.mydesk.android

import android.app.Application
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[32],application=Application::class,qualifiers="w361dp-h794dp")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DeskFiveTest {
    @get:Rule val ui=createComposeRule()

    @Test fun taskPickerSeparatesInactiveWorkflowsWithoutDuplicatingRows() {
        var showOld by mutableStateOf(false)
        val active=listOf(buildJsonObject {
            put("task_id","one");put("task_name","日报");put("status","success");put("run_count",10)
        })
        val past=listOf(buildJsonObject {
            put("task_id","two");put("task_name","旧任务");put("status","failed");put("run_count",3)
        })
        ui.setContent {DeskAppTheme(false) {
            TasksIndex(active,"Asia/Shanghai",androidx.compose.foundation.lazy.rememberLazyListState(),1,{},
                past,showOld,{showOld=it}){}
        }}
        ui.onNodeWithText("旧任务").assertDoesNotExist()
        ui.onNodeWithText("保留 10 次执行").assertIsDisplayed()
        ui.onNodeWithTag("task-scope").performClick()
        ui.onNodeWithText("包含已停用任务").performClick()
        ui.onNodeWithText("保留 13 次执行").assertIsDisplayed()
        ui.onAllNodesWithText("日报").assertCountEquals(1)
        ui.onNodeWithText("已停用").assertIsDisplayed()
    }

    @Test fun linkedApprovalHasOneWorkbenchEntryAndDoesNotHideUnrelatedMessages() {
        val data=deskJson.parseToJsonElement("""{
            "attention":[{"kind":"myagent","notice_id":"linked","urgent":true}],
            "inbox":{"recent":[{"id":"linked","title":"待确认"},{"id":"other","title":"待确认"}]}
        }""").jsonObject
        val feed=workbenchFeed(data)
        assertEquals(listOf("notice:other"),feed.map{it.id})
    }

    @Test fun prismAlsoKeepsPublicTextDuringTools()=replay(DeskStyle.PRISM)
    @Test fun publicTextStaysVisibleWhileToolsRun()=replay(DeskStyle.PAPER)
    @Test fun harborAlsoKeepsPublicTextBetweenTwoTools()=replay(DeskStyle.HARBOR)

    private fun replay(style:DeskStyle) {
        val input=Channel<JsonObject>(Channel.UNLIMITED)
        var sends=0
        fun packet(reply:String,phase:String,state:String="running")=buildJsonObject {
            put("request_id","fixture1");put("session_id","fixture2");put("state",state)
            put("reply",reply);put("progress",phase)
        }
        val first="我先检查最近的记录。"
        val second="接着核对通知状态。"
        val model=AssistantModel {action,_ ->when(action) {
            "engine"->buildJsonObject {put("engine","Codex");put("provider","openai")}
            "start"->{sends++;packet(first,"正在回复")}
            "progress"->input.receive()
            else->error(action)
        }}
        try {
            ui.setContent { DeskAppTheme(style==DeskStyle.HARBOR,style) {
                AssistantConversation(model,false,{}, {},Modifier.fillMaxSize())
            }}
            ui.runOnIdle {model.connectEngine()}
            ui.runOnIdle {model.draft="查任务";model.send("")}
            ui.waitUntil(4000) {model.progress=="正在回复"}
            ui.onNodeWithText(first).assertIsDisplayed()
            fun tick()=org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(600))
            fun emit(reply:String,phase:String) {
                input.trySend(packet(reply,phase))
                ui.waitUntil(6000){tick();model.progress==phase}
                ui.onNodeWithText(first).assertIsDisplayed()
            }
            emit("","查询任务")
            if(style==DeskStyle.PRISM) ui.onNodeWithTag("prism-reply",true).assertIsDisplayed()
            emit(second,"再次回复")
            emit("","查询通知")
            ui.onNodeWithText(second).assertIsDisplayed()
            input.trySend(packet("已核对","","done"))
            ui.waitUntil(6000){tick();!model.busy}
            ui.onNodeWithText(first).assertIsDisplayed()
            ui.onNodeWithText(second).assertIsDisplayed()
            ui.onAllNodesWithText("已核对").assertCountEquals(1)
            assertEquals(1,sends)
        } finally {model.viewModelScope.cancel();input.close()}
    }

    @Test fun headerBaselineDoesNotMoveWithTheQuoteInEitherTheme() {
        var style by mutableStateOf(DeskStyle.PAPER)
        var short by mutableStateOf(true)
        ui.setContent { DeskAppTheme(false,style) {
            Column(Modifier.width(330.dp)) {
                DeskHeader("MyDesk",if(short)"山色空蒙雨亦奇。" else "行到水穷处，坐看云起时。偶然值林叟，谈笑无还期。",
                    quoteCredit="一言",onNotifications={},footer={androidx.compose.material3.Text("出口地址")})
            }
        }}
        fun y(t:String)=ui.onNodeWithText(t,true,true,true).getUnclippedBoundsInRoot().top
        for(theme in DeskStyle.entries) {
            ui.runOnIdle{style=theme;short=true}
            val title=y("MyDesk")
            val ip=y("出口地址")
            ui.runOnIdle{short=false}
            assertEquals(title,y("MyDesk"));assertEquals(ip,y("出口地址"))
            assertTrue(title<19.dp)
        }
    }

    @Test fun localIpShowsPriorityAndFallbackWithSeparatedRows(){
        val exits=localIpEndpoints.map {IpExitResult(it,IpExitStatus.SUCCESS,"192.0.2.1","测试地区")}
        var failed by mutableStateOf(false)
        ui.setContent {DeskAppTheme(true) {
            LocalIpCard(LocalIpState(if(failed) exits.map{if(it.endpoint.id=="google")it.copy(status=IpExitStatus.TIMEOUT) else it} else exits),
                "Asia/Shanghai",{})
        }}
        fun row(s:String)=ui.onNodeWithText(s,substring=true,useUnmergedTree=true).getUnclippedBoundsInRoot()
        assertTrue(row("Google 出口").bottom<row("国内出口").top)
        ui.onNodeWithText("已获取").assertDoesNotExist()
        ui.onNodeWithText("当前").assertIsDisplayed()
        ui.runOnIdle{failed=true}
        ui.onNodeWithText("超时").assertIsDisplayed()
        ui.onNodeWithText("当前").assertIsDisplayed()
    }
}
