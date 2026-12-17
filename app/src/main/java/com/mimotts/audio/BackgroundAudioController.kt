package com.mimotts.audio

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 背景音频控制器（深模块）：组合播放引擎与媒体会话闸门，管理播放列表和模式。
 *
 * AUTO 生命周期只看一个信号：[MediaSessionGate] 查询到的来源 App 真实媒体会话。
 * 会话在播就放、暂停/停止就停；信号不可用（未选择来源/未授权/查询失败）一律不放。
 * 旧版「本服务合成流量」判定已删除：段落间隙流量窗口会过期（误停），
 * 阅读 App 暂停后预下载流量仍在（误播），两个方向都不可靠。
 * 其它 App（远控、音乐）的播放不影响判定：闸门只看所选来源包名。
 */
class BackgroundAudioController(
    private val context: Context,
    private val provider: BackgroundAudioProvider,
    private val playbackEngine: AudioPlaybackEngine,
    private val logger: AudioLogger = AudioLogger.default(),
    /** 媒体会话闸门；null = 未接线（单测），AUTO 不会自动起播 */
    private val mediaSessionGate: MediaSessionGate? = null
) {
    companion object {
        private const val TAG = "BgAudioController"

        /**
         * 会话暂停/停止后的暂停防抖：只吸收媒体会话的瞬时抖动（如阅读 App 重建会话），
         * 保持很小，让「停朗读」到「停背景音」在 1 秒内完成。
         */
        private const val PAUSE_DEBOUNCE_MS = 500L

        /** 媒体会话轮询间隔（决定起播与武装暂停的响应粒度） */
        private const val ACTIVITY_POLL_MS = 300L
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var externalAudioStopJob: Job? = null

    @Volatile private var playlist: List<String> = emptyList()
    @Volatile private var playMode: PlayMode = PlayMode.LOOP
    @Volatile private var enabled = false

    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state

    data class PlayerState(
        val isPlaying: Boolean = false,
        val currentFile: String? = null,
        val playlist: List<String> = emptyList(),
        val playMode: PlayMode = PlayMode.LOOP
    )

    init {
        playbackEngine.configurePlaybackLoop(
            onPlaybackLoop = { offset -> writeNextChunk(offset) },
            onPlaybackComplete = { advanceToNext() }
        )
        scope.launch { pollReadingActivity() }
    }

    /**
     * AUTO 生命周期轮询：来源 App 媒体会话在播即开播，否则武装暂停。
     * 每个轮询周期独立判定（无状态机记忆），配置切换后 ≤ 一个周期自动收敛。
     */
    private suspend fun pollReadingActivity() {
        while (true) {
            delay(ACTIVITY_POLL_MS)
            if (!enabled || playlist.isEmpty()) continue
            val startAllowed = mediaSessionGate
                ?.let { MediaSessionGate.autoStartAllowed(it.currentSignal()) }
                ?: false
            if (startAllowed) {
                // 活跃：撤销待执行的暂停（若来自上一轮的误武装），未播则起播
                externalAudioStopJob?.cancel()
                // 顺序播放已播完时不再自动起播：否则轮询看到「朗读活跃但没在播」
                // 会把最后一首从头再放一遍（用户听到的是单曲循环）
                if (!playbackEngine.isPlaying && !finishedSequence) startMusic()
            } else {
                // 朗读会话结束，或流量仍在但来源明确没在播（预下载不算朗读）：
                // 解除「已播完」标记，下一次朗读从头开始
                finishedSequence = false
                if (playbackEngine.isPlaying && externalAudioStopJob?.isActive != true) armAutoPause()
            }
        }
    }

    fun configure(playlist: List<String>, mode: PlayMode, volume: Float) {
        this.playlist = playlist; this.playMode = mode
        // 换播放列表/模式即回到第一首，否则关闭再开启会接着上次那首放
        currentIndex = 0; finishedSequence = false
        _state.value = _state.value.copy(playlist = playlist, playMode = mode)
        if (playlist.isEmpty()) {
            pauseMusic()
        } else {
            playbackEngine.setVolume(volume)
            warmUpCurrentTrack()
        }
    }

    fun setEnabled(enabled: Boolean) {
        this.enabled = enabled
        if (!enabled) {
            externalAudioStopJob?.cancel()
            pauseMusic()
        }
    }

    fun stop() {
        externalAudioStopJob?.cancel()
        playbackEngine.stop()
        currentPcm = null; currentPcmSource = null
        // 停止即回到第一首：再次开启时不接着上次那首放
        currentIndex = 0; finishedSequence = false
        _state.value = _state.value.copy(isPlaying = false, currentFile = null)
    }
    fun release() { playbackEngine.release(); scope.cancel() }

    private fun startMusic() {
        if (!enabled || playbackEngine.isPlaying || playlist.isEmpty()) return
        finishedSequence = false
        playbackEngine.start()
        _state.value = _state.value.copy(isPlaying = true)
        logger.d(TAG, "朗读活跃，起播背景音")
    }

    private fun pauseMusic() {
        if (!playbackEngine.isPlaying) return
        playbackEngine.pause()
        _state.value = _state.value.copy(isPlaying = false)
        logger.d(TAG, "朗读停止，暂停背景音")
    }

    /** 朗读活动消失后经短防抖暂停；期间活动恢复（轮询发现）会撤销本任务 */
    private fun armAutoPause() {
        externalAudioStopJob?.cancel()
        externalAudioStopJob = scope.launch {
            delay(PAUSE_DEBOUNCE_MS)
            pauseMusic()
        }
    }

    private suspend fun writeNextChunk(currentOffset: Int): Int {
        val fileName = playlist.getOrNull(currentIndex) ?: return 0
        _state.value = _state.value.copy(currentFile = fileName)
        val pcm = currentPcmFor(fileName) ?: return 0
        val offset = currentOffset.coerceIn(0, pcm.size)
        if (offset >= pcm.size) return 0
        val len = minOf(4096, pcm.size - offset)
        val written = playbackEngine.audioTrack?.write(pcm, offset, len) ?: -1
        return if (written > 0) written else 0
    }

    /**
     * 当前曲目的 PCM，按曲目本地持有引用。
     *
     * 播放循环每 4096 字节调用一次 [writeNextChunk]：超过 [BackgroundAudioProvider] 内存
     * 缓存上限的大文件不会进缓存，若每次调用都重新加载会退化成「每写 4KB 全量解码一遍」。
     */
    private suspend fun currentPcmFor(fileName: String): ByteArray? = loadPcm("custom:$fileName")

    /**
     * 取音源 PCM：命中本地引用直接返回，否则在解码互斥内解码并记住；预热与播放共用。
     */
    private suspend fun loadPcm(source: String): ByteArray? {
        if (source == currentPcmSource) return currentPcm
        return decodeMutex.withLock {
            if (source == currentPcmSource) return@withLock currentPcm
            provider.getBackgroundPcm(source, context)?.also {
                currentPcm = it; currentPcmSource = source
            }
        }
    }

    /**
     * 后台预热当前曲目的 PCM。
     *
     * 解码一首 7 分钟的 MP3 在真机上要 11~13 秒（MediaCodec + 混声道 + 线性重采样全在主线程外的
     * 一次性循环里）。旧实现把这次解码放在第一次 `writeNextChunk` 里，朗读开始后要静音十几秒
     * 才出声——用户在这段时间内早已以为「没播」而停掉朗读。服务启动/换列表时先在后台解好，
     * 起播就只差一次 `write`。
     */
    private fun warmUpCurrentTrack() {
        val fileName = playlist.getOrNull(currentIndex) ?: return
        val source = "custom:$fileName"
        if (source == currentPcmSource || source == warmingSource) return
        warmingSource = source
        scope.launch {
            try {
                val startedAt = System.currentTimeMillis()
                val pcm = loadPcm(source) ?: return@launch
                logger.d(
                    TAG,
                    "背景音 PCM 预热完成: $source, ${pcm.size} bytes, " +
                        "${System.currentTimeMillis() - startedAt}ms"
                )
            } finally {
                warmingSource = null
            }
        }
    }

    /** 解码互斥：预热与播放循环同时需要同一音源时只解一次，后到者直接拿缓存 */
    private val decodeMutex = Mutex()

    @Volatile private var warmingSource: String? = null

    /** 当前曲目的 PCM 本地引用（见 [currentPcmFor]），与 provider 缓存互补覆盖大文件 */
    @Volatile private var currentPcm: ByteArray? = null
    @Volatile private var currentPcmSource: String? = null

    @Volatile private var currentIndex = 0

    /**
     * 顺序播放已把最后一首放完（[advanceToNext] 置位）。
     *
     * 置位期间 AUTO 轮询不再自动起播，否则「朗读活跃但没在播」会被判成异常状态而把
     * 最后一首从头再放一遍；朗读会话结束或用户手动起播时清零，下次朗读从头开始。
     */
    @Volatile private var finishedSequence = false

    private fun advanceToNext() {
        if (playlist.isEmpty()) return
        playbackEngine.currentFileOffset = 0
        currentIndex = when (playMode) {
            PlayMode.SEQUENCE -> {
                val next = currentIndex + 1
                if (next >= playlist.size) {
                    // 末曲播完：复位到第一首并标记已播完，避免轮询把末曲当成「该起播了」
                    currentIndex = 0
                    finishedSequence = true
                    playbackEngine.pause()
                    _state.value = _state.value.copy(isPlaying = false, currentFile = null)
                    return
                }
                next
            }
            PlayMode.LOOP -> (currentIndex + 1) % playlist.size
            PlayMode.SHUFFLE -> { if (playlist.size == 1) 0 else { var r: Int; do { r = (0 until playlist.size).random() } while (r == currentIndex); r } }
        }
        // 切到下一首时后台预解码，避免顺序播放时两曲之间静音十几秒
        warmUpCurrentTrack()
    }
}
