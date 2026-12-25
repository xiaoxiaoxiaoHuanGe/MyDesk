package app.mydesk.android

import java.io.IOException
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AssistantModelTest {
    @Test fun approvalShowsGoalAndRiskWithoutProgram() {
        val data=buildJsonObject {
            put("progress","生产脚本审批")
            put("reply","北京 · root\n目标：修复发送失败\n影响：可能短暂断开\n回退：还原\n以下为完整 Bash 程序\necho private")
        }
        assertEquals("北京 · 修复发送失败" to "管理员权限 · 可能短暂断开",data.approvalSummary())
    }

    @Test fun nativeApprovalHidesRawArguments() {
        val data=buildJsonObject {put("progress","DSH 原生工具审批");put("reply","command=example")}
        assertFalse(data.approvalSummary().toString().contains("command="))
    }
    private val requests = mutableListOf<JsonObject>()
    private var response = CompletableDeferred<JsonObject>()
    private lateinit var model: AssistantModel

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        model = AssistantModel { action, body ->
            assertEquals("chat", action)
            requests += body
            response.await()
        }
    }

    @After fun tearDown() {
        response.cancel()
        Dispatchers.resetMain()
    }

    @Test fun successfulVoiceSendKeepsExistingTypedDraftAndExactNumbers() = runBlocking {
        model = AssistantModel { action, body ->
            if (action == "engine") buildJsonObject { put("engine","Codex"); put("provider","openai") }
            else {
                requests += body
                buildJsonObject { put("request_id",body.text("request_id")); put("voice_id",body.text("request_id")); put("text","微信步数从 0530 到 6810，1 小时"); put("session_id","s1"); put("reply","已接收") }
            }
        }
        model.connectEngine()
        model.draft = "之前未发送的草稿"
        model.transcribe(byteArrayOf(1), sendNow = true, ip = "")
        withTimeout(5000) { model.viewModelScope.coroutineContext.job.children.toList().joinAll() }
        assertEquals("AQ==", requests.single().text("audio"))
        assertEquals("微信步数从 0530 到 6810，1 小时", model.lines.first().text)
        assertEquals("之前未发送的草稿", model.draft)
    }

    @Test fun answerAndHistoryKeepEvidenceAndOperationReference() {
        val answer = buildJsonObject {
            put("session_id", "s1")
            put("role", "assistant")
            put("text", "正在核对")
            put("reply", "正在核对")
            put("evidence", "北京 10:30\n洛杉矶 10:31")
            put("operation_id", "r1")
        }
        model = AssistantModel { action, _ ->
            if (action == "history") buildJsonObject {
                put("session_id", "s1")
                putJsonArray("messages") { add(answer) }
            } else answer
        }
        model.draft = "昨晚有哪些问题？"
        model.send("")
        val receipt = model.lines.last()
        assertEquals("北京 10:30\n洛杉矶 10:31", receipt.evidence)
        assertEquals("r1", receipt.operationId)
        model.open("s1")
        assertEquals(receipt, model.lines.single())
    }

    @Test fun sendShowsOneBubbleAndClearsDraftBeforeReply() {
        model.draft = "  查询签到  "
        model.send("")
        model.send("")
        assertTrue(model.busy)
        assertEquals("", model.draft)
        assertEquals(listOf(AssistantLine(true, "查询签到")), model.lines)
        assertEquals(1, requests.size)

        response.complete(buildJsonObject { put("session_id", "s1"); put("reply", "已签到") })
        assertFalse(model.busy)
        assertEquals(listOf(AssistantLine(true, "查询签到"), AssistantLine(false, "已签到")), model.lines)
        assertNull(model.retry)
    }

    @Test fun failedSendRestoresTextAndRetryKeepsRequestWithoutDuplicatingBubble() {
        model.draft = "查询出口 IP"
        model.send("东京")
        response.completeExceptionally(IOException())
        assertFalse(model.busy)
        assertTrue(model.error.isNotBlank())
        assertEquals("查询出口 IP", model.draft)
        assertTrue(model.lines.isEmpty())
        val first = requests.single()
        assertSame(first, model.retry)

        response = CompletableDeferred()
        model.resend(first)
        model.resend(first)
        assertEquals(2, requests.size)
        assertSame(first, requests.last())
        assertEquals("", model.draft)
        assertEquals(listOf(AssistantLine(true, "查询出口 IP")), model.lines)
        response.complete(buildJsonObject { put("session_id", "s1"); put("reply", "东京") })
        assertEquals(2, model.lines.size)
        assertEquals("", model.error)
    }

    @Test fun editingFailedMessageSendsNewRequestAndIgnoresStaleRetry() {
        model.draft = "查询签到"
        model.send("")
        response.completeExceptionally(IOException())
        val first = requests.single()
        model.draft = "查询邮件"
        response = CompletableDeferred()
        model.resend(first)
        model.send("")
        assertEquals(2, requests.size)
        assertNotEquals(first.text("request_id"), requests.last().text("request_id"))
        assertEquals(listOf(AssistantLine(true, "查询邮件")), model.lines)
    }

    @Test fun invalidReplyRestoresHistoryAndKeepsUnrelatedDraftWhenConfirmingPlan() {
        model = AssistantModel { action, body ->
            if (action == "history") buildJsonObject {
                put("session_id", "s1")
                putJsonArray("messages") {
                    addJsonObject {
                        put("role", "assistant")
                        put("text", "要替换计划吗？")
                        put("confirm_id", "p1")
                    }
                }
            } else {
                requests += body
                response.await()
            }
        }
        model.open("s1")
        val history = listOf(AssistantLine(false, "要替换计划吗？", "p1"))
        assertEquals(history, model.lines)
        model.draft = "另一条未发出的消息"
        model.decide("p1", true)
        assertEquals(history + AssistantLine(true, "替换为新计划"), model.lines)
        assertEquals("另一条未发出的消息", model.draft)
        response.complete(buildJsonObject {})
        assertEquals(history, model.lines)
        assertSame(requests.single(), model.retry)
        assertEquals("另一条未发出的消息", model.draft)
        model.clear()
        assertNull(model.retry)
        assertTrue(model.lines.isEmpty())
    }

    @Test fun tapAppendsTranscriptionAndHoldSendsOnceBeforeReply() = runBlocking {
        val sent = CompletableDeferred<Unit>()
        model = AssistantModel { action, body ->
            if (action == "engine") buildJsonObject { put("engine","Codex"); put("provider","openai") }
            else if (action == "transcribe") buildJsonObject { put("text", " 查询签到 ") }
            else {
                requests += body
                sent.complete(Unit)
                response.await()
            }
        }
        model.connectEngine()
        model.draft = "请"
        model.transcribe(byteArrayOf(1), sendNow = false, ip = "")
        withTimeout(5000) { model.viewModelScope.coroutineContext.job.children.toList().joinAll() }
        assertEquals("请 查询签到", model.draft)
        assertTrue(model.lines.isEmpty())
        assertTrue(requests.isEmpty())

        model.draft = ""
        model.transcribe(byteArrayOf(1), sendNow = true, ip = "")
        withTimeout(5000) { sent.await() }
        assertEquals("AQ==", requests.single().text("audio"))
        assertEquals("", model.draft)
        assertEquals(requests.single().text("request_id"), model.lines.single().voiceId)
        response.complete(buildJsonObject { put("session_id", "s1"); put("reply", "已签到"); put("request_id",requests.single().text("request_id")) })
        withTimeout(5000) { model.viewModelScope.coroutineContext.job.children.toList().joinAll() }
        assertEquals(2, model.lines.size)
    }
}
