package app.mydesk.android

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class, qualifiers = "w360dp-h800dp")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AgentManagementTest {
    @get:Rule val compose = createComposeRule()
    private val requests = mutableListOf<JsonObject>()
    private val data = deskJson.parseToJsonElement("""
        {
          "mode":"仅观察", "paused":false, "online":true, "updated_at":"2026-10-21T08:30:00Z",
          "budget":50, "usage":3, "brief":false, "brief_time":"08:00", "quiet_start":"22:00", "quiet_end":"07:00",
          "policies":[{"id":"p1","name":"示例签到","detail":"仅重试该账号","enabled":false,"available":true}],
          "events":[{"id":"e1","title":"检查站点","detail":"核实异常","status":"等待确认","approval":true}],
          "memories":[], "hosts":[], "tools":["服务器"]
        }
    """).jsonObject

    private fun show(focus: String = "", legacy: Boolean = false) {
        compose.setContent {
            MaterialTheme {
                AgentManagementPage(
                    zone = "Asia/Shanghai", operationId = focus, ask = {}, open = {},
                    request = {
                        requests += it
                        if (legacy) throw ApiError(404, "unknown action")
                        data
                    }
                )
            }
        }
        compose.waitForIdle()
    }

    @Test fun policyOnlyChangesAfterReadingTargetAndConfirming() {
        show()
        compose.onNodeWithText("权限").performClick()
        compose.onNodeWithText("授权").performClick()
        compose.onNodeWithText("取消").performClick()
        assertEquals("status", requests.single().text("op"))
        compose.onNodeWithText("授权").performClick()
        compose.onNodeWithText("确认授权").performClick()
        compose.waitForIdle()
        assertEquals(2, requests.size)
        assertEquals(buildJsonObject { put("op", "policy"); put("id", "p1"); put("enabled", true) }, requests.last())
    }

    @Test fun operationLinkOpensTheCorrespondingRecordAndApprovesOnlyThatRequest() {
        show(focus = "e1")
        compose.onNodeWithText("检查站点").assertIsDisplayed()
        compose.onNodeWithText("允许本次").performClick()
        assertEquals(1, requests.size)
        compose.onNodeWithText("确认执行").performClick()
        compose.waitForIdle()
        assertEquals(buildJsonObject { put("op", "approve"); put("id", "e1") }, requests.last())
    }

    @Test fun pauseDoesNotOverwriteSchedulesOrPermissions() {
        show()
        compose.onNodeWithText("暂停自动操作").performClick()
        compose.onNodeWithText("确认暂停").performClick()
        compose.waitForIdle()
        assertEquals(buildJsonObject { put("op", "settings"); put("paused", true) }, requests.last())
    }

    @Test fun unsupportedBackendNeverShowsWriteControls() {
        show(legacy = true)
        compose.onNodeWithText("请升级服务器", substring = true).assertExists()
        compose.onNodeWithText("暂停自动操作").assertDoesNotExist()
        compose.onNodeWithText("刷新").performClick()
        compose.waitForIdle()
        assertEquals(listOf("status", "status"), requests.map { it.text("op") })
    }

    @Test fun changingDailyLimitOnlySendsWhatWasEdited() {
        show()
        compose.onNodeWithText("偏好").performClick()
        val limit = compose.onNode(hasText("每日模型调用上限") and hasSetTextAction())
        limit.performTextReplacement("2")
        compose.onNodeWithText("保存设置").performClick()
        compose.waitForIdle()
        assertEquals(buildJsonObject { put("op", "settings"); put("budget", 2) }, requests.last())
    }

    @Test fun evidenceStartsCollapsedAndOpensOnlyTheReceivedOperation() {
        var opened = ""
        compose.setContent {
            MaterialTheme {
                androidx.compose.foundation.layout.Column {
                    AssistantReceipt(AssistantLine(false, "已接收", evidence = "北京 10:30\n洛杉矶 10:31", operationId = "e7"),
                        enabled = true, onOperation = { opened = it })
                }
            }
        }
        compose.onNodeWithText("北京", substring = true).assertDoesNotExist()
        compose.onNodeWithText("执行记录").performClick()
        compose.onNodeWithText("北京 10:30").assertIsDisplayed()
        compose.onNodeWithText("洛杉矶 10:31").assertIsDisplayed()
        assertEquals("", opened)
        compose.onNodeWithText("查看进度与结果").performClick()
        assertEquals("e7", opened)
    }

    @Test fun notificationFailureIsSeparateFromUnknownSignInResult() {
        fun task(state: String, message: String) = buildJsonObject { put("status", state); put("message", message) }
        assertEquals("已成功 · 通知失败", taskStatus(task("success", "签到成功 · 飞书通知失败")))
        assertEquals("结果待核实", taskStatus(task("unknown", "未收到标准结果")))
        assertEquals("等待授权", taskStatus(task("failed", "登录失效")))
        assertEquals("失败", taskStatus(task("failed", "签到失败 · 飞书通知失败")))
    }
}
