package com.mimotts.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class WavDecoderTest {

    @Test
    fun `parse standard mono pcm16 wav`() {
        val sampleRate = 24000
        val channels = 1
        val pcmData = byteArrayOf(0x01, 0x02, 0x03, 0x04)
        val wav = buildWav(sampleRate, channels.toShort(), 16, pcmData)

        val decoded = WavDecoder.decodePcm16(wav)

        assertArrayEquals(pcmData, decoded)
        assertEquals(sampleRate, WavDecoder.getSampleRate(wav))
        assertEquals(channels, WavDecoder.getChannels(wav))
    }

    @Test
    fun `parse stereo pcm16 wav`() {
        val sampleRate = 24000
        val channels: Short = 2
        val bitsPerSample: Short = 16
        val pcmData = ByteArray(8) { it.toByte() }
        val wav = buildWav(sampleRate, channels, bitsPerSample, pcmData)

        val decoded = WavDecoder.decodePcm16(wav)

        assertArrayEquals(pcmData, decoded)
        assertEquals(channels.toInt(), WavDecoder.getChannels(wav))
    }

    @Test
    fun `parse wav with extra chunks before data`() {
        val pcmData = byteArrayOf(0x0A, 0x0B)
        val wav = buildWavWithExtraChunk(pcmData)

        val decoded = WavDecoder.decodePcm16(wav)

        assertArrayEquals(pcmData, decoded)
    }

    @Test
    fun `畸形 fmt - 长度不足时返回 0 而不是越界抛异常`() {
        // fmt 只声明 2 字节（连声道数都放不下），旧实现按 size<2 通过后读 offset 4 的采样率 → 抛异常
        val wav = buildRaw(fmtChunkSize = 2, fmtPayload = shortArrayOf(1).toBytes(), dataSize = 0)

        assertEquals(0, WavDecoder.getSampleRate(wav))
        assertEquals(0, WavDecoder.getChannels(wav))
        assertArrayEquals(ByteArray(0), WavDecoder.decodePcm16(wav))
    }

    @Test
    fun `畸形 fmt - 只有 4 字节时声道可读但采样率返回 0`() {
        // 4 字节刚好装下 audioFormat + channels，采样率那 4 字节缺失
        val wav = buildRaw(fmtChunkSize = 4, fmtPayload = shortArrayOf(1, 2).toBytes(), dataSize = 0)

        assertEquals(0, WavDecoder.getSampleRate(wav))
        assertEquals(2, WavDecoder.getChannels(wav))
    }

    @Test
    fun `畸形 data - size 为负数时返回空数组而不是抛异常`() {
        val wav = buildRaw(fmtChunkSize = 16, fmtPayload = ByteArray(16), dataSize = -1)

        assertArrayEquals(ByteArray(0), WavDecoder.decodePcm16(wav))
    }

    @Test
    fun `畸形 data - size 超出文件长度时返回空数组`() {
        val wav = buildRaw(fmtChunkSize = 16, fmtPayload = ByteArray(16), dataSize = Int.MAX_VALUE)

        assertArrayEquals(ByteArray(0), WavDecoder.decodePcm16(wav))
    }

    private fun ShortArray.toBytes(): ByteArray {
        val buffer = java.nio.ByteBuffer.allocate(size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        forEach { buffer.putShort(it) }
        return buffer.array()
    }

    /** 构造只有 RIFF/WAVE + fmt + data 三个 chunk 的裸 WAV，用于畸形输入 */
    private fun buildRaw(fmtChunkSize: Int, fmtPayload: ByteArray, dataSize: Int): ByteArray {
        val buffer = java.nio.ByteBuffer.allocate(12 + 8 + fmtPayload.size + 8)
        buffer.order(java.nio.ByteOrder.LITTLE_ENDIAN)

        buffer.put("RIFF".toByteArray())
        buffer.putInt(4 + 8 + fmtPayload.size + 8)
        buffer.put("WAVE".toByteArray())

        buffer.put("fmt ".toByteArray())
        buffer.putInt(fmtChunkSize)
        buffer.put(fmtPayload)

        buffer.put("data".toByteArray())
        buffer.putInt(dataSize)

        return buffer.array()
    }

    private fun buildWav(
        sampleRate: Int,
        channels: Short,
        bitsPerSample: Short,
        pcmData: ByteArray
    ): ByteArray {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = (channels * bitsPerSample / 8).toShort()
        val dataChunkSize = pcmData.size
        val fmtChunkSize = 16
        val totalDataSize = 4 + 8 + fmtChunkSize + 8 + dataChunkSize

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
        buffer.putInt(dataChunkSize)
        buffer.put(pcmData)

        return buffer.array()
    }

    private fun buildWavWithExtraChunk(pcmData: ByteArray): ByteArray {
        val sampleRate = 24000
        val channels: Short = 1
        val bitsPerSample: Short = 16
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = (channels * bitsPerSample / 8).toShort()
        val extraChunk = byteArrayOf(0xFF.toByte(), 0xFE.toByte())
        val fmtChunkSize = 16
        val totalDataSize = 4 + 8 + fmtChunkSize + 8 + extraChunk.size + 8 + pcmData.size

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

        buffer.put("junk".toByteArray())
        buffer.putInt(extraChunk.size)
        buffer.put(extraChunk)

        buffer.put("data".toByteArray())
        buffer.putInt(pcmData.size)
        buffer.put(pcmData)

        return buffer.array()
    }
}
