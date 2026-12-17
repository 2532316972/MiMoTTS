package com.mimotts.audio

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioSpeedProcessorTest {

    private var capturedPcm: ByteArray = ByteArray(0)
    private val fakeEncoder: (ByteArray) -> ByteArray? = { pcm ->
        capturedPcm = pcm
        pcm.copyOf()
    }
    private val pipeline = AudioPipeline(mp3Encoder = fakeEncoder)

    private fun generateOneSecondPcm16(): ByteArray {
        return ByteArray(24000 * 2)
    }

    @Test
    fun `processPcm16 passes pcm through sonic and encoder`() {
        val input = generateOneSecondPcm16()
        val output = pipeline.processPcm16(input, speed = 10)

        assertNotNull(output)
        assertTrue("encoder should receive non-empty pcm", capturedPcm.isNotEmpty())
        assertApproximate(input.size, output!!.size, tolerance = input.size / 20)
    }

    @Test
    fun `speed 5 produces longer audio`() {
        val input = generateOneSecondPcm16()
        val output = pipeline.processPcm16(input, speed = 5)

        assertNotNull(output)
        assertTrue("slowed audio should be longer", output!!.size > input.size)
    }

    @Test
    fun `speed 50 produces shorter audio`() {
        val input = generateOneSecondPcm16()
        val output = pipeline.processPcm16(input, speed = 50)

        assertNotNull(output)
        assertTrue("sped-up audio should be shorter", output!!.size < input.size)
    }

    @Test
    fun `encoder failure returns null`() {
        val failingPipeline = AudioPipeline(mp3Encoder = { null })
        val input = generateOneSecondPcm16()

        val output = failingPipeline.processPcm16(input, speed = 10)
        assertNull(output)
    }

    private fun assertApproximate(expected: Int, actual: Int, tolerance: Int) {
        assertTrue(
            "expected ~$expected but was $actual (tolerance $tolerance)",
            kotlin.math.abs(expected - actual) <= tolerance
        )
    }
}
