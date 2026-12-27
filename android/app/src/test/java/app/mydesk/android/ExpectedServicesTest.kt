package app.mydesk.android

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[32],application=Application::class,qualifiers="w360dp-h800dp")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExpectedServicesTest {
    @get:Rule val ui=createComposeRule()

    @Test fun shieldShowsOnlyGrantedPoliciesAndNeverChangesMonitoring() {
        val calls=mutableListOf<JsonObject>()
        val data=deskJson.parseToJsonElement("""{"online":true,"mode":"值守中","paused":false,
            "service_rules":[{"id":"r1","host_name":"北京服务器","kind":"docker","name":"sample-web",
            "expected":"stopped","actual":"已停止","status":"match"}]}""").jsonObject
        ui.setContent { MaterialTheme { AgentManagementPage("Asia/Shanghai","",{},{},POLICIES) { calls+=it;data } } }
        ui.onNodeWithText("服务例外").assertDoesNotExist()
        ui.onNodeWithText("sample-web",substring=true).assertDoesNotExist()
        ui.onNodeWithText("暂无已授权的自动操作").assertIsDisplayed()
        assertEquals("status",calls.single().text("op"))
    }

    @Test fun silentServiceCheckKeepsEvidenceWithoutAnEmptyReply() {
        val model=AssistantModel { op,args->
            when(op) {
                "engine" -> buildJsonObject {put("engine","Codex");put("provider","openai")}
                "start" -> buildJsonObject {
                    put("session_id","test1");put("request_id",args.text("request_id"))
                    put("state","done");put("outcome","silent");put("reply","")
                    put("evidence","已核实 sample-web 已停止")
                }
                else->error(op)
            }
        }
        ui.setContent { MaterialTheme { AssistantConversation(model,false,{}, {},Modifier) } }
        ui.runOnIdle {model.connectEngine()}
        ui.runOnIdle {model.draft="只在状态异常时通知";model.send("")}
        ui.waitForIdle()
        assertEquals("silent",model.lines.last().outcome)
        ui.onNodeWithText("已核实 sample-web 已停止").assertDoesNotExist()
        ui.onNodeWithText("静默完成 · 执行记录").performClick()
        ui.onNodeWithText("已核实 sample-web 已停止").assertIsDisplayed()
        ui.onNodeWithContentDescription("复制正文").assertDoesNotExist()
    }
}
