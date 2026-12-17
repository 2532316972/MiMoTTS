package com.mimotts.tts

import android.speech.tts.TextToSpeech
import com.mimotts.core.SynthesisException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * [WavPcmWriter] 分帧/分片/逐字区间/静音拼接测试。
 *
 * 这些行为以前只能上真机（Legado 朗读 + 翻页同步）才能发现，现在全部 JVM 可测：
 * 分片越界会被框架判错、区间错位会让客户端翻错页、静音被算进字符映射会让进度条
 * 在段尾停住不走。
 */
class WavPcmWriterTest {

    private class RecordingPort(
        private val maxBuffer: Int = 8192,
        private val startResult: Boolean = true,
        private val writeResult: Int = TtsSink.SUCCESS,
    ) : TtsAudioPort {
        val events = mutableListOf<String>()
        val writeLengths = mutableListOf<Int>()
        val ranges = mutableListOf<Triple<Int, Int, Int>>()
        var startedSampleRate = 0
        var startedChannels = 0
        var writtenBytes = 0

        override fun maxBufferSize(): Int = maxBuffer

        override fun start(sampleRate: Int, channelCount: Int): Boolean {
            startedSampleRate = sampleRate
            startedChannels = channelCount
            events.add("start")
            return startResult
        }

        override fun audioAvailable(buffer: ByteArray, offset: Int, length: Int): Int {
            events.add("write")
            writeLengths.add(length)
            writtenBytes += length
            return writeResult
        }

        override fun rangeStart(markerInFrames: Int, start: Int, end: Int) {
            ranges.add(Triple(markerInFrames, start, end))
        }

        override fun done() {
            events.add("done")
        }

        override fun error(code: Int) {
            events.add("error:" + code)
        }
    }

    /** 恒等处理器：不改变 PCM，便于断言字节数 */
    private val identity = PcmRateProcessor { pcm, _, _, _ -> pcm }

    /** 生成标准 44 字节头的 WAV（PCM16LE） */
    private fun wav(pcm: ByteArray, sampleRate: Int = 24000, channels: Int = 1): ByteArray {
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(36 + pcm.size)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16)
        header.putShort(1)
        header.putShort(channels.toShort())
        header.putInt(sampleRate)
        header.putInt(sampleRate * channels * 2)
        header.putShort((channels * 2).toShort())
        header.putShort(16)
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(pcm.size)
        val out = ByteArrayOutputStream()
        out.write(header.array())
        out.write(pcm)
        return out.toByteArray()
    }

    @Test
    fun `分片不超过端口上限且偶数字节对齐`() {
        val port = RecordingPort(maxBuffer = 1000)
        val sink = TtsSink(port)

        assertTrue(WavPcmWriter(identity).write(wav(ByteArray(4000)), "你好", 1f, 1f, 0, sink))

        assertEquals(4000, port.writtenBytes)
        assertTrue("所有分片不超过上限", port.writeLengths.all { it <= 1000 })
        assertTrue("所有分片偶数字节", port.writeLengths.all { it % 2 == 0 })
        assertEquals(listOf("start", "done"), listOf(port.events.first(), port.events.last()))
    }

    @Test
    fun `采样率取自 WAV 且输出单声道`() {
        val port = RecordingPort()
        WavPcmWriter(identity).write(wav(ByteArray(200), sampleRate = 16000), "你好", 1f, 1f, 0, TtsSink(port))

        assertEquals(16000, port.startedSampleRate)
        assertEquals(1, port.startedChannels)
    }

    @Test
    fun `逐字区间跳过被清洗掉的标记`() {
        val port = RecordingPort()
        val text = "<p>你好</p>" // 清洗后只剩「你好」，原文下标 3、4

        WavPcmWriter(identity).write(wav(ByteArray(200)), text, 1f, 1f, 0, TtsSink(port))

        assertTrue("应发出区间", port.ranges.isNotEmpty())
        assertTrue("区间下界落在标记之后", port.ranges.all { it.second >= 3 })
        assertTrue("区间上界不超过原文长度", port.ranges.all { it.third <= text.length })
        assertEquals("首个区间从正文首字开始", 3, port.ranges.first().second)
    }

    @Test
    fun `段落间隔静音不参与字符映射`() {
        val port = RecordingPort()
        val text = "你好"

        WavPcmWriter(identity).write(wav(ByteArray(200)), text, 1f, 1f, 300, TtsSink(port))

        // 200 字节语音分 1 片；300ms 静音 = 300 * 24000 * 2 / 1000 = 14400 字节
        assertEquals(200 + 14400, port.writtenBytes)
        assertEquals("静音段不发区间", 1, port.ranges.size)
        assertTrue("区间只覆盖语音部分", port.ranges.all { it.second in 0 until text.length })
    }

    @Test
    fun `空音频与非法 WAV 抛合成异常`() {
        val port = RecordingPort()
        val writer = WavPcmWriter(identity)

        assertTrue(throwsUnknown { writer.write(ByteArray(0), "你好", 1f, 1f, 0, TtsSink(port)) })
        assertTrue(throwsUnknown { writer.write("not a wav".toByteArray(), "你好", 1f, 1f, 0, TtsSink(port)) })
        assertEquals("失败不应已 start", emptyList<String>(), port.events)
    }

    @Test
    fun `客户端中止时返回 false 且不 done`() {
        val port = RecordingPort(writeResult = TextToSpeech.ERROR)
        val sink = TtsSink(port)

        assertFalse(WavPcmWriter(identity).write(wav(ByteArray(200)), "你好", 1f, 1f, 0, sink))
        assertEquals(listOf("start", "write"), port.events)
    }

    @Test
    fun `立体声下混为单声道`() {
        val port = RecordingPort()
        // 100 帧 × 2 声道 × 2 字节 = 400 字节 → 下混后 200 字节
        WavPcmWriter(identity).write(wav(ByteArray(400), channels = 2), "你好", 1f, 1f, 0, TtsSink(port))

        assertEquals(200, port.writtenBytes)
    }

    @Test
    fun `变速变调由处理器处理 返回空时回退原音`() {
        val port = RecordingPort()
        val emptyProcessor = PcmRateProcessor { _, _, _, _ -> ByteArray(0) }

        assertTrue(WavPcmWriter(emptyProcessor).write(wav(ByteArray(200)), "你好", 1.5f, 1.2f, 0, TtsSink(port)))
        assertEquals(200, port.writtenBytes)
    }

    @Test
    fun `空文本静音时长与采样率正确`() {
        val port = RecordingPort()

        assertTrue(WavPcmWriter(identity).writeSilence(500, TtsSink(port)))

        assertEquals(500 * 24000 * 2 / 1000, port.writtenBytes)
        assertEquals(24000, port.startedSampleRate)
        assertEquals(emptyList<Triple<Int, Int, Int>>(), port.ranges)
    }

    private fun throwsUnknown(block: () -> Unit): Boolean =
        try {
            block()
            false
        } catch (e: SynthesisException.UnknownError) {
            true
        }
}
