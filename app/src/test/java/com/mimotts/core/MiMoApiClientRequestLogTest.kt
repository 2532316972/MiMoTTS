package com.mimotts.core

import com.mimotts.data.VoiceCategory
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 验证 [MiMoApiClient] 的合成请求日志带上正文内容预览（内容=…），
 * 且连续相同的请求日志在缓冲里折叠为一条（repeatCount 累加）。
 *
 * 背景：旧的「克隆请求: 指令长度=…, 历史段数=…」在连续段落里全是同一句话，
 * 用户看不出每次请求到底合成了什么；阅读 App 的连发请求又让同一条反复刷屏。
 */
class MiMoApiClientRequestLogTest {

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
        override val apiUrl: Flow<String> = flowOf("http://localhost/api"),
    ) : TtsCoreConfig {
        override val serverPort: Int = 4000
        override val selectedVoice: Flow<String> = flowOf("冰糖")
        override val selectedVoiceCategory: Flow<VoiceCategory> = flowOf(VoiceCategory.PRESET)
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
        override suspend fun setSelectedVoiceCategory(category: VoiceCategory) {}
        override suspend fun setLastUsedCloneVoice(voiceId: String) {}
        override suspend fun setLastUsedPresetVoice(voiceId: String) {}
        override suspend fun setSynthesisLastUsedPresetVoice(voiceId: String) {}
        override suspend fun setStyleInstruction(instruction: String) {}
        override suspend fun setStyleTag(tag: String) {}
        override suspend fun setStyleControlEnabled(enabled: Boolean) {}
        override suspend fun setStyleScope(scope: String) {}
    }

    /** 克隆音色管理器：固定返回一段 base64 参考音频 */
    private fun cloneManagerWithAudio(): VoiceCloneManager {
        val manager = mockk<VoiceCloneManager>(relaxed = true)
        every { manager.getAudioBase64("clone-1") } returns "data:audio/wav;base64,QUJD"
        return manager
    }

    private fun createClient(voiceManager: VoiceCloneManager?): MiMoApiClient {
        // audio.data 只有 3 字节，不是真 WAV：合成本身成功，但 wavDurationMs 解析不出时长，
        // 快速测试里不会触发慢响应告警（告警需要绝对耗时 > 15s / 30s 兜底阈值）
        mockServer.enqueue(
            MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBody("""{"choices":[{"message":{"audio":{"data":"QUJD"}}}]}""")
        )
        val httpClient = OkHttpClient.Builder().build()
        return MiMoApiClient(
            apiConfig = FakeCoreConfig(apiUrl = flowOf(mockServer.url("/").toString())),
            voiceCloneManager = voiceManager,
            httpClient = httpClient,
        )
    }

    /**
     * JVM 单测里 android.util.Base64 是 stub（解码结果恒为空），合成必在音频解析处失败 ——
     * 但「克隆/文字设计请求」日志写在发请求之前，本测试只关心日志，吞掉合成结果即可。
     */
    private suspend fun MiMoApiClient.synthesizeWithCloneAndIgnoreResult(
        text: String,
        cloneId: String,
        styleInstruction: String?,
        historyParagraphs: List<String>
    ) {
        try {
            synthesizeWithClone(text, cloneId, styleInstruction, historyParagraphs)
        } catch (_: Exception) {
        }
    }

    private suspend fun MiMoApiClient.synthesizeWithVoiceDesignAndIgnoreResult(
        text: String,
        voiceDescription: String,
        format: String
    ) {
        try {
            synthesizeWithVoiceDesign(text, voiceDescription, format)
        } catch (_: Exception) {
        }
    }

    @Test
    fun `克隆请求日志带上正文内容预览`() = runTest {
        val client = createClient(cloneManagerWithAudio())

        client.synthesizeWithCloneAndIgnoreResult(
            text = "一".repeat(50),
            cloneId = "clone-1",
            styleInstruction = "温柔",
            historyParagraphs = listOf("上一段", "再上一段")
        )

        val logs = LogManager.logs.value
        val requestLog = logs.single {
            it.tag == "MiMoApiClient" && it.message.startsWith("克隆请求")
        }
        assertTrue(
            "克隆请求日志应带上正文预览。实际: ${requestLog.message}",
            requestLog.message.startsWith("克隆请求: 内容=${"一".repeat(30)}…, 指令长度=")
        )
        assertTrue(requestLog.message.contains("历史段数=2"))
    }

    @Test
    fun `连续相同的克隆请求在日志缓冲里合并为一条`() {
        // 防抖等待是 300ms 真实延时（在 Dispatchers.IO 上），用 runBlocking 跑真实时间。
        // 两条请求同时发出（模拟阅读 App 的连发）：两条「克隆请求」日志在发 HTTP 前打出、彼此相邻
        // （早到的一条在 300ms 防抖窗口被后一条取代而丢弃，丢弃不记日志），→ 缓冲里折叠成一条。
        runBlocking {
            val client = createClient(cloneManagerWithAudio())
            val text = "第二章 素问 凡治病必察于四时阴阳"

            val first = launch { client.synthesizeWithCloneAndIgnoreResult(text, "clone-1", "温柔", emptyList()) }
            val second = launch { client.synthesizeWithCloneAndIgnoreResult(text, "clone-1", "温柔", emptyList()) }
            first.join()
            second.join()

            val logs = LogManager.logs.value
            val merged = logs.single { it.message.startsWith("克隆请求") }
            assertEquals(2, merged.repeatCount)
            // 折叠显示的是首条的正文预览（两条正文相同，无差异）
            assertTrue(merged.message.contains("内容=$text"))
            assertEquals(
                "合并条目走统一行格式：尾部追加 ×N",
                "${merged.timestamp} D/MiMoApiClient: ${merged.message} ×2",
                LogManager.formatEntry(merged)
            )
        }
    }

    @Test
    fun `文字设计请求日志带上正文内容预览`() = runTest {
        val client = createClient(voiceManager = null)

        client.synthesizeWithVoiceDesignAndIgnoreResult(
            text = "二".repeat(50),
            voiceDescription = "温柔的女声",
            format = "wav"
        )

        val logs = LogManager.logs.value
        val requestLog = logs.single {
            it.tag == "MiMoApiClient" && it.message.startsWith("文字设计请求")
        }
        assertTrue(
            "文字设计请求日志应带上正文预览。实际: ${requestLog.message}",
            requestLog.message.startsWith("文字设计请求: 内容=${"二".repeat(30)}…")
        )
    }
}
