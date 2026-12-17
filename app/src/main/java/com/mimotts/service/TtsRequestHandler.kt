package com.mimotts.service

import com.mimotts.audio.AudioPipeline
import com.mimotts.core.LogManager
import com.mimotts.core.ParagraphAudioResponder
import com.mimotts.core.ParagraphHistory
import com.mimotts.core.PerVoiceStyleConfig
import com.mimotts.core.RealtimeDemand
import com.mimotts.core.SynthesisException
import com.mimotts.core.TtsRequestConfig
import com.mimotts.core.TtsSynthesizer

/**
 * TTS 请求处理器（HTTP 适配器）：`/api/tts` 的参数语义 + 实时优先信号。
 *
 * 真正的业务与失败语义在 [ParagraphAudioResponder]（深模块）里：配置快照、段落合成、
 * 变速编码、段落间隔、兜底静音、防抖放弃。本类只做 HTTP 端点特有的事：
 * - 把 [ParagraphAudioResponder.Result] 映射为 [TtsResult]（策略性拒绝 → 400，其余 → 200 音频）
 * - 请求/响应日志（带音色显示名，HTTP 侧才有的可读信息）
 * - 实时需求信号（[RealtimeDemand]）的配对置位，预制任务据此让位
 *
 * 与 `/api/tts-prefetch` 的回退分支（[PrefetchRequestHandler]）共用同一个
 * [ParagraphAudioResponder]，因此两个端点的失败语义不可能再各自漂移。
 */
class TtsRequestHandler(
    private val config: TtsRequestConfig,
    perVoiceStyle: PerVoiceStyleConfig,
    synthesizer: TtsSynthesizer,
    audioPipeline: AudioPipeline,
    paragraphHistory: ParagraphHistory,
    /** 音色判定：voiceId 是否为克隆音色 */
    isCloneVoice: (String) -> Boolean,
    /** 音色显示名解析：克隆名 → 预置显示名 → 原样兜底 */
    private val resolveVoiceDisplayName: (String) -> String,
    /** 失败兜底静音：合成失败/空文本时返回的固定长度可播放静音 */
    fallbackSilentMp3: () -> ByteArray,
    /** 段落间隔静音：按时长生成的静音（用于段落间停顿） */
    pauseSilentMp3: (Int) -> ByteArray,
    /** 合成/解码异常回调（兜底返回静音前调用），service 侧用于 API Key 通知等 */
    onSynthesisError: (SynthesisException) -> Unit = {},
    /** 真实合成成功回调（携带配置快照），service 侧用于背景音预热 / 通知取消 */
    private val onRequestSucceeded: (TtsRequestConfig.Snapshot) -> Unit = {},
    /** 实时需求信号：处理期间置位，预制任务段间据此让位（实时优先） */
    private val realtimeDemand: RealtimeDemand = RealtimeDemand.global,
) {

    private val responder = ParagraphAudioResponder(
        config = config,
        perVoiceStyle = perVoiceStyle,
        synthesizer = synthesizer,
        paragraphHistory = paragraphHistory,
        isCloneVoice = isCloneVoice,
        audioPipeline = audioPipeline,
        fallbackSilentMp3 = fallbackSilentMp3,
        pauseSilentMp3 = pauseSilentMp3,
        logTag = LOG_TAG,
        onSynthesisError = onSynthesisError,
    )

    /**
     * 一次 HTTP TTS 请求的输入参数（text/voice/speed 已在 HTTP 层完成提取）。
     *
     * 这里不设风格来源：本类只服务 HTTP 朗读（阅读 App），
     * 外部来源由 [com.mimotts.core.ParagraphSynthesizer] 固定为
     * [com.mimotts.core.StyleResolver.StyleSource.EXTERNAL]；
     * 应用内合成走 [com.mimotts.core.StyleResolver.resolveForVoice] 的 APP 来源。
     * 留一个恒为 EXTERNAL 的参数只会产出「有测试、无调用方」的死分支。
     */
    data class TtsRequest(
        val text: String,
        val voice: String,
        val speed: Int,
    )

    /** 请求处理结果 */
    sealed interface TtsResult {

        /**
         * 可播放的 MP3（含失败兜底的静音）；调用方务必直接返回，绝不能断连。
         * 兜底静音时 `onSynthesisError` 已回调，可据此感知失败。
         */
        data class Ok(val mp3: ByteArray) : TtsResult

        /** 参数级拒绝（如唱歌标签），调用方应映射为 400 */
        data class BadRequest(val reason: String) : TtsResult
    }

    /**
     * 处理一次 TTS 请求。合成/解码异常在内部兜底为静音响应，不会断连。
     *
     * 唯一例外：取消（[kotlinx.coroutines.CancellationException]）原样抛出 ——
     * 它不是失败，不应被兜底成静音。
     */
    suspend fun handle(request: TtsRequest): TtsResult {
        // 实时优先让位：处理期间置位实时需求信号，预制任务在段间挂起等待
        realtimeDemand.enter()
        try {
            // 请求日志带音色显示名（HTTP 侧可读信息，非合成核心职责）
            val result = responder.respond(
                text = request.text,
                voice = request.voice,
                speed = request.speed,
                onStart = { cfg ->
                    val voiceName = resolveVoiceDisplayName(request.voice.ifBlank { cfg.voice })
                    LogManager.d(
                        LOG_TAG,
                        "请求: voice=$voiceName, speed=${request.speed}"
                    )
                },
                onSuccess = onRequestSucceeded,
            )
            return when (result) {
                is ParagraphAudioResponder.Result.Playable -> TtsResult.Ok(result.mp3)
                is ParagraphAudioResponder.Result.Silence -> TtsResult.Ok(result.mp3)
                // 策略性拒绝而非合成失败，映射为 400
                is ParagraphAudioResponder.Result.Rejected -> TtsResult.BadRequest(result.reason)
            }
        } finally {
            realtimeDemand.leave()
        }
    }

    private companion object {
        const val LOG_TAG = "TtsServer"
    }
}
