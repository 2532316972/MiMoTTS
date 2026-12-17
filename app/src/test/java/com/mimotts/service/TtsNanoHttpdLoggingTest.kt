package com.mimotts.service

import com.mimotts.audio.AudioPipeline
import com.mimotts.core.InMemoryPerVoiceStyleConfig
import com.mimotts.core.InMemoryTtsRequestConfig
import com.mimotts.core.ParagraphHistory
import com.mimotts.core.LogManager
import java.io.File
import com.mimotts.core.SilentAudioGenerator
import com.mimotts.core.TtsRequestConfig
import com.mimotts.core.TtsSynthesizer
import com.mimotts.core.prefetch.PrefetchLookup
import fi.iki.elonen.NanoHTTPD
import java.net.ServerSocket
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 验证 [TtsNanoHttpd] 在请求到达时通过 [LogManager] 记录日志。
 * 使用 OkHttp 客户端发送真实 HTTP 请求到 NanoHTTPD 服务器。
 */
class TtsNanoHttpdLoggingTest {

    private lateinit var server: TtsNanoHttpd
    private val httpClient = OkHttpClient.Builder().build()

    @Before
    fun setUp() {
        LogManager.setDebugMode(true)
        server = TtsNanoHttpd(
            port = 0, // 随机端口
            ttsRequestHandler = TtsRequestHandler(
                config = InMemoryTtsRequestConfig(TtsRequestConfig.Snapshot()),
                perVoiceStyle = InMemoryPerVoiceStyleConfig(),
                synthesizer = object : TtsSynthesizer {
                    override suspend fun synthesize(text: String, voice: String, format: String, styleInstruction: String?, historyParagraphs: List<String>) = ByteArray(0)
                    override suspend fun synthesizeWithClone(text: String, cloneId: String, styleInstruction: String?, historyParagraphs: List<String>) = ByteArray(0)
                    override suspend fun synthesizeWithVoiceDesign(text: String, voiceDescription: String, format: String) = ByteArray(0)
                },
                audioPipeline = AudioPipeline(wavDecoder = { it }, mp3Encoder = { it }),
                paragraphHistory = ParagraphHistory(),
                isCloneVoice = { false },
                resolveVoiceDisplayName = { it },
                fallbackSilentMp3 = { byteArrayOf(0) },
                pauseSilentMp3 = { byteArrayOf(0) },
            ),
            silentGenerator = SilentAudioGenerator(),
            prefetchRequestHandler = PrefetchRequestHandler(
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
            ),
            getUpdateCheckResult = { null },
            onForceUpdate = {},
        )
        server.setServerSocketFactory(object : NanoHTTPD.ServerSocketFactory {
            override fun create(): ServerSocket = ServerSocket().apply { soTimeout = 500 }
        })
        server.start()
    }

    @After
    fun tearDown() {
        server.stop()
        LogManager.setDebugMode(false)
        LogManager.clear()
    }

    private fun baseUrl() = "http://localhost:${server.listeningPort}"

    @Test
    fun `TTS请求到达 - 通过TtsRequestHandler记录请求日志`() {
        val request = Request.Builder()
            .url("${baseUrl()}/api/tts?text=你好&voice=冰糖&speed=10")
            .build()

        httpClient.newCall(request).execute()

        val logs = LogManager.logs.value
        val requestLog = logs.find {
            it.tag == "TtsServer" && it.message.contains("请求:")
        }
        assertTrue(
            "TTS 请求应通过 TtsRequestHandler 记录日志。实际日志: ${logs.map { "${it.tag}: ${it.message.take(80)}" }}",
            requestLog != null
        )
    }

    @Test
    fun `非TTS路径 - 记录未知路径日志`() {
        val request = Request.Builder()
            .url("${baseUrl()}/unknown/path")
            .build()

        httpClient.newCall(request).execute()

        val logs = LogManager.logs.value
        val unknownPathLog = logs.find {
            it.tag == "TtsServer" && it.message.contains("未知路径")
        }
        assertTrue(
            "非 TTS 路径应记录未知路径日志。实际日志: ${logs.map { "${it.tag}: ${it.message.take(80)}" }}",
            unknownPathLog != null
        )
    }
}
