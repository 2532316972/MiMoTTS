package com.mimotts.tts

import com.mimotts.core.InMemoryTtsRequestConfig
import com.mimotts.core.ParagraphSynthesizer
import com.mimotts.core.SynthesisException
import com.mimotts.core.TtsRequestConfig
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [SystemTtsEngine] 的失败语义与输出装配测试。
 *
 * 只覆盖引擎自己决定的部分：空文本静音、失败→错误码映射、成功回调时机、
 * 语速/音调钳位、默认音色解析链。协议顺序（start→error→done）由
 * [TtsSinkTest] 覆盖，分片/区间由 [WavPcmWriterTest] 覆盖。
 */
class SystemTtsEngineTest {

    private class RecordingPort(private val bufferSize: Int = 8192) : TtsAudioPort {
        val events = mutableListOf<String>()
        var writtenBytes = 0

        override fun maxBufferSize(): Int = bufferSize
        override fun start(sampleRate: Int, channelCount: Int): Boolean {
            events += "start:$sampleRate:$channelCount"
            return true
        }

        override fun audioAvailable(buffer: ByteArray, offset: Int, length: Int): Int {
            events += "write:$length"
            writtenBytes += length
            return TtsSink.SUCCESS
        }

        override fun rangeStart(markerInFrames: Int, start: Int, end: Int) {
            events += "range:$markerInFrames:$start:$end"
        }

        override fun done() { events += "done" }
        override fun error(code: Int) { events += "error:$code" }
    }

    private val synthesizer: ParagraphSynthesizer = mockk()
    private var errorCallbacks = 0
    private var successCallbacks = 0

    private val catalog = TtsVoiceCatalog(
        presets = listOf(
            TtsVoiceCatalog.PresetVoice("冰糖", "冰糖", "zh-CN"),
            TtsVoiceCatalog.PresetVoice("Chloe", "Chloe", "en-US"),
        ),
        clonesProvider = { emptyList() },
    )

    private fun engine(
        config: TtsRequestConfig = InMemoryTtsRequestConfig(),
        writer: WavPcmWriter = WavPcmWriter { pcm, _, _, _ -> pcm },
        voiceCatalog: TtsVoiceCatalog = catalog,
    ) = SystemTtsEngine(
        config = config,
        paragraphSynthesizer = synthesizer,
        voiceCatalog = voiceCatalog,
        pcmWriter = writer,
        onSynthesisError = { errorCallbacks++ },
        onRequestSucceeded = { successCallbacks++ },
    )

    /** 24kHz 单声道 16bit WAV：samples 个采样点 */
    private fun wav(samples: Int): ByteArray {
        val data = ByteArray(samples * 2)
        val out = ByteArray(44 + data.size)
        fun putInt(offset: Int, v: Int) {
            out[offset] = (v and 0xFF).toByte()
            out[offset + 1] = (v shr 8 and 0xFF).toByte()
            out[offset + 2] = (v shr 16 and 0xFF).toByte()
            out[offset + 3] = (v shr 24 and 0xFF).toByte()
        }
        fun putShort(offset: Int, v: Int) {
            out[offset] = (v and 0xFF).toByte()
            out[offset + 1] = (v shr 8 and 0xFF).toByte()
        }
        out[0] = 'R'.code.toByte(); out[1] = 'I'.code.toByte()
        out[2] = 'F'.code.toByte(); out[3] = 'F'.code.toByte()
        putInt(4, 36 + data.size)
        out[8] = 'W'.code.toByte(); out[9] = 'A'.code.toByte()
        out[10] = 'V'.code.toByte(); out[11] = 'E'.code.toByte()
        out[12] = 'f'.code.toByte(); out[13] = 'm'.code.toByte()
        out[14] = 't'.code.toByte(); out[15] = ' '.code.toByte()
        putInt(16, 16)
        putShort(20, 1)          // PCM
        putShort(22, 1)          // mono
        putInt(24, 24000)        // sample rate
        putInt(28, 48000)        // byte rate
        putShort(32, 2)          // block align
        putShort(34, 16)         // bits per sample
        out[36] = 'd'.code.toByte(); out[37] = 'a'.code.toByte()
        out[38] = 't'.code.toByte(); out[39] = 'a'.code.toByte()
        putInt(40, data.size)
        data.copyInto(out, 44)
        return out
    }

    private fun successOutcome(samples: Int = 240, pauseMs: Int = 300) =
        ParagraphSynthesizer.Outcome.Wav(
            wav = wav(samples),
            voice = "冰糖",
            snapshot = TtsRequestConfig.Snapshot(paragraphPauseDuration = pauseMs),
        )

