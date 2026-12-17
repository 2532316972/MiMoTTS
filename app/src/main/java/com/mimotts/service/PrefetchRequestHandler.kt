package com.mimotts.service

import com.mimotts.audio.AudioDecoder
import com.mimotts.audio.AudioPipeline
import com.mimotts.core.LogManager
import com.mimotts.core.ParagraphAudioResponder
import com.mimotts.core.ParagraphHistory
import com.mimotts.core.PerVoiceStyleConfig
import com.mimotts.core.RealtimeDemand
import com.mimotts.core.SynthesisException
import com.mimotts.core.TtsRequestConfig
import com.mimotts.core.TtsSynthesizer
import com.mimotts.core.prefetch.PrefetchLookup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 预制书播放端点处理器（`GET /api/tts-prefetch?text=&speed=`）。
 *
 * 本类只负责**取音频的来源**（查表优先，未命中回退实时合成）；
 * 装配与失败语义一律委托 [ParagraphAudioResponder]——与 `/api/tts` 同一份实现：
 * 1. **查表优先**：[PrefetchLookup] 命中预制段落（**原速** MP3 文件）——
 *    speed=10 直接返回字节；其余语速经 [AudioDecoder] 解码为 PCM 后用
 *    [AudioPipeline.processPcm16] 本地变速再编码（本项目变速在本地，语速
 *    不需要固化，与实时引擎的 `{{speakSpeed}}` 行为完全一致）；
 * 2. **未命中回退实时合成**：走同一套段落合成核心（风格决策 + 克隆/预置分流 +
 *    段落历史），音色/语速与 /api/tts 同源（请求参数或应用当前选中配置），
 *    预制段与回退段在任意语速下听感一致；
 * 3. 失败一律兜底 2160 字节静音（与阅读 App 静音缓存清理标记一致），绝不断连；
 *    失败响应**不拼**段落间隔——阅读 App 只把「恰好 2160 字节」识别为可清理静音。
 *    「查表命中但读不出音频」（文件被删 / IO 失败 / 0 字节残文件）同样算失败，
 *    走裸静音而不是返回空响应：0 字节 mp3 会被阅读 App 永久当作已下载。
 *
 * 段落间隔静音语义与 /api/tts 对齐（命中与回退**成功**响应都拼接）。
 */
