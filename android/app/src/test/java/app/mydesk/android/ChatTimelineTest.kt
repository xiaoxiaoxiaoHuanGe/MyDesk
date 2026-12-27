package app.mydesk.android

import android.app.Application
import android.os.Looper
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.*
import java.time.Duration

/** Wire replay with no production model calls or writes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[32],application=Application::class,qualifiers="w361dp-h794dp")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatTimelineTest {
    @get:Rule val ui=createComposeRule()

    private val intro="我先核对最近的任务记录。"
    private val next="任务已经成功，我再检查通知状态。"
    private val done="任务执行成功，通知也已送达。"
    private val steps=listOf("note" to intro,"tool" to "查询运行记录","note" to next,"tool" to "核对通知送达")
    private fun frame(n:Int,text:String="",completed:Boolean=false)=buildJsonObject {
        put("request_id","request001");put("session_id","session001")
        put("state",if(completed)"done" else "running")
        put("progress","stage-$n");put("reply",text)
        putJsonArray("timeline") {
            steps.take(n).forEachIndexed {k,(kind,msg)->addJsonObject {
                put("seq",k+1);put("kind",kind);put("text",msg)
                put("status",if(!completed && kind=="tool" && k==n-1)"running" else "done")
            }}
        }
    }
    private fun advance(condition:()->Boolean){
        ui.waitUntil(15000){
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(650))
            condition()
        }
    }
    @Test fun duplicateFramesMissedPollReattachAndHistory(){
        val input=Channel<JsonObject>(Channel.UNLIMITED)
        var active:JsonObject?=null
        var ended=false
        var dispatched=0
        val model=AssistantModel {op,_->when(op){
            "engine"->buildJsonObject { put("engine","Codex");put("provider","openai");active?.let{put("active",it)} }
            "start"->{dispatched++;frame(0,intro)}
            "progress"->input.receive()
            "history"->buildJsonObject {
                put("session_id","session001")
                putJsonArray("messages"){
                    if(ended){
                        addJsonObject {put("text","查任务");put("role","user");put("request_id","request001")}
                        addJsonObject {frame(4,done,true).forEach{(k,v)->put(k,v)};put("text",done);put("role","assistant")}
                    }
                }
            }
            else->error(op)
        }}
        try {
            ui.setContent {DeskAppTheme(true,DeskStyle.HARBOR) {AssistantConversation(model,false,{},{},Modifier.fillMaxSize())}}
            ui.runOnIdle{model.connectEngine()}
            ui.runOnIdle{model.draft="查任务";model.send("")}
            advance {model.progress=="stage-0"}
            ui.onNodeWithText(intro).assertIsDisplayed()
            input.trySend(frame(2));input.trySend(frame(2))
            advance {model.progress=="stage-2"}
            ui.onAllNodesWithText(intro).assertCountEquals(1)
            ui.runOnIdle {model.attached=false}
            input.trySend(frame(4))
            advance {!model.busy}
            active=JsonObject(frame(4)+("text" to JsonPrimitive("查任务")))
            ui.runOnIdle {model.connectEngine()}
            advance {model.progress=="stage-4"}
            ui.onNodeWithText(intro).assertIsDisplayed()
            ui.onNodeWithText(next).assertIsDisplayed()
            ui.onAllNodesWithText("核对通知送达").assertCountEquals(1)
            input.trySend(frame(4,done,true));advance {!model.busy}
            ui.onAllNodesWithText(done).assertCountEquals(1)
            ui.onNodeWithText(next).assertIsDisplayed()
            active=null;ended=true
            ui.runOnIdle{model.open("session001")}
            ui.onNodeWithText("查看过程",substring=true).performClick()
            ui.onNodeWithText(intro).assertIsDisplayed()
            ui.onNodeWithText(next).assertIsDisplayed()
            assertEquals(1,dispatched)
        } finally{model.viewModelScope.cancel();input.close()}
    }

    @Test fun userReadingHistoryStopsFollowUntilLatestButton(){
        val updates=Channel<JsonObject>(Channel.UNLIMITED)
        val m=AssistantModel{op,_->when(op){
            "engine"->buildJsonObject {put("engine","Codex"); put("provider","openai")}
            "history"->buildJsonObject {
                put("session_id","session001")
                putJsonArray("messages"){
                    repeat(22){i-> addJsonObject {put("role","user");put("text","第 $i 条历史消息")}}
                }
            }
            "start"->frame(0,intro)
            "progress"->updates.receive()
            else->error(op)
        }}
        try{
            ui.setContent {DeskAppTheme(false){AssistantConversation(m,false,{},{},Modifier.fillMaxSize())}}
            ui.runOnIdle {m.connectEngine()}
            ui.runOnIdle {m.open("session001")}
            ui.runOnIdle {m.draft="查任务";m.send("")}
            advance {m.progress=="stage-0"}
            ui.onNodeWithText(intro).assertIsDisplayed()
            ui.onNodeWithTag("agent-messages").performTouchInput { swipeDown() }
            ui.waitForIdle()
            ui.onNodeWithText("回到最新消息").assertIsDisplayed()
            updates.trySend(frame(4));advance {m.progress=="stage-4"}
            ui.onNodeWithText("回到最新消息").assertIsDisplayed().performClick()
            ui.onNodeWithText(next).assertIsDisplayed()
        }finally{m.viewModelScope.cancel();updates.close()}
    }
}
