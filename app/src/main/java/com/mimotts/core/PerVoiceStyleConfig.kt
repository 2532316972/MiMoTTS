package com.mimotts.core

/**
 * 按音色独立存储的风格控制配置。
 *
 * 每个 voiceId 拥有完全独立的三模式配置（自然语言 / 标签 / 导演），
 * 无继承、无全局默认。未配置的音色读回空字符串（即不应用风格）。
 *
 * 自然语言与导演两种模式的指令**分开存储**（[StyleSnapshot.styleInstruction] /
 * [StyleSnapshot.styleDirector]）：它们都写成一段指令，但切换模式时互不干扰，
 * 避免「界面显示为空、旧模式内容仍在下发」。
 *
 * ## 接口形状（为什么只有 4 个方法）
 *
 * 早期版本暴露 5 个单字段 setter（setStyleInstruction / setStyleDirector /
 * setStyleTag / setStyleScope / setStyleMode），写一次草稿要连发 5 次写调用：
 * 调用方必须自己知道「该改哪个字段」，而 [DebouncedStyleSaver] 一次落盘就是
 * 5 个独立事务——中途失败会留下「模式切了、指令没跟上」的半截状态。
 *
 * 现在写路径只有 [saveStyle]（整份快照、一次事务）与 [updateStyle]
 * （读改写、一次事务）：
 * - 字段清单只存在于 [StyleSnapshot] 一处，加字段不会漏改某个 setter；
 * - 一次编辑 = 一个事务，不会出现半截状态；
 * - 「改哪个字段」由调用方用 lambda 表达，不用记住方法名。
 */
interface PerVoiceStyleConfig {

    companion object {
        /** 自然语言模式：一句话描述想要的声音 */
        const val MODE_NATURAL = 0

        /** 标签模式：在文本开头注入风格标记 */
        const val MODE_TAG = 1

        /** 导演模式：按角色 / 场景 / 指导三段刻画声线 */
        const val MODE_DIRECTOR = 2

        /** 作用域：不区分请求来源，全部生效 */
        const val SCOPE_ALL = "ALL"

        /** 作用域：仅对外部调用生效（HTTP API + 系统 TTS 引擎），应用内合成不生效。存储值沿用历史名 HTTP_ONLY */
        const val SCOPE_HTTP_ONLY = "HTTP_ONLY"

        /** 作用域：仅对应用内合成生效，外部调用（HTTP API / 系统 TTS 引擎）不生效 */
        const val SCOPE_APP_ONLY = "APP_ONLY"
    }

    data class StyleSnapshot(
        /** 自然语言模式的指令 */
        val styleInstruction: String = "",
        /** 导演模式的指令（角色/场景/指导三段） */
        val styleDirector: String = "",
        val styleTag: String = "",
        val styleScope: String = SCOPE_ALL,
        /** 0=自然语言, 1=标签, 2=导演 */
        val styleMode: Int = 0,
    )

    /** 读取指定音色的风格快照 */
    suspend fun styleSnapshot(voiceId: String): StyleSnapshot

    /**
     * 整份写入指定音色的风格快照（一次事务）。
     *
     * 覆盖式：未出现在快照里的字段也按快照的值落盘。
     */
    suspend fun saveStyle(voiceId: String, snapshot: StyleSnapshot)

    /**
     * 读改写指定音色的风格快照。
     *
     * 默认实现 = 读一次 + 写一次；实现方**应当**在同一个事务里完成
     * （见 [PerVoiceStyleManager]），避免并发编辑时互相覆盖。
     */
    suspend fun updateStyle(voiceId: String, transform: StyleSnapshot.() -> StyleSnapshot) {
        saveStyle(voiceId, styleSnapshot(voiceId).transform())
    }

    /**
     * 删除指定音色的全部风格配置。
     *
     * 音色被删除后，其风格 key 是 MD5(voiceId)，事后无法反查归属，
     * 若不清理会永久残留在 DataStore 中；重建同名音色又是新的 voiceId，
     * 旧配置既用不上也删不掉。
     */
    suspend fun removeVoice(voiceId: String)
}
