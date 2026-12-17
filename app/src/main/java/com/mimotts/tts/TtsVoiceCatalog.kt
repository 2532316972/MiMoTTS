package com.mimotts.tts

/**
 * 系统 TTS 音色目录（纯数据，不持 android.speech.tts.Voice 对象，便于 JVM 单测）。
 *
 * 预置音色与克隆音色统一暴露为系统 Voice。Voice name 是对外唯一句柄
 * （系统设置页与第三方 App 的音色选择器直接展示、setVoice 时原样回传），命名规则：
 * - 预置音色 name = 显示名（"默认"、"冰糖"、"Mia"…，对第三方选择器友好）
 * - 克隆音色 name = "显示名·id前8位"（id 为 UUID，且克隆显示名可能重复，id 前缀保证唯一）
 *
 * 目录每次查询重建（克隆音色可随时增删），[resolve]/[defaultVoiceId] 基于最新目录，
 * 保证系统设置页与引擎实际行为一致。
 */
class TtsVoiceCatalog(
    /** 预置音色（来自 data/presetVoices，静态） */
    presets: List<PresetVoice>,
    /** 克隆音色动态提供方（id → 显示名，来自 VoiceCloneManager） */
    private val clonesProvider: () -> List<Pair<String, String>>,
) {

    /** 预置音色定义 */
    data class PresetVoice(
        val id: String,
        val displayName: String,
        /** BCP-47 语言标签：zh-CN / en-US */
        val languageTag: String,
    )

    /** 一条系统 TTS 音色 */
    data class TtsVoiceInfo(
        /** 系统层 Voice name（对外句柄，稳定唯一） */
        val name: String,
        /** 合成时使用的音色 id（预置 = MiMo 音色名，克隆 = VoiceClone.id） */
        val voiceId: String,
        val isClone: Boolean,
        /** BCP-47 语言标签，如 zh-CN / en-US */
        val languageTag: String,
    )

    companion object {
        /**
         * 预置兜底音色：专属设置与应用内选中双双失效时回退。
         *
         * 用冰糖而**不是** `mimo_default`：后者的实际音色随部署集群变化
         * （中国集群 冰糖 / 其他集群 Mia，见官方文档），
         * 兜底要求的是「确定的一个人」，不能用二义 id。该音色也已从
         * `data/presetVoices` 下线，目录里查不到它就等于没用兜底。
         */
        const val FALLBACK_VOICE_ID = "冰糖"

        /** 克隆音色语言固定中文（MiMo 克隆以中文为主） */
        private const val CLONE_LANGUAGE_TAG = "zh-CN"

        private const val CLONE_NAME_SEPARATOR = "·"
        private const val CLONE_ID_PREFIX_LEN = 8
    }

    private val presetInfos = presets.map {
        TtsVoiceInfo(name = it.displayName, voiceId = it.id, isClone = false, languageTag = it.languageTag)
    }

    /** 当前目录快照：预置 + 最新克隆列表 */
    fun voices(): List<TtsVoiceInfo> = presetInfos + clonesProvider().map { (id, displayName) ->
        TtsVoiceInfo(
            name = cloneName(displayName, id),
            voiceId = id,
            isClone = true,
            languageTag = CLONE_LANGUAGE_TAG,
        )
    }

    /** Voice name → 合成用音色 id；未知名返回 null */
    fun resolve(name: String): String? =
        voices().firstOrNull { it.name == name }?.voiceId

    /**
     * 默认合成音色 id（客户端未 setVoice 时使用）。
     *
     * 优先级：应用内选中音色 [selectedVoiceId]（须在目录中）→ 预置兜底音色。
     * 不再有「系统 TTS 专属默认音色」这一层：设置页已于 2026-11 删除，
     * 系统朗读固定跟随首页选中的音色（克隆音色同样经此生效）。
     */
    fun defaultVoiceId(selectedVoiceId: String): String {
        val voices = voices()
        return voices.firstOrNull { it.voiceId == selectedVoiceId }?.voiceId
            ?: voices.firstOrNull { it.voiceId == FALLBACK_VOICE_ID }?.voiceId
            ?: FALLBACK_VOICE_ID
    }

    /** 默认 Voice name（[defaultVoiceId] 结果对应的 name，供 onGetDefaultVoiceNameFor） */
    fun defaultVoiceName(selectedVoiceId: String): String {
        val voices = voices()
        val voiceId = defaultVoiceId(selectedVoiceId)
        return voices.firstOrNull { it.voiceId == voiceId }?.name
            ?: voices.firstOrNull { it.voiceId == FALLBACK_VOICE_ID }?.name
            ?: FALLBACK_VOICE_ID
    }

    /**
     * 指定语言的默认 Voice name（onGetDefaultVoiceNameFor）；无该语言音色时回退默认链。
     *
     * 英文请求必须尊重用户设置：系统侧询问「英文该用哪个音色」时，
     * 用户在应用内选的英文音色才是正确答案。
     * 老实现直接取目录里第一个英文音色，等于把用户选的 Mia 悄悄换成 Chloe，
     * 系统设置页显示的音色与实际朗读的声音对不上。
     */
    fun defaultVoiceNameFor(language: String, selectedVoiceId: String): String {
        if (language.lowercase().startsWith("en")) {
            val voices = voices()
            val english = voices.filter { it.languageTag.startsWith("en", ignoreCase = true) }
            return english.firstOrNull { it.voiceId == selectedVoiceId }?.name
                ?: english.firstOrNull()?.name
                ?: defaultVoiceName(selectedVoiceId)
        }
        return defaultVoiceName(selectedVoiceId)
    }

    private fun cloneName(displayName: String, id: String): String =
        "$displayName$CLONE_NAME_SEPARATOR${id.take(CLONE_ID_PREFIX_LEN)}"
}
