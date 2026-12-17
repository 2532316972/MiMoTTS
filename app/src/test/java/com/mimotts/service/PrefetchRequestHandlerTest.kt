package com.mimotts.service

import com.mimotts.audio.AudioPipeline
import com.mimotts.core.DebounceDropException
import com.mimotts.core.InMemoryPerVoiceStyleConfig
import com.mimotts.core.InMemoryTtsRequestConfig
import com.mimotts.core.ParagraphHistory
import com.mimotts.core.SynthesisException
import com.mimotts.core.TtsRequestConfig
import com.mimotts.core.TtsSynthesizer
import com.mimotts.core.prefetch.PrefetchLookup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * [PrefetchRequestHandler] 单元测试。
 *
 * 覆盖：查表命中原速直返、命中后按请求语速本地变速、变速失败回退原速字节、
 * 未命中回退实时合成（应用当前音色）、空文本静音、策略性拒绝静音、
 * 合成异常静音兜底、段落间隔拼接、取消传播。
 */
class PrefetchRequestHandlerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    companion object {
        private val fallbackSilent = byteArrayOf(9, 9, 9)
        private val pauseSilent = byteArrayOf(7, 7, 7)
    }

    /** 可配置行为的 fake 查表：返回缓存段落文件与生效音色 */
    private class FakeLookup : PrefetchLookup {
        var result: File? = null
        var error: Exception? = null
        val queries = mutableListOf<String>()

        /** 模拟查表侧（PrefetchBookManager.effectiveVoice）解析出的生效音色 */
        var effectiveVoiceResult: String = ""

        override suspend fun lookupSegment(text: String): File? {
            queries += text
            error?.let { throw it }
            return result
        }

        override suspend fun effectiveVoice(): String = effectiveVoiceResult
    }

    /** 记录合成调用的 fake 合成器，可注入异常与取消 */
    private class FakeSynthesizer : TtsSynthesizer {
        data class Call(val text: String, val voice: String)

        val calls = mutableListOf<Call>()
        var error: Exception? = null

        override suspend fun synthesize(
            text: String,
            voice: String,
            format: String,
            styleInstruction: String?,
            historyParagraphs: List<String>
        ): ByteArray {
            error?.let { throw it }
            calls += Call(text, voice)
            return "wav-of-$voice".toByteArray()
        }

        override suspend fun synthesizeWithClone(text: String, cloneId: String, styleInstruction: String?, historyParagraphs: List<String>): ByteArray {
            error?.let { throw it }
            return "wav-of-clone".toByteArray()
        }

        override suspend fun synthesizeWithVoiceDesign(text: String, voiceDescription: String, format: String): ByteArray =
            "wav-of-voice-design".toByteArray()
    }

    private inner class Harness(
        config: TtsRequestConfig.Snapshot = TtsRequestConfig.Snapshot(paragraphPauseDuration = 0),
    ) {
        val cachedMp3 = byteArrayOf(1, 1, 1)
        val retimedMp3 = byteArrayOf(5, 5, 5)
        val pipelineMp3 = byteArrayOf(2, 2, 2)
        val lookup = FakeLookup()
        val synthesizer = FakeSynthesizer()
        val inMemoryConfig = InMemoryTtsRequestConfig(config)
        val errors = mutableListOf<SynthesisException>()
        val handlerAudioPipeline = AudioPipeline(
            wavDecoder = { wav -> wav },
            mp3Encoder = { pipelineMp3 },
        )
        /** 记录变速调用的 fake：返回固定「已变速」字节 */
        val retimeCalls = mutableListOf<Pair<String, Int>>()

        val handler = PrefetchRequestHandler(
            lookup = lookup,
            config = inMemoryConfig,
            perVoiceStyle = InMemoryPerVoiceStyleConfig(),
            synthesizer = synthesizer,
            paragraphHistory = ParagraphHistory(),
            audioPipeline = handlerAudioPipeline,
            isCloneVoice = { false },
            fallbackSilentMp3 = { fallbackSilent },
            pauseSilentMp3 = { pauseSilent },
            retimeCachedMp3 = { file, speed ->
                retimeCalls += file.name to speed
                retimedMp3
            },
            onSynthesisError = { errors += it },
        )

        fun newCachedFile(name: String = "seg_001.mp3", content: ByteArray = cachedMp3): File =
            tmp.newFile(name).apply { writeBytes(content) }
    }

    @Test
    fun `原速命中 - 直接返回缓存字节不触发变速与合成`() = runBlocking {
        val harness = Harness()
        val cached = harness.newCachedFile(content = byteArrayOf(1, 1, 1))
        harness.lookup.result = cached

        val mp3 = harness.handler.handle("预制好的段落", speed = 10)
        assertTrue(mp3 contentEquals byteArrayOf(1, 1, 1))
        assertTrue(harness.retimeCalls.isEmpty())
        assertTrue(harness.synthesizer.calls.isEmpty())
    }

    @Test
    fun `非原速命中 - 走本地变速`() = runBlocking {
        val harness = Harness()
        val cached = harness.newCachedFile()
        harness.lookup.result = cached

        val mp3 = harness.handler.handle("预制好的段落", speed = 30)
        assertTrue(mp3 contentEquals harness.retimedMp3)
        assertEquals("seg_001.mp3" to 30, harness.retimeCalls.single())
        assertTrue(harness.synthesizer.calls.isEmpty())
    }

    @Test
    fun `变速失败 - 回退原速缓存字节`() = runBlocking {
        val harness = Harness()
        val cached = harness.newCachedFile(content = byteArrayOf(1, 1, 1))
        harness.lookup.result = cached
        harness.handler // no-op
        val failingHandler = PrefetchRequestHandler(
            lookup = harness.lookup,
            config = harness.inMemoryConfig,
            perVoiceStyle = InMemoryPerVoiceStyleConfig(),
            synthesizer = harness.synthesizer,
            paragraphHistory = ParagraphHistory(),
            audioPipeline = harness.handlerAudioPipeline,
            isCloneVoice = { false },
            fallbackSilentMp3 = { fallbackSilent },
            pauseSilentMp3 = { pauseSilent },
            retimeCachedMp3 = { _, _ -> null },
        )

        val mp3 = failingHandler.handle("预制好的段落", speed = 30)
        assertTrue(mp3 contentEquals byteArrayOf(1, 1, 1))
    }

    @Test
    fun `未命中 - 回退实时合成使用生效音色与请求语速`() = runBlocking {
        val harness = Harness(config = TtsRequestConfig.Snapshot(voice = "云朵", paragraphPauseDuration = 0))
        // 查表侧解析出的生效音色（预制音色设置或默认音色）即回退合成所用音色
        harness.lookup.effectiveVoiceResult = "云朵"
        val mp3 = harness.handler.handle("未预制的段落", speed = 30)
        assertTrue(mp3 contentEquals harness.pipelineMp3)
        assertEquals("云朵", harness.synthesizer.calls.single().voice)
        assertTrue(harness.retimeCalls.isEmpty())
    }

    @Test
    fun `未命中 - 回退合成与查表过滤同源使用生效音色`() = runBlocking {
        val harness = Harness(config = TtsRequestConfig.Snapshot(voice = "云朵", paragraphPauseDuration = 0))
        harness.lookup.effectiveVoiceResult = "茉莉"
        harness.handler.handle("未预制的段落", speed = 10)
        // 回退合成不自行解析音色，直接用查表侧 effectiveVoice（与查表命中过滤同一来源）
        assertEquals("茉莉", harness.synthesizer.calls.single().voice)
    }

    @Test
    fun `段落间隔大于0 - 命中与回退响应都拼接间隔静音`() = runBlocking {
        val harness = Harness(config = TtsRequestConfig.Snapshot(paragraphPauseDuration = 300))
        val cached = harness.newCachedFile()
        harness.lookup.result = cached

        val hitMp3 = harness.handler.handle("预制好的段落", speed = 10)
        assertTrue(hitMp3 contentEquals byteArrayOf(1, 1, 1) + pauseSilent)

        harness.lookup.result = null
        val fallbackMp3 = harness.handler.handle("未预制的段落", speed = 10)
        assertTrue(fallbackMp3 contentEquals harness.pipelineMp3 + pauseSilent)
    }

    @Test
    fun `段落间隔大于0 - 缓存文件读取失败为裸静音`() = runBlocking {
        // 索引命中但盘上文件已被删（并发删除 / IO 失败）：这是失败，不是「成功响应」，
        // 兜底必须是裸静音。若经过 playable() 拼上段落间隔，字节数不再是 2160，
        // 阅读 App 的静音缓存清理标记失效，该段会永久哑掉
        val harness = Harness(config = TtsRequestConfig.Snapshot(paragraphPauseDuration = 300))
        val cached = harness.newCachedFile()
        cached.delete()
        harness.lookup.result = cached

        val mp3 = harness.handler.handle("预制好的段落", speed = 10)
        assertTrue("读取失败应为裸静音", mp3 contentEquals fallbackSilent)
        assertTrue(harness.synthesizer.calls.isEmpty())
    }

    @Test
    fun `缓存文件为空 - 兜底静音而非返回空响应`() = runBlocking {
        // 0 字节 mp3 一旦作为 200 响应返回，阅读 App 会落盘并长期命中
        //（它的缓存命中只看文件是否存在），该段永久哑掉且无从恢复
        val harness = Harness(config = TtsRequestConfig.Snapshot(paragraphPauseDuration = 300))
        harness.lookup.result = harness.newCachedFile(content = ByteArray(0))

        val mp3 = harness.handler.handle("预制好的段落", speed = 10)
        assertTrue("空文件应为裸静音", mp3 contentEquals fallbackSilent)
        assertTrue(harness.synthesizer.calls.isEmpty())
    }

    @Test
    fun `变速结果为空 - 回退原速缓存字节`() = runBlocking {
        val harness = Harness()
        harness.lookup.result = harness.newCachedFile(content = byteArrayOf(1, 1, 1))
        val emptyRetimeHandler = PrefetchRequestHandler(
            lookup = harness.lookup,
            config = harness.inMemoryConfig,
            perVoiceStyle = InMemoryPerVoiceStyleConfig(),
            synthesizer = harness.synthesizer,
            paragraphHistory = ParagraphHistory(),
            audioPipeline = harness.handlerAudioPipeline,
            isCloneVoice = { false },
            fallbackSilentMp3 = { fallbackSilent },
            pauseSilentMp3 = { pauseSilent },
            retimeCachedMp3 = { _, _ -> ByteArray(0) },
        )

        val mp3 = emptyRetimeHandler.handle("预制好的段落", speed = 30)
        assertTrue(mp3 contentEquals byteArrayOf(1, 1, 1))
    }

    @Test
    fun `空文本 - 返回静音不查表不合成`() = runBlocking {
        val harness = Harness()
        harness.lookup.result = harness.newCachedFile()
        val mp3 = harness.handler.handle("   ", speed = 10)
        assertTrue(mp3 contentEquals fallbackSilent)
        assertTrue(harness.lookup.queries.isEmpty())
        assertTrue(harness.synthesizer.calls.isEmpty())
    }

    @Test
    fun `合成异常 - 兜底静音并回调错误`() = runBlocking {
        val harness = Harness()
        harness.synthesizer.error = SynthesisException.ApiKeyInvalid()
        val mp3 = harness.handler.handle("任意文本", speed = 10)
        assertTrue(mp3 contentEquals fallbackSilent)
        assertTrue(harness.errors.single() is SynthesisException.ApiKeyInvalid)
    }

    @Test
    fun `策略性拒绝唱歌标签 - 返回静音`() = runBlocking {
        val perVoiceStyle = InMemoryPerVoiceStyleConfig()
        runBlocking {
            perVoiceStyle.setStyleMode("云朵", com.mimotts.core.PerVoiceStyleConfig.MODE_TAG)
            perVoiceStyle.setStyleTag("云朵", "唱歌")
        }
        val harness = Harness(config = TtsRequestConfig.Snapshot(voice = "云朵", styleControlEnabled = true, paragraphPauseDuration = 0))
        val handler = PrefetchRequestHandler(
            lookup = harness.lookup,
            config = harness.inMemoryConfig,
            perVoiceStyle = perVoiceStyle,
            synthesizer = harness.synthesizer,
            paragraphHistory = ParagraphHistory(),
            audioPipeline = harness.handlerAudioPipeline,
            isCloneVoice = { false },
            fallbackSilentMp3 = { fallbackSilent },
            pauseSilentMp3 = { pauseSilent },
        )
        val mp3 = handler.handle("任意文本", speed = 10)
        assertTrue(mp3 contentEquals fallbackSilent)
        assertTrue(harness.synthesizer.calls.isEmpty())
    }

    @Test
    fun `查表异常 - 回退实时合成不断连`() = runBlocking {
        val harness = Harness()
        harness.lookup.error = RuntimeException("查表失败")
        val mp3 = harness.handler.handle("任意文本", speed = 10)
        assertTrue(mp3 contentEquals harness.pipelineMp3)
        assertEquals(1, harness.synthesizer.calls.size)
    }

    @Test
    fun `段落间隔大于0 - 失败兜底为裸静音保持清理标记`() = runBlocking {
        // 失败响应绝不能拼段落间隔：阅读 App 只把「恰好 2160 字节」识别为可清理的静音缓存，
        // 拼接后该段静音会长期滞留、无法在服务销毁时自动清除重合成
        val harness = Harness(config = TtsRequestConfig.Snapshot(paragraphPauseDuration = 300))
        val failureKinds = listOf(
            SynthesisException.ApiKeyInvalid(),
            RuntimeException("网络异常"),
            DebounceDropException("防抖放弃"),
        )
        for (error in failureKinds) {
            harness.synthesizer.error = error
            val mp3 = harness.handler.handle("任意文本", speed = 10)
            assertTrue(
                "失败兜底应为裸静音（错误类型: ${error::class.simpleName}）",
                mp3 contentEquals fallbackSilent
            )
        }
    }

    @Test
    fun `段落间隔大于0 - 策略性拒绝也是裸静音`() = runBlocking {
        val perVoiceStyle = InMemoryPerVoiceStyleConfig()
        runBlocking {
            perVoiceStyle.setStyleMode("云朵", com.mimotts.core.PerVoiceStyleConfig.MODE_TAG)
            perVoiceStyle.setStyleTag("云朵", "唱歌")
        }
        val harness = Harness(config = TtsRequestConfig.Snapshot(voice = "云朵", styleControlEnabled = true, paragraphPauseDuration = 300))
        val handler = PrefetchRequestHandler(
            lookup = harness.lookup,
            config = harness.inMemoryConfig,
            perVoiceStyle = perVoiceStyle,
            synthesizer = harness.synthesizer,
            paragraphHistory = ParagraphHistory(),
            audioPipeline = harness.handlerAudioPipeline,
            isCloneVoice = { false },
            fallbackSilentMp3 = { fallbackSilent },
            pauseSilentMp3 = { pauseSilent },
        )
        val mp3 = handler.handle("任意文本", speed = 10)
        assertTrue(mp3 contentEquals fallbackSilent)
    }

    @Test
    fun `取消异常 - 原样抛出不兜底`() = runBlocking {
        val harness = Harness()
        harness.synthesizer.error = CancellationException("翻页取消")
        try {
            harness.handler.handle("任意文本", speed = 10)
            throw AssertionError("取消应原样抛出")
        } catch (_: CancellationException) {
            // 预期
        }
    }
}
