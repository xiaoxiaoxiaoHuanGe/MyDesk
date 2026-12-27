package app.mydesk.android

import android.media.MediaPlayer
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.*
import kotlin.math.sqrt

// Missing amplitude data must not suppress a valid recording.
internal fun discardRecording(ms: Long, peaks: List<Int>) =
    ms < 1000 || (peaks.size >= 8 && peaks.all { it <= 24 })

internal fun voiceEnvelope(peaks: List<Int>): String {
    if (peaks.isEmpty()) return ""
    val scale = (peaks.maxOrNull() ?: 0).coerceAtLeast(256)
    val count = minOf(40, peaks.size)
    return buildString {
        repeat(count) { i ->
            val samples = peaks.subList(i * peaks.size / count, (i + 1) * peaks.size / count)
            val power = samples.map { it.toDouble() * it }.average()
            val level = (15 * sqrt(sqrt(power) / scale)).toInt().coerceIn(0,15)
            append("0123456789abcdef"[level])
        }
    }
}

@Composable
internal fun LiveBars(levels: List<Int>, ink: Color, modifier: Modifier) {
    val heights = (0..8).map {
        val peak = levels.getOrNull(levels.size - 9 + it) ?: 0
        animateFloatAsState(sqrt(peak.coerceIn(0,12000) / 12000f), tween(85), label="mic")
    }
    Canvas(modifier) {
        val step = minOf(size.width / 9, 8.dp.toPx())
        heights.forEachIndexed { i, level ->
            val x = center.x + (i - 4) * step
            val h = size.height * .4f * level.value + .5f
            drawLine(ink, Offset(x, center.y-h), Offset(x, center.y+h), step * .62f, StrokeCap.Round)
        }
    }
}

@Composable
internal fun VoiceBubble(line: AssistantLine, model: AssistantModel, color: Color) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var expanded by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf<MediaPlayer?>(null) }
    var paused by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val active = model.playingVoice == line.voiceId
    val harbor = isHarbor()
    val ink = if(isPrism())androidx.compose.material3.MaterialTheme.colorScheme.onPrimaryContainer else if (harbor) Color(0xFFE8FFFB) else Color(0xFFFFF7E8)
    val bars = remember(line.waveform) { line.waveform.take(40).mapNotNull { it.digitToIntOrNull(16) } }
    LaunchedEffect(active, lifecycle) {
        if (!active) return@LaunchedEffect
        val player = MediaPlayer()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) model.stopVoice(line.voiceId)
        }
        lifecycle.addObserver(observer)
        try {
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
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
                    model.playingVoice == line.voiceId) {
                    ready = it
                    if (progress > 0f) it.seekTo((progress * it.duration).toInt())
                    it.start()
                } else model.stopVoice(line.voiceId)
            }
            player.prepareAsync()
            while (true) {
                delay(80)
                if (ready != null && !paused && !dragging && player.duration > 0)
                    progress = (player.currentPosition.toFloat() / player.duration).coerceIn(0f,1f)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            model.error = "语音读取失败，请重试"
        } finally {
            lifecycle.removeObserver(observer)
            ready = null
            player.release()
            paused = false
            progress = 0f
            model.stopVoice(line.voiceId)
        }
    }
    fun seek(fraction: Float) {
        progress = fraction.coerceIn(0f,.999f)
        ready?.let { it.seekTo((progress * it.duration).toInt()) }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Surface(shape = if(isPrism())RoundedCornerShape(16.dp,16.dp,4.dp,16.dp) else if(harbor)RoundedCornerShape(20.dp) else paperTab, color = color, contentColor = ink) {
            Column(Modifier.widthIn(max = 300.dp)) {
                Row(Modifier.width((192 + line.voiceSeconds.coerceIn(0,18)*6).dp)
                    .clickable(enabled = line.text.isNotEmpty(),
                        onClickLabel = if (expanded) "收起内容" else "查看理解内容") { expanded = !expanded }
                    .padding(start=3.dp,end=14.dp,top=3.dp,bottom=3.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    IconButton(enabled = line.text.isNotEmpty(), onClick = {
                        val player = ready
                        when {
                            !active -> model.playingVoice = line.voiceId
                            player == null -> model.stopVoice(line.voiceId)
                            paused -> { player.start(); paused = false }
                            else -> { player.pause(); paused = true }
                        }
                    }) {
                        Box(Modifier.size(33.dp).background(ink.copy(alpha=.18f),CircleShape),
                            contentAlignment=Alignment.Center) {
                            if (active && ready == null) CircularProgressIndicator(Modifier.size(16.dp)
                                .semantics { contentDescription = "取消加载" }, color=ink, strokeWidth=2.dp)
                            else {
                                val playing=active && !paused
                                val mark=if(harbor) {
                                    if(playing) R.drawable.harbor_pause else R.drawable.harbor_play
                                } else if(playing) R.drawable.paper_pause else R.drawable.paper_play
                                Icon(androidx.compose.ui.res.painterResource(mark),
                                    if(playing)"暂停播放" else if(paused)"继续播放" else "播放语音",Modifier.size(17.dp),tint=ink)
                            }
                        }
                    }
                    Canvas(Modifier.weight(1f).height(44.dp).padding(horizontal=5.dp)
                        .semantics {
                            contentDescription = "语音进度"
                            progressBarRangeInfo = ProgressBarRangeInfo(progress,0f..1f)
                            setProgress { seek(it); true }
                        }.pointerInput(line.voiceId) {
                            detectHorizontalDragGestures(
                                onDragStart = { dragging = true },
                                onDragEnd = { seek(progress); dragging=false },
                                onDragCancel = { dragging=false }
                            ) { change, _ ->
                                change.consume()
                                progress = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f,1f)
                            }
                        }) {
                        val cursor = size.width * progress
                        val dim = ink.copy(alpha=.42f)
                        if (bars.isEmpty()) {
                            drawLine(dim,Offset(0f,center.y),Offset(size.width,center.y),2.dp.toPx(),StrokeCap.Round)
                            drawLine(ink,Offset(0f,center.y),Offset(cursor,center.y),2.dp.toPx(),StrokeCap.Round)
                        } else {
                            val step = size.width / bars.size
                            bars.forEachIndexed { i, value ->
                                val x = (i+.5f) * step
                                val h = (1 + value*.79f).dp.toPx()
                                drawLine(if ((!active && progress==0f) || x<=cursor) ink else dim,
                                    Offset(x,center.y-h),Offset(x,center.y+h),minOf(step*.62f,3.dp.toPx()),StrokeCap.Round)
                            }
                        }
                        if (active || progress>0f) drawCircle(ink,4.dp.toPx(),Offset(cursor,center.y))
                    }
                    Spacer(Modifier.width(6.dp))
                    val seconds = (progress * line.voiceSeconds).toInt()
                    Text(if (active || progress>0f) "0:" + seconds.toString().padStart(2,'0')
                        else "${line.voiceSeconds}″", style = MaterialTheme.typography.labelLarge)
                }
                if (expanded) Text(line.text, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp))
            }
        }
    }
}
