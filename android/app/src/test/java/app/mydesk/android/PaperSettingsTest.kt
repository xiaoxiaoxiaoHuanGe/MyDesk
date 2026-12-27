package app.mydesk.android

import android.app.Application
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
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
@Config(sdk=[32],application=Application::class,qualifiers="w320dp-h780dp")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PaperSettingsTest {
    @get:Rule val compose=createComposeRule()

    @Test @Config(fontScale=1.65f) fun largePreferencesKeepTitlesAndValuesAndNeverSubmitOnExpand() {
        val data=deskJson.parseToJsonElement("""{"tool_groups":["日程与提醒","收件箱"],"online":true,
            "la_online":true,"image_config":{"model":"sunburst"},"runtime_engine":"Codex"}""").jsonObject
        compose.setContent {DeskAppTheme(true) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
                ImageDefaults(data,false){fail("opening model preferences must not save")}
            }
        }}
        compose.onNodeWithText("生图模型").assertIsDisplayed()
        compose.onNodeWithText("4 张").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("语音输入").assertDoesNotExist()
        compose.onNodeWithText("高级设置").assertDoesNotExist()
    }

    @Test fun serviceIndexRetainsClickGatingAcrossStyleAndModeChanges() {
        var enabled by mutableStateOf(false)
        var style by mutableStateOf(DeskStyle.PAPER)
        var open=0
        compose.setContent { DeskAppTheme(true,style) {
            Column { DeskSettingRow("账号与设备","设备信息", {open++},enabled,SettingsGlyphs.Phone) }
        }}
        compose.onNodeWithTag("paper-setting-row",true).assertIsDisplayed()
        compose.onNodeWithText("账号与设备").assertIsNotEnabled()
        compose.runOnIdle {enabled=true}
        compose.onNodeWithText("设备信息").performClick()
        compose.runOnIdle {style=DeskStyle.HARBOR}
        compose.onNodeWithTag("paper-setting-row",true).assertDoesNotExist()
        compose.onNodeWithText("账号与设备").performClick()
        assertEquals(2,open)
    }
}
