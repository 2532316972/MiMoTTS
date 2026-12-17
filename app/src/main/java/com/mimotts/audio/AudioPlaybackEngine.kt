package com.mimotts.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 音频播放引擎（深模块）：负责 AudioTrack 的创建、播放循环和生命周期管理。
 */
class AudioPlaybackEngine(
    private val context: Context,
    private val logger: AudioLogger = AudioLogger.default()
) {
    companion object {
        private const val TAG = "AudioPlaybackEngine"
        private const val SAMPLE_RATE = 24000
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var playJob: Job? = null
    var audioTrack: AudioTrack? = null
        private set

    @Volatile
    var isPlaying = false
        private set

    @Volatile
    var currentFileOffset = 0
        internal set

    @Volatile
    var ourAudioSessionId = -1
        private set

    private var onPlaybackLoop: (suspend (offset: Int) -> Int)? = null
    private var onPlaybackComplete: (() -> Unit)? = null

    fun configurePlaybackLoop(
        onPlaybackLoop: (suspend (offset: Int) -> Int),
        onPlaybackComplete: () -> Unit
    ) {
        this.onPlaybackLoop = onPlaybackLoop
        this.onPlaybackComplete = onPlaybackComplete
    }

    fun createAudioTrack() {
        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val format = AudioFormat.Builder()
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .build()
        audioTrack = AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(format)
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        ourAudioSessionId = audioTrack?.audioSessionId ?: -1
    }

    fun setVolume(volume: Float) {
        try { audioTrack?.setVolume(volume) } catch (e: Exception) { logger.w(TAG, "setVolume: ${e.message}") }
    }

    fun start() {
        if (isPlaying) return
        if (audioTrack == null) createAudioTrack()
        isPlaying = true
        try { audioTrack?.play() } catch (e: Exception) { logger.w(TAG, "play failed: ${e.message}") }
        if (playJob?.isActive != true) { playJob = scope.launch { playbackLoop() } }
    }

    fun pause() {
        if (!isPlaying) return
        isPlaying = false
        try { audioTrack?.pause() } catch (e: Exception) { logger.w(TAG, "pause failed: ${e.message}") }
    }

    fun stop() {
        isPlaying = false
        playJob?.cancel(); playJob = null
        // stop 与 release 必须各自兜底：AudioTrack.stop() 在 track 已被系统回收（音频服务重启、
        // 设备被独占）时会抛 IllegalStateException，旧实现把两行写在同一个 try 里，
        // stop 一抛就跳过 release，native 资源泄漏
        val track = audioTrack
        if (track != null) {
            try { track.stop() } catch (e: Exception) { logger.w(TAG, "stop failed: ${e.message}") }
            try { track.release() } catch (e: Exception) { logger.w(TAG, "release failed: ${e.message}") }
        }
        audioTrack = null; currentFileOffset = 0
    }

    fun release() { stop(); scope.cancel() }

    private suspend fun playbackLoop() {
        try {
            val loop = onPlaybackLoop ?: return
            while (scope.isActive) {
                if (!isPlaying) { kotlinx.coroutines.delay(50); continue }
                val written = loop(currentFileOffset)
                if (written <= 0) {
                    // 一曲写完（或解码失败）：交回 onPlaybackComplete 切曲/暂停，循环继续。
                    // 不能 break——退出后无人重启，LOOP/SHUFFLE 会变成「播完一首即静音假播放」。
                    onPlaybackComplete?.invoke()
                    kotlinx.coroutines.delay(50) // 切曲期间让出线程；列表空/文件失败时避免热循环
                    continue
                }
                currentFileOffset += written
            }
        } catch (e: CancellationException) {
            throw e // stop()/release() 取消协程的正常路径，不当异常处理
        } catch (e: Exception) {
            // 循环异常退出后必须把 isPlaying 复位：AudioTrack.write/play 抛异常（音频服务重启、
            // 设备被独占）会让循环协程结束，但旧实现不动 isPlaying，BackgroundAudioController
            // 的轮询看到「正在播放」就永不重启 → 背景音永久静音，只能手动 toggle 恢复
            isPlaying = false
            logger.w(TAG, "playback loop error: ${e.message}")
        }
    }
}
