package com.mimotts.core

import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.Base64

/**
 * 验证 [MiMoApiClient] 对「HTTP 200 但取不到音频」这一类响应的处理。
 *
 * 线上出现过 `SynthesisException.UnknownError: HTTP 0: 音频解析失败`：
 * 服务端回了 200，但响应里没有可用的音频数据。旧实现把响应体整个丢掉，
 * 只抛出一句「音频解析失败」，既看不出服务端到底回了什么，也分不清是
 * 「JSON 结构不对」「缺 audio.data」「base64 非法」还是「服务端在 200 里带 error」。
 *
 * 本测试锁定两件事：
 * 1. 可诊断：失败原因与响应体预览必须进入异常消息和日志，下次线上复现能直接定位。
 * 2. 可恢复：已知的非标准形态（SSE 帧、data URI 前缀、delta.audio.data）应被正确解析，
 *    而不是一律判成失败。
 */
class MiMoApiResponseParseTest {

    private lateinit var mockServer: MockWebServer

    @Before
    fun setUp() {
        mockServer = MockWebServer()
        mockServer.start()
        LogManager.setDebugMode(true)
        // JVM 单测里 android.util.Base64 是空实现（返回 null），会让「解析成功」这条路径
        // 永远走不通。这里换成真正的 JVM 实现，才能验证成功路径与「base64 非法」路径。
        mockkStatic(android.util.Base64::class)
        every { android.util.Base64.decode(any<String>(), any()) } answers {
            Base64.getDecoder().decode(firstArg<String>())
        }
    }

    @After
    fun tearDown() {
        unmockkStatic(android.util.Base64::class)
        LogManager.setDebugMode(false)
        LogManager.clear()
        mockServer.shutdown()
    }

    private class FakeCoreConfig(
        override val apiKey: Flow<String> = flowOf("test-key"),
        override val apiUrl: Flow<String> = flowOf("http://localhost/api/tts"),
    ) : TtsCoreConfig {
        override val serverPort: Int = 4000
        override val selectedVoice: Flow<String> = flowOf("冰糖")
        override val selectedVoiceCategory: Flow<com.mimotts.data.VoiceCategory> = flowOf(com.mimotts.data.VoiceCategory.PRESET)
        override val lastUsedCloneVoice: Flow<String> = flowOf("")
        override val lastUsedPresetVoice: Flow<String> = flowOf("")
        override val synthesisLastUsedPresetVoice: Flow<String> = flowOf("")
        override val styleInstruction: Flow<String> = flowOf("")
        override val styleTag: Flow<String> = flowOf("")
        override val styleControlEnabled: Flow<Boolean> = flowOf(false)
        override val styleScope: Flow<String> = flowOf("ALL")
        override suspend fun setApiKey(key: String) {}
        override suspend fun setApiUrl(url: String) {}
        override suspend fun setSelectedVoice(voice: String) {}
        override suspend fun setSelectedVoiceCategory(category: com.mimotts.data.VoiceCategory) {}
        override suspend fun setLastUsedCloneVoice(voiceId: String) {}
        override suspend fun setLastUsedPresetVoice(voiceId: String) {}
        override suspend fun setSynthesisLastUsedPresetVoice(voiceId: String) {}
        override suspend fun setStyleInstruction(instruction: String) {}
        override suspend fun setStyleTag(tag: String) {}
        override suspend fun setStyleControlEnabled(enabled: Boolean) {}
        override suspend fun setStyleScope(scope: String) {}
    }

