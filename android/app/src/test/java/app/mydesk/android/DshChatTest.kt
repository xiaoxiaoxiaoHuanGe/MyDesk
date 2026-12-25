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
class DshChatTest {
    private val dispatcher = StandardTestDispatcher()
    private val order = mutableListOf<String>()
    private var state = "running"
    private var selected = "openai"
    private var active = false
    private var reads = 0
    private lateinit var model: AssistantModel

    private fun task() = buildJsonObject {
        put("request_id", "one-task")
        put("session_id", "one-session")
        put("state", state)
        put("provider", selected)
        put("progress", "正在读取主机")
        put("text", "查服务器")
        put("reply", if (state == "done") "完成" else "部分回复")
        if (state == "approval") put("approval_id","unique")
        putJsonArray("trace") { add("读取主机") }
    }
    @Before fun setup() {
        Dispatchers.setMain(dispatcher)
        model=AssistantModel { action, body ->
            order+=action
            when(action) {
                "engine" -> {
                    if (body.text("op")=="select") selected=body.text("provider")
                    buildJsonObject {
                        put("engine","Codex")
                        put("provider",selected)
                        if(active) put("active",task())
                    }
                }
                "start" -> {
                    assertEquals(selected,body.text("provider"))
                    task()
                }
                "progress" -> { reads++;task() }
                "decision" -> {
                    assertEquals("unique",body.text("approval_id"))
                    state="done";task()
                }
                "interrupt" -> { state="cancelled";task() }
                "history" -> buildJsonObject { putJsonArray("messages"){} }
                else -> error(action)
            }
        }
    }
    @After fun stop() {
        model.viewModelScope.cancel()
        Dispatchers.resetMain()
    }
    private fun init() {
        model.connectEngine()
        dispatcher.scheduler.runCurrent()
    }
    @Test fun incrementalAndFinalResponsesKeepOneBubble() {
        init()
        model.draft="查服务器"
        model.send("")
        dispatcher.scheduler.runCurrent()
        assertEquals("",model.draft)
        assertEquals("部分回复",model.lines.last().text)
        state="done"
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("查服务器","完成"),model.lines.map{it.text})
        assertFalse(model.busy)
        assertEquals(1,order.count{it=="start"})
    }
    @Test fun reconnectAndStopDoesNotDispatchAgain() {
        active=true
        init()
        assertTrue(model.busy)
        model.control("interrupt")
        dispatcher.scheduler.advanceUntilIdle()
        assertFalse(model.busy)
        assertFalse(order.contains("start"))
        assertTrue(order.contains("interrupt"))
    }
    @Test fun decisionCarriesServerToken() {
        state="approval"
        active=true
        init()
        model.control("decision", true, "stale")
        dispatcher.scheduler.runCurrent()
        assertFalse(order.contains("decision"))
        model.control("decision", true, "unique")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals("完成",model.lines.last().text)
        assertEquals(1,order.count{it=="decision"})
    }
    @Test fun modelSwitchStartsWithNoPriorHistory() {
        init()
        model.draft="待发送"
        model.selectProvider("deepseek")
        dispatcher.scheduler.runCurrent()
        assertEquals("deepseek",model.engine.text("provider"))
        assertEquals("待发送",model.draft)
        assertTrue(model.lines.isEmpty())
        assertEquals(listOf("engine","engine"),order)
    }
}
