package com.bananaclock.app.core.media

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import kotlinx.coroutines.*
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

private val ambienceAttributes: AudioAttributes
    get() = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()

/** One writer owns each AudioTrack for its entire lifetime. Sliders change the mix, never the track. */
class ProceduralNoiseEngine(private val scope: CoroutineScope) {
    private var writer: Job? = null
    @Volatile private var levels = emptyMap<String, Float>()
    @Volatile private var gains = FloatArray(KEYS.size)

    fun activeTracks(): Map<String, Float> = levels

    @Synchronized fun setTrackVolume(kind: String, volume: Float) {
        if (kind !in KEYS) return
        levels = if (volume > 0f) levels + (kind to volume.coerceAtMost(1f)) else levels - kind
        gains = FloatArray(KEYS.size) { levels[KEYS[it]] ?: 0f }
        if (levels.isEmpty()) stopAll()
        else if (writer?.isActive != true) writer = scope.launch(Dispatchers.IO) { play() }
    }

    @Synchronized fun stopAll() {
        levels = emptyMap()
        gains = FloatArray(KEYS.size)
        writer?.cancel()
        writer = null
    }

    private suspend fun play() {
        val rate = 22_050
        val minimum = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minimum <= 0) return
        val track = try {
            AudioTrack.Builder().setAudioAttributes(ambienceAttributes)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(maxOf(minimum, 4096)).setTransferMode(AudioTrack.MODE_STREAM).build()
        } catch (_: RuntimeException) { return }
        try {
            if (track.state != AudioTrack.STATE_INITIALIZED) return
            val buffer = ShortArray(1024)
            val random = Random(System.nanoTime())
            var pink = 0.0
            var brown = 0.0
            var sample = 0L
            track.play()
            while (currentCoroutineContext().isActive) {
                val g = gains
                for (i in buffer.indices) {
                    val white = random.nextDouble(-1.0, 1.0)
                    pink = pink * .94 + white * .06
                    brown = brown * .997 + random.nextDouble(-.018, .018)
                    val seconds = sample.toDouble() / rate
                    val rain = pink * 2.2 + if (random.nextFloat() > .997f) white * .8 else 0.0
                    val ocean = pink * (1.8 + sin(seconds * PI / 4))
                    val fire = white * if (random.nextFloat() > .992f) 1.5 else .24
                    val wind = brown * (1.8 + sin(seconds * PI / 7))
                    val tick = if (sample % rate < 550) sin(seconds * 2 * PI * 680) * (1 - (sample % rate) / 550.0) else 0.0
                    val mixed = white * g[0] + pink * 3 * g[1] + brown * 3 * g[2] + rain * g[3] +
                        ocean * g[4] + fire * g[5] + wind * g[6] + tick * g[7]
                    buffer[i] = (tanh(mixed * .72) * Short.MAX_VALUE).toInt().toShort()
                    sample++
                }
                if (track.write(buffer, 0, buffer.size, AudioTrack.WRITE_BLOCKING) < 0) break
            }
        } catch (_: IllegalStateException) {
            // An output device can be disconnected while a buffer is being written.
        } finally {
            runCatching { track.pause(); track.flush() }
            track.release()
        }
    }

    private companion object {
        val KEYS = listOf("white", "pink", "brown", "rain", "ocean", "fire", "wind", "clock")
    }
}

/** Main-thread player; a late callback from a superseded file must not stop its successor. */
class CustomAudioTrackPlayer {
    private var player: MediaPlayer? = null
    private var gain = .35f

    fun play(path: String, onError: () -> Unit) {
        release()
        val next = MediaPlayer()
        player = next
        fun fail() {
            if (next === player) { release(); onError() }
        }
        try {
            next.setAudioAttributes(ambienceAttributes)
            next.setDataSource(path)
            next.isLooping = true
            next.setOnErrorListener { _, _, _ -> fail(); true }
            next.setOnPreparedListener {
                if (next === player) runCatching { next.setVolume(gain, gain); next.start() }.onFailure { fail() }
            }
            next.prepareAsync()
        } catch (_: Exception) { fail() }
    }

    fun setVolume(value: Float) {
        gain = value.coerceIn(0f, 1f)
        player?.setVolume(gain, gain)
    }

    fun release() {
        val old = player
        player = null
        old?.release()
    }
}
