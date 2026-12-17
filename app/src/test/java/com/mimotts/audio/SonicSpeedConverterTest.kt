package com.mimotts.audio

import org.junit.Assert.assertTrue
import org.junit.Test

class SonicSpeedConverterTest {

    private val converter = SonicSpeedConverter()

    /**
     * 生成 1 秒 24kHz 单声道 PCM16 静音（全 0）。
     */
    private fun generateOneSecondPcm16(): ByteArray {
        val sampleCount = 24000
        return ByteArray(sampleCount * 2) // 每个样本 2 字节
    }

    @Test
    fun `speed 1_0 keeps approximately same length`() {
        val input = generateOneSecondPcm16()
        val output = converter.changeSpeed(input, sampleRate = 24000, channels = 1, speed = 1.0f)

        assertApproximate(input.size, output.size, tolerance = input.size / 20)
    }

    @Test
    fun `speed 2_0 shortens audio to about half`() {
        val input = generateOneSecondPcm16()
        val output = converter.changeSpeed(input, sampleRate = 24000, channels = 1, speed = 2.0f)

        assertApproximate(input.size / 2, output.size, tolerance = input.size / 10)
    }

    @Test
    fun `speed 0_5 lengthens audio to about double`() {
        val input = generateOneSecondPcm16()
        val output = converter.changeSpeed(input, sampleRate = 24000, channels = 1, speed = 0.5f)

        assertApproximate(input.size * 2, output.size, tolerance = input.size / 10)
    }

    @Test
    fun `pitch 2_0 keeps approximately same length`() {
        // 变调不改时长：音高翻倍输出长度应与输入基本一致
        val input = generateOneSecondPcm16()
        val output = converter.changeSpeed(input, sampleRate = 24000, channels = 1, speed = 1.0f, pitch = 2.0f)

        assertApproximate(input.size, output.size, tolerance = input.size / 10)
    }

    @Test
    fun `speed and pitch combined apply multiplicatively on duration`() {
        // 变速决定时长、变调不影响时长：2x 速 + 0.5x 调 ≈ 一半长度
        val input = generateOneSecondPcm16()
        val output = converter.changeSpeed(input, sampleRate = 24000, channels = 1, speed = 2.0f, pitch = 0.5f)

        assertApproximate(input.size / 2, output.size, tolerance = input.size / 10)
    }

    @Test
    fun `empty input returns empty output`() {
        assertTrue(converter.changeSpeed(ByteArray(0), 24000, 1, 1.0f, 2.0f).isEmpty())
    }

    private fun assertApproximate(expected: Int, actual: Int, tolerance: Int) {
        assertTrue(
            "expected ~$expected but was $actual (tolerance $tolerance)",
            kotlin.math.abs(expected - actual) <= tolerance
        )
    }
}
