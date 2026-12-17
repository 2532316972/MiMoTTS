package com.mimotts.core

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

/**
 * 静音帧编码器：把一段静音 PCM 编码为单个 MP3 帧。
 *
 * 抽出来的目的是隔离 LAME 的 JNI 依赖，使降级路径可以在纯 JVM 单测中覆盖
 * （注入一个会抛错的假实现即可，无需 native 库）。
 */
fun interface SilentFrameEncoder {
    fun encode(pcm: ShortArray): ByteArray
}

/**
 * 生成可被 ExoPlayer 播放的静音 MP3。
 *
 * 生成策略：
 * - 无参重载（失败兜底）：返回固定 **2160 字节**的内置静音，与阅读 App 自带的
 *   `res/raw/silent_sound.mp3` 逐字节一致。2160 不是随意取值：阅读 App 的缓存清理
 *   `removeCacheFile` 会把 `length() == 2160` 的文件**无条件删除**，因此失败段落的
 *   静音缓存会在其服务下次正常销毁时被清掉并重新合成，而不是静音到缓存过期。
 *   该重载始终整体返回、从不与 TTS 音频拼接，所以它与 TTS 输出采样率不同无关紧要。
 * - 有参重载（段落间隔）：用 LAME 动态生成与 TTS 输出相同参数（24000Hz, 128kbps,
 *   单声道）的静音并按时长拼接，确保采样率一致，避免播放器在拼接点解码失败。
 */
