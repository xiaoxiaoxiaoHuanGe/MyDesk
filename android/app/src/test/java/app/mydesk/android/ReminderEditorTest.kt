package app.mydesk.android

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import java.time.Instant
import java.time.ZoneId
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[32],application=Application::class,qualifiers="w360dp-h800dp")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReminderEditorTest {
    @get:Rule val compose=createComposeRule()

    @Test fun changesOneOccurrenceByDefaultAndCanChangeSeries() {
        val rule=ReminderRepeat((1..7).toList(),12,30,"Asia/Shanghai","original")
        val initial=Instant.now().plusSeconds(7200)
        val item=Reminder("r1","制造",initial.toString(),"pending","v1",rule,initial.toString(),5)
        var saved:JsonObject?=null
        compose.setContent {
            MaterialTheme { ReminderEditor(item,"Asia/Shanghai",false,false,{}) {saved=it} }
        }
        compose.onNodeWithText("+30 分钟").performScrollTo().performClick()
        compose.onNodeWithText("保存修改").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(setOf("time"),saved!!.keys)
            val diff=Instant.parse(saved!!.text("time")).epochSecond-Instant.now().epochSecond
            assertTrue(diff in 1735L..1800L)
        }
        compose.onNodeWithText("本次及以后").performScrollTo().performClick()
        compose.onNodeWithText("保存修改").performScrollTo().performClick()
        compose.runOnIdle {
            val at=Instant.parse(saved!!.text("time")).atZone(ZoneId.of(rule.timezone))
            assertEquals(at.hour.toString(),saved!!.obj("repeat").text("hour"))
            assertEquals(at.minute.toString(),saved!!.obj("repeat").text("minute"))
        }
    }
}
