package app.mydesk.android

import android.app.Application
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.*
import okhttp3.ResponseBody.Companion.toResponseBody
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
class Panel51Test {
    @get:Rule val ui=createComposeRule()

    private val data=deskJson.parseToJsonElement("""{
      "engine":"Codex","model":"gpt-6.2-sol","effort":"high","provider":"openai",
      "options":[{"id":"openai","configured":true},{"id":"deepseek","configured":true}],
      "models":[{"id":"gpt-6.2-sol","efforts":["medium","high"]}],
      "conversation_models":{"openai":[{"id":"gpt-6.2-sol","efforts":["medium","high"]},
      {"id":"gpt-6.1-terra","efforts":["low"]}],"deepseek":[{"id":"deepseek-flash","efforts":["none"]}]},
      "dashboard":{"limit":300,"used":86,"7":{"trend":[{"day":"2026-01-01","calls":11,"usd":1.22}],
      "models":[{"model":"gpt-6.2-sol","calls":11,"usd":1.22,"seconds":12,"rate":92}]},"30":{"models":[],"trend":[]}},
      "image_config":{"model":"sunburst","n":1,"quality":"auto","size":"auto"},
      "cost":{"today":{"calls":86,"usd":1.26},"month":{"calls":211,"usd":28.64}}
    }""").jsonObject

    @Test fun paperPanel()=walk(DeskStyle.PAPER)
    @Test fun prismPanel()=walk(DeskStyle.PRISM)
    @Test fun harborPanel()=walk(DeskStyle.HARBOR)
    private fun walk(style:DeskStyle) {
        val requests=mutableListOf<JsonObject>()
        val m=AssistantModel {action,body->
            requests+=body
            when(action) {
                "engine"->data
                "manage"->deskJson.parseToJsonElement("""{"online":true,"paused":false,"policies":[],"memories":[],"memory_enabled":true}""").jsonObject
                else->error("Unexpected action")
            }
        }
        try{
            ui.setContent {DeskAppTheme(style==DeskStyle.HARBOR,style){ConversationPicker(m)}}
            ui.runOnIdle{m.connectEngine()}
            fun tap(s:String)=ui.onAllNodesWithText(s).onFirst().performScrollTo().performClick()
            fun back()=ui.onNodeWithContentDescription("返回模型面板").performClick()
            ui.waitForIdle()
            ui.onNodeWithText("用量概览").assertExists()
            ui.onNodeWithText("长期记忆").assertIsDisplayed()
            tap("模型调用")
            ui.onNodeWithText("11 次").performScrollTo().assertIsDisplayed()
            tap("30 天")
            ui.onNodeWithContentDescription("安全控制").performScrollTo().performClick()
            ui.onNodeWithText("暂停自动操作").assertExists()
            back()
            tap("默认模型")
            ui.onNodeWithText("生图模型").performScrollTo().assertIsDisplayed()
            ui.onNodeWithText("Sunburst").performScrollTo().assertIsDisplayed()
            ui.onNodeWithText("语音输入").assertDoesNotExist()
            back()
            tap("长期记忆")
            ui.onNodeWithText("自动记忆").assertExists()
            back()
            tap("模型厂商与代理")
            tap("添加模型厂商")
            ui.onNodeWithText("接口地址").assertExists()
            ui.onNodeWithText("取消").performClick()
            back()
            assertTrue(requests.all { it.text("op")=="status" })
            ui.onNodeWithText("用量与预算").assertDoesNotExist()
            ui.onNodeWithText("高级控制").assertDoesNotExist()
        }finally{m.viewModelScope.cancel()}
    }

    @Test fun mailBodyCachesPerSessionAndDoesNotChangeSender() {
        var fetched=0
        val api=MyDeskApi("https://example.invalid",object:SessionVault {
            override var cookie="secret-fixture"
            override var csrf="fixture"
        },okhttp3.OkHttpClient.Builder().addInterceptor { chain->
            fetched++
            okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                .message("OK").code(200).body("""{"body":"hello"}""".toResponseBody()).build()
        }.build())
        val ctx=org.robolectric.RuntimeEnvironment.getApplication()
        val graph=AppGraph(ctx)
        try{
            kotlinx.coroutines.runBlocking{graph.ready.await()}
            graph.javaClass.getDeclaredField("client").apply {isAccessible=true}.set(graph,api)
            @Suppress("UNCHECKED_CAST")
            val state=graph.javaClass.getDeclaredField("mutable").apply {isAccessible=true}.get(graph) as kotlinx.coroutines.flow.MutableStateFlow<HomeState>
            state.value=HomeState(authenticated=true,ready=true,server=api.base)
            kotlinx.coroutines.runBlocking {
                repeat(2){assertEquals("hello",graph.mailDetail("alpha","101").text("body"))}
                assertEquals(1,fetched)
                api.vault.cookie="rotated"
                graph.mailDetail("alpha","101")
                graph.mailDetail("beta","101")
                assertEquals(3,fetched)
            }
        }finally{graph.scope.cancel();graph.store.close()}
    }
}
