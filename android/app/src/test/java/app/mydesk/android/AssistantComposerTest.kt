package app.mydesk.android

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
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
class AssistantComposerTest {
    @get:Rule val compose = createComposeRule()

    private val draft = mutableStateOf("")
    private val recording = mutableStateOf<String?>(null)
    private val busy = mutableStateOf(false)
    private var sent = ""
    private val finishes = mutableListOf<Boolean>()
    private var cancellations = 0
    private var pressed = false

    private fun show() {
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(288.dp)) {
                    AssistantComposer(
                        draft.value, { draft.value = it }, onSend = { sent = draft.value },
                        busy = busy.value, recordingStatus = recording.value,
                        onVoiceClick = { recording.value = if (recording.value == null) "录音中 · 3 秒" else null },
                        voiceModifier = Modifier.voicePress(
                            busy = busy.value,
                            recording = { recording.value != null },
                            hasPermission = { true },
                            begin = { fail("Microphone permission already granted") },
                            start = { recording.value = "录音中 · 0 秒" },
                            pressed = { pressed = it },
                            finish = {
                                finishes += true
                                recording.value = null
                            },
                            cancel = {
                                cancellations++
                                recording.value = null
                            }
                        )
                    )
                }
            }
        }
    }

    @Test fun holdingVoiceSendsExactlyOnceOnRelease() {
        show()
        compose.onNodeWithContentDescription("语音输入").performTouchInput { down(center) }
        compose.onNodeWithContentDescription("结束录音").assertIsDisplayed()
        assertTrue(pressed)
        assertTrue(finishes.isEmpty())
        compose.onNodeWithContentDescription("结束录音").performTouchInput {
            advanceEventTime(420L)
            up()
        }
        compose.onNodeWithContentDescription("语音输入").assertIsDisplayed()
        assertFalse(pressed)
        assertEquals(listOf(true), finishes)
        assertEquals(0, cancellations)
    }

    @Test fun shortTapKeepsRecordingUntilSecondTapThenSends() {
        show()
        compose.onNodeWithContentDescription("语音输入").performTouchInput {
            down(center)
            advanceEventTime(419L)
            up()
        }
        compose.onNodeWithContentDescription("结束录音").assertIsDisplayed()
        assertFalse(pressed)
        assertTrue(finishes.isEmpty())
        compose.onNodeWithContentDescription("结束录音").performTouchInput { click() }
        compose.onNodeWithContentDescription("语音输入").assertIsDisplayed()
        assertEquals(listOf(true), finishes)
        assertEquals(0, cancellations)
    }

    @Test fun voiceBubbleHidesIntentUntilTapped() {
        val model = AssistantModel { _, _ -> error("展开内容不能发起请求") }
        val line = AssistantLine(true, "只检查，不要重启", voiceId="voice-01", voiceSeconds=5)
        compose.setContent { MaterialTheme { VoiceBubble(line, model, MaterialTheme.colorScheme.primary) } }
        compose.onNodeWithContentDescription("播放语音").assertIsDisplayed()
        compose.onNodeWithText(line.text).assertDoesNotExist()
        val toggle = compose.onNodeWithText("5″", substring=true)
        toggle.performClick()
        compose.onNodeWithText(line.text).assertIsDisplayed()
        toggle.performClick()
        compose.onNodeWithText(line.text).assertDoesNotExist()
    }

    @Test fun movingOutsideMicAndReturningFromCancelZoneStillSends() {
        show()
        compose.onNodeWithContentDescription("语音输入").performTouchInput {
            down(center)
            advanceEventTime(1500)
            moveTo(center + androidx.compose.ui.geometry.Offset(width*2f, height*1f))
            moveTo(center - androidx.compose.ui.geometry.Offset(0f, height*2.5f))
            moveTo(center + androidx.compose.ui.geometry.Offset(width*2f, -height*1.5f))
            up()
        }
        assertEquals(listOf(true), finishes)
        assertEquals(0, cancellations)
    }

    @Test fun deliberateUpwardReleaseCancels() {
        show()
        compose.onNodeWithContentDescription("语音输入").performTouchInput {
            down(center)
            advanceEventTime(1400)
            moveTo(center - androidx.compose.ui.geometry.Offset(0f, height*2f))
            up()
        }
        assertTrue(finishes.isEmpty())
        assertEquals(1, cancellations)
    }

    @Test fun cancelledHoldDiscardsRecordingWithoutSending() {
        show()
        compose.onNodeWithContentDescription("语音输入").performTouchInput {
            down(center)
            advanceEventTime(600L)
            cancel()
        }
        compose.onNodeWithContentDescription("语音输入").assertIsDisplayed()
        assertFalse(pressed)
        assertTrue(finishes.isEmpty())
        assertEquals(1, cancellations)
    }

    @Test fun inputGrowsBetweenBottomAlignedActionsAndRejectsBlankMessages() {
        show()
        val mic = compose.onNodeWithContentDescription("语音输入")
        val send = compose.onNodeWithContentDescription("发送")
        val draftField = compose.onNodeWithTag("assistant-draft")
        mic.assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        send.assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).assertIsNotEnabled()
        val initialHeight = draftField.fetchSemanticsNode().boundsInRoot.height
        draftField.performTextReplacement("  ")
        send.assertIsNotEnabled()
        draftField.performTextReplacement("从九千步开始\n目标一万八千步\n用时一个半小时")
        val field = draftField.fetchSemanticsNode().boundsInRoot
        val left = mic.fetchSemanticsNode().boundsInRoot
        val right = send.fetchSemanticsNode().boundsInRoot
        assertTrue(field.height > initialHeight)
        assertTrue(left.right <= field.left && field.right <= right.left)
        assertEquals(left.bottom, right.bottom, 1f)
        assertTrue(left.bottom >= field.bottom - 1f)
        send.assertIsEnabled().performClick()
        assertEquals(draft.value, sent)
        draftField.performTextClearance()
        assertEquals(initialHeight, draftField.fetchSemanticsNode().boundsInRoot.height, 1f)
    }

    @Test @Config(fontScale = 1.5f)
    fun recordingShowsStopAndKeepsDraftAndBothActionsRespectBusy() {
        draft.value = "查询签到"
        show()
        compose.onNodeWithContentDescription("语音输入").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("录音中 · 3 秒").assertIsDisplayed()
        compose.onNodeWithContentDescription("发送").assertIsNotEnabled()
        compose.onNodeWithContentDescription("结束录音").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("查询签到").assertIsDisplayed()
        compose.runOnIdle { busy.value = true }
        compose.onNodeWithContentDescription("语音输入").assertIsNotEnabled()
        compose.onNodeWithContentDescription("发送").assertIsNotEnabled()
        compose.onNodeWithTag("assistant-draft").assertIsNotEnabled()
    }
}