    private fun enqueue(body: String, contentType: String = "application/json") {
        mockServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", contentType)
                .setBody(body)
        )
    }

    private suspend fun synthesize(): ByteArray = MiMoApiClient(
        apiConfig = FakeCoreConfig(apiUrl = flowOf(mockServer.url("/").toString())),
        httpClient = OkHttpClient.Builder().build(),
    ).synthesize(
        text = "测试文本",
        voice = "冰糖",
        format = "wav",
        styleInstruction = null,
        historyParagraphs = emptyList()
    )

    private suspend fun failureMessage(): String {
        return try {
            synthesize()
            fail("应抛出 SynthesisException")
            ""
        } catch (e: SynthesisException) {
            e.message.orEmpty()
        }
    }

    private fun logsContaining(fragment: String): Boolean =
        LogManager.logs.value.any { it.tag == "MiMoApiClient" && it.message.contains(fragment) }

    // ========== 可恢复：已知的非标准响应形态 ==========

    @Test
    fun `SSE 帧响应 - 仍能提取音频而不是判成解析失败`() = runTest {
        val audio = Base64.getEncoder().encodeToString(ByteArray(64) { 7 })
        enqueue(
            "data: {\"choices\":[{\"message\":{\"audio\":{\"data\":\"$audio\"}}}]}\n\ndata: [DONE]\n\n"
        )

        assertEquals("SSE 帧里的音频应被正确解析", 64, synthesize().size)
    }

    @Test
    fun `流式 delta 形态 - 仍能提取音频`() = runTest {
        val audio = Base64.getEncoder().encodeToString(ByteArray(32) { 3 })
        enqueue("data: {\"choices\":[{\"delta\":{\"audio\":{\"data\":\"$audio\"}}}]}\n\n")

        assertEquals("delta.audio.data 应被正确解析", 32, synthesize().size)
    }

    @Test
    fun `audio_data 带 data URI 前缀 - 仍能解码`() = runTest {
        val audio = Base64.getEncoder().encodeToString(ByteArray(48) { 5 })
        enqueue("""{"choices":[{"message":{"audio":{"data":"data:audio/wav;base64,$audio"}}}]}""")

        assertEquals("data URI 前缀应被剥离后再解码", 48, synthesize().size)
    }

    // ========== 可诊断：失败必须说清原因并留下响应痕迹 ==========

    @Test
    fun `服务端在 200 里带 error - 异常消息带上服务端错误信息`() = runTest {
        enqueue("""{"error":{"message":"input text too long","type":"invalid_request_error"}}""")

        val message = failureMessage()
        assertTrue(
            "应透出服务端错误信息，否则线上只能看到「音频解析失败」。实际: $message",
            message.contains("input text too long")
        )
    }

    @Test
    fun `缺少 audio_data - 异常消息说明缺哪个字段`() = runTest {
        enqueue("""{"choices":[{"message":{"role":"assistant","content":"hello"}}]}""")

        val message = failureMessage()
        assertTrue(
            "应说明缺少 audio.data 而非笼统的解析失败。实际: $message",
            message.contains("audio.data")
        )
    }

    @Test
    fun `base64 非法 - 异常消息说明是解码失败`() = runTest {
        enqueue("""{"choices":[{"message":{"audio":{"data":"!!!not-base64!!!"}}}]}""")

        val message = failureMessage()
        assertTrue(
            "应区分「结构缺失」与「base64 非法」。实际: $message",
            message.contains("base64")
        )
    }

    @Test
    fun `非 JSON 响应 - 日志记录响应体预览`() = runTest {
        enqueue("<html><body>502 Bad Gateway</body></html>", contentType = "text/html")

        failureMessage()
        assertTrue(
            "网关返回 HTML 时应把响应预览写进日志，否则分不清是网关还是服务端问题。实际日志: " +
                LogManager.logs.value.map { "${it.tag}: ${it.message.take(120)}" },
            logsContaining("502 Bad Gateway")
        )
    }

    @Test
    fun `超长响应体 - 日志预览被截断`() = runTest {
        enqueue("A".repeat(200_000))

        failureMessage()
        val log = LogManager.logs.value.firstOrNull {
            it.tag == "MiMoApiClient" && it.message.contains("音频解析失败")
        }
        assertNotNull("解析失败应留下日志", log)
        assertTrue(
            "预览必须截断，否则几 MB 的响应体会灌满日志。实际长度: ${log!!.message.length}",
            log.message.length < 1000
        )
        assertTrue("预览应保留响应体原始大小", log.message.contains("200000"))
    }

    // ========== 内容安全审核拒绝：可读提示 + 不重试 ==========

    @Test
    fun `content_filter - 抛内容审核拒绝而不是笼统的解析失败`() = runTest {
        // 线上预制书里反复出现的形态：HTTP 200、结构完整、finish_reason=content_filter、没有音频
        enqueue(
            """{"id":"","choices":[{"finish_reason":"content_filter","index":0,""" +
                """"message":{"content":"Hello! I'm your...","role":"assistant"}}]}"""
        )

        val e = try {
            synthesize()
            fail("应抛出 SynthesisException")
            null
        } catch (e: SynthesisException) {
            e
        }
        assertTrue(
            "应是 ContentRejected（服务端硬拒，重试无用），实际: ${e!!::class.simpleName} / ${e.message}",
            e is SynthesisException.ContentRejected
        )
        assertTrue(
            "日志应写明 finish_reason，便于对照是哪段文本触发的。实际日志: " +
                LogManager.logs.value.map { it.message.take(80) },
            logsContaining("content_filter")
        )
    }

    @Test
    fun `content_filter - 不重试`() = runTest {
        repeat(3) {
            enqueue("""{"choices":[{"finish_reason":"content_filter","message":{"content":"","role":"assistant"}}]}""")
        }

        try {
            synthesize()
        } catch (_: SynthesisException) {
            // 预期：审核拒绝
        }

        assertEquals(
            "审核拒绝不该重试（同一段文本重试多少次都会被再判），否则白等叠加",
            1,
            mockServer.requestCount
        )
    }
}
