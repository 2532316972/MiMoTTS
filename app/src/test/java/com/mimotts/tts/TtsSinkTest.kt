package com.mimotts.tts

import android.speech.tts.TextToSpeech
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [TtsSink] 协议顺序测试：AOSP 的 start / error / done 语义必须被严格表达，
 * 否则客户端（Legado 等）收不到 onError，utterance 悬挂直到被下一次 speak 冲掉。
 *
 * 这些用例挡住的正是历史上线过的 bug：先 error 再补 start。
 */
class TtsSinkTest {

    private class RecordingPort(
        private val startResult: Boolean = true,
        private val writeResult: Int = TtsSink.SUCCESS,
    ) : TtsAudioPort {
        val events = mutableListOf<String>()
        var startedSampleRate = 0
        var startedChannels = 0

        override fun maxBufferSize(): Int = 8192

        override fun start(sampleRate: Int, channelCount: Int): Boolean {
            startedSampleRate = sampleRate
            startedChannels = channelCount
            events.add("start")
            return startResult
        }

        override fun audioAvailable(buffer: ByteArray, offset: Int, length: Int): Int {
            events.add("write")
            return writeResult
        }

        override fun rangeStart(markerInFrames: Int, start: Int, end: Int) {
            events.add("range")
        }

        override fun done() {
            events.add("done")
        }

        override fun error(code: Int) {
            events.add("error:" + code)
        }
    }

    @Test
    fun `完整流程按 start write done 顺序`() {
        val port = RecordingPort()
        val sink = TtsSink(port)

        assertTrue(sink.start(24000, 1))
        assertTrue(sink.write(ByteArray(4), 0, 4))
        assertTrue(sink.complete())

        assertEquals(listOf("start", "write", "done"), port.events)
        assertTrue(sink.isStarted)
        assertTrue(sink.isFinished)
    }

    @Test
    fun `失败早于 start 时先补 start 再 error 再 done`() {
        val port = RecordingPort()

        TtsSink(port).fail(TtsFailure.NETWORK)

        assertEquals(listOf("start", "error:-6", "done"), port.events)
        assertEquals(TtsSink.FALLBACK_SAMPLE_RATE, port.startedSampleRate)
        assertEquals(TtsSink.FALLBACK_CHANNEL_COUNT, port.startedChannels)
    }

    @Test
    fun `start 之后失败同样派发错误码`() {
        val port = RecordingPort()
        val sink = TtsSink(port)

        sink.start(24000, 1)
        sink.write(ByteArray(4), 0, 4)
        sink.fail(TtsFailure.INVALID_REQUEST)

        assertEquals(listOf("start", "write", "error:-8", "done"), port.events)
    }

    @Test
    fun `重复失败只派发一次`() {
        val port = RecordingPort()
        val sink = TtsSink(port)

        sink.fail(TtsFailure.NETWORK)
        sink.fail(TtsFailure.NETWORK)

        assertEquals(1, port.events.count { it == "done" })
        assertEquals(1, port.events.count { it.startsWith("error:") })
    }

    @Test
    fun `收尾后成功与失败都是空操作`() {
        val port = RecordingPort()
        val sink = TtsSink(port)

        sink.start(24000, 1)
        sink.complete()
        sink.fail(TtsFailure.NETWORK)

        assertEquals(listOf("start", "done"), port.events)
    }

    @Test
    fun `start 被拒绝时失败不派发任何回调`() {
        val port = RecordingPort(startResult = false)

        TtsSink(port).fail(TtsFailure.INVALID_REQUEST)

        // 客户端已停止：框架自行收场，我们不能再 done（会重复结束）
        assertEquals(listOf("start"), port.events)
    }

    @Test
    fun `客户端中止写入后不再 done`() {
        val port = RecordingPort(writeResult = TextToSpeech.ERROR)
        val sink = TtsSink(port)

        sink.start(24000, 1)
        assertFalse(sink.write(ByteArray(4), 0, 4))

        assertTrue(sink.isFinished)
        assertFalse(sink.complete())
        assertEquals(listOf("start", "write"), port.events)
    }

    @Test
    fun `未 start 时写入与区间都被忽略`() {
        val port = RecordingPort()
        val sink = TtsSink(port)

        assertFalse(sink.write(ByteArray(4), 0, 4))
        sink.rangeStart(0, 0, 2)

        assertEquals(emptyList<String>(), port.events)
    }

    @Test
    fun `未 start 时 complete 返回 false`() {
        val port = RecordingPort()
        assertFalse(TtsSink(port).complete())
        assertEquals(emptyList<String>(), port.events)
    }

    @Test
    fun `重复 start 只生效一次`() {
        val port = RecordingPort()
        val sink = TtsSink(port)

        assertTrue(sink.start(24000, 1))
        assertFalse(sink.start(16000, 2))
        assertEquals(1, port.events.count { it == "start" })
    }

    @Test
    fun `错误码常量与 TextToSpeech 一致`() {
        // 本类不 import android，靠这两个断言防止有人改动数值
        assertEquals(TextToSpeech.ERROR_INVALID_REQUEST, TtsFailure.INVALID_REQUEST.frameworkCode)
        assertEquals(TextToSpeech.ERROR_NETWORK, TtsFailure.NETWORK.frameworkCode)
    }
}
