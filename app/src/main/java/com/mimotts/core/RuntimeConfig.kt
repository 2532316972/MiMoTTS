package com.mimotts.core

import kotlinx.coroutines.flow.Flow

/**
 * 运行时配置接口（窄接口）。
 *
 * 包含背景音频、运行状态两组配置。调用方可按需依赖此接口，不必依赖完整 ConfigManager。
 */
interface RuntimeConfig {
    // ---- 背景音频配置 ----
    val backgroundAudioEnabled: Flow<Boolean>
    val backgroundAudioPlaylist: Flow<List<String>>
    val backgroundAudioPlayMode: Flow<String>
    /** 朗读来源包名（空 = 不自动播放；AUTO 只看该 App 的媒体会话） */
    val backgroundAudioTtsSource: Flow<String>
    val backgroundAudioVolume: Flow<Float>
    val paragraphPauseDuration: Flow<Int>

    suspend fun setBackgroundAudioEnabled(enabled: Boolean)
    suspend fun setBackgroundAudioPlaylist(playlist: List<String>)
    suspend fun setBackgroundAudioPlayMode(mode: String)
    suspend fun setBackgroundAudioTtsSource(packageName: String)
    suspend fun setBackgroundAudioVolume(volume: Float)
    suspend fun setParagraphPauseDuration(durationMs: Int)

    // ---- 状态配置 ----
    val serverRunning: Flow<Boolean>
    val debugMode: Flow<Boolean>

    suspend fun setServerRunning(running: Boolean)
    suspend fun setDebugMode(enabled: Boolean)
}
