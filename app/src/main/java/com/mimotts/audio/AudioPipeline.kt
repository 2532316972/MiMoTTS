package com.mimotts.audio

import com.mimotts.core.AudioConverter
import com.mimotts.core.SynthesisException
import com.mimotts.text.SynthesisText

/**
 * 音频合成管线（深模块）：WAV → PCM16 → 可选 Sonic 变速 → MP3。
 *
 * - speed 为 [normalSpeed]（默认 10，即 1.0x）时走快路径：直接 PCM16 → MP3，跳过 Sonic 变速；
 * - 其余 speed 直接调用 [pcmSpeedConverter] 进行 Sonic 变速后再编码；
 * - 采样率统一引用 [AudioConverter.SAMPLE_RATE]（24 kHz，全链路唯一来源）。
 *
 * 依赖均通过构造参数注入（默认值为生产实现），便于单测替换 fake。
 */
class AudioPipeline(
    private val wavDecoder: (ByteArray) -> ByteArray = WavDecoder::decodePcm16,
    private val speedMapper: SpeedMapper = SpeedMapper(),
    private val pcmSpeedConverter: PcmSpeedConverter = SonicSpeedConverter(),
    private val mp3Encoder: (ByteArray) -> ByteArray? = defaultMp3Encoder,
    private val normalSpeed: Int = 10,
    private val sampleRate: Int = AudioConverter.SAMPLE_RATE,
    private val channels: Int = 1,
    private val logger: AudioLogger = AudioLogger.default()
) {

    /**
     * 完整管线入口：解码 WAV 为 PCM16，按 [speed] 变速（speed==[normalSpeed] 时跳过 Sonic），编码为 MP3。
     *
     * @param wavBytes 上游合成的 WAV 字节流
     * @param speed    阅读 APP 传入的 speakSpeed（10~50）
     * @return MP3 字节数组；编码失败返回 null（调用方据此抛出「MP3 编码失败」）
     * @throws SynthesisException.UnknownError WAV 解析失败（解码结果为空）时抛出
     */
    fun process(wavBytes: ByteArray, speed: Int): ByteArray? {
        val pcm16 = wavDecoder(wavBytes)
        if (pcm16.isEmpty()) {
            throw SynthesisException.UnknownError(SynthesisText.wavParseFailed)
        }
        return processPcm16(pcm16, speed)
    }

    /**
     * PCM16 直输入入口（跳过 WAV 解码），供外部直接委托。
     *
     * @param pcm16 PCM16LE 字节流
     * @param speed 阅读 APP 传入的 speakSpeed（10~50）
     * @return 变速后的 MP3 字节数组；输入为空或编码失败返回 null
     */
    fun processPcm16(pcm16: ByteArray, speed: Int): ByteArray? {
        if (pcm16.isEmpty()) return null
        return if (speed == normalSpeed) {
            mp3Encoder(pcm16)
        } else {
            val rate = speedMapper.map(speed)
            val changedPcm = try {
                pcmSpeedConverter.changeSpeed(pcm16, sampleRate, channels, rate)
            } catch (e: Exception) {
                logger.e("AudioPipeline", "变速处理异常: rate=$rate, inputSize=${pcm16.size}", e)
                ByteArray(0)
            }
            if (changedPcm.isEmpty()) {
                logger.e("AudioPipeline", "变速后 PCM 为空，跳过编码")
                null
            } else {
                mp3Encoder(changedPcm)
            }
        }
    }

    companion object {
        private val sharedAudioConverter = AudioConverter()
        private val defaultMp3Encoder: (ByteArray) -> ByteArray? =
            { pcm16 -> sharedAudioConverter.pcm16ToMp3(pcm16) }
    }
}