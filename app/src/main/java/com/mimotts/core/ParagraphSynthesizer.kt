package com.mimotts.core

/**
 * 段落合成核心（深模块）：「文本 + 音色 → WAV 字节」的唯一入口。
 *
 * HTTP 朗读（service/TtsRequestHandler）与系统 TTS 引擎（tts/SystemTtsEngine）
 * 共用同一套业务：配置快照回退音色、按音色风格决策、克隆/预置分流、段落历史。
 * 本类不含任何传输层概念——不编码 MP3、不拼接静音、不做统计回调；
 * 异常一律向上抛，失败语义由调用方决定（HTTP 兜底静音、系统 TTS 回传错误码）。
 *
 * 配置快照由调用方传入（一次请求只读一次 DataStore，TtsRequestHandlerTest 锁定）。
 *
 * 风格作用域说明：本核心固定 [StyleResolver.StyleSource.EXTERNAL]——系统 TTS 与 HTTP
 * 同为「阅读 App 驱动」的朗读路径，HTTP_ONLY 作用域的风格对两者同样生效；
 * APP_ONLY 仅对应用内预览生效（应用内走 [StyleResolver.resolveForVoice] 的 APP 来源）。
 */
class ParagraphSynthesizer(
    private val perVoiceStyle: PerVoiceStyleConfig,
    private val synthesizer: TtsSynthesizer,
    private val paragraphHistory: ParagraphHistory,
    /** 音色判定：voiceId 是否为克隆音色 */
    private val isCloneVoice: (String) -> Boolean,
    private val logTag: String = "TtsCore",
) {

    /** 上一次记过的风格作用域警告（同一条连发只记一次，见 [synthesize]） */
    @Volatile
    private var lastScopeWarning: String? = null

    /** 一次段落合成的结果 */
    sealed interface Outcome {

        /**
         * 合成成功。[wav] 为 WAV 字节流；[voice] 为实际生效音色（含空 voice 回退）；
         * [snapshot] 为本次使用的配置快照。空文本时 [wav] 为空数组（未触发合成，非失败）。
         */
        data class Wav(val wav: ByteArray, val voice: String, val snapshot: TtsRequestConfig.Snapshot) : Outcome

        /** 策略性拒绝（如唱歌标签），不是合成失败，调用方不应计入失败统计 */
        data class Rejected(val reason: String) : Outcome
    }

    /**
     * 合成一个段落。
     *
     * @param text 段落原文（内部清洗标记并 trim 后合成；历史记录记清洗后的文本）
     * @param voice 请求音色；空白时回退 [TtsRequestConfig.Snapshot.voice]
     * @param cfg 调用方取好的配置快照
     */
    suspend fun synthesize(
        text: String,
        voice: String,
        cfg: TtsRequestConfig.Snapshot,
        /**
         * 预制任务固化的风格快照/总开关（null = 走实时配置，与朗读路径一致）。
         *
         * 预制任务按章长时间运行，中途用户改风格不应影响已开始的任务：调用方传入
         * 任务创建时的快照，保证同一任务全程风格一致。
         */
        styleSnapshotOverride: PerVoiceStyleConfig.StyleSnapshot? = null,
        styleControlOverride: Boolean? = null,
    ): Outcome {
        // 空文本 / 只有标记的文本（图片行 `<img src="…">`、裸网址）：不触发合成。
        // 只有标记时若照原样发出去，服务端会以内容安全审核拒绝回答（HTTP 200 + content_filter、
        // 无 audio），既白等一次请求，也会在日志里留下一条看不懂的失败。
        // 这不是合成失败，由调用方决定空音频/静音语义（与空文本完全同一条通路）。
        val spoken = TextPreprocessor.spokeableText(text)
        if (spoken.isEmpty()) {
            if (text.isNotBlank()) {
                LogManager.d(
                    logTag,
                    "该段无可朗读文本（只有图片/链接/标记），跳过合成: ${text.take(60)}",
                )
            }
            return Outcome.Wav(ByteArray(0), voice.ifBlank { cfg.voice }, cfg)
        }

        // 请求未指定音色时（阅读 App URL 模板常不含 voice 参数），
        // 回退使用 ConfigManager 中用户在 UI 选择的音色
        val effectiveVoice = voice.ifBlank { cfg.voice }

        // 读取该音色的独立风格配置；总开关 + 作用域 + 模式二选一。
        // 本类只服务外部朗读（HTTP / 系统 TTS / 预制生成），故来源恒为 EXTERNAL：
        // 作用域 HTTP_ONLY 对这些调用生效，APP_ONLY 不生效。
        val decision = if (styleSnapshotOverride != null) {
            // 预制任务：用任务创建时固化的快照，暂停后改风格不影响续跑
            StyleResolver.resolve(
                text = spoken,
                snapshot = styleSnapshotOverride,
                styleControlEnabled = styleControlOverride ?: cfg.styleControlEnabled,
                source = StyleResolver.StyleSource.EXTERNAL,
            )
        } else {
            StyleResolver.resolveForVoice(
                text = spoken,
                voiceId = effectiveVoice,
                styleControlEnabled = cfg.styleControlEnabled,
                source = StyleResolver.StyleSource.EXTERNAL,
                perVoiceStyle = perVoiceStyle,
            )
        }
        // 历史脏值或拼写错误退化为全部生效时必须留下痕迹，否则用户无从排查。
        // 但风格作用域是**持久配置**，一旦是脏值，每个段落都会报同一句话——
        // 只记变化的那一次（同一句连发毫无信息量，只会淹没有效日志）。
        decision.scopeWarning?.let { warning ->
            if (warning != lastScopeWarning) {
                lastScopeWarning = warning
                LogManager.w(logTag, warning)
            }
        }
        if (decision.rejectedReason != null) {
            // 这是策略性拒绝而非合成失败
            LogManager.w(logTag, "拒绝合成: ${decision.rejectedReason}, voice=$effectiveVoice")
            return Outcome.Rejected(decision.rejectedReason)
        }

        val isClone = isCloneVoice(effectiveVoice)
        // 开关关闭时不携带历史段（避免模型复读历史内容）
        val history = if (cfg.historyContextEnabled) {
            paragraphHistory.getHistory(effectiveVoice)
        } else {
            emptyList()
        }

        // 克隆音色随请求携带参考音频；预置音色显式要求 WAV（本地变速/系统 TTS 都需要 PCM 可解码格式）
        // 历史记的是清洗后的文本：历史段会作为上下文随下一段请求发出去，
        // 把 `<img src="…">` 原样记进历史等于让后续每一段都带着它去撞内容审核。
        val wav = if (isClone) {
            val synthesized = synthesizer.synthesizeWithClone(
                text = decision.text,
                cloneId = effectiveVoice,
                styleInstruction = decision.styleInstruction,
                historyParagraphs = history,
            )
            paragraphHistory.record(effectiveVoice, spoken)
            synthesized
        } else {
            val synthesized = synthesizer.synthesize(
                text = decision.text,
                voice = effectiveVoice,
                format = "wav",
                styleInstruction = decision.styleInstruction,
                historyParagraphs = history,
            )
            paragraphHistory.record(effectiveVoice, spoken)
            synthesized
        }
        return Outcome.Wav(wav, effectiveVoice, cfg)
    }
}
