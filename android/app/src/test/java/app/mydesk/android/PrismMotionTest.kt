package app.mydesk.android

import android.app.Application
import android.view.View
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.core.view.drawToBitmap
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[32],application=Application::class,qualifiers="w320dp-h720dp")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PrismMotionTest {
    @get:Rule val ui=createComposeRule()

    @Test fun completionFeedbackEndsOnTheViewClock() {
        val model=AssistantModel {_,_->kotlinx.serialization.json.buildJsonObject {
            put("session_id",kotlinx.serialization.json.JsonPrimitive("sample"))
            put("reply",kotlinx.serialization.json.JsonPrimitive("已完成"))
        }}
        ui.mainClock.autoAdvance=false
        ui.setContent {DeskAppTheme(true,DeskStyle.PRISM) {
            PrismObservation(model)
            PrismCore(model.prismPhase,40.dp)
        }}
        ui.mainClock.advanceTimeBy(100)
        ui.runOnIdle {model.draft="测试";model.send("")}
        ui.mainClock.advanceTimeBy(300)
        ui.runOnIdle {assertFalse(model.busy);assertEquals(PrismPhase.Complete,model.prismPhase)}
        ui.mainClock.advanceTimeBy(1500)
        ui.runOnIdle {assertEquals(PrismPhase.Idle,model.prismPhase)}
    }

    @Test fun signalActuallyMovesRespondsToAmplitudeAndFreezesAtApproval() {
        lateinit var view:View
        var level by mutableIntStateOf(0)
        var phase by mutableStateOf(PrismPhase.Listening)
        ui.mainClock.autoAdvance=false
        ui.setContent {
            DeskAppTheme(true,DeskStyle.PRISM) {
                view=LocalView.current
                PrismCore(phase,128.dp){level}
            }
        }
        fun frame():IntArray {
            ui.waitForIdle()
            return ui.runOnIdle {
                val bitmap=view.rootView.drawToBitmap()
                try {
                    IntArray(bitmap.width*bitmap.height).also {
                        bitmap.getPixels(it,0,bitmap.width,0,0,bitmap.width,bitmap.height)
                    }
                } finally {bitmap.recycle()}
            }
        }
        ui.mainClock.advanceTimeBy(240)
        val quiet=frame()
        ui.runOnIdle { level=24000 }
        val loud=frame()
        assertFalse("Amplitude changed but the core did not",quiet.contentEquals(loud))
        ui.runOnIdle { phase=PrismPhase.Executing }
        ui.mainClock.advanceTimeBy(800)
        val run=frame()
        ui.mainClock.advanceTimeBy(630)
        assertFalse("No movement in running state",run.contentEquals(frame()))
        ui.runOnIdle { phase=PrismPhase.Approval }
        ui.mainClock.advanceTimeBy(480)
        val approval=frame()
        ui.mainClock.advanceTimeBy(630)
        assertArrayEquals(approval,frame())
        ui.onNodeWithTag("prism-core-approval",true).assertExists()
    }
}