    @Test
    fun `空文本返回短静音且不触发合成`() = runBlocking {
        val port = RecordingPort()
        engine().synthesize("   ", "冰糖", 100, 100, TtsSink(port))

        coVerify(exactly = 0) { synthesizer.synthesize(any(), any(), any(), any(), any()) }
        assertEquals(listOf("start:24000:1"), port.events.take(1))
        assertEquals(24000, port.writtenBytes) // 500ms × 24kHz × 2 字节
        assertEquals("done", port.events.last())
        assertEquals(0, errorCallbacks)
        assertEquals(0, successCallbacks)
    }

    @Test
    fun `策略拒绝回 INVALID_REQUEST 且不触发成功回调`() = runBlocking {
        coEvery { synthesizer.synthesize(any(), any(), any(), any(), any()) } returns
            ParagraphSynthesizer.Outcome.Rejected("唱歌标签")
        val port = RecordingPort()
        engine().synthesize("(唱歌)你好", "冰糖", 100, 100, TtsSink(port))

        assertEquals(listOf("start:24000:1", "error:-8", "done"), port.events)
        assertEquals(0, successCallbacks)
        assertEquals(0, errorCallbacks) // Rejected 不是异常，不触发 Key 提示
    }

    @Test
    fun `API Key 失效回 INVALID_REQUEST 并通知`() = runBlocking {
        coEvery { synthesizer.synthesize(any(), any(), any(), any(), any()) } throws
            SynthesisException.ApiKeyInvalid()
        val port = RecordingPort()
        engine().synthesize("你好", "冰糖", 100, 100, TtsSink(port))

        assertEquals(listOf("start:24000:1", "error:-8", "done"), port.events)
        assertEquals(1, errorCallbacks)
        assertEquals(0, successCallbacks)
    }

    @Test
    fun `其他合成异常回 NETWORK`() = runBlocking {
        coEvery { synthesizer.synthesize(any(), any(), any(), any(), any()) } throws
            SynthesisException.NetworkError(null)
        val port = RecordingPort()
        engine().synthesize("你好", "冰糖", 100, 100, TtsSink(port))

        assertEquals(listOf("start:24000:1", "error:-6", "done"), port.events)
        assertEquals(1, errorCallbacks)
    }

    @Test
    fun `成功时写满音频并回调成功`() = runBlocking {
        coEvery { synthesizer.synthesize(any(), any(), any(), any(), any()) } returns successOutcome()
        val port = RecordingPort()
        engine().synthesize("你好", "冰糖", 100, 100, TtsSink(port))

        // 480 字节语音 + 300ms 段落静音（14400 字节）
        assertEquals(480 + 14400, port.writtenBytes)
        assertTrue(port.events.contains("range:0:0:2"))
        assertEquals("done", port.events.last())
        assertEquals(1, successCallbacks)
        assertFalse(port.events.any { it.startsWith("error:") })
    }

    @Test
    fun `默认音色链跟随应用内选中音色`() = runBlocking {
        coEvery { synthesizer.synthesize(any(), any(), any(), any(), any()) } returns successOutcome()
        val config = InMemoryTtsRequestConfig(TtsRequestConfig.Snapshot(voice = "Chloe"))
        engine(config).synthesize("hello", "", 100, 100, TtsSink(RecordingPort()))

        coVerify { synthesizer.synthesize(any(), "Chloe", any(), any(), any()) }
    }

    @Test
    fun `客户端 setVoice 的克隆音色优先于应用内选中音色`() = runBlocking {
        coEvery { synthesizer.synthesize(any(), any(), any(), any(), any()) } returns successOutcome()
        val config = InMemoryTtsRequestConfig(TtsRequestConfig.Snapshot(voice = "冰糖"))
        val withClone = TtsVoiceCatalog(
            presets = listOf(TtsVoiceCatalog.PresetVoice("冰糖", "冰糖", "zh-CN")),
            clonesProvider = { listOf("clone1" to "小芳") },
        )
        // 克隆音色的 Voice name 是「显示名·id前8位」
        engine(config, voiceCatalog = withClone)
            .synthesize("你好", "小芳·clone1", 100, 100, TtsSink(RecordingPort()))

        coVerify { synthesizer.synthesize(any(), "clone1", any(), any(), any()) }
    }

    @Test
    fun `语速音调钳位到半倍到两倍`() {
        assertEquals(0.5f, SystemTtsEngine.percentToFactor(0))
        assertEquals(0.5f, SystemTtsEngine.percentToFactor(50))
        assertEquals(1.0f, SystemTtsEngine.percentToFactor(100))
        assertEquals(1.5f, SystemTtsEngine.percentToFactor(150))
        assertEquals(2.0f, SystemTtsEngine.percentToFactor(500))
        assertEquals(2.0f, SystemTtsEngine.percentToFactor(1000))
    }
}
