package com.mimotts.core

import com.mimotts.data.VoiceClone
import com.mimotts.data.VoiceItem
import com.mimotts.data.presetVoices

/**
 * 音色显示名解析器。
 *
 * 将音色 ID 解析为用户友好的显示名，支持预设音色和克隆音色。
 * 收敛音色名解析逻辑，避免在 Service、ViewModel 等多处重复。
 */
object VoiceDisplayNameResolver {

    /**
     * 根据音色 ID 解析显示名。
     *
     * @param voiceId 音色 ID
     * @param getCloneVoice 获取克隆音色的回调（返回 null 表示不是克隆音色）
     * @return 用户友好的显示名，若无法解析则返回原始 voiceId
     */
    fun resolve(
        voiceId: String,
        getCloneVoice: (String) -> VoiceClone? = { null }
    ): String {
        // 1. 优先检查克隆音色
        val clone = getCloneVoice(voiceId)
        if (clone != null) return clone.name

        // 2. 检查预设音色
        val preset = presetVoices.find { it.id == voiceId }
        if (preset != null) return preset.displayName

        // 3. 返回原始 ID
        return voiceId
    }

    /**
     * 根据音色 ID 获取音色项（UI 展示用）。
     *
     * @param voiceId 音色 ID
     * @return VoiceItem 或 null
     */
    fun findPresetVoice(voiceId: String): VoiceItem? {
        return presetVoices.find { it.id == voiceId }
    }
}
