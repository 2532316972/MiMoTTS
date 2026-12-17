package com.mimotts.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * [MiMoApiClient] 的「防抖丢弃」契约。
 *
 * 规则：每个请求先登记自己的序号，等 300ms；期间若有新请求到达就不再是最新的，
 * 直接放弃（[DebounceDropException]）。拿到串行锁时再确认一次。
 * 这样阅读 App 翻页/改语速时的连发请求只有最后一个会真正发到 MiMo，
 * 从根源上避免服务器侧并发触发 429。
 *
 * 被放弃的请求不是失败：调用方（[com.mimotts.service.TtsRequestHandler]）会把它
 * 兜底为静音，但不会记错误日志、不会重试。
 */
class MiMoApiDebounceTest {

    private lateinit var mockServer: MockWebServer

    @Before
    fun setUp() {
        mockServer = MockWebServer()
        mockServer.start()
        LogManager.setDebugMode(true)
        // JVM 单测里 android.util.Base64 是空实现（返回 null），会让「解析成功」这条路径
        // 永远走不通。这里换成真正的 JVM 实现。
        io.mockk.mockkStatic(android.util.Base64::class)
        io.mockk.every { android.util.Base64.decode(any<String>(), any()) } answers {
            Base64.getDecoder().decode(firstArg<String>())
        }
    }

    @After
    fun tearDown() {
        io.mockk.unmockkStatic(android.util.Base64::class)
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

    private fun enqueueAudio(bodyDelayMs: Long = 0L) {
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

    private suspend fun synthesize(client: MiMoApiClient, text: String = "同一段正文"): ByteArray =
        client.synthesize(
            text = text,
            voice = "冰糖",
            format = "wav",
            styleInstruction = null,
            historyParagraphs = emptyList()
        )

    @Test
    fun `单个请求 - 正常执行`() = runBlocking {
        enqueueAudio()
        val client = createClient()
        val audio = synthesize(client)
        assertEquals(1, mockServer.requestCount)
        assertTrue(audio.isNotEmpty())
    }

    @Test
    fun `快速连续请求 - 只有最后一个真正发到服务器`() = runBlocking {
        // 只入队 1 个响应：若防抖没生效，前面的请求也会各消耗一次
        enqueueAudio()
        val client = createClient()

        val outcomes = (1..3).map { i ->
            async(Dispatchers.IO) {
                delay(i * 50L)
                runCatching { synthesize(client) }
            }
        }.awaitAll()

        assertEquals("连发的 3 个请求只应有 1 次 HTTP", 1, mockServer.requestCount)
        val dropped = outcomes.count { it.exceptionOrNull() is DebounceDropException }
        val ok = outcomes.count { it.isSuccess }
        assertEquals("前 2 个应被防抖放弃", 2, dropped)
        assertEquals("最后 1 个应真正执行", 1, ok)
    }

    @Test
    fun `间隔远大于防抖窗口的请求 - 各自执行`() = runBlocking {
        enqueueAudio()
        enqueueAudio()
        val client = createClient()

        synthesize(client, "第一段")
        delay(600L) // 远大于 300ms 防抖窗口
        synthesize(client, "第二段")

        assertEquals("间隔够远的请求不该被放弃", 2, mockServer.requestCount)
    }

    @Test
    fun `合成进行中 isSynthesizing 为真 - 完成后回假`() = runBlocking {
        enqueueAudio(bodyDelayMs = 300L)
        val client = createClient()

        val job = async(Dispatchers.IO) { synthesize(client) }
        val deadline = System.currentTimeMillis() + 5_000
        while (!client.isSynthesizing() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
        assertTrue("处理中应报告 isSynthesizing=true", client.isSynthesizing())

        job.await()
        assertFalse("结束后应报告 isSynthesizing=false", client.isSynthesizing())
    }

    @Test
    fun `开启结果缓存 - 相同请求在窗口内复用结果`() = runBlocking {
        enqueueAudio()
        val client = createClient()
        client.setResultCacheEnabled(true) // 设置页开关（出厂默认关闭）

        repeat(2) { synthesize(client, "改语速后被重新请求的同一段文本") }

        assertEquals("相同请求体在短期窗口内应复用结果", 1, mockServer.requestCount)
    }

    @Test
    fun `默认关闭结果缓存 - 相同请求重新发送`() = runBlocking {
        enqueueAudio()
        enqueueAudio()
        val client = createClient()

        repeat(2) { synthesize(client, "先后请求的同一段文本") }

        assertEquals("默认不缓存，应各发一次", 2, mockServer.requestCount)
    }

    @Test
    fun `缓存命中的音频与非缓存路径一致`() = runBlocking {
        enqueueAudio()
        val client = createClient()
        client.setResultCacheEnabled(true)

        val first = synthesize(client, "比对用文本")
        val second = synthesize(client, "比对用文本")

        assertArrayEquals("缓存命中应返回同一份音频", first, second)
        assertEquals(1, mockServer.requestCount)
    }

    @Test
    fun `批量预制模式 - 连发请求不被防抖放弃`() = runBlocking {
        repeat(3) { enqueueAudio() }
        val client = createClient()

        // 预制循环自己排着发相邻段落，不该像阅读器翻页那样互相顶掉
        val outcomes = listOf("第一段", "第二段", "第三段").map { text ->
            async(Dispatchers.IO) {
                runCatching { withContext(BatchSynthesisMode()) { synthesize(client, text) } }
            }
        }.awaitAll()

        assertEquals("带批量标记的请求不该互相顶掉", 3, mockServer.requestCount)
        assertTrue(
            "批量合成的 3 个请求都应成功，实际: ${outcomes.map { it.exceptionOrNull() }}",
            outcomes.all { it.isSuccess }
        )
    }

    @Test
    fun `批量预制模式 - 不白等防抖窗口`() = runBlocking {
        enqueueAudio()
        enqueueAudio()
        val client = createClient()
        // 预热一次（正常路径含 300ms 防抖），把 OkHttp/JIT 的首次开销排除掉
        synthesize(client, "预热")

        val startedAt = System.currentTimeMillis()
        withContext(BatchSynthesisMode()) { synthesize(client, "批量段") }
        val elapsed = System.currentTimeMillis() - startedAt

        // 一章几十段，每段白等 300ms 就是十几秒；跳过防抖后只剩请求本身的时间
        assertTrue("带批量标记的请求应跳过 300ms 防抖等待，实测 ${elapsed}ms", elapsed < 250)
    }
}
