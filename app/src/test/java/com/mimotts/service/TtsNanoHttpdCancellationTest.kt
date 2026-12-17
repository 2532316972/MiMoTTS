package com.mimotts.service

import com.mimotts.audio.AudioPipeline
import com.mimotts.audio.PcmSpeedConverter
import com.mimotts.core.InMemoryPerVoiceStyleConfig
import com.mimotts.core.InMemoryTtsRequestConfig
import com.mimotts.core.ParagraphHistory
import java.io.File
import com.mimotts.core.SilentAudioGenerator
import com.mimotts.core.TtsRequestConfig
import com.mimotts.core.TtsSynthesizer
import com.mimotts.core.prefetch.PrefetchLookup
import fi.iki.elonen.NanoHTTPD
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * [TtsNanoHttpd] 的取消传播测试：取消不是失败。
 *
 * `serve()` 若只有 `catch (e: Exception)`，会把 [CancellationException] 吞掉、
 * 返回 200 静音——阅读 App 翻页高频触发时，翻页取消会被当成普通故障兜底。
 */
class TtsNanoHttpdCancellationTest {

    /** 合成时直接取消的 handler（模拟阅读 App 翻页导致协程被取消） */
    private fun cancellingHandler(): TtsRequestHandler = TtsRequestHandler(
        config = InMemoryTtsRequestConfig(TtsRequestConfig.Snapshot(paragraphPauseDuration = 0)),
        perVoiceStyle = InMemoryPerVoiceStyleConfig(),
        synthesizer = object : TtsSynthesizer {
            override suspend fun synthesize(
                text: String,
                voice: String,
                format: String,
                styleInstruction: String?,
                historyParagraphs: List<String>
            ): ByteArray = throw CancellationException("阅读App翻页取消")

            override suspend fun synthesizeWithClone(
                text: String,
                cloneId: String,
                styleInstruction: String?,
                historyParagraphs: List<String>
            ): ByteArray = throw CancellationException("阅读App翻页取消")

            override suspend fun synthesizeWithVoiceDesign(
                text: String,
                voiceDescription: String,
                format: String
            ): ByteArray = throw CancellationException("阅读App翻页取消")
        },
        audioPipeline = AudioPipeline(
            wavDecoder = { it },
            pcmSpeedConverter = PcmSpeedConverter { pcm, _, _, _ -> pcm },
            mp3Encoder = { it },
        ),
        paragraphHistory = ParagraphHistory(),
        isCloneVoice = { false },
        resolveVoiceDisplayName = { it },
        fallbackSilentMp3 = { byteArrayOf(0) },
        pauseSilentMp3 = { byteArrayOf(0) },
    )

    /** 预制端点不参与本用例断言，注入恒返回固定字节的 fake */
    private fun fakePrefetchHandler(): PrefetchRequestHandler = PrefetchRequestHandler(
        lookup = object : PrefetchLookup {
            override suspend fun lookupSegment(text: String): File? = null
            override suspend fun effectiveVoice(): String = ""
        },
        config = InMemoryTtsRequestConfig(TtsRequestConfig.Snapshot(paragraphPauseDuration = 0)),
        perVoiceStyle = InMemoryPerVoiceStyleConfig(),
        synthesizer = object : TtsSynthesizer {
            override suspend fun synthesize(text: String, voice: String, format: String, styleInstruction: String?, historyParagraphs: List<String>) = ByteArray(0)
            override suspend fun synthesizeWithClone(text: String, cloneId: String, styleInstruction: String?, historyParagraphs: List<String>) = ByteArray(0)
            override suspend fun synthesizeWithVoiceDesign(text: String, voiceDescription: String, format: String) = ByteArray(0)
        },
        paragraphHistory = ParagraphHistory(),
        audioPipeline = AudioPipeline(wavDecoder = { it }, mp3Encoder = { it }),
        isCloneVoice = { false },
        fallbackSilentMp3 = { byteArrayOf(0) },
        pauseSilentMp3 = { byteArrayOf(0) },
    )

    @Test
    fun `取消请求 - serve原样抛出CancellationException`() {
        // port=0 且从不调用 start()，仅直接调用 serve
        val server = TtsNanoHttpd(
            port = 0,
            ttsRequestHandler = cancellingHandler(),
            prefetchRequestHandler = fakePrefetchHandler(),
            silentGenerator = SilentAudioGenerator(),
            getUpdateCheckResult = { null },
            onForceUpdate = {},
        )
        val session = mockk<NanoHTTPD.IHTTPSession>(relaxed = true)
        every { session.uri } returns "/api/tts"
        every { session.parms } returns mapOf("text" to "会被取消的文本")

        assertThrows(CancellationException::class.java) { server.serve(session) }
    }
}
