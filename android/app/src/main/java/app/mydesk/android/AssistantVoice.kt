package app.mydesk.android

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.media.MicrophoneDirection
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

private const val HoldMillis = 420L
internal const val MaxMillis = 60000L

/** Unlink before capturing so even a crash leaves no audio file on disk. */
internal fun openRecording(context: Context): RandomAccessFile {
    val path = File.createTempFile("desk-voice-", ".m4a", context.cacheDir)
    val file = try {
        RandomAccessFile(path, "rw")
    } catch (error: Exception) {
        path.delete()
        throw error
    }
    try {
        check(path.delete())
        return file
    } catch (error: Exception) {
        file.close()
        path.delete()
        throw error
    }
}

internal class VoiceCapture(
    private val openAudio: (Context) -> RandomAccessFile = ::openRecording,
    private val create: (Context) -> VoiceDevice = ::AndroidVoiceDevice
) {
    var startedAt by mutableLongStateOf(0L)
        private set
    private var recorder: VoiceDevice? = null
    private var file: RandomAccessFile? = null

    private var attemptsLeft = 0

    // The native audio session can appear slightly later than MediaRecorder.start().
    fun refreshSuppression() {
        val input = recorder ?: return
        if (attemptsLeft == 0) return
        attemptsLeft--
        try {
            if (input.suppressNoise()) attemptsLeft = 0
        } catch (_: RuntimeException) {
            // Some vendors expose an effect that is unusable on the selected route.
            attemptsLeft = 0
        }
    }

    fun start(context: Context) {
        if (recorder != null) return
        try {
            startSource(context, MediaRecorder.AudioSource.VOICE_COMMUNICATION)
        } catch (error: Exception) {
            // Permission failures apply to both sources. Never retry with a live recorder.
            if (error is SecurityException) throw error
            startSource(context, MediaRecorder.AudioSource.MIC)
        }
    }

    private fun startSource(context: Context, source: Int) {
        val audio = openAudio(context)
        file = audio
        try {
            val input = create(context)
            recorder = input
            input.prepare(source, audio.fd)
            if (Build.VERSION.SDK_INT >= 29 && source == MediaRecorder.AudioSource.VOICE_COMMUNICATION) {
                try {
                    if (input.direction(MicrophoneDirection.MIC_DIRECTION_TOWARDS_USER)) {
                        // Narrow the pickup while allowing some movement of the phone.
                        input.focus(0.7f)
                    }
                } catch (_: RuntimeException) {
                    // Direction and zoom are optional even on Android 10+.
                }
            }
            input.start()
            startedAt = SystemClock.elapsedRealtime()
            attemptsLeft = 3
            refreshSuppression()
        } catch (e: Exception) {
            cancel()
            throw e
        }
    }

    fun finish(): ByteArray {
        try {
            val audio = checkNotNull(file)
            checkNotNull(recorder).stop()
            require(audio.length() in 1..655360L)
            audio.seek(0)
            return ByteArray(audio.length().toInt()).also { audio.readFully(it) }
        } finally {
            cancel()
        }
    }

    fun cancel() {
        runCatching { recorder?.release() }
        runCatching { file?.close() }
        recorder = null
        attemptsLeft = 0
        file = null
        startedAt = 0L
    }
}

@Composable
internal fun AssistantVoiceComposer(
    model: AssistantModel,
    ip: String,
    startImmediately: Boolean,
    onLaunchHandled: () -> Unit,
    onRecording: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val capture = remember { VoiceCapture() }
    val recording = capture.startedAt != 0L
    val currentIp by rememberUpdatedState(ip)
    val notify by rememberUpdatedState(onRecording)
    var pressed by remember { mutableStateOf(false) }
    var seconds by remember { mutableIntStateOf(0) }

    fun cancel() {
        capture.cancel()
        pressed = false
        notify(false)
    }
    fun start() {
        if (model.busy || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        model.error = ""
        try {
            capture.start(context)
            seconds = 0
            notify(true)
        } catch (_: Exception) {
            cancel()
            model.error = "无法启动录音，请检查麦克风权限与占用情况"
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) start() else model.error = "请在系统设置中允许 MyDesk 使用麦克风"
    }
    fun begin() {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) start()
        else permission.launch(Manifest.permission.RECORD_AUDIO)
    }
    fun expire() {
        cancel()
        model.error = "录音已达到 60 秒，已取消本次录音。请缩短后重试。"
    }
    fun finish(sendNow: Boolean) {
        if (capture.startedAt == 0L) return
        if (SystemClock.elapsedRealtime() - capture.startedAt >= MaxMillis) {
            expire()
            return
        }
        val duration = ((SystemClock.elapsedRealtime() - capture.startedAt + 500) / 1000).toInt()
        val audio = try {
            capture.finish()
        } catch (_: Exception) {
            model.error = "录音过短或不可用，请重新录制"
            return
        } finally {
            pressed = false
            notify(false)
        }
        model.transcribe(audio, sendNow, currentIp, duration)
    }
    DisposableEffect(capture, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) cancel()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            cancel()
        }
    }
    LaunchedEffect(startImmediately, lifecycle) {
        if (startImmediately) {
            lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
            onLaunchHandled()
            begin()
        }
    }
    LaunchedEffect(capture.startedAt) {
        val start = capture.startedAt
        if (start == 0L) return@LaunchedEffect
        while (capture.startedAt == start) {
            val elapsed = SystemClock.elapsedRealtime() - start
            seconds = (elapsed / 1000).toInt()
            if (elapsed >= MaxMillis) {
                expire()
                break
            }
            delay(200)
            if (capture.startedAt == start) capture.refreshSuppression()
        }
    }
    val recordingStatus = when {
        !recording -> null
        pressed -> "上滑取消 · 松开发送 · ${seconds} 秒"
        else -> "录音中 · ${seconds} 秒"
    }
    AssistantComposer(
        value = model.draft,
        onValueChange = { model.draft = it },
        onSend = { model.send(ip) },
        busy = model.busy,
        recordingStatus = recordingStatus,
        onVoiceClick = { if (capture.startedAt == 0L) begin() else finish(false) },
        voiceModifier = Modifier.voicePress(
            busy = model.busy,
            recording = { capture.startedAt != 0L },
            hasPermission = { context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED },
            begin = ::begin,
            start = ::start,
            pressed = { pressed = it },
            finish = ::finish,
            cancel = ::cancel
        )
    )
}

internal fun Modifier.voicePress(
    busy: Boolean,
    recording: () -> Boolean,
    hasPermission: () -> Boolean,
    begin: () -> Unit,
    start: () -> Unit,
    pressed: (Boolean) -> Unit,
    finish: (Boolean) -> Unit,
    cancel: () -> Unit
): Modifier = pointerInput(busy) {
    if (busy) return@pointerInput
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        if (recording()) {
            waitForUpOrCancellation()?.let { it.consume(); finish(false) }
        } else if (!hasPermission()) {
            waitForUpOrCancellation()?.let { it.consume(); begin() }
        } else {
            start()
            pressed(recording())
            val release = waitForUpOrCancellation()
            pressed(false)
            if (release == null || down.position.y - release.position.y > 48 * density) cancel() else {
                release.consume()
                if (release.uptimeMillis - down.uptimeMillis >= HoldMillis) finish(true)
            }
        }
    }
}
