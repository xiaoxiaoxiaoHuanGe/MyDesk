package app.mydesk.android

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

private const val HoldMillis = 420L
private const val MaxMillis = 60000L

/** The app owns the audio descriptor only while the assistant is visible. */
private class VoiceCapture {
    var startedAt by mutableLongStateOf(0L)
        private set
    private var recorder: MediaRecorder? = null
    private var file: RandomAccessFile? = null

    @Suppress("DEPRECATION")
    fun start(context: Context) {
        if (recorder != null) return
        val path = File.createTempFile("desk-voice-", ".m4a", context.cacheDir)
        try {
            val audio = RandomAccessFile(path, "rw")
            file = audio
            // Keep the open descriptor, with no voice file left on disk after a crash.
            check(path.delete())
            val input = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
            recorder = input
            input.setAudioSource(MediaRecorder.AudioSource.MIC)
            input.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            input.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            input.setAudioChannels(1)
            input.setAudioSamplingRate(16000)
            input.setAudioEncodingBitRate(48000)
            input.setOutputFile(audio.fd)
            input.setMaxDuration((MaxMillis + 2000).toInt())
            input.prepare()
            input.start()
            startedAt = SystemClock.elapsedRealtime()
        } catch (e: Exception) {
            cancel()
            path.delete()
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
        file = null
        startedAt = 0L
    }
}

@Composable
internal fun AssistantVoice(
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
        val audio = try {
            capture.finish()
        } catch (_: Exception) {
            model.error = "录音过短或不可用，请重新录制"
            return
        } finally {
            pressed = false
            notify(false)
        }
        model.transcribe(audio, sendNow, currentIp)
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
        }
    }
    val label = when {
        pressed && recording -> "松开发送"
        recording -> "结束录音"
        else -> "语音"
    }
    Surface(
        shape = MaterialTheme.shapes.large,
        color = if (recording) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.heightIn(min = 48.dp).semantics(mergeDescendants = true) {
            role = Role.Button
            if (model.busy) disabled()
            else onClick(if (recording) "结束录音" else "开始录音") {
                if (capture.startedAt == 0L) begin() else finish(false)
                true
            }
        }.pointerInput(capture, model.busy) {
            if (model.busy) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                if (capture.startedAt != 0L) {
                    waitForUpOrCancellation()?.let { it.consume(); finish(false) }
                } else if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    waitForUpOrCancellation()?.let { it.consume(); begin() }
                } else {
                    start()
                    pressed = capture.startedAt != 0L
                    val release = waitForUpOrCancellation()
                    pressed = false
                    if (release == null) cancel() else {
                        release.consume()
                        if (release.uptimeMillis - down.uptimeMillis >= HoldMillis) finish(true)
                    }
                }
            }
        }
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            if (recording) Text("${seconds}s", style = MaterialTheme.typography.labelMedium)
        }
    }
}
