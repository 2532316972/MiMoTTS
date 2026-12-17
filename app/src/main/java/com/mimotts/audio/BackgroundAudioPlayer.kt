package com.mimotts.audio

import android.content.Context
import kotlinx.coroutines.flow.StateFlow

/** 背景音播放模式。 */
enum class PlayMode {
    /** 顺序播放，到末尾停止 */
    SEQUENCE,
    /** 随机播放 */
    SHUFFLE,
    /** 列表循环 */
    LOOP;

    companion object {
        fun fromName(name: String?): PlayMode =
            entries.firstOrNull { it.name == name } ?: LOOP
    }
}

/**
 * 背景音独立播放器（门面）。
 *
 * 组合 [AudioPlaybackEngine] 与 [BackgroundAudioController]，内部职责已分离到各子模块。
 *
 * 使用 [AudioTrack] 独立播放背景音 PCM，与阅读 APP 的朗读语音并行输出。
 *
 * 自动方式：只看来源 App 的真实媒体会话（[MediaSessionGate]）——会话在播即开播，
 * 暂停/停止后经短防抖暂停；信号不可用（未选择来源/未授权）不自动播放。
 * 旧版「本服务合成流量」判定已删除（流量≠播放，两个方向都不可靠）。
 * 其它 App（远控、音乐、视频）的播放不影响判定。
 */
class BackgroundAudioPlayer(
    context: Context,
    provider: BackgroundAudioProvider,
    logger: AudioLogger = AudioLogger.default(),
    /** 媒体会话闸门；null = 未接线（单测），AUTO 不会自动起播 */
    mediaSessionGate: MediaSessionGate? = null
) {
    private val playbackEngine = AudioPlaybackEngine(context, logger)
    private val controller =
        BackgroundAudioController(context, provider, playbackEngine, logger, mediaSessionGate)

    /** 播放器对外状态，用于 UI 观察 */
    val state: StateFlow<BackgroundAudioController.PlayerState> = controller.state

    /** 更新播放列表、模式、音量。立即生效。 */
    fun configure(playlist: List<String>, mode: PlayMode, volume: Float) {
        controller.configure(playlist, mode, volume)
    }

    /** 同步背景音总开关：关闭时立即停止播放。 */
    fun setEnabled(enabled: Boolean) {
        controller.setEnabled(enabled)
    }

    /** 停止并释放 AudioTrack，重置索引与偏移。 */
    fun stop() {
        controller.stop()
    }

    /** 彻底释放资源。 */
    fun release() {
        controller.release()
    }
}
