package com.mimotts.core

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import com.github.axet.lamejni.Lame
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AudioConverter {

    companion object {
        /** 音频全链路采样率唯一来源（24 kHz），变速/编码等各处均引用此常量 */
        const val SAMPLE_RATE = 24000
        private const val CHANNEL_COUNT = 1
        private const val BIT_RATE = 128000

        init {
            runCatching {
                System.loadLibrary("lame")
                System.loadLibrary("lamejni")
            }.onFailure {
                LogManager.w("AudioConverter", "显式加载 lame 库失败，将依赖 Lame 类自身初始化: ${it.message}")
            }
        }
    }

    /**
     * 将 PCM16LE 数据编码为 MP3。
     *
     * 优先使用 LAME（纯软件、兼容性最好）；
     * 若 LAME 初始化失败，则回退到系统 MediaCodec（部分设备可能不支持 MP3，会 fallback 到 AAC）。
     */
    fun pcm16ToMp3(pcmData: ByteArray): ByteArray? {
        // 1. 先尝试 LAME 编码 MP3
        val lameResult = encodeWithLame(pcmData)
        if (lameResult != null) return lameResult

        // 2. LAME 不可用时尝试系统 MP3 编码
        val mp3Result = encodeWithMediaCodec(pcmData, MediaFormat.MIMETYPE_AUDIO_MPEG)
        if (mp3Result != null) return mp3Result

        // 3. 最后尝试 AAC 编码（实际为设备兼容性兜底，返回的 MIME 需调用方自行处理）
        return encodeWithMediaCodec(pcmData, MediaFormat.MIMETYPE_AUDIO_AAC)
    }

    /**
     * 使用 axet LAME 将 PCM16LE 编码为 MP3。
     */
    private fun encodeWithLame(pcmData: ByteArray): ByteArray? {
        if (pcmData.isEmpty()) return null

        return try {
            val lame = Lame()
            lame.open(CHANNEL_COUNT, SAMPLE_RATE, BIT_RATE / 1000, 5)

            val pcmShorts = pcmData.toShortArrayLE()
            val outputStream = ByteArrayOutputStream()

            val encoded = lame.encode(pcmShorts, 0, pcmShorts.size)
            if (encoded != null && encoded.isNotEmpty()) {
                outputStream.write(encoded)
            }

            val flushed = lame.close()
            if (flushed != null && flushed.isNotEmpty()) {
                outputStream.write(flushed)
            }

            outputStream.toByteArray()
        } catch (e: Exception) {
            LogManager.e("AudioConverter", "LAME 编码失败", e)
            null
        } catch (e: Error) {
            LogManager.e("AudioConverter", "LAME 初始化错误", e)
            null
        }
    }

    /**
     * 将 PCM16LE 字节数组按小端序转换为 ShortArray。
     */
    private fun ByteArray.toShortArrayLE(): ShortArray {
        val shortArray = ShortArray(this.size / 2)
        val buffer = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
        for (i in shortArray.indices) {
            shortArray[i] = buffer.short
        }
        return shortArray
    }

    /**
     * 使用系统 MediaCodec 编码。
     */
    private fun encodeWithMediaCodec(pcmData: ByteArray, mimeType: String): ByteArray? {
        var opened: MediaCodec? = null
        var started = false
        return try {
            val format = MediaFormat.createAudioFormat(
                mimeType,
                SAMPLE_RATE,
                CHANNEL_COUNT
            ).apply {
                setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
                if (mimeType == MediaFormat.MIMETYPE_AUDIO_AAC) {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                }
            }

            val encoder = MediaCodec.createEncoderByType(mimeType)
            opened = encoder
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            started = true

            val outputStream = ByteArrayOutputStream()
            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var inputOffset = 0

            while (!outputDone) {
                if (!inputDone) {
                    val inputIndex = encoder.dequeueInputBuffer(10000)
                    if (inputIndex >= 0) {
                        val inputBuffer = encoder.getInputBuffer(inputIndex)!!
                        val remaining = pcmData.size - inputOffset
                        val sampleSize = minOf(remaining, inputBuffer.capacity())

                        if (sampleSize > 0) {
                            inputBuffer.put(pcmData, inputOffset, sampleSize)
                            encoder.queueInputBuffer(inputIndex, 0, sampleSize, 0, 0)
                            inputOffset += sampleSize
                        } else {
                            encoder.queueInputBuffer(inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        }
                    }
                }

                val outputIndex = encoder.dequeueOutputBuffer(bufferInfo, 10000)
                if (outputIndex >= 0) {
                    val outputBuffer = encoder.getOutputBuffer(outputIndex)!!
                    val data = ByteArray(bufferInfo.size)
                    outputBuffer.get(data)
                    outputStream.write(data)
                    encoder.releaseOutputBuffer(outputIndex, false)

                    if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        outputDone = true
                    }
                }
            }

            outputStream.toByteArray()
        } catch (e: Exception) {
            LogManager.e("AudioConverter", "MediaCodec $mimeType 编码失败", e)
            null
        } finally {
            // 编码器无论如何都必须释放：dequeueOutputBuffer/getInputBuffer 抛异常、或
            // encoder.stop() 自身抛（编码器已进 error 态）时，旧实现直接 return null，
            // release() 从未执行 → native 资源泄漏；累积到 codec 上限后所有合成编码都失败，
            // HTTP 侧就会大面积返回 2160 静音（被阅读 App 永久缓存）
            opened?.let { codec ->
                if (started) runCatching { codec.stop() }
                    .onFailure { LogManager.w("AudioConverter", "MediaCodec $mimeType stop 失败: ${it.message}") }
                runCatching { codec.release() }
                    .onFailure { LogManager.w("AudioConverter", "MediaCodec $mimeType release 失败: ${it.message}") }
            }
        }
    }
}
