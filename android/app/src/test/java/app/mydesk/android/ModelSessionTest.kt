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
class ModelSessionTest {
    private val dispatcher=StandardTestDispatcher()
    private val api=mutableListOf<Pair<String,JsonObject>>()
    private val prefs=deskJson.parseToJsonElement("""{
        "engine":"Codex","provider":"openai","model":"gpt-6.2-sol","effort":"high",
        "options":[{"id":"openai","configured":true},{"id":"deepseek","configured":true}],
        "conversation_models":{"openai":[{"id":"gpt-6.2-sol","efforts":["medium","high"]},{"id":"gpt-6.1-terra","efforts":["low"]}],
            "deepseek":[{"id":"deepseek-flash","efforts":["none","high"]}]}
    }""").jsonObject
    private lateinit var model:AssistantModel
    @Before fun init(){
        Dispatchers.setMain(dispatcher)
        model=AssistantModel {action,body->
            api+=action to body
            when(action){
                "engine"->prefs
                "start"->buildJsonObject {
                    put("session_id","session1");put("request_id",body.text("request_id"))
                    put("state","done");put("reply","收到")
                }
                else->error(action)
            }
        }
        model.connectEngine();dispatcher.scheduler.runCurrent()
    }
    @After fun stop(){model.viewModelScope.cancel();Dispatchers.resetMain()}
    @Test fun temporaryModelAndViewHintAreOnlySentOnThisTurn() {
        model.chooseConversation("openai","gpt-6.1-terra","low")
        model.screenHint=buildJsonObject {put("page","server");put("host","北京服务器")}
        model.draft="这台机器怎么样？";model.send("");dispatcher.scheduler.runCurrent()
        val body=api.last().second
        assertEquals("gpt-6.1-terra",body.text("conversation_model"))
        assertEquals("low",body.text("conversation_effort"))
        assertEquals("北京服务器",body.obj("screen").text("host"))
        assertEquals(listOf("engine","start"),api.map{it.first})
        model.clear()
        assertEquals("gpt-6.2-sol",model.engine.text("model"))
        model.screenHint=null
        model.draft="新对话";model.send("");dispatcher.scheduler.runCurrent()
        assertFalse("screen" in api.last().second)
        assertFalse("conversation_model" in api.last().second)
    }
    @Test fun changingProviderNeverSendsPreviousThreadOrItsFiles() {
        model.draft="第一段";model.send("");dispatcher.scheduler.runCurrent()
        model.draft="另一个会话"
        model.attachment=buildJsonObject {put("name","old.txt")}
        model.chooseConversation("deepseek","deepseek-flash","none")
        assertFalse(model.hasSession);assertTrue(model.lines.isEmpty());assertNull(model.attachment)
        assertEquals("另一个会话",model.draft)
        model.send("");dispatcher.scheduler.runCurrent()
        assertEquals("deepseek",api.last().second.text("provider"))
        assertFalse("session_id" in api.last().second)
        assertFalse("attachment" in api.last().second)
    }
    @Test fun invalidModelCannotResetCurrentMessages() {
        model.draft="保留";model.send("");dispatcher.scheduler.runCurrent()
        model.chooseConversation("deepseek","not-in-catalog","high")
        assertTrue(model.hasSession)
        assertEquals("openai",model.engine.text("provider"))
        assertTrue(model.error.isNotBlank())
    }

    @Test fun approvalCannotReplacePublicNotesOrLeakScripts() {
        val calls=mutableListOf<String>()
        val gate=CompletableDeferred<Unit>()
        val name="我先检查运行记录。"
        val events=buildJsonArray { addJsonObject {put("seq",1);put("kind","note");put("text",name);put("status","done")} }
        fun packet(phase:String,answer:String)=buildJsonObject {
            put("session_id","s1");put("request_id","req");put("state",phase);put("reply",answer)
            put("timeline",events)
            if(phase=="approval")put("approval_id","abc")
        }
        val chat=AssistantModel {action,_->
            calls+=action
            when(action){
                "engine"->prefs
                "start"->packet("approval","以下为完整 Bash 程序 private")
                "progress"->{gate.await();packet("done","未执行")}
                else->error(action)
            }
        }
        try {
            chat.connectEngine(); dispatcher.scheduler.runCurrent()
            chat.draft="查看";chat.send("");dispatcher.scheduler.runCurrent()
            assertTrue(chat.lines.last().text.isEmpty())
            assertEquals(name,chat.lines.last().timeline.single().text)
            assertFalse(chat.lines.toString().contains("private"))
            gate.complete(Unit);dispatcher.scheduler.advanceUntilIdle()
            assertEquals("未执行",chat.lines.last().text)
            assertEquals(name,chat.lines.last().timeline.single().text)
            assertFalse(calls.contains("decision"))
        } finally {chat.viewModelScope.cancel()}
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class TaskPagesTest {
    private val dispatcher=StandardTestDispatcher()
    private var keys=mutableListOf<JsonObject>()
    private var fail=false
    private lateinit var view:TaskPages
    @Before fun init(){
        Dispatchers.setMain(dispatcher)
        view=TaskPages {q->
            keys+=q
            if(fail)throw java.io.IOException("offline")
            val p=q.text("page").toInt()
            buildJsonObject {
                put("task_id",q.text("task_id"));put("status",q.text("status"))
                put("anchor",63);put("page",p);put("pages",2);put("total",23)
                putJsonArray("items"){
                    for(i in (if(p==1) 1..20 else 21..23))addJsonObject{put("id",i);put("task_id",q.text("task_id"))}
                }
            }
        }
    }
    @After fun close(){view.viewModelScope.cancel();Dispatchers.resetMain()}
    @Test fun cacheAndFailureKeepOnePageAndNeverMixFilters() {
        view.open("one");dispatcher.scheduler.runCurrent()
        assertEquals(20,view.state.items.size)
        val ref=view.state.anchor
        fail=true;view.open("one","all",2,ref);dispatcher.scheduler.runCurrent()
        assertEquals(1,view.state.page);assertTrue(view.error.isNotEmpty())
        fail=false;view.retry();dispatcher.scheduler.runCurrent()
        assertEquals(2,view.state.page);assertEquals(3,view.state.items.size)
        view.open("one","all",1,ref)
        assertEquals(1,view.state.page);assertEquals(3,keys.size)
        view.open("one","failed",1,ref);dispatcher.scheduler.runCurrent()
        assertEquals("failed",keys.last().text("status"))
        view.open("two");dispatcher.scheduler.runCurrent()
        assertEquals("two",view.state.id)
        assertTrue(view.state.items.all{it.text("task_id")=="two"})
    }
}
