package app.mydesk.android

import android.media.MediaPlayer
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.*

@Composable
internal fun VoiceBubble(line: AssistantLine, model: AssistantModel, color: Color) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var expanded by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    val playing = model.playingVoice == line.voiceId
    LaunchedEffect(playing, lifecycle) {
        if (!playing) return@LaunchedEffect
        val player = MediaPlayer()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) model.stopVoice(line.voiceId)
        }
        lifecycle.addObserver(observer)
        try {
            loading = true
            val bytes = model.voiceBytes(line.voiceId)
            openRecording(context).use {
                it.write(bytes)
                it.seek(0)
                player.setDataSource(it.fd)
            }
            player.setOnErrorListener { _, _, _ ->
                model.error = "语音无法播放"
                model.stopVoice(line.voiceId)
                true
            }
            player.setOnCompletionListener { model.stopVoice(line.voiceId) }
            player.setOnPreparedListener {
                loading = false
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) it.start()
                else model.stopVoice(line.voiceId)
            }
            player.prepareAsync()
            awaitCancellation()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            model.error = "语音读取失败，请重试"
        } finally {
            lifecycle.removeObserver(observer)
            player.release()
            loading = false
            model.stopVoice(line.voiceId)
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Surface(shape = RoundedCornerShape(20.dp), color = color, contentColor = Color.White) {
            Column(Modifier.widthIn(max = 292.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(enabled = line.text.isNotEmpty(), onClick = {
                        model.playingVoice = if (playing) "" else line.voiceId
                    }) {
                        if (loading) CircularProgressIndicator(Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                        else Icon(if (playing) Icons.Default.Close else Icons.Default.PlayArrow,
                            if (playing) "停止播放" else "播放语音")
                    }
                    Row(Modifier.clickable(enabled = line.text.isNotEmpty(),
                        onClickLabel = if (expanded) "收起内容" else "查看理解内容") { expanded = !expanded }
                        .heightIn(min = 48.dp).padding(end = 16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("▂▅▇▃▆▂▅   ${line.voiceSeconds}″", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (expanded) Text(line.text, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp))
            }
        }
    }
}
