package com.mimotts.audio

/**
 * PCM16 音频变速接口。
 */
fun interface PcmSpeedConverter {

    /**
     * 对 [pcm16] 数据按 [speed] 倍率变速。
     *
     * @param pcm16      PCM16LE 字节数组
     * @param sampleRate 采样率
     * @param channels   声道数
     * @param speed      变速倍率
     * @return 变速后的 PCM16LE 字节数组
     */
    fun changeSpeed(pcm16: ByteArray, sampleRate: Int, channels: Int, speed: Float): ByteArray
}