class SilentAudioGenerator(
    private val frameEncoder: SilentFrameEncoder = LameSilentFrameEncoder
) {

    companion object {
        // 音频参数（与 AudioConverter 保持一致，确保采样率匹配）
        private const val SAMPLE_RATE = AudioConverter.SAMPLE_RATE  // 24000 Hz
        private const val CHANNEL_COUNT = 1
        private const val BIT_RATE = 128000  // 128 kbps
        private const val QUALITY = 5  // LAME 质量参数（0=最好，9=最快）

        // MP3 Layer III 帧大小（采样数）
        private const val FRAME_SIZE_SAMPLES = 1152

        /**
         * 兜底静音（Base64）：与阅读 App `res/raw/silent_sound.mp3` 逐字节一致的 2160 字节 MP3。
         *
         * 用常量而非 LAME 现编，是因为「恰好 2160 字节」是阅读 App 无条件清理静音缓存的
         * 识别标记，编码器输出的字节数无法精确控制。
         * 用 java.util.Base64 而非 android.util.Base64，是因为后者在 JVM 单测中是空实现，
         * 且 minSdk 26 起前者在全部支持机型上可用。
         */
        private const val FALLBACK_SILENT_MP3_BASE64 = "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"

        /** 计算单帧时长（毫秒）: (帧大小 / 采样率) * 1000 */
        private val FRAME_DURATION_MS: Double
            get() = FRAME_SIZE_SAMPLES.toDouble() / SAMPLE_RATE * 1000.0

        /** 默认编码器：LAME（JNI，native 库随 APK 打包） */
        private val LameSilentFrameEncoder = SilentFrameEncoder { pcm ->
            val lame = com.github.axet.lamejni.Lame()
            lame.open(CHANNEL_COUNT, SAMPLE_RATE, BIT_RATE / 1000, QUALITY)
            val outputStream = ByteArrayOutputStream()
            val encoded = lame.encode(pcm, 0, pcm.size)
            if (encoded != null && encoded.isNotEmpty()) {
                outputStream.write(encoded)
            }
            val flushed = lame.close()
            if (flushed != null && flushed.isNotEmpty()) {
                outputStream.write(flushed)
            }
            outputStream.toByteArray()
        }
    }

    /** 缓存单帧静音 MP3（不含 ID3v2 头），避免重复编码；仅供有参重载按时长拼接使用 */
    private val silentFrame: ByteArray by lazy {
        generateSilentFrame()
    }

    /** 兜底静音：内置常量解码一次后复用（2160 字节，与阅读 App 的静音样本一致） */
    private val silentMp3: ByteArray by lazy {
        Base64.getDecoder().decode(FALLBACK_SILENT_MP3_BASE64)
    }

    /**
     * 使用 LAME 编码器生成单帧静音 PCM 并编码为 MP3。
     * 生成的 MP3 帧参数与 TTS 输出完全一致（24000Hz, 128kbps）。
     */
    private fun generateSilentFrame(): ByteArray {
        // 生成 1152 个采样点的静音 PCM（全零）
        val silentPcm = ByteArray(FRAME_SIZE_SAMPLES * 2)  // 16-bit = 2 bytes per sample
        val pcmShorts = silentPcm.toShortArrayLE()

        return try {
            val result = frameEncoder.encode(pcmShorts)
            // 去除可能存在的 ID3v2 头（LAME 可能不添加，但以防万一）
            val frameStart = findMp3FrameStart(result)
            if (frameStart > 0) {
                result.copyOfRange(frameStart, result.size)
            } else {
                result
            }
        } catch (e: Exception) {
            LogManager.e("SilentAudioGenerator", "LAME 编码静音帧失败", e)
            // 兜底：返回一个最小的静音 MP3 帧（手动构建帧头）
            buildMinimalSilentFrame()
        } catch (e: Error) {
            // LAME 是 JNI 库，native 库缺失时抛 UnsatisfiedLinkError（Error 而非 Exception）。
            // 必须在此兜住：否则会穿透 TtsRequestHandler 与 TtsNanoHttpd 的 catch (Exception)，
            // 造成 HTTP 响应断连、朗读整体中断，违背「失败也要返回可播放静音」的设计。
            LogManager.e("SilentAudioGenerator", "LAME 初始化错误", e)
            buildMinimalSilentFrame()
        }
    }

    /**
     * 查找 MP3 帧的起始位置（跳过 ID3v2 头）。
     */
    private fun findMp3FrameStart(data: ByteArray): Int {
        // 搜索 MP3 帧同步字（0xFF + 0xFB/0xFA/0xF3/0xF2）
        for (i in 0 until data.size - 1) {
            if (data[i].toInt() and 0xFF == 0xFF) {
                val nextByte = data[i + 1].toInt() and 0xFF
                if (nextByte and 0xE0 == 0xE0) {  // 同步字 + 版本位
                    return i
                }
            }
        }
        return 0
    }

    /**
     * 手动构建最小的静音 MP3 帧（LAME 不可用时的兜底方案）。
     *
     * 逐位说明（必须与项目 24000Hz 单声道链路一致）：
     * - 0xFF = 1111 1111   同步字高 8 位
     * - 0xF3 = 1111 0011   同步字低 3 位 + **MPEG-2(10)** + Layer III(01) + 无 CRC(1)
     *   24000Hz 在 MPEG-1 中无法表达（MPEG-1 只支持 32/44.1/48kHz），必须用 MPEG-2。
     * - 0x84 = 1000 0100   64kbps(索引 1000=8) + 24000Hz(索引 01) + padding(0) + private(0)
     * - 0xC4 = 1100 0100   单声道(11) + 模式扩展(00) + 版权(0) + 原版(1) + 强调(00)
     *
     * MPEG-2 Layer III 帧长 = floor(72 * 64000 / 24000) = 192 字节，每帧 576 采样 = 24ms。
     * 而 FRAME_DURATION_MS 对应 LAME 一次编码的 1152 采样 = 48ms，
     * 因此这里返回 2 帧（共 384 字节），降级帧时长才能与按时长拼接的公式对齐，
     * 否则段落停顿会整整减半。
     */
    private fun buildMinimalSilentFrame(): ByteArray {
        val frameHeader = byteArrayOf(
            0xFF.toByte(),  // 同步字高 8 位
            0xF3.toByte(),  // 同步字低 3 位 + MPEG-2 + Layer III + 无 CRC
            0x84.toByte(),  // 64kbps + 24000Hz + 无 padding + 无私有位
            0xC4.toByte()   // 单声道 + 模式扩展 + 非版权 + 原版 + 无强调
        )

        // 帧长 = floor(72 * 64000 / 24000) + padding = 192 字节；全零数据即静音
        val frame = frameHeader + ByteArray(192 - frameHeader.size)

        // MPEG-2 每帧仅 24ms，补齐 2 帧 = 48ms = FRAME_DURATION_MS
        return frame + frame
    }

    /**
     * 按时长拼接静音帧——拼接逻辑的**唯一实现**，供两个重载复用。
     *
     * 帧数公式只用向下取整（500ms→10 帧、1000ms→20 帧），
     * 保证字节数与时长严格线性，避免 2 倍时长不等于 2 倍帧数。
     * 修改帧头/帧长（见 [buildMinimalSilentFrame]）时必须回来核对本公式。
     */
    private fun concatSilentFrames(durationMs: Int): ByteArray {
        val framesNeeded = (durationMs / FRAME_DURATION_MS).toInt().coerceAtLeast(1)

        val output = ByteArrayOutputStream(silentFrame.size * framesNeeded)
        repeat(framesNeeded) {
            output.write(silentFrame)
        }
        return output.toByteArray()
    }

    /**
     * 生成固定长度的静音 MP3（用于失败兜底）。
     * 返回约 0.5s 静音，用于合成失败时的可播放响应。
     */
    fun generateSilentMp3(): ByteArray = silentMp3

    /**
     * 生成指定时长的静音 MP3（用于段落间隔）。
     *
     * @param durationMs 目标时长（毫秒），范围 0~3000；<= 0 返回空数组（0 时长 = 0 字节）
     * @return 包含指定时长静音的 MP3 字节数组（与 TTS 输出参数完全一致）
     */
    fun generateSilentMp3(durationMs: Int): ByteArray {
        // 0 时长不产生任何音频；调用方 TtsRequestHandler 已有 pauseMs > 0 守卫，行为不变
        if (durationMs <= 0) return ByteArray(0)

        return concatSilentFrames(durationMs)
    }

    /**
     * 将 ByteArray 按小端序转换为 ShortArray（与 AudioConverter 保持一致）。
     */
    private fun ByteArray.toShortArrayLE(): ShortArray {
        val shortArray = ShortArray(this.size / 2)
        val buffer = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
        for (i in shortArray.indices) {
            shortArray[i] = buffer.short
        }
        return shortArray
    }
}
