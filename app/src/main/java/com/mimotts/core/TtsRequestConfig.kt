package com.mimotts.core

/**
 * TTS 请求路径（HTTP /api/tts、系统 TTS 引擎、预制回退合成）所需的窄读配置模型。
 *
 * 只暴露请求处理真正用到的读取能力，避免请求模块（service）依赖整个 [ConfigManager]
 * 的扁平设置袋；同时为单元测试提供可替换的接缝（内存版 / DataStore 版）。
 *
 * ## 接口形状（为什么只有 snapshot() 一个方法）
 *
 * 早期版本除了 [snapshot] 还并列了 5 个单字段 getter（selectedVoice /
 * backgroundAudioEnabled / styleInstruction / styleTag / historyContextEnabled）。
 * 那些 getter 在生产代码里**没有任何调用方**——请求路径一律走 [snapshot]，
 * 因为一次请求要读多个字段，逐字段 first() 会造成多次磁盘等待。
 * 留着它们只会诱使后来者「就近取一个字段」，绕过快照。
 *
 * 同理，[Snapshot] 里也不再有 styleInstruction / styleTag / styleScope：
 * 真正生效的风格配置是**按音色**存的（见 [PerVoiceStyleConfig.StyleSnapshot]），
 * 全局那三份只是历史遗留的设置项（仅参与备份），请求路径从不读它们。
 * 把它们放进请求快照会让人误以为「全局指令会随请求下发」。
 */
interface TtsRequestConfig {

    /**
     * 请求路径配置快照：一次性取齐全部字段。
     *
     * 供阻塞线程（如 NanoHTTPD 请求线程中的 runBlocking）单次读取，
     * 避免对每个字段分别 first() 造成多次磁盘/IO 等待。
     * 字段默认值与 [ConfigManager] 中的默认值保持一致。
     */
    data class Snapshot(
        val voice: String = "冰糖",
        val backgroundAudioEnabled: Boolean = false,
        val historyContextEnabled: Boolean = false,
        /** 风格控制总开关（关闭时按音色的风格配置均不生效） */
        val styleControlEnabled: Boolean = false,
        /** 段落间播放间隔（毫秒），仅对 HTTP 请求生效 */
        val paragraphPauseDuration: Int = 300,
    )

    /** 一次性取齐全部请求配置（请求路径只用这一个方法） */
    suspend fun snapshot(): Snapshot
}
