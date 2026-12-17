package com.mimotts.core

/**
 * TTS 合成能力抽象（请求路径专用端口）。
 *
 * 生产实现为 [MiMoApiClient]（同一包内直接声明实现，仅加一行接口声明）；
 * 请求处理模块（service）只依赖本接口，便于单元测试注入 fake 合成器，避免触网。
 *
 * 注意：默认参数只能声明在接口上（Kotlin 不允许 override 再声明默认值），
 * 调用方经 [MiMoApiClient] 具体类型调用时同样生效。
 */
interface TtsSynthesizer {

    /** 预置音色合成，返回 WAV 字节流 */
    suspend fun synthesize(
        text: String,
        voice: String,
        format: String = "mp3",
        styleInstruction: String? = null,
        historyParagraphs: List<String> = emptyList()
    ): ByteArray

    /** 克隆音色合成，返回 WAV 字节流 */
    suspend fun synthesizeWithClone(
        text: String,
        cloneId: String,
        styleInstruction: String? = null,
        historyParagraphs: List<String> = emptyList()
    ): ByteArray

    /** 文字设计音色合成，返回 WAV 字节流 */
    suspend fun synthesizeWithVoiceDesign(
        text: String,
        voiceDescription: String,
        format: String = "mp3"
    ): ByteArray
}
