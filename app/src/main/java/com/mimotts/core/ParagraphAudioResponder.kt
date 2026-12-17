package com.mimotts.core

import com.mimotts.audio.AudioPipeline
import kotlinx.coroutines.CancellationException

/**
 * 段落音频响应装配器（深模块）：「一段文本 → 可播放响应字节」的全部失败语义收口在这里。
 *
 * 服务两个 HTTP 端点——`/api/tts`（[com.mimotts.service.TtsRequestHandler]）与
 * `/api/tts-prefetch` 的回退分支（[com.mimotts.service.PrefetchRequestHandler]）。
 * 收敛的不变量（每一条都是踩过的坑，散落在两个调用方就会漂移）：
 *
 * - **空文本不是失败**：直接返回裸静音，不触发合成（阅读 App 常发空段）
 * - **合成/编码异常 → 兜底静音**：HTTP 恒返回 200 + 可播放静音，绝不抛到传输层断连
 *   （Legado 不检查状态码，断连/非音频会触发它自己的重试链并中断朗读）
 * - **防抖放弃（[DebounceDropException]）是预期事件**：阅读 App 翻页/改语速会连发请求，
 *   只有最后一个真正推理；被放弃的那个只记 debug、不回调错误、不记 ERROR
 * - **策略性拒绝（如唱歌标签）单独成一支**：不是合成失败，由调用方决定映射 400 还是静音
 * - **只有成功响应才拼段落间隔静音**：失败兜底必须是裸静音——阅读 App 只把「恰好 2160 字节」
 *   识别为可清理的静音缓存，拼了间隔就再也清不掉、该段会长期哑着
 * - **取消（[CancellationException]）原样抛出**：它不是失败，不应被兜底成静音
 *
 * 历史：这些策略原本在两个 handler 里各写一套，已经漂移过一次——`/api/tts` 的防抖放弃
 * 落进 `catch (Exception)` 被记成 ERROR，违反「被放弃的请求不记错误日志」的项目红线。
 * 收敛到本类后，两个端点不可能再各自演化出一套失败语义。
 *
 * 本类不含传输层概念：不关心 HTTP 状态码、不关心请求参数怎么来，只回答
 * 「该给客户端什么字节」以及「这次算不算失败」。
 */
