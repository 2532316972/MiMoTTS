package com.mimotts.core

import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * 验证 [MiMoApiClient] 的请求串行化（`serialMutex`）。
 *
 * 实测 2 路并发会立刻 429（见 AGENTS.md「MiMo API 调用约束」），因此并发调用
 * 必须被 `serialMutex` 串行。这里用带响应延迟的 MockWebServer 验证：两个**不同**请求
 * 并发发起时，总耗时 ≈ 两次响应延迟之和（串行）而非一次（并发）。
 *
 * 用不同文本是为了避开「防抖丢弃」——相同文本会被后发请求取代（详见
 * `MiMoApiDebounceTest`），那样就只剩一个请求到达服务器，验不出串行。
 */
class MiMoApiSerializationTest {

    private lateinit var mockServer: MockWebServer

    @Before
    fun setUp() {
        mockServer = MockWebServer()
        mockServer.start()
        LogManager.setDebugMode(true)
        // JVM 单测里 android.util.Base64 是空实现（返回 null），会让「解析成功」这条路径
        // 永远走不通。这里换成真正的 JVM 实现，才能断言两个请求都成功返回。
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

    private fun createClient(): MiMoApiClient = MiMoApiClient(
        apiConfig = FakeCoreConfig(apiUrl = flowOf(mockServer.url("/").toString())),
        httpClient = OkHttpClient.Builder().build(),
    )

    /** 入队一个合法的「音频响应」，并让响应体延迟返回以拉长单个请求的占用窗口 */
    private fun enqueueAudio(bodyDelayMs: Long) {
        val audio = Base64.getEncoder().encodeToString(ByteArray(64) { 7 })
        val json = """{"choices":[{"message":{"audio":{"data":"$audio"}}}]}"""
        mockServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(json)
                .setBodyDelay(bodyDelayMs, TimeUnit.MILLISECONDS)
        )
    }

    @Test
    fun `并发发起不同请求 - 实际串行执行而非同时到达服务器`() = runBlocking {
        // 各延迟 500ms：若被 serialMutex 串行，总耗时 ≥ 1000ms；若真并发，约 500ms
        enqueueAudio(bodyDelayMs = 500)
        enqueueAudio(bodyDelayMs = 500)
        val client = createClient()

        // 间隔 400ms（大于 300ms 防抖窗口）：两个请求都要真正执行，
        // 才能验证串行化。若同时发出，防抖会只保留最后一个。
        val start = System.currentTimeMillis()
        val first = async(Dispatchers.IO) {
            client.synthesize(
                text = "第一段",
                voice = "冰糖",
                format = "wav",
                styleInstruction = null,
                historyParagraphs = emptyList()
            )
        }
        delay(400L)
        val second = async(Dispatchers.IO) {
            client.synthesize(
                text = "第二段",
                voice = "冰糖",
                format = "wav",
                styleInstruction = null,
                historyParagraphs = emptyList()
            )
        }
        val results = listOf(first.await(), second.await())
        val elapsedMs = System.currentTimeMillis() - start

        assertEquals("两个请求都应发出", 2, mockServer.requestCount)
        assertEquals("两个请求都应成功返回", 2, results.size)
        assertTrue(
            "两个请求应被串行锁串行执行（总耗时 ${elapsedMs}ms 应明显大于单个响应延迟 500ms），" +
                "否则并发会立刻 429",
            elapsedMs >= 1000
        )
    }
}
