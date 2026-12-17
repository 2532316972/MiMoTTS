package com.mimotts.tts

import com.mimotts.core.LogManager
import com.mimotts.core.ParagraphSynthesizer
import com.mimotts.core.RealtimeDemand
import com.mimotts.core.SynthesisException
import com.mimotts.core.TextPreprocessor
import com.mimotts.core.TtsRequestConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicReference

/**
 * 系统 TTS 合成引擎核心（不 import android.speech.tts，可在 JVM 单测）。
 *
 * 职责只剩「决定用什么音色、合成、把结果交给 [TtsSink]」三件事：
 * - 协议顺序（start / error / done）全部由 [TtsSink] 负责，本类只表达成功或失败；
 * - PCM 分片、逐字区间、段落间隔静音全部由 [WavPcmWriter] 负责，本类不碰字节；
 * - 超时看门狗由本类负责（框架合成线程全局串行，一旦卡死后续所有 speak 都排队）。
 *
 * 框架的合成线程（SynthThread）全局串行，一次只会进来一个 onSynthesizeText，
 * 引擎内部无需并发控制；[cancelActive] 供 onStop 取消当前合成——被取消后引擎
 * 静默退出（框架会丢弃本段音频），但小米侧已开始的推理仍会跑完。
 *
 * 与 HTTP 模式（TtsRequestHandler）对齐的服务级语义（通过构造回调由 service 侧实现）：
 * API Key 异常通知、成功后撤销通知、段落间隔静音（paragraphPauseDuration）、空文本返回短静音。
 */
