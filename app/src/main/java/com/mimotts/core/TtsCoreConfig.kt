package com.mimotts.core

import com.mimotts.data.VoiceCategory
import kotlinx.coroutines.flow.Flow

/**
 * TTS 核心配置接口（窄接口）。
 *
 * 包含 API、音色、风格三组配置。调用方可按需依赖此接口，不必依赖完整 ConfigManager。
 */
interface TtsCoreConfig {
    // ---- API 配置 ----
    val apiKey: Flow<String>
    val apiUrl: Flow<String>
    val serverPort: Int

    suspend fun setApiKey(key: String)
    suspend fun setApiUrl(url: String)

    // ---- 音色配置 ----
    val selectedVoice: Flow<String>
    val selectedVoiceCategory: Flow<VoiceCategory>
    val lastUsedCloneVoice: Flow<String>
    val lastUsedPresetVoice: Flow<String>
    val synthesisLastUsedPresetVoice: Flow<String>

    suspend fun setSelectedVoice(voice: String)
    suspend fun setSelectedVoiceCategory(category: VoiceCategory)
    suspend fun setLastUsedCloneVoice(voiceId: String)
    suspend fun setLastUsedPresetVoice(voiceId: String)
    suspend fun setSynthesisLastUsedPresetVoice(voiceId: String)

    // ---- 风格配置 ----
    val styleInstruction: Flow<String>
    val styleTag: Flow<String>
    val styleControlEnabled: Flow<Boolean>
    val styleScope: Flow<String>

    suspend fun setStyleInstruction(instruction: String)
    suspend fun setStyleTag(tag: String)
    suspend fun setStyleControlEnabled(enabled: Boolean)
    suspend fun setStyleScope(scope: String)
}
