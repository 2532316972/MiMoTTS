package com.mimotts.tts

import com.mimotts.audio.SonicSpeedConverter
import com.mimotts.audio.WavDecoder
import com.mimotts.core.AudioConverter
import com.mimotts.core.LogManager
import com.mimotts.core.SynthesisException
import com.mimotts.core.TextPreprocessor
import com.mimotts.text.SynthesisText
import kotlin.math.min

/** PCM 变速变调处理器（PCM16LE 进出；可注入 fake 在单测里观察倍率） */
fun interface PcmRateProcessor {
    fun process(pcm16: ByteArray, sampleRate: Int, rate: Float, pitch: Float): ByteArray
}

/**
 * WAV → 裸 PCM16 → 变速变调 → 分片写 [TtsSink] → 段落间隔静音（纯 Kotlin，可 JVM 单测）。
 *
 * 这里只关心「手里有一段 WAV，怎么按框架契约喂出去」：采样率取自 WAV、
 * 声道统一单声道、分片 ≤ 端口上限且偶数字节对齐、逐字区间按可朗读文本映射回原文、
 * 段落间隔静音只拼在语音之后（不计入字符映射）。
 *
 * 逐字区间（rangeStart）为什么不能直接用原文字符数按比例算：送进合成的是
 * [TextPreprocessor.spokeableText] 清洗后的文本（`<img src="…">`、裸链接、HTML 实体
 * 都已删除），音频时长对应的是清洗后的字，用原文长度均分会让偏移整体错位。
 * 因此按「帧 → 清洗后字符 → 原文下标」两级换算，区间会自然跳过被删除的标记。
 */
