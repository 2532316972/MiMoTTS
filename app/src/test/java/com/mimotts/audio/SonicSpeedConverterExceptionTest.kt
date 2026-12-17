package com.mimotts.audio

import com.mimotts.core.LogManager
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 验证 [SonicSpeedConverter.changeSpeed] 的异常保护：
 * - 正常输入返回变速后音频
 * - 空数组不抛异常
 * - 当 PcmSpeedConverter 实现抛出异常时，AudioPipeline 应通过 LogManager 记录
 */
class SonicSpeedConverterExceptionTest {

    @Before
    fun setUp() {
        LogManager.setDebugMode(true)
    }

    @After
    fun tearDown() {
        LogManager.setDebugMode(false)
        LogManager.clear()
    }

    @Test
    fun `正常输入 - 返回变速后音频`() {
        val converter = SonicSpeedConverter()
        val input = ByteArray(24000 * 2)

        val output = converter.changeSpeed(input, sampleRate = 24000, channels = 1, speed = 1.0f)

        assertTrue("正常输入应返回非空数组", output.isNotEmpty())
    }

    @Test
    fun `空数组输入 - 不抛异常`() {
        val converter = SonicSpeedConverter()

        val output = converter.changeSpeed(ByteArray(0), sampleRate = 24000, channels = 1, speed = 1.0f)

        assertTrue("空数组输入不应崩溃", true)
    }

    @Test
    fun `变速器抛异常时AudioPipeline应记录日志并返回null`() {
        val explodingConverter = PcmSpeedConverter { _, _, _, _ ->
            throw RuntimeException("Sonic 内部崩溃模拟")
        }
        val pipeline = AudioPipeline(
            wavDecoder = { it },
            pcmSpeedConverter = explodingConverter,
            mp3Encoder = { it },
        )

        val wav = buildMinimalWav(ByteArray(4))

        val result = pipeline.process(wavBytes = wav, speed = 15)

        // 变速异常被 SonicSpeedConverter 捕获后返回空数组，AudioPipeline 检测到空后返回 null
        assertTrue("变速异常时应返回 null", result == null)

        val logs = LogManager.logs.value
        val errorLog = logs.find {
            it.level == "E" && it.message.contains("变速")
        }
        assertTrue(
            "变速异常应通过 LogManager 记录。实际日志: ${logs.map { "${it.level}/${it.tag}: ${it.message.take(80)}" }}",
            errorLog != null
        )
    }

    private fun buildMinimalWav(pcmData: ByteArray): ByteArray {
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
        buffer.putShort(1)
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
}
