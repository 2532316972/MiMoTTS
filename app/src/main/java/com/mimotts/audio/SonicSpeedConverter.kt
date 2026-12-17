package com.mimotts.audio

import com.mimotts.audio.sonic.Sonic
import java.io.ByteArrayOutputStream

/**
 * 基于 Sonic 库对 PCM16 音频进行变速不变调处理（可选同时变调）。
 *
 * @param sampleRate 采样率，如 24000
 * @param channels   声道数，如 1
 */
class SonicSpeedConverter(
    private val logger: AudioLogger = AudioLogger.default()
) : PcmSpeedConverter {

    /**
     * 对 [pcm16] 数据按 [speed] 倍率变速（音高不变）。
     *
     * @param speed 倍率，1.0 为不变，>1 加速，<1 减速
     * @return 变速后的 PCM16 字节数组；异常时返回空数组
     */
    override fun changeSpeed(pcm16: ByteArray, sampleRate: Int, channels: Int, speed: Float): ByteArray {
        return changeSpeed(pcm16, sampleRate, channels, speed, pitch = 1.0f)
    }

    /**
     * 对 [pcm16] 数据一次 pass 同时变速与变调（系统 TTS 的语速/音调映射走这里）。
     *
     * @param speed 倍率，1.0 为不变，>1 加速，<1 减速
     * @param pitch 音高倍率，1.0 为不变，>1 升调，<1 降调
     * @return 处理后的 PCM16 字节数组；异常时返回空数组
     */
    fun changeSpeed(
        pcm16: ByteArray,
        sampleRate: Int,
        channels: Int,
        speed: Float,
        pitch: Float,
    ): ByteArray {
        if (pcm16.isEmpty()) return ByteArray(0)
        return try {
            val sonic = Sonic(sampleRate, channels)
            sonic.setSpeed(speed)
            if (pitch != 1.0f) sonic.setPitch(pitch)
            sonic.writeBytesToStream(pcm16, pcm16.size)
            sonic.flushStream()

            val output = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            do {
                val read = sonic.readBytesFromStream(buffer, buffer.size)
                if (read > 0) {
                    output.write(buffer, 0, read)
                }
            } while (read > 0)

            output.toByteArray()
        } catch (e: Exception) {
            logger.e("SonicSpeedConverter", "变速处理失败: sampleRate=$sampleRate, channels=$channels, speed=$speed, pitch=$pitch, inputSize=${pcm16.size}", e)
            ByteArray(0)
        }
    }
}
