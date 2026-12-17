package com.mimotts.core

/**
 * 内置音色的风格重置（深模块）：把某个音色的风格配置恢复为内置默认。
 *
 * 写入内容与首次初始化完全一致：内置导演指令 + 内置标签 +
 * 作用域 [PerVoiceStyleConfig.SCOPE_ALL] + 导演模式。
 * 是否生效由设置页的全局风格总开关决定，这里不写任何开关字段。
 *
 * 内置指令是「角色 / 场景 / 指导」三段导演格式，因此写入导演指令字段
 * 并清空自然语言指令，避免两种模式的指令互相串味。
 *
 * 仅内置音色可重置（[VoiceCloneManager.isBuiltInVoice]），用户自建音色返回 false。
 */
class BuiltInStyleResetter(
    private val cloneManager: VoiceCloneManager,
    private val styleConfig: PerVoiceStyleConfig,
) {

    /** 重置为内置默认，返回是否执行（非内置音色返回 false） */
    suspend fun reset(voiceId: String): Boolean {
        val defaults = cloneManager.builtInStyleConfig(voiceId) ?: return false
        apply(voiceId, defaults.first, defaults.second)
        return true
    }

    /** 写入内置默认风格配置（不校验音色身份，供首次初始化复用） */
    suspend fun apply(voiceId: String, instruction: String, tag: String) {
        // 整份覆盖、一次事务：5 个字段要么全写进去、要么没写，
        // 不会留下「模式是导演、指令还是旧的」这种半截状态。
        styleConfig.saveStyle(
            voiceId,
            PerVoiceStyleConfig.StyleSnapshot(
                styleInstruction = "",
                styleDirector = instruction,
                styleTag = tag,
                styleScope = PerVoiceStyleConfig.SCOPE_ALL,
                styleMode = PerVoiceStyleConfig.MODE_DIRECTOR,
            )
        )
    }
}