class PrefetchRequestHandler(
    /** 预制音频查表（生产实现为 PrefetchBookManager，返回原速段落文件） */
    private val lookup: PrefetchLookup,
    config: TtsRequestConfig,
    perVoiceStyle: PerVoiceStyleConfig,
    synthesizer: TtsSynthesizer,
    paragraphHistory: ParagraphHistory,
    audioPipeline: AudioPipeline,
    isCloneVoice: (String) -> Boolean,
    /** 失败兜底静音：固定 2160 字节，与阅读 App 的静音清理标记一致 */
    private val fallbackSilentMp3: () -> ByteArray,
    /** 段落间隔静音：按时长生成，与 /api/tts 播放节奏对齐 */
    pauseSilentMp3: (Int) -> ByteArray,
    /** 已缓存段落的本地变速：原速 MP3 文件 + 目标语速 → MP3；失败返回 null（回退原速字节） */
    private val retimeCachedMp3: (File, Int) -> ByteArray? =
        { file, speed -> defaultRetimeCachedMp3(audioPipeline, file, speed) },
    onSynthesisError: (SynthesisException) -> Unit = {},
    /** 实时需求信号：整个 handle 处理期间置位（命中与回退都是读者在等），批量预制段间让位 */
    private val realtimeDemand: RealtimeDemand = RealtimeDemand.global,
) {

    companion object {
        /** 原速刻度（Legado 语速 10 = 1.0x），缓存段落以此语速落盘 */
        private const val NORMAL_SPEED = 10

        private const val LOG_TAG = "PrefetchServe"

        /**
         * 默认变速实现：MP3 文件 → PCM16（24kHz mono，AudioDecoder 统一重采样）
         * → [AudioPipeline.processPcm16]（Sonic 变速 + MP3 编码）。
         * 复用注入的 [AudioPipeline]（逐调用无共享可变状态），解码/编码失败返回 null，
         * 调用方回退原速字节。
         */
        private fun defaultRetimeCachedMp3(pipeline: AudioPipeline, file: File, speed: Int): ByteArray? {
            val pcm = AudioDecoder.decodeToPcm16(file.absolutePath)
            if (pcm.isEmpty()) return null
            return pipeline.processPcm16(pcm, speed)
        }
    }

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
     * 处理一次预制端点请求，恒返回可播放 MP3（含兜底静音），绝不抛出业务异常。
     * 唯一例外：取消（[CancellationException]）原样抛出。
     */
    suspend fun handle(text: String, speed: Int = NORMAL_SPEED): ByteArray {
        // 回退合成期间置位实时需求信号（读者在等这一段），批量预制段间让位
        realtimeDemand.enter()
        try {
            return serve(text, speed)
        } finally {
            realtimeDemand.leave()
        }
    }

    private suspend fun serve(text: String, speed: Int): ByteArray {
        // 空文本：既不查表也不合成（阅读 App 常发空段）
        responder.silenceIfBlank(text)?.let { return it.mp3 }

        // 1. 查表命中：原速段落，按请求语速本地变速
        val cachedFile = lookupOrNull(text)
        if (cachedFile != null) {
            val cached = cachedResponse(cachedFile, speed)
            if (cached != null) {
                return responder.playable(cached).mp3
            }
            // 索引里有、盘上却读不出（文件被并发删除 / IO 失败 / 0 字节残文件）：
            // 这是失败，必须走**裸静音**兜底——绝不能经过 playable() 拼上段落间隔，
            // 否则字节数不再是 2160，阅读 App 的静音缓存清理标记失效、该段永久哑掉
            LogManager.w(LOG_TAG, "命中预制音频但读取失败，兜底静音: ${cachedFile.absolutePath}")
            return fallbackSilentMp3()
        }

        // 2. 未命中：回退实时合成——音色直接用查表侧 [PrefetchLookup.effectiveVoice]
        //    （与查表命中过滤同一来源，保证预制段/回退段听感一致）；语速与 /api/tts 同源
        val voice = lookup.effectiveVoice()
        val result = responder.respond(
            text = text,
            voice = voice,
            speed = speed,
        )
        return when (result) {
            is ParagraphAudioResponder.Result.Playable -> result.mp3
            is ParagraphAudioResponder.Result.Silence -> result.mp3
            is ParagraphAudioResponder.Result.Rejected -> {
                // 策略性拒绝在预制端点也必须返回可播放音频；
                // 裸静音（不拼段落间隔）——阅读 App 只清理恰好 2160 字节的静音缓存
                LogManager.w(LOG_TAG, "策略性拒绝: ${result.reason}")
                fallbackSilentMp3()
            }
        }
    }

    /** 查表：异常（索引未就绪等）视为未命中，回退实时合成，绝不让读者静音 */
    private suspend fun lookupOrNull(text: String): File? = try {
        lookup.lookupSegment(text)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        LogManager.w(LOG_TAG, "查表异常，回退实时合成: ${e.message}")
        null
    }

    /**
     * 命中响应：原速直返字节；其余语速本地变速，变速失败回退原速字节（仍可播放）。
     * 返回 null 表示**读盘失败或文件为空**——由调用方按失败兜底（裸静音）。
     */
    private suspend fun cachedResponse(file: File, speed: Int): ByteArray? {
        if (speed == NORMAL_SPEED) return readCachedBytes(file)

        val retimed: ByteArray? = try {
            withContext(Dispatchers.Default) { retimeCachedMp3(file, speed) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LogManager.w(LOG_TAG, "缓存段落变速失败，回退原速: ${e.message}")
            null
        }
        if (retimed != null && retimed.isNotEmpty()) {
            LogManager.i(LOG_TAG, "缓存段落本地变速: speed=$speed, ${retimed.size}B")
            return retimed
        }
        LogManager.w(LOG_TAG, "变速结果为空，回退原速字节")
        return readCachedBytes(file)
    }

    /**
     * 读取缓存段落字节。**读取失败与空文件都返回 null**：0 字节的 mp3 一旦作为
     * 200 响应返回，阅读 App 会把它落盘并长期命中（它的缓存命中只看文件是否存在），
     * 该段就永久哑掉且无从恢复。
     */
    private suspend fun readCachedBytes(file: File): ByteArray? =
        withContext(Dispatchers.IO) {
            runCatching { file.readBytes() }.getOrNull()?.takeIf { it.isNotEmpty() }
        }
}
