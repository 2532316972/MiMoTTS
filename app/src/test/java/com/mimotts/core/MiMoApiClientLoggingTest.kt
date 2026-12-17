package com.mimotts.core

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
import org.junit.Before
import org.junit.Test

/**
 * 验证 [MiMoApiClient] 取不到音频时通过 [LogManager] 记录日志，
 * 而非使用 [Throwable.printStackTrace]。
 */
class MiMoApiClientLoggingTest {

    private lateinit var mockServer: MockWebServer

    @Before
    fun setUp() {
        mockServer = MockWebServer()
        mockServer.start()
        LogManager.setDebugMode(true)
    }

    @After
    fun tearDown() {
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

    private fun createClient(responseBody: String, statusCode: Int = 200): MiMoApiClient {
        mockServer.enqueue(
            MockResponse()
                .setResponseCode(statusCode)
                .setBody(responseBody)
                .setHeader("Content-Type", "application/json")
        )
        val httpClient = OkHttpClient.Builder().build()
        return MiMoApiClient(
            apiConfig = FakeCoreConfig(apiUrl = flowOf(mockServer.url("/").toString())),
            httpClient = httpClient,
        )
    }

    @Test
    fun `无效JSON响应 - 通过LogManager记录异常而非printStackTrace`() = runTest {
        val client = createClient(responseBody = "not-valid-json{{{")

        try {
            client.synthesize(
                text = "测试文本",
                voice = "冰糖",
                format = "wav",
                styleInstruction = null,
                historyParagraphs = emptyList()
            )
        } catch (_: Exception) {
        }

        val logs = LogManager.logs.value
        val audioParseError = logs.find {
            it.tag == "MiMoApiClient" && it.message.contains("音频解析失败")
        }
        assertTrue(
            "应通过 LogManager 记录音频解析失败日志，但未找到。实际日志: ${logs.map { "${it.tag}: ${it.message.take(80)}" }}",
            audioParseError != null
        )
        assertEquals("E", audioParseError!!.level)
    }

    @Test
    fun `畸形JSON导致解析异常 - 通过LogManager记录`() = runTest {
        val client = createClient(responseBody = """{"choices": "not-an-array"}""")

        try {
            client.synthesize(
                text = "测试文本",
                voice = "冰糖",
                format = "wav",
                styleInstruction = null,
                historyParagraphs = emptyList()
            )
        } catch (_: Exception) {
        }

        val logs = LogManager.logs.value
        val audioParseError = logs.find {
            it.tag == "MiMoApiClient" && it.message.contains("音频解析失败")
        }
        assertTrue(
            "畸形 JSON 应触发 LogManager 日志。实际日志: ${logs.map { "${it.tag}: ${it.message.take(80)}" }}",
            audioParseError != null
        )
    }

    @Test
    fun `合法JSON但缺少audio字段 - 日志指出缺哪个字段`() = runTest {
        val responseJson = """
            {
                "choices": [{
                    "message": {
                        "role": "assistant",
                        "content": "hello"
                    }
                }]
            }
        """.trimIndent()
        val client = createClient(responseBody = responseJson)

        try {
            client.synthesize(
                text = "测试文本",
                voice = "冰糖",
                format = "wav",
                styleInstruction = null,
                historyParagraphs = emptyList()
            )
        } catch (_: Exception) {
        }

        // 缺少 audio 字段同样是「200 但取不到音频」，必须记日志并说清缺哪个字段，
        // 否则线上只能看到一句无信息量的「音频解析失败」
        val logs = LogManager.logs.value
        val audioParseError = logs.find {
            it.tag == "MiMoApiClient" && it.message.contains("音频解析失败")
        }
        assertNotNull("缺少 audio 字段应记录解析失败日志", audioParseError)
        assertTrue(
            "日志应指出缺少 audio.data。实际: ${audioParseError?.message}",
            audioParseError!!.message.contains("audio.data")
        )
    }
}
