package com.mimotts.tts

/**
 * 系统 TTS 输出端口：框架 `SynthesisCallback` 的最小投影（不 import android，可在 JVM 单测）。
 *
 * 真实实现见 MimoTtsEngineService 里的框架适配器——它只做「原样转发」，
 * 任何顺序/状态判断都不许写进适配器，否则又变成只能上真机验证的隐藏逻辑。
 */
interface TtsAudioPort {
    /** 单次写入上限（框架固定 8192 字节） */
    fun maxBufferSize(): Int

    /** 声明输出开始；false = 客户端已停止或框架拒绝 */
    fun start(sampleRate: Int, channelCount: Int): Boolean

    /** 写 PCM16；返回 [TtsSink.SUCCESS] 才继续 */
    fun audioAvailable(buffer: ByteArray, offset: Int, length: Int): Int

    /** 逐字（字符）进度 */
    fun rangeStart(markerInFrames: Int, start: Int, end: Int)

    /** 结束本次 utterance；错误码在这里派发 */
    fun done()

    /** 只登记错误码，由 [done] 派发（AOSP 语义，见 [TtsSink]） */
    fun error(code: Int)
}

/**
 * 合成失败分类。
 *
 * [frameworkCode] 的数值必须与 `TextToSpeech.ERROR_INVALID_REQUEST` / `ERROR_NETWORK`
 * 逐一相等——本类不 import android，靠 TtsSinkTest 反查断言锁死。
 */
enum class TtsFailure(val frameworkCode: Int) {
    /** TextToSpeech.ERROR_INVALID_REQUEST(-8)：请求本身无效（含强制更新拦截、策略拒绝） */
    INVALID_REQUEST(-8),

    /** TextToSpeech.ERROR_NETWORK(-6)：合成失败（Key 失效、网络、服务端异常、超时） */
    NETWORK(-6),
}

/**
 * 系统 TTS 输出协议状态机（纯 Kotlin，可在 JVM 单测）。
 *
 * 把 AOSP `SynthesisCallback` 的调用顺序收在这一处，引擎只表达「开始 / 写音频 / 结束 / 失败」
 * 四种意图，不再自己拼框架调用序列：
 *
 * 1. `start()` 必须先于任何写入，**也必须先于 `error()`**——`PlaybackSynthesisCallback.start()`
 *    在 `mStatusCode != SUCCESS` 时直接返回 `ERROR`，而 `error()` 只登记错误码不管派发；
 * 2. 错误码只能靠 `done()` 派发（`done()` 见 `mStatusCode != SUCCESS` → `item.stop(code)`
 *    → 客户端 `onError`）；
 * 3. `TextToSpeechService` 的兜底 `done()` 只对 `hasStarted()`（即 start 成功过、`mItem != null`）
 *    的 utterance 生效，因此「失败发生在写出任何音频之前」必须由本类补一次 `start()`，
 *    否则客户端一个回调都收不到，utterance 悬在队列里直到被下一次 speak/stop 冲掉。
 *
 * 历史教训：老实现是「先 error() 再补 start()」，补发的 start() 必然失败
 * （mStatusCode 已被置成错误码），于是错误码永远不派发，表现为「卡一下整段消失」。
 * 顺序不得回退，由 TtsSinkTest 锁定。
 *
 * 线程：方法全部 synchronized。看门狗（框架线程 fail）与合成 job（写 PCM）可能同时进来，
 * 收尾后其余调用必须立刻变成空操作，不能出现「done 之后又写一片」。
 */
class TtsSink(private val port: TtsAudioPort) {

    companion object {
        /** [TtsAudioPort.audioAvailable] 的成功返回值（对齐 TextToSpeech.SUCCESS） */
        const val SUCCESS = 0

        /** 失败必须补 start 时声明的采样率：与合成链路一致（AudioConverter.SAMPLE_RATE） */
        const val FALLBACK_SAMPLE_RATE = 24000

        /** 失败补发 start 时声明的声道数：全链路单声道 */
        const val FALLBACK_CHANNEL_COUNT = 1
    }

    /** 是否已成功 start（框架 hasStarted 的等价物） */
    @Volatile
    var isStarted: Boolean = false
        private set

    /** 是否已收尾（done 已调用，或写入被客户端中止）——之后一切调用都是空操作 */
    @Volatile
    var isFinished: Boolean = false
        private set

    fun maxBufferSize(): Int = port.maxBufferSize()

    /** 声明输出开始；已收尾或重复调用时返回 false */
    @Synchronized
    fun start(sampleRate: Int, channelCount: Int): Boolean {
        if (isFinished || isStarted) return false
        isStarted = port.start(sampleRate, channelCount)
        return isStarted
    }

    /** 写一片 PCM16；未开始、已收尾或端口拒绝时返回 false */
    @Synchronized
    fun write(buffer: ByteArray, offset: Int, length: Int): Boolean {
        if (!isStarted || isFinished) return false
        if (port.audioAvailable(buffer, offset, length) == SUCCESS) return true
        // 客户端停止（STOPPED）或框架错误：立刻终止，绝不再 done（AOSP 已自行收尾）
        isFinished = true
        return false
    }

    /** 逐字区间；未开始/已收尾时丢弃，避免客户端停止后仍收到进度 */
    @Synchronized
    fun rangeStart(markerInFrames: Int, start: Int, end: Int) {
        if (!isStarted || isFinished) return
        port.rangeStart(markerInFrames, start, end)
    }

    /** 正常收尾；返回是否真的调用了 done（客户端已中止时返回 false） */
    @Synchronized
    fun complete(): Boolean {
        if (!isStarted || isFinished) return false
        port.done()
        isFinished = true
        return true
    }

    /**
     * 合成失败：补 start（如尚未开始）→ error → done，保证错误码一定派发到客户端。
     *
     * start 也失败（客户端已停止）时不派发任何回调——框架那边已经收场。
     * 重复调用、收尾后调用都是空操作。
     */
    @Synchronized
    fun fail(failure: TtsFailure) {
        if (isFinished) return
        if (!isStarted) {
            isStarted = port.start(FALLBACK_SAMPLE_RATE, FALLBACK_CHANNEL_COUNT)
            if (!isStarted) {
                isFinished = true
                return
            }
        }
        port.error(failure.frameworkCode)
        port.done()
        isFinished = true
    }
}
