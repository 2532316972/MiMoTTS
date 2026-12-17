package com.mimotts.data

import androidx.compose.ui.graphics.Color

enum class VoiceCategory {
    PRESET, CLONE
}

data class VoiceItem(
    val id: String,
    val displayName: String,
    val subtitle: String,
    val avatarText: String,
    val avatarColor: Color,
    val category: VoiceCategory,
    /**
     * BCP-47 语言标签（默认中文，英文音色显式给 en-US）。
     *
     * 系统 TTS 需要按语言声明音色能力（onGetLanguage / onIsLanguageAvailable / Voice.locale），
     * 这里做唯一真相源，禁止再在引擎里硬编码英文音色 id 集合——
     * 历史上 tts/ 里另存了一份 ENGLISH_PRESET_IDS，与本文件的 subtitle 互相漂移。
     */
    val languageTag: String = "zh-CN",
)

/**
 * 预置音色目录（**不再收录 `mimo_default`**）。
 *
 * 官方文档：`mimo_default` 的实际音色
 * 「因部署集群而异，中国集群默认为冰糖，其他集群默认为 Mia」——同一个 voice id
 * 在不同集群听起来不是同一个人，而音色要烧进预制音频里，这种不确定性会让
 * 「界面显示的音色」与「实际合成的声音」无从对账。
 *
 * 用户想要的默认本来就是冰糖（`ConfigManager.Defaults.SELECTED_VOICE` 已经是它），
 * 所以直接以冰糖为默认，不再单独暴露一项。存量值由 [migrateLegacyVoiceId] 迁移。
 */
val presetVoices = listOf(
    VoiceItem("冰糖", "冰糖", "中文女声", "冰", Color(0xFFEF4444), VoiceCategory.PRESET),
    VoiceItem("茉莉", "茉莉", "中文女声", "茉", Color(0xFF10B981), VoiceCategory.PRESET),
    VoiceItem("苏打", "苏打", "中文男声", "苏", Color(0xFFF59E0B), VoiceCategory.PRESET),
    VoiceItem("白桦", "白桦", "中文男声", "桦", Color(0xFF8B5CF6), VoiceCategory.PRESET),
    VoiceItem("Mia", "Mia", "英文女声", "M", Color(0xFFEC4899), VoiceCategory.PRESET, "en-US"),
    VoiceItem("Chloe", "Chloe", "英文女声", "C", Color(0xFF06B6D4), VoiceCategory.PRESET, "en-US"),
    VoiceItem("Milo", "Milo", "英文男声", "M", Color(0xFF3B82F6), VoiceCategory.PRESET, "en-US"),
    VoiceItem("Dean", "Dean", "英文男声", "D", Color(0xFF14B8A6), VoiceCategory.PRESET, "en-US")
)

/** 已下线的预置音色 id：语义随部署集群变化，等同冰糖/ Mia 二义，不再作为可选音色 */
const val LEGACY_DEFAULT_VOICE_ID = "mimo_default"

/** 下线音色的迁移目标：中国集群的 `mimo_default` 实际就是冰糖 */
const val LEGACY_DEFAULT_VOICE_TARGET = "冰糖"

/**
 * 把已下线的音色 id 迁到等价音色，其余原样返回。
 *
 * 存量设备上 `selected_voice` / `prefetch_voice` 可能仍是
 * `mimo_default`；不迁移的话界面会显示一个原始 id（无法解析成任何显示名），
 * 而且用户在音色列表里再也找不到它。三个存储点在读取处统一过这个函数。
 */
fun migrateLegacyVoiceId(voiceId: String): String =
    if (voiceId == LEGACY_DEFAULT_VOICE_ID) LEGACY_DEFAULT_VOICE_TARGET else voiceId

// 克隆音色由 VoiceCloneManager 动态管理，不再使用静态列表
