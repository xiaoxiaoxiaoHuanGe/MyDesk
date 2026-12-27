package app.mydesk.android

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PrismActivityTest {
    private val dispatcher=StandardTestDispatcher()
    @Before fun start(){Dispatchers.setMain(dispatcher)}
    @After fun stop(){Dispatchers.resetMain()}

    private fun frame(state:String,tool:Boolean=false,reply:String="")=buildJsonObject {
        put("state",state)
        put("request_id","run")
        put("session_id","chat")
        put("reply",reply)
        put("progress","测试")
        if(tool)putJsonArray("timeline"){
            addJsonObject {put("kind","tool");put("status","running");put("text","查询");put("seq",1)}
        }
    }

    @Test fun aSingleRealModelJobFeedsForegroundAndStopsAtTerminalFrame() {
        val scheduler=dispatcher.scheduler
        val events=ArrayDeque(listOf(frame("running",reply="查询中"),frame("running",true,"查询中"),
            frame("approval"),frame("done",reply="完成")))
        val calls=mutableListOf<String>()
        val model=AssistantModel {action,_->
            calls+=action
            when(action) {
                "engine"->buildJsonObject { put("engine","Codex") }
                "start"->frame("queued")
                "progress"->events.removeFirst()
                else->error(action)
            }
        }
        try{
            model.connectEngine()
            scheduler.runCurrent()
            assertEquals(PrismPhase.Idle,model.prismPhase)
            model.draft="查任务";model.send("");scheduler.runCurrent()
            assertEquals(PrismPhase.Gathering,model.prismPhase)
            scheduler.advanceTimeBy(560)
            assertEquals(PrismPhase.Gathering,model.prismPhase)
            model.observeTurn(true)
            model.attached=false
            scheduler.advanceTimeBy(550)
            assertEquals(PrismPhase.Executing,model.prismPhase)
            scheduler.advanceTimeBy(1800)
            assertEquals(PrismPhase.Approval,model.prismPhase)
            model.connectEngine()
            scheduler.advanceTimeBy(1800)
            assertEquals(PrismPhase.Complete,model.prismPhase)
            assertFalse(model.busy)
            assertFalse(model.viewModelScope.coroutineContext.job.children.any())
            model.dismissFeedback(PrismPhase.Complete)
            scheduler.advanceUntilIdle()
            assertEquals(PrismPhase.Idle,model.prismPhase)
            assertEquals(listOf("engine","start","progress","progress","progress","progress"),calls)
        } finally { model.viewModelScope.cancel() }
    }

    @Test fun hiddenAppPausesPollingAndResumesWithoutResending() {
        val scheduler=dispatcher.scheduler
        var starts=0
        var polls=0
        val model=AssistantModel {action,_->
            when(action) {
                "engine"->buildJsonObject {put("engine","Codex");if(starts>0)put("active",frame("running",true))}
                "history"->buildJsonObject {putJsonArray("messages"){}}
                "start"->{starts++;frame("running",true)}
                "progress"->{polls++;frame("cancelled")}
                else->error(action)
            }
        }
        try {
            model.connectEngine();scheduler.runCurrent()
            model.observeTurn(true)
            model.draft="测试";model.send("");scheduler.runCurrent()
            model.attached=false
            model.observeTurn(false)
            scheduler.advanceTimeBy(6000)
            assertEquals(0,polls)
            model.observeTurn(true)
            scheduler.advanceTimeBy(1900)
            assertEquals(1,starts)
            assertEquals(1,polls)
            assertEquals(PrismPhase.Interrupted,model.prismPhase)
            model.dismissFeedback(PrismPhase.Complete)
            assertEquals(PrismPhase.Interrupted,model.prismPhase)
            model.dismissFeedback(PrismPhase.Interrupted)
            scheduler.advanceUntilIdle()
            assertEquals(PrismPhase.Idle,model.prismPhase)
        } finally { model.viewModelScope.cancel() }
    }

    @Test fun failureNeverLooksLikeACompletedRun() {
        assertEquals(PrismPhase.Failed,frame("failed").turnPhase())
        for(outcome in listOf("waiting","needs_review","silent","rejected")) {
            assertNotEquals(PrismPhase.Complete,JsonObject(frame("done")+("outcome" to JsonPrimitive(outcome))).turnPhase())
        }
        assertEquals(PrismPhase.Failed,JsonObject(frame("done")+("outcome" to JsonPrimitive("blocked"))).turnPhase())
        val model=AssistantModel {action,_->
            when(action){
                "engine"->buildJsonObject {put("engine","Codex")}
                "start"->frame("running",true)
                else->throw java.io.IOException()
            }
        }
        try{
            model.connectEngine();dispatcher.scheduler.runCurrent()
            model.draft="测试";model.send("");dispatcher.scheduler.advanceUntilIdle()
            assertEquals(PrismPhase.Disconnected,model.prismPhase)
            assertFalse(model.busy)
            model.clear()
            assertEquals(PrismPhase.Idle,model.prismPhase)
        } finally {model.viewModelScope.cancel()}
    }
}