class ParagraphAudioResponder(
    private val config: TtsRequestConfig,
    perVoiceStyle: PerVoiceStyleConfig,
    synthesizer: TtsSynthesizer,
    paragraphHistory: ParagraphHistory,
    /** 音色判定：voiceId 是否为克隆音色 */
    isCloneVoice: (String) -> Boolean,
    private val audioPipeline: AudioPipeline,
    /** 失败兜底静音：恒 2160 字节（阅读 App 静音缓存清理标记），绝不拼接段落间隔 */
    private val fallbackSilentMp3: () -> ByteArray,
    /** 段落间隔静音：按时长生成，只拼在成功响应尾部 */
    private val pauseSilentMp3: (Int) -> ByteArray,
    /** 日志 tag（各入口自取，便于按端点过滤：TtsServer / PrefetchServe） */
    private val logTag: String,
    /** 合成/解码异常回调（兜底返回静音前调用），service 侧用于 API Key 通知等 */
    private val onSynthesisError: (SynthesisException) -> Unit = {},
) {

    /** 段落合成核心：与系统 TTS 引擎共用同一套业务（风格决策 + 克隆/预置分流 + 历史） */
    private val paragraphSynthesizer = ParagraphSynthesizer(
        perVoiceStyle = perVoiceStyle,
        synthesizer = synthesizer,
        paragraphHistory = paragraphHistory,
        isCloneVoice = isCloneVoice,
        logTag = logTag,
    )

    /** 一次响应的三种归宿 */
    sealed interface Result {

        /** 可播放响应：已按配置在尾部拼好段落间隔静音 */
        data class Playable(val mp3: ByteArray) : Result

        /** 兜底静音：恒为 [fallbackSilentMp3] 的产物，**未拼**段落间隔（保持清理标记语义） */
        data class Silence(val mp3: ByteArray) : Result

        /** 策略性拒绝（如唱歌标签），不是合成失败；调用方映射 400 或静音，语义不同故不混进 [Silence] */
        data class Rejected(val reason: String) : Result
    }

    /**
     * 空文本短路：返回裸静音，非空返回 null（调用方继续查表 / 合成）。
     *
     * 两段判据都短路到静音：
     * - 原文空白（阅读 App 常发空段）
     * - 原文只剩图片/链接/标签（`<img src="…">`、裸网址）：合成核心会把它当空文本跳过，
     *   这里提前短路可以连配置快照都不读，日志也不会留下一条「合成失败」
     *
     * 单独暴露是为了让「查表优先」的预制端点也能在查表**之前**短路——
     * 空段落既不该查表也不该合成，而它的日志与静音字节仍只此一份。
     */
    fun silenceIfBlank(text: String): Result.Silence? {
        if (text.isBlank()) {
            return Result.Silence(fallbackSilentMp3())
        }
        if (TextPreprocessor.spokeableText(text).isEmpty()) {
            LogManager.i(logTag, "该段无可朗读文本（只有图片/链接/标记），返回静音: ${text.take(60)}")
            return Result.Silence(fallbackSilentMp3())
        }
        return null
    }

    /**
     * 合成一个段落并装配成响应。除取消外绝不抛出。
     *
     * @param text 段落原文
     * @param voice 请求音色；空白时由合成核心回退配置音色
     * @param speed Legado 语速刻度（10 = 原速，见 `SpeedMapper`）
     * @param onStart 确认要真实合成、且已取到配置快照之后调用（请求日志等）
     * @param onSuccess 真实合成成功并编码完成后调用（service 侧背景音预热 / 通知取消）；
     *   兜底静音、策略性拒绝都不会触发
     */
    suspend fun respond(
        text: String,
        voice: String,
        speed: Int,
        onStart: (TtsRequestConfig.Snapshot) -> Unit = {},
        onSuccess: (TtsRequestConfig.Snapshot) -> Unit = {},
    ): Result {
        silenceIfBlank(text)?.let { return it }

        // 配置一次性取齐（每次请求只读一次 DataStore）
        val cfg = config.snapshot()
        onStart(cfg)

        return try {
            // 1. 段落合成核心（风格决策 + 克隆/预置分流 + 历史）→ 基础 WAV
            val wav = when (val outcome = paragraphSynthesizer.synthesize(text, voice, cfg)) {
                // 策略性拒绝不是失败，交给调用方决定语义
                is ParagraphSynthesizer.Outcome.Rejected -> return Result.Rejected(outcome.reason)
                is ParagraphSynthesizer.Outcome.Wav -> outcome.wav
            }

            // 2. 本地调速/编码（AudioPipeline：WAV → 变速 → MP3，speed==10 走快路径旁路）
            val mp3 = audioPipeline.process(wavBytes = wav, speed = speed)
                ?: throw SynthesisException.UnknownError("MP3 编码失败")

            // 3. 段落间播放间隔：只在成功响应尾部拼接
            val finalMp3 = withPause(mp3, cfg.paragraphPauseDuration)
            LogManager.d(
                logTag,
                "返回: speed=$speed, ${finalMp3.size} bytes, 段落间隔=${cfg.paragraphPauseDuration}ms"
            )
            onSuccess(cfg)
            Result.Playable(finalMp3)
        } catch (e: CancellationException) {
            // 取消（阅读 App 翻页 / 停止朗读）不是失败：不兜底静音，原样抛出
            LogManager.d(logTag, "请求已取消")
            throw e
        } catch (e: DebounceDropException) {
            // 防抖放弃：连发请求里被更新请求取代的那一个，没消耗推理、不是失败
            LogManager.d(logTag, "防抖放弃: ${e.message}")
            Result.Silence(fallbackSilentMp3())
        } catch (e: SynthesisException) {
            LogManager.e(logTag, "请求异常: ${e.message}", e)
            onSynthesisError(e)
            Result.Silence(fallbackSilentMp3())
        } catch (e: Exception) {
            LogManager.e(logTag, "请求异常", e)
            Result.Silence(fallbackSilentMp3())
        }
    }

    /**
     * 已有 MP3 字节（预制查表命中）：只做成功响应的装配（拼段落间隔）。
     *
     * 命中路径不经过合成，因此不存在失败分支——变速失败等由调用方自行回退原速字节。
     */
    suspend fun playable(mp3: ByteArray): Result.Playable {
        val cfg = config.snapshot()
        return Result.Playable(withPause(mp3, cfg.paragraphPauseDuration))
    }

    /** 段落间隔拼接唯一实现：0 间隔原样返回，不白跑一次静音生成 */
    private fun withPause(mp3: ByteArray, pauseMs: Int): ByteArray =
        if (pauseMs > 0) mp3 + pauseSilentMp3(pauseMs) else mp3
}
