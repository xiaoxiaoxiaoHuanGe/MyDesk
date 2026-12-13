package app.mydesk.android

import android.app.Application
import android.media.MediaRecorder.AudioSource
import android.media.MicrophoneDirection
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.RandomAccessFile

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
class VoiceCaptureTest {
    @get:Rule val temporary = TemporaryFolder()
    private val context get() = RuntimeEnvironment.getApplication()
    private val events = mutableListOf<String>()
    private val bytes = byteArrayOf(1, 2, 3, 4)
    private val devices = mutableListOf<Device>()

    private inner class Device : VoiceDevice {
        lateinit var file: FileDescriptor
        var failStart = false
        var unsupported = false
        var noDirection = false
        var waitingForSession = false
        override fun prepare(source: Int, output: FileDescriptor) {
            events += "prepare:$source"
            file = output
        }
        override fun direction(value: Int): Boolean {
            events += "direction:$value"
            if (unsupported) throw UnsupportedOperationException()
            return !noDirection
        }
        override fun focus(zoom: Float) {
            assertTrue(zoom > 0f && zoom <= 1f)
            events += "focus"
        }
        override fun start() {
            events += "start"
            if (failStart) throw IllegalStateException("source unavailable")
        }
        override fun suppressNoise(): Boolean {
            events += "denoise"
            if (unsupported) throw IllegalStateException("no audio effect")
            return !waitingForSession
        }
        override fun stop() {
            events += "stop"
            FileOutputStream(file).write(bytes)
        }
        override fun release() { events += "release" }
    }

    // Windows JVMs cannot unlink an open descriptor like Android can.
    private fun capture(configure: Device.() -> Unit = {}) = VoiceCapture(
        openAudio = { RandomAccessFile(temporary.newFile(), "rw") }
    ) {
        Device().also { devices.add(it); it.configure() }
    }

    @Test fun facesUserAndEnablesSuppressionWithoutChangingRecordedBytes() {
        val input = capture()
        input.start(context)
        input.start(context)
        assertArrayEquals(bytes, input.finish())
        input.cancel()
        assertEquals(listOf("prepare:${AudioSource.VOICE_COMMUNICATION}",
            "direction:${MicrophoneDirection.MIC_DIRECTION_TOWARDS_USER}", "focus",
            "start", "denoise", "stop", "release"), events)
        assertFalse(devices.single().file.valid())
        assertEquals(0L, input.startedAt)
    }

    @Test fun sourceFailureClosesFirstDescriptorAndReopensTheNormalMic() {
        val input = capture { failStart = devices.size == 1 }
        input.start(context)
        assertEquals(2, devices.size)
        assertFalse(devices.first().file.valid())
        assertTrue(events.indexOf("release") < events.indexOf("prepare:${AudioSource.MIC}"))
        assertArrayEquals(bytes, input.finish())
        assertEquals(2, events.count { it == "release" })
    }

    @Test fun optionalEffectsNeverInterruptOrRestartTheRecording() {
        val input = capture { unsupported = true }
        input.start(context)
        assertTrue("denoise" in events)
        assertFalse("focus" in events)
        assertArrayEquals(bytes, input.finish())
        assertEquals(1, devices.size)
    }

    @Test fun noZoomWithoutDirectionAndDelayedAudioSessionIsRetriedOnlyWhileRecording() {
        val input = capture { noDirection = true; waitingForSession = true }
        input.start(context)
        assertFalse("focus" in events)
        devices.single().waitingForSession = false
        input.refreshSuppression()
        input.refreshSuppression()
        input.cancel()
        input.refreshSuppression()
        assertEquals(2, events.count { it == "denoise" })
        assertEquals("release", events.last())
        assertFalse(devices.single().file.valid())
    }

    @Test fun bothSourcesFailCleanly() {
        val input = capture { failStart = true }
        assertThrows(IllegalStateException::class.java) { input.start(context) }
        assertEquals(2, devices.size)
        assertEquals(2, events.count { it == "release" })
        assertTrue(devices.none { it.file.valid() })
        assertEquals(0L, input.startedAt)
    }
}
