package app.mydesk.android

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class AssistantTest {
    @Test fun retryReusesTheOriginalCommandAndNewMessagesGetNewIds() {
        val first = assistantChatRequest("s1", "  看看我的出口 IP  ", "日本 · 东京")
        val second = assistantChatRequest("s1", "看看我的出口 IP", "日本 · 东京")
        assertNotEquals(first.text("request_id"), second.text("request_id"))
        assertSame(first, assistantChatRequest("s1", "看看我的出口 IP", "当前网络已变化", first))
        assertNotSame(first, assistantChatRequest("s2", "看看我的出口 IP", "", first))
        assertEquals("看看我的出口 IP", first.text("text"))
        assertEquals("日本 · 东京", first.text("ip"))
        val ordinary = assistantChatRequest("", "查询签到", "日本 · 东京")
        assertFalse("ip" in ordinary)
        assertFalse("session_id" in ordinary)
        val request = assistantPlanDecision("s1", "pending-step", replace=false)
        assertSame(request, assistantPlanDecision("s1", "pending-step", false, request))
        assertNotSame(request, assistantPlanDecision("s1", "pending-step", true, request))
        assertEquals("s1", request.text("session_id"))
        assertEquals("pending-step", request.text("confirm_id"))
        assertEquals("false", request.text("replace"))
        assertFalse("text" in request)
    }

    @Test fun keyIsNotResentWhenHiddenAndProxyCanBeDisabled() {
        val unchanged = AssistantConfig().payload("")
        assertFalse("api_key" in unchanged)
        assertEquals("http://127.0.0.1:17891", unchanged.text("proxy"))
        val direct = AssistantConfig(proxy = "").payload("  example-key ")
        assertEquals("", direct.text("proxy"))
        assertEquals("example-key", direct.text("api_key"))
        assertTrue(runCatching { AssistantConfig(baseUrl="http://unsafe.invalid/v1").payload("secret") }.isFailure)
    }
    @Test fun assistantWaitsForModelRepliesWithoutChangingOtherRequests() = runBlocking {
        val server = MockWebServer()
        val timeouts = mutableListOf<Int>()
        val client = OkHttpClient.Builder()
            .readTimeout(5, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                timeouts.add(chain.readTimeoutMillis())
                chain.proceed(chain.request())
            }.build()
        val vault = object : SessionVault {
            override var cookie = "mydesk_session=test"
            override var csrf = "guard"
        }
        server.start()
        try {
            val api = MyDeskApi(server.url("/").toString().trimEnd('/'), vault, client)
            server.enqueue(MockResponse().setBody("{}"))
            server.enqueue(MockResponse().setBody("{}"))
            api.request("/api/assistant/chat", "POST", buildJsonObject { put("text", "查签到") })
            api.request("/api/session")
            val wire = server.takeRequest()
            assertEquals("guard", wire.getHeader("X-MyDesk-CSRF"))
            assertEquals(vault.cookie, wire.getHeader("Cookie"))
            assertTrue("Allow the assistant time to summarize mail", timeouts.first() >= 120_000)
            assertEquals(5000, timeouts.last())
        } finally {
            server.shutdown()
        }
    }
}