class WavPcmWriter(
    private val rateProcessor: PcmRateProcessor = PcmRateProcessor { pcm, sampleRate, rate, pitch ->
        SonicSpeedConverter().changeSpeed(pcm, sampleRate, channels = 1, speed = rate, pitch = pitch)
    },
) {

    companion object {
        private const val TAG = "SystemTts"
    }

    /**
     * 写一段语音。
     *
     * @param text 客户端原始 utterance 文本（逐字区间映射回它）
     * @param rate 语速倍率（调用方已钳位）
     * @param pitch 音调倍率（调用方已钳位）
     * @param pauseMs 语音之后的段落间隔静音时长（0 = 不写）
     * @return 是否完整送达（done 已调用）；客户端中止返回 false
     *
     * @throws SynthesisException 空 WAV / 解析不出 PCM（HTTP 200 但 audio 为空的服务端异常，
     * 按失败抛出让调用方回错误码，不能伪装成「成功但没声音」）
     */
    fun write(
        wav: ByteArray,
        text: String,
        rate: Float,
        pitch: Float,
        pauseMs: Int,
        sink: TtsSink,
    ): Boolean {
        if (wav.isEmpty()) throw SynthesisException.UnknownError(SynthesisText.emptyAudio)

        val pcm = WavDecoder.decodePcm16(wav)
        if (pcm.isEmpty()) throw SynthesisException.UnknownError(SynthesisText.wavParseFailed)
        val sampleRate = WavDecoder.getSampleRate(wav).takeIf { it > 0 } ?: AudioConverter.SAMPLE_RATE
        val mono = mixToMono(pcm, WavDecoder.getChannels(wav))

        val adjusted = if (rate != 1.0f || pitch != 1.0f) {
            val processed = rateProcessor.process(mono, sampleRate, rate, pitch)
            // Sonic 异常返回空数组时退回原速原调，保证有声音出
            if (processed.isEmpty()) mono else processed
        } else {
            mono
        }

        if (!sink.start(sampleRate, channelCount = 1)) return false
        // 逐字区间只映射语音部分；段落间隔静音不参与字符映射
        if (!writeChunks(adjusted, text, sink)) return false
        if (pauseMs > 0) {
            val pause = silencePcm(pauseMs, sampleRate)
            if (!writeChunks(pause, null, sink)) return false
        }
        return sink.complete()
    }

    /** 空文本兜底：写短静音（不做变速处理，对齐 HTTP 兜底静音语义） */
    fun writeSilence(durationMs: Int, sink: TtsSink): Boolean {
        if (!sink.start(AudioConverter.SAMPLE_RATE, channelCount = 1)) return false
        if (!writeChunks(silencePcm(durationMs, AudioConverter.SAMPLE_RATE), null, sink)) return false
        return sink.complete()
    }

    /**
     * 分片写入（每片 ≤ 端口上限且偶数字节对齐，逐片检查返回值）。
     *
     * [text] 非 null 时发射逐字区间：[markerInFrames] 是本片起始帧（绝对帧位置），
     * 区间字符下标指向原文（见类注释）。[text] 为 null 表示纯静音，不发区间。
     */
    private fun writeChunks(pcm: ByteArray, text: String?, sink: TtsSink): Boolean {
        val maxBuffer = sink.maxBufferSize().coerceAtLeast(2)
        val totalFrames = pcm.size / 2
        val spoken = text?.let { TextPreprocessor.spokeableTextWithOrigins(it) }
        val spokenLength = spoken?.origins?.size ?: 0
        var offset = 0
        var framePos = 0
        while (offset < pcm.size) {
            var length = min(maxBuffer, pcm.size - offset)
            length -= length % 2 // PCM16 偶数字节对齐
            if (length < 2) break

            if (spoken != null && spokenLength > 0 && totalFrames > 0) {
                val chunkEndFrame = framePos + length / 2
                val spokenStart = (framePos.toLong() * spokenLength / totalFrames).toInt()
                    .coerceIn(0, spokenLength - 1)
                val spokenEnd = (chunkEndFrame.toLong() * spokenLength / totalFrames).toInt()
                    .coerceIn(0, spokenLength)
                if (spokenEnd > spokenStart) {
                    val charStart = spoken.origins[spokenStart]
                    val charEnd = if (spokenEnd >= spokenLength) {
                        spoken.sourceLength
                    } else {
                        spoken.origins[spokenEnd]
                    }
                    if (charEnd > charStart) sink.rangeStart(framePos, charStart, charEnd)
                }
            }

            if (!sink.write(pcm, offset, length)) {
                LogManager.d(
                    TAG,
                    "PCM 写入中止: offset=" + offset + ", isStarted=" + sink.isStarted,
                )
                return false
            }
            framePos += length / 2
            offset += length
        }
        return true
    }

    /** 生成指定毫秒数的 PCM16 静音（每毫秒字节数 = 采样率 × 2 / 1000） */
    private fun silencePcm(durationMs: Int, sampleRate: Int): ByteArray =
        ByteArray(durationMs * sampleRate * 2 / 1000)

    /**
     * 声道统一：单声道原样返回；立体声按左右平均下混；多声道只取第一声道。
     *
     * MiMo 全链路返回单声道，这里是防御——历史实现直接假设单声道，
     * 一旦服务端改成立体声就会把帧率当两倍、语速整体变快。
     */
    private fun mixToMono(pcm: ByteArray, channels: Int): ByteArray {
        if (channels <= 1 || pcm.size < 4) return pcm
        val frames = pcm.size / (2 * channels)
        if (frames == 0) return pcm
        val mono = ByteArray(frames * 2)
        for (frame in 0 until frames) {
            var sum = 0
            for (channel in 0 until channels) {
                val index = (frame * channels + channel) * 2
                sum += (pcm[index].toInt() and 0xFF) or (pcm[index + 1].toInt() shl 8)
            }
            val mixed = if (channels == 2) sum / 2 else sum / channels
            val sample = mixed.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            mono[frame * 2] = (sample and 0xFF).toByte()
            mono[frame * 2 + 1] = ((sample shr 8) and 0xFF).toByte()
        }
        return mono
    }
}
