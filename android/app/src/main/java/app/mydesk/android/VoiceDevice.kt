package app.mydesk.android

import android.content.Context
import android.media.MediaRecorder
import android.media.audiofx.AudioEffect
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import java.io.FileDescriptor

/** All recording effects are scoped to this one input. Never change global audio routing. */
internal interface VoiceDevice {
    fun prepare(source: Int, output: FileDescriptor)
    fun direction(value: Int): Boolean
    fun focus(zoom: Float)
    fun start()
    /** False means that the active session is not available yet. */
    fun suppressNoise(): Boolean
    fun peak(): Int? = null
    fun stop()
    fun release()
}

internal class AndroidVoiceDevice(context: Context) : VoiceDevice {
    @Suppress("DEPRECATION")
    private val input = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
    private var suppressor: NoiseSuppressor? = null

    override fun prepare(source: Int, output: FileDescriptor) {
        input.setAudioSource(source)
        input.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        input.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        input.setAudioChannels(1)
        input.setAudioSamplingRate(16000)
        input.setAudioEncodingBitRate(48000)
        input.setOutputFile(output)
        input.setMaxDuration((MaxMillis + 2000).toInt())
        input.prepare()
    }

    override fun direction(value: Int): Boolean =
        Build.VERSION.SDK_INT >= 29 && input.setPreferredMicrophoneDirection(value)

    override fun focus(zoom: Float) {
        if (Build.VERSION.SDK_INT >= 29) input.setPreferredMicrophoneFieldDimension(zoom)
    }

    override fun start() = input.start()

    override fun suppressNoise(): Boolean {
        if (Build.VERSION.SDK_INT < 29 || !NoiseSuppressor.isAvailable()) return true
        val session = input.activeRecordingConfiguration?.clientAudioSessionId ?: return false
        if (session <= 0) return false
        val effect = NoiseSuppressor.create(session) ?: return true
        try {
            if (effect.enabled || (effect.hasControl() && effect.setEnabled(true) == AudioEffect.SUCCESS)) {
                suppressor = effect
            }
        } finally {
            if (suppressor == null) effect.release()
        }
        return true
    }

    override fun peak() = runCatching { input.maxAmplitude }.getOrNull()

    override fun stop() = input.stop()

    override fun release() {
        try {
            suppressor?.release()
        } finally {
            suppressor = null
            input.release()
        }
    }
}
