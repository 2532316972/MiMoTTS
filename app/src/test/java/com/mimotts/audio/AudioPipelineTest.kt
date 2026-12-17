package com.mimotts.audio

import com.mimotts.core.SynthesisException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class AudioPipelineTest {

    /**
     * 生成 24kHz 单声道 PCM16 的合法 WAV 字节流。
     */
    private fun buildWav(pcmData: ByteArray): ByteArray {
        val sampleRate = 24000
        val channels: Short = 1
        val bitsPerSample: Short = 16
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = (channels * bitsPerSample / 8).toShort()
        val fmtChunkSize = 16
        val totalDataSize = 4 + 8 + fmtChunkSize + 8 + pcmData.size

        val buffer = java.nio.ByteBuffer.allocate(8 + totalDataSize)
        buffer.order(java.nio.ByteOrder.LITTLE_ENDIAN)

        buffer.put("RIFF".toByteArray())
        buffer.putInt(totalDataSize)
        buffer.put("WAVE".toByteArray())

        buffer.put("fmt ".toByteArray())
        buffer.putInt(fmtChunkSize)
        buffer.putShort(1) // audio format = PCM
        buffer.putShort(channels)
        buffer.putInt(sampleRate)
        buffer.putInt(byteRate)
        buffer.putShort(blockAlign)
        buffer.putShort(bitsPerSample)

        buffer.put("data".toByteArray())
        buffer.putInt(pcmData.size)
        buffer.put(pcmData)

        return buffer.array()
    }

    @Test
    fun `process decodes wav changes speed and encodes`() {
        var capturedRate = -1f
        val pipeline = AudioPipeline(
            pcmSpeedConverter = PcmSpeedConverter { pcm, _, _, rate ->
                capturedRate = rate
                pcm
            },
            mp3Encoder = { pcm ->
                pcm.copyOf().also { it[0] = (it[0] + 40).toByte() }
            }
        )
        val wav = buildWav(byteArrayOf(7, 8, 9))

        val result = pipeline.process(wavBytes = wav, speed = 15)

        // 变速（speed=15 → 1.125x）后编码，编码器收到变速结果并打标记
        assertArrayEquals(byteArrayOf(47, 8, 9), result)
        assertEquals(1.125f, capturedRate, 1e-4f)
    }

    @Test
    fun `speed 10 fast path bypasses sonic and encodes directly`() {
        val pipeline = AudioPipeline(
            pcmSpeedConverter = PcmSpeedConverter { _, _, _, _ ->
                throw AssertionError("speed==10 不应触发 Sonic 变速")
            },
            mp3Encoder = { pcm -> pcm.copyOf() }
        )
        val pcm = byteArrayOf(1, 2, 3)
        val wav = buildWav(pcm)

        val result = pipeline.process(wavBytes = wav, speed = 10)

        // 编码器直接收到原始 PCM，未经过变速
        assertArrayEquals(pcm, result)
    }

    @Test
    fun `empty wav throws wav parse failure`() {
        val pipeline = AudioPipeline(mp3Encoder = { it })

        val exception = assertThrows(SynthesisException.UnknownError::class.java) {
            pipeline.process(wavBytes = ByteArray(0), speed = 10)
        }

        assertEquals("WAV 解析失败", exception.message)
    }

    @Test
    fun `encoder failure returns null`() {
        val pipeline = AudioPipeline(mp3Encoder = { null })
        val wav = buildWav(byteArrayOf(1, 2, 3))

        // 快路径（speed==10）与 Sonic 路径（speed!=10）编码失败均返回 null
        assertNull(pipeline.process(wavBytes = wav, speed = 10))
        assertNull(pipeline.process(wavBytes = wav, speed = 15))
    }

    @Test
    fun `speed sample rate and channels passed through to speed conversion`() {
        data class Capture(val rate: Float, val sampleRate: Int, val channels: Int)
        val captures = mutableListOf<Capture>()
        val pipeline = AudioPipeline(
            pcmSpeedConverter = PcmSpeedConverter { _, sampleRate, channels, rate ->
                captures.add(Capture(rate, sampleRate, channels))
                ByteArray(2)
            },
            mp3Encoder = { ByteArray(2) }
        )
        val wav = buildWav(byteArrayOf(1, 2, 3))

        pipeline.process(wavBytes = wav, speed = 5)
        pipeline.process(wavBytes = wav, speed = 15)

        // speed=5 → 0.85x，speed=15 → 1.125x；采样率/声道数按全链路 24kHz 单声道透传
        assertEquals(2, captures.size)
        assertEquals(0.85f, captures[0].rate, 1e-4f)
        assertEquals(1.125f, captures[1].rate, 1e-4f)
        assertEquals(24000, captures[0].sampleRate)
        assertEquals(1, captures[0].channels)
    }
}