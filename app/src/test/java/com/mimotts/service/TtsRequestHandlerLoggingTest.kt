package com.mimotts.service

import com.mimotts.audio.AudioPipeline
import com.mimotts.audio.PcmSpeedConverter
import com.mimotts.core.InMemoryPerVoiceStyleConfig
import com.mimotts.core.InMemoryTtsRequestConfig
import com.mimotts.core.LogManager
import com.mimotts.core.SynthesisException
import com.mimotts.core.TtsRequestConfig
import com.mimotts.core.TtsSynthesizer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 验证 [TtsRequestHandler] 在捕获 [SynthesisException] 时将 throwable 传给 [LogManager]，
 * 而非仅记录 message 导致堆栈丢失。
 */
class TtsRequestHandlerLoggingTest {

    @Before
    fun setUp() {
        LogManager.setDebugMode(true)
    }

    @After
    fun tearDown() {
        LogManager.setDebugMode(false)
        LogManager.clear()
    }

    private class FakeSynthesizer : TtsSynthesizer {
        var error: Exception? = null

        override suspend fun synthesize(
            text: String, voice: String, format: String,
            styleInstruction: String?, historyParagraphs: List<String>
        ): ByteArray {
            error?.let { throw it }
            return "wav".toByteArray()
        }

        override suspend fun synthesizeWithClone(
            text: String, cloneId: String,
            styleInstruction: String?, historyParagraphs: List<String>
        ): ByteArray {
            error?.let { throw it }
            return "wav-clone".toByteArray()
        }

        override suspend fun synthesizeWithVoiceDesign(
            text: String, voiceDescription: String, format: String
        ): ByteArray = "wav-vd".toByteArray()
    }

    private fun createHandler(synthesizer: TtsSynthesizer): TtsRequestHandler {
        val pipeline = AudioPipeline(
            wavDecoder = { it },
            mp3Encoder = { it },
        )
        return TtsRequestHandler(
            config = InMemoryTtsRequestConfig(TtsRequestConfig.Snapshot()),
            perVoiceStyle = InMemoryPerVoiceStyleConfig(),
            synthesizer = synthesizer,
            audioPipeline = pipeline,
            paragraphHistory = com.mimotts.core.ParagraphHistory(),
            isCloneVoice = { false },
            resolveVoiceDisplayName = { it },
            fallbackSilentMp3 = { byteArrayOf(0) },
            pauseSilentMp3 = { byteArrayOf(0) },
        )
    }

    @Test
    fun `SynthesisException - LogManager日志应包含throwable堆栈而非仅message`() {
        val fakeSynth = FakeSynthesizer()
        fakeSynth.error = SynthesisException.UnknownError("合成失败测试")
        val handler = createHandler(fakeSynth)

        runBlocking {
            handler.handle(
                TtsRequestHandler.TtsRequest(text = "测试", voice = "冰糖", speed = 10)
            )
        }

        val logs = LogManager.logs.value
        val errorLog = logs.find {
            it.tag == "TtsServer" && it.level == "E" && it.message.contains("请求异常")
        }
        assertTrue(
            "应找到 E 级别请求异常日志。实际日志: ${logs.map { "${it.level}/${it.tag}: ${it.message.take(80)}" }}",
            errorLog != null
        )
        // 堆栈信息应包含调用链中的类名（如 TtsRequestHandler、AudioPipeline 等）
        // 如果只记了 message 而没传 throwable，message 中不会有堆栈行
        assertTrue(
            "日志应包含 throwable 堆栈（至少有 at 关键字），但实际为: ${errorLog!!.message.take(300)}",
            errorLog.message.contains("at ")
        )
    }

    @Test
    fun `未知Exception - LogManager日志应包含throwable堆栈`() {
        val fakeSynth = FakeSynthesizer()
        fakeSynth.error = RuntimeException("未知运行时错误")
        val handler = createHandler(fakeSynth)

        runBlocking {
            handler.handle(
                TtsRequestHandler.TtsRequest(text = "测试", voice = "冰糖", speed = 10)
            )
        }

        val logs = LogManager.logs.value
        val errorLog = logs.find {
            it.tag == "TtsServer" && it.level == "E" && it.message.contains("请求异常")
        }
        assertTrue(
            "应找到 E 级别请求异常日志。实际日志: ${logs.map { "${it.level}/${it.tag}: ${it.message.take(80)}" }}",
            errorLog != null
        )
        assertTrue(
            "日志应包含堆栈（at 关键字），但实际为: ${errorLog!!.message.take(300)}",
            errorLog.message.contains("at ")
        )
    }
}