class SystemTtsEngine(
    private val config: TtsRequestConfig,
    private val paragraphSynthesizer: ParagraphSynthesizer,
    private val voiceCatalog: TtsVoiceCatalog,
    /** PCM 输出器（单测可注入 fake 断言分片/区间行为） */
    private val pcmWriter: WavPcmWriter = WavPcmWriter(),
    /** 合成异常回调（service 侧用于 API Key 通知），语义对齐 TtsRequestHandler.onSynthesisError */
    private val onSynthesisError: (SynthesisException) -> Unit = {},
    /** 真实合成成功回调（service 侧撤销 Key 错误通知），语义对齐 TtsRequestHandler.onRequestSucceeded */
    private val onRequestSucceeded: () -> Unit = {},
    /** 音色显示名解析（日志用），语义对齐 TtsRequestHandler.resolveVoiceDisplayName */
    private val resolveVoiceDisplayName: (String) -> String = { it },
    /** 实时需求信号：合成期间置位，预制任务段间据此让位（实时优先） */
    private val realtimeDemand: RealtimeDemand = RealtimeDemand.global,
) {

    companion object {
        private const val TAG = "SystemTts"

        /** 语速/音调钳位：系统 TTS 允许极端值，Sonic 超范围音质明显劣化（与 SpeedMapper 的 0.85~2.0 同数量级） */
        private const val MIN_FACTOR = 0.5f
        private const val MAX_FACTOR = 2.0f

        /** 空文本兜底静音时长（对齐 HTTP 模式 SilentAudioGenerator 默认 0.5s） */
        private const val BLANK_TEXT_SILENCE_MS = 500

        /** 段落间隔静音上限（对齐 SilentAudioGenerator 的 0~3000ms 定义域） */
        private const val MAX_PAUSE_MS = 3000

        /**
         * 单段合成最长等待（看门狗）。
         *
         * MiMo 的 readTimeout/callTimeout 均 120s、网络异常只重试 1 次，最坏 <300s；
         * 系统 TTS 的合成线程全局串行，真卡住时后面所有 speak 都会排队等它。
         * 这里取 120s：正常短段落（克隆 7s 级）远小于它，长段落也在重试窗口内，
         * 一旦超过就主动取消并回 NETWORK，让客户端跳段而不是整本书静默卡死。
         */
        const val MAX_SYNTHESIS_WAIT_MS = 120_000L

        /** 取消后等待 job 收尾的上限（避免与仍在写 PCM 的 job 抢 sink） */
        private const val CANCEL_GRACE_MS = 3_000L

        /** 系统 TTS 语速/音调百分比 → 倍率（100 = 原速，钳位在 [MIN_FACTOR, MAX_FACTOR]） */
        fun percentToFactor(percent: Int): Float =
            (percent / 100f).coerceIn(MIN_FACTOR, MAX_FACTOR)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJob = AtomicReference<Job?>(null)

    /**
     * 阻塞式合成入口（TextToSpeechService 合成线程上调用）。
     *
     * 合成跑在引擎自己的 IO Job 上，[cancelActive] 可中途取消；取消时静默返回、
     * 不触碰 sink（框架已自行收场）。超过 [MAX_SYNTHESIS_WAIT_MS] 则取消 job
     * 并回 [TtsFailure.NETWORK]，保证框架合成线程不会被一次网络卡死永久占用。
     */
    fun synthesizeBlocking(
        text: String,
        voiceName: String,
        speechRatePercent: Int,
        pitchPercent: Int,
        sink: TtsSink,
    ) {
        // LAZY 启动：先注册 activeJob 再 start，onStop 落在窗口内也能正确取消
        val job = scope.launch(start = CoroutineStart.LAZY) {
            synthesize(text, voiceName, speechRatePercent, pitchPercent, sink)
        }
        activeJob.set(job)
        job.start()
        val completed = runBlocking {
            withTimeoutOrNull(MAX_SYNTHESIS_WAIT_MS) {
                job.join()
                true
            }
        } ?: false
        if (completed) return

        LogManager.w(TAG, "合成超时（>" + MAX_SYNTHESIS_WAIT_MS + "ms），取消并回错误码")
        job.cancel()
        activeJob.compareAndSet(job, null)
        // 给取消留一点收尾时间：synthesize 内部会吞 CancellationException 后返回，
        // 避免它还在写 PCM 时我们又补 start/done
        runBlocking { withTimeoutOrNull(CANCEL_GRACE_MS) { job.join() } }
        sink.fail(TtsFailure.NETWORK)
    }

    /** onStop：取消当前合成（无在途合成时空操作） */
    fun cancelActive() {
        activeJob.getAndSet(null)?.cancel()
    }

    /**
     * 合成一个 utterance 并向 [sink] 输出 PCM。
     *
     * 音色解析顺序：请求的 voiceName（客户端 setVoice）→ 应用内选中音色 → 预置兜底音色。
     * 合成失败向 [sink] 回错误码（客户端如 Legado 会跳段继续）。
     */
    suspend fun synthesize(
        text: String,
        voiceName: String,
        speechRatePercent: Int,
        pitchPercent: Int,
        sink: TtsSink,
    ) {
        // 实时优先让位：合成期间置位实时需求信号，预制任务在段间挂起等待
        realtimeDemand.enter()
        try {
            synthesizeInternal(text, voiceName, speechRatePercent, pitchPercent, sink)
        } finally {
            realtimeDemand.leave()
        }
    }

    private suspend fun synthesizeInternal(
        text: String,
        voiceName: String,
        speechRatePercent: Int,
        pitchPercent: Int,
        sink: TtsSink,
    ) {
        try {
            // 空文本 / 只有图片与链接标记：返回短静音，不触发合成（对齐 HTTP 模式语义）。
            // 后者若照原样发出去，服务端会以内容安全审核拒绝（content_filter），
            // 于是每张插图都变成一条「合成失败」并把段落跳过。
            if (TextPreprocessor.spokeableText(text).isEmpty()) {
                LogManager.i(TAG, "空文本或无可朗读文本，返回静音")
                pcmWriter.writeSilence(BLANK_TEXT_SILENCE_MS, sink)
                return
            }

            val cfg = config.snapshot()
            val voiceId = voiceCatalog.resolve(voiceName)
                ?: voiceCatalog.defaultVoiceId(cfg.voice)

            LogManager.d(
                TAG,
                "请求: voice=" + resolveVoiceDisplayName(voiceId) +
                    ", rate=" + speechRatePercent + "%, pitch=" + pitchPercent,
            )

            val outcome = paragraphSynthesizer.synthesize(text, voiceId, cfg)
            when (outcome) {
                is ParagraphSynthesizer.Outcome.Rejected -> {
                    // 唱歌标签等策略性拒绝：客户端跳过本段
                    sink.fail(TtsFailure.INVALID_REQUEST)
                }
                is ParagraphSynthesizer.Outcome.Wav -> {
                    val delivered = pcmWriter.write(
                        wav = outcome.wav,
                        text = text,
                        rate = percentToFactor(speechRatePercent),
                        pitch = percentToFactor(pitchPercent),
                        pauseMs = outcome.snapshot.paragraphPauseDuration.coerceIn(0, MAX_PAUSE_MS),
                        sink = sink,
                    )
                    if (delivered) {
                        // 仅完整送达触发成功回调；客户端中止（STOPPED）如同 HTTP 的取消
                        onRequestSucceeded()
                    }
                }
            }
        } catch (e: CancellationException) {
            // onStop 取消 / 看门狗超时：框架丢弃本段音频，静默退出（不能在取消后再触碰 sink）
            LogManager.d(TAG, "系统 TTS 合成已取消")
        } catch (e: SynthesisException) {
            LogManager.e(TAG, "系统 TTS 合成失败: " + e.message, e)
            onSynthesisError(e)
            sink.fail(
                if (e.isApiKeyError) TtsFailure.INVALID_REQUEST else TtsFailure.NETWORK,
            )
        } catch (e: Exception) {
            LogManager.e(TAG, "系统 TTS 合成失败", e)
            sink.fail(TtsFailure.NETWORK)
        }
    }
}
