package app.mydesk.android

import android.app.Application
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.*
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
class HarborSettingsTest {
    @get:Rule val compose=createComposeRule()

    @Test fun integrationsHaveHarborArtworkAndCanOnlyOpenWhenEnabled() {
        var count=0
        compose.setContent { DeskAppTheme(true,DeskStyle.HARBOR) {
            Column {
                DeskSettingRow("服务器监控","管理设备",{count++},icon=SettingsGlyphs.Server)
                DeskSettingRow("邮箱","未登录",{count++},enabled=false,icon=SettingsGlyphs.Mail)
            }
        }}
        compose.onAllNodesWithTag("harbor-setting-art",true).assertCountEquals(2)
        compose.onNodeWithText("服务器监控").assertIsEnabled().performClick()
        compose.onNodeWithText("邮箱").assertIsNotEnabled()
        assertEquals(1,count)
    }

    @Test @Config(fontScale=1.55f,qualifiers="w320dp-h760dp")
    fun agentPreferencesOpenOneSectionAtATimeAndDoNotFireCommandsWhenAnimating() {
        val calls=mutableListOf<JsonObject>()
        val data=deskJson.parseToJsonElement("""{"runtime_engine":"Codex","online":true,"la_online":false,
            "tool_groups":["检查运行状态"],"alerts":"important"}""").jsonObject
        compose.setContent {DeskAppTheme(false,DeskStyle.HARBOR) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(14.dp)){
                ImageDefaults(data,false){calls.add(it)}
            }
        }}
        compose.onNodeWithText("生图模型").assertIsDisplayed()
        compose.onNodeWithText("4 张").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("工具目录").assertDoesNotExist()
        assertTrue(calls.isEmpty())
    }

    @Test fun paperSettingsDoNotOptIntoHarborArtwork() {
        compose.setContent { DeskAppTheme(false) {
            Column { DeskSettingRow("邮箱","账户",{},icon=SettingsGlyphs.Mail) }
        }}
        compose.onNodeWithText("邮箱").assertIsDisplayed()
        compose.onNodeWithTag("harbor-setting-art",true).assertDoesNotExist()
    }
}
