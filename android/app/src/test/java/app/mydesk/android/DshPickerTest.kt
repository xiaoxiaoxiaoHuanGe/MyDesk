package app.mydesk.android

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[32], application=Application::class, qualifiers="w360dp-h800dp")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DshPickerTest {
    @get:Rule val compose = createComposeRule()
    private val data = deskJson.parseToJsonElement("""{
        "provider":"openai","online":true,"proactive":true,
        "options":[{"id":"openai","configured":true,"model":"model-a"},
        {"id":"deepseek","configured":false,"model":"deepseek-flash"}],
        "routes":{"current":"洛杉矶直连","paths":[{"name":"洛杉矶直连","ms":710,"ts":1}]}
    }""").jsonObject
    @Test fun credentialsAreOnlySavedAfterExplicitSubmission() {
        val actions=mutableListOf<JsonObject>()
        compose.setContent {
            MaterialTheme {
                EnginePanel(data,false,"",{}, {actions+=it}, {})
            }
        }
        compose.onNodeWithText("DeepSeek").performClick()
        val field=compose.onNode(hasText("DeepSeek API Key") and hasSetTextAction())
        field.performScrollTo().assertIsDisplayed().performTextReplacement("temporary-fixture")
        assertEquals(0,actions.size)
        compose.onNodeWithText("验证并保存").performScrollTo().assertIsEnabled().performClick()
        assertEquals("save_deepseek",actions.single().text("op"))
        assertEquals("temporary-fixture",actions.single().text("api_key"))
    }
    @Test fun routesCanBeCheckedWithoutSwitching() {
        val actions=mutableListOf<JsonObject>()
        compose.setContent { MaterialTheme { EnginePanel(data,false,"",{ error("意外切换") },{actions+=it},{}) } }
        compose.onNodeWithText("OpenAI 线路").performClick()
        compose.onNodeWithText("710 ms").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("重新检测").performScrollTo().performClick()
        assertEquals("probe",actions.single().text("op"))
    }
    @Test fun hostStatusReflectsServer() {
        val info=buildJsonObject { data.forEach { (k,v)->put(k,v) }; put("runtime","host");put("mode","managed");put("la_online",true); put("tool_groups",buildJsonArray { add("域名解析") }) }
        compose.setContent { MaterialTheme { EnginePanel(info,false,"",{}, {}, {}) } }
        compose.onNodeWithText("运维模式").assertDoesNotExist()
        compose.onNodeWithContentDescription("设置").performClick()
        compose.onNodeWithText("北京在线").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("洛杉矶在线").assertIsDisplayed()
        compose.onNodeWithText("审批模式").assertDoesNotExist()
        compose.onNodeWithText("工具目录").performScrollTo().performClick()
        compose.onNodeWithText("域名解析").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("图片生成").performScrollTo().performClick()
        compose.onNodeWithText("域名解析").assertDoesNotExist()
    }
    @Test fun versionOnlyInPicker() {
        assertEquals("Sol",modelLabel("gpt-6.2-sol"))
        assertEquals("Astra",modelLabel("gpt-6.4-astra"))
        assertEquals("GPT-6.4 Astra",pickerLabel("gpt-6.4-astra"))
        assertEquals("GPT-6 Luna",pickerLabel("gpt-6-luna"))
        assertEquals("DeepSeek V4 Pro",pickerLabel("deepseek-v4-pro"))
    }
    @Test fun approvalsDoNotAutoSubmit() {
        var decision=""
        compose.setContent { MaterialTheme {
            DshRunControls(buildJsonObject { put("state","approval"); put("reply","删除提醒"); put("approval_id","current") },
                false, {act,ok,_ -> decision=act+ok})
        } }
        compose.onNodeWithText("拒绝").assertIsDisplayed()
        assertEquals("",decision)
        compose.onNodeWithText("删除提醒").assertIsDisplayed()
        assertEquals("",decision)
        compose.onNodeWithText("允许").performClick()
        assertEquals("decisiontrue",decision)
    }
    @Test fun productionApprovalShowsSummaryAndBindsSingleTap() {
        val decisions=mutableListOf<String>()
        compose.setContent { MaterialTheme {
            DshRunControls(buildJsonObject {
                put("state","approval"); put("approval_id","current"); put("progress","生产脚本审批")
                put("reply","目标：修复收发失败\n影响：可能短暂中断\n以下为完整 Bash 程序\necho hidden")
            },false,{act,ok,id -> decisions.add("$act-$ok-$id")})
        } }
        compose.onNodeWithText("北京 · 修复收发失败").assertIsDisplayed()
        compose.onNodeWithText("管理员权限 · 可能短暂中断").assertIsDisplayed()
        compose.onNodeWithText("echo hidden",substring=true).assertDoesNotExist()
        assertEquals(0,decisions.size)
        compose.onNodeWithText("允许").assertIsDisplayed().performClick()
        assertEquals(listOf("decision-true-current"),decisions)
    }
}
