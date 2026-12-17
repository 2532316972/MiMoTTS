package com.mimotts.service

import com.mimotts.audio.AudioPipeline
import com.mimotts.audio.PcmSpeedConverter
import com.mimotts.core.InMemoryPerVoiceStyleConfig
import com.mimotts.core.InMemoryTtsRequestConfig
import com.mimotts.core.ParagraphHistory
import com.mimotts.core.PerVoiceStyleConfig
import com.mimotts.core.SynthesisException
import com.mimotts.core.TtsRequestConfig
import com.mimotts.core.TtsSynthesizer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [TtsRequestHandler] 单元测试。
 *
 * 使用 InMemoryTtsRequestConfig + fake 合成器/管线/历史，
 * 覆盖：预置/克隆分发、历史记录与传递、空文本、唱歌标签、
 * 合成异常静音兜底、speed 透传、配置快照。
 */
class TtsRequestHandlerTest {

    companion object {
        private const val cloneVoiceId = "clone1"
        private const val presetVoiceId = "冰糖"
        private val fakeMp3 = byteArrayOf(1, 2, 3)
    }

    /** 记录合成调用的 fake 合成器，可注入异常。 */
    private class FakeSynthesizer : TtsSynthesizer {

        data class SynthesizeCall(
            val text: String,
            val voice: String,
            val format: String,
            val styleInstruction: String?,
            val historyParagraphs: List<String>,
        )

        data class CloneCall(
            val text: String,
            val cloneId: String,
            val styleInstruction: String?,
            val historyParagraphs: List<String>,
        )

        val synthesizeCalls = mutableListOf<SynthesizeCall>()
        val cloneCalls = mutableListOf<CloneCall>()
        var synthesizeError: Exception? = null
        var cloneError: Exception? = null

        override suspend fun synthesize(
            text: String,
            voice: String,
            format: String,
            styleInstruction: String?,
            historyParagraphs: List<String>
        ): ByteArray {
            synthesizeError?.let { throw it }
            synthesizeCalls += SynthesizeCall(text, voice, format, styleInstruction, historyParagraphs)
            return "wav-of-$voice".toByteArray()
        }

        override suspend fun synthesizeWithClone(
            text: String,
            cloneId: String,
            styleInstruction: String?,
            historyParagraphs: List<String>
        ): ByteArray {
            cloneError?.let { throw it }
            cloneCalls += CloneCall(text, cloneId, styleInstruction, historyParagraphs)
            return "wav-of-clone".toByteArray()
        }

        override suspend fun synthesizeWithVoiceDesign(
            text: String,
            voiceDescription: String,
            format: String
        ): ByteArray {
            return "wav-of-voice-design".toByteArray()
        }
    }

    /**
     * 通过构造参数注入 fake 的 AudioPipeline：
     * 解码原样返回、变速恒等、编码返回固定 MP3，并记录变速倍率。
     */
    private class FakePipeline {
        val mappedSpeeds = mutableListOf<Float>()
        val pipeline: AudioPipeline = AudioPipeline(
            wavDecoder = { wav -> wav },
            pcmSpeedConverter = PcmSpeedConverter { pcm, _, _, speed ->
                mappedSpeeds += speed
                pcm
            },
            mp3Encoder = { fakeMp3 },
        )
    }

    /** 组装被测对象与全部 fake 依赖的测试脚手架。 */
    private class Harness(
        config: TtsRequestConfig = InMemoryTtsRequestConfig(
            TtsRequestConfig.Snapshot(paragraphPauseDuration = 0)
        ),
        perVoiceStyle: PerVoiceStyleConfig = InMemoryPerVoiceStyleConfig(),
    ) {
        val config = config
        val perVoiceStyle = perVoiceStyle as InMemoryPerVoiceStyleConfig
        val synthesizer = FakeSynthesizer()
        val pipeline = FakePipeline()
        val history = ParagraphHistory()
        val errors = mutableListOf<SynthesisException>()
        val succeededSnapshots = mutableListOf<TtsRequestConfig.Snapshot>()
        val silentMp3 = byteArrayOf(9, 9, 9)
        /** 按毫秒生成静音的 fake：durationMs>0 时返回「间隔静音」字节数组，便于断言拼接结果 */
        val pauseSilentMp3 = byteArrayOf(7, 7, 7)
        val silentRequests = mutableListOf<Int>()

        val handler = TtsRequestHandler(
            config = config,
            perVoiceStyle = perVoiceStyle,
            synthesizer = synthesizer,
            audioPipeline = pipeline.pipeline,
            paragraphHistory = history,
            isCloneVoice = { it == cloneVoiceId },
            resolveVoiceDisplayName = { it },
            fallbackSilentMp3 = {
                silentRequests += 0
                silentMp3
            },
            pauseSilentMp3 = { durationMs ->
                silentRequests += durationMs
                pauseSilentMp3
            },
            onSynthesisError = { errors += it },
            onRequestSucceeded = { succeededSnapshots += it },
        )

        fun handle(text: String, voice: String = presetVoiceId, speed: Int = 10): TtsRequestHandler.TtsResult =
            runBlocking {
                handler.handle(TtsRequestHandler.TtsRequest(text = text, voice = voice, speed = speed))
            }
    }

    @Test
    fun `正常预置合成 - 返回MP3并应用标签记录历史与统计`() {
        val h = Harness(
            InMemoryTtsRequestConfig(
                TtsRequestConfig.Snapshot(
                    styleControlEnabled = true,
                    historyContextEnabled = true,
                    backgroundAudioEnabled = true,
                    paragraphPauseDuration = 0,
                )
            )
        )
        runBlocking {
            h.perVoiceStyle.setStyleTag(presetVoiceId, "温柔")
            h.perVoiceStyle.setStyleInstruction(presetVoiceId, "缓慢朗读")
            h.perVoiceStyle.setStyleMode(presetVoiceId, PerVoiceStyleConfig.MODE_NATURAL)
        }

        val result = h.handle(text = "你好，世界")

        // 成功返回管线产物 MP3
        assertTrue(result is TtsRequestHandler.TtsResult.Ok)
        assertArrayEquals(fakeMp3, (result as TtsRequestHandler.TtsResult.Ok).mp3)

        // 预置分发：自然语言模式只下发指令，文本不注入标签
        assertEquals(1, h.synthesizer.synthesizeCalls.size)
        val call = h.synthesizer.synthesizeCalls.single()
        assertEquals("你好，世界", call.text)
        assertEquals(presetVoiceId, call.voice)
        assertEquals("wav", call.format)
        assertEquals("缓慢朗读", call.styleInstruction)
        assertTrue(h.synthesizer.cloneCalls.isEmpty())

        // 成功路径记录历史（记录原文而非打标签后的文本）
        assertEquals(listOf("你好，世界"), h.history.getHistory(presetVoiceId))

        // 成功回调携带快照
        assertEquals(1, h.succeededSnapshots.size)
        assertTrue(h.succeededSnapshots.single().backgroundAudioEnabled)
        assertTrue(h.errors.isEmpty())
    }

    @Test
    fun `克隆音色 - 走克隆分发并记录历史`() {
        val h = Harness(
            InMemoryTtsRequestConfig(TtsRequestConfig.Snapshot(historyContextEnabled = true))
        )

        val result = h.handle(text = "克隆段落", voice = cloneVoiceId)

        assertTrue(result is TtsRequestHandler.TtsResult.Ok)
        assertEquals(1, h.synthesizer.cloneCalls.size)
        val call = h.synthesizer.cloneCalls.single()
        assertEquals("克隆段落", call.text)
        assertEquals(cloneVoiceId, call.cloneId)
        assertTrue(h.synthesizer.synthesizeCalls.isEmpty())
        assertEquals(listOf("克隆段落"), h.history.getHistory(cloneVoiceId))
    }

    @Test
    fun `历史上下文 - 开启时携带历史段 关闭时不携带`() {
        val memoryConfig = InMemoryTtsRequestConfig(
            TtsRequestConfig.Snapshot(historyContextEnabled = true)
        )
        val h = Harness(memoryConfig)
        h.history.record(presetVoiceId, "上一段")

        h.handle(text = "当前段")

        assertEquals(listOf("上一段"), h.synthesizer.synthesizeCalls.single().historyParagraphs)

        // 关闭开关后不再携带历史段
        memoryConfig.snapshot = memoryConfig.snapshot.copy(historyContextEnabled = false)
        h.handle(text = "再一段")

        assertEquals(2, h.synthesizer.synthesizeCalls.size)
        assertTrue(h.synthesizer.synthesizeCalls[1].historyParagraphs.isEmpty())
    }

    @Test
    fun `空文本 - 返回静音不触发合成`() {
        val h = Harness()

        val result = h.handle(text = "   ")

        assertTrue(result is TtsRequestHandler.TtsResult.Ok)
        assertArrayEquals(h.silentMp3, (result as TtsRequestHandler.TtsResult.Ok).mp3)
        // 阅读 App 常发空段：空文本直接短路，不触发合成、不记录历史
        assertTrue(h.synthesizer.synthesizeCalls.isEmpty())
        assertTrue(h.synthesizer.cloneCalls.isEmpty())
        assertTrue(h.history.getHistory(presetVoiceId).isEmpty())
        assertTrue(h.succeededSnapshots.isEmpty())
    }

    @Test
    fun `唱歌标签 - 返回BadRequest并说明是本应用取舍`() {
        val h = Harness(
            InMemoryTtsRequestConfig(
                TtsRequestConfig.Snapshot(styleControlEnabled = true, paragraphPauseDuration = 0)
            )
        )
        runBlocking {
            h.perVoiceStyle.setStyleTag(presetVoiceId, "唱歌")
            h.perVoiceStyle.setStyleMode(presetVoiceId, PerVoiceStyleConfig.MODE_TAG)
        }

        val result = h.handle(text = "好汉歌")

        assertTrue(result is TtsRequestHandler.TtsResult.BadRequest)
        val reason = (result as TtsRequestHandler.TtsResult.BadRequest).reason
        // 本应用主动关闭唱歌（听书场景），文案须说明这一点，避免用户误以为小米 API 不支持
        assertEquals("本应用不予支持唱歌模式", reason)
        assertTrue(h.synthesizer.synthesizeCalls.isEmpty())
        assertTrue(h.synthesizer.cloneCalls.isEmpty())
        assertTrue(h.history.getHistory(presetVoiceId).isEmpty())
    }

    @Test
    fun `合成异常 - 静音兜底且不记录历史`() {
        val h = Harness()
        h.synthesizer.synthesizeError = SynthesisException.UnknownError("boom")

        val result = h.handle(text = "会失败的文本")

        assertTrue(result is TtsRequestHandler.TtsResult.Ok)
        assertArrayEquals(h.silentMp3, (result as TtsRequestHandler.TtsResult.Ok).mp3)
        // 失败路径不记录历史、不触发成功回调
        assertTrue(h.history.getHistory(presetVoiceId).isEmpty())
        assertTrue(h.succeededSnapshots.isEmpty())
        // 异常已上报回调
        assertEquals(1, h.errors.size)
        assertEquals("boom", (h.errors.single() as SynthesisException.UnknownError).message)
    }

    @Test
    fun `speed透传 - 非默认语速原样传给管线`() {
        val h = Harness()

        h.handle(text = "加速", speed = 25)

        // SpeedMapper: 1.0 + (25-10)*0.025 = 1.375
        assertEquals(listOf(1.375f), h.pipeline.mappedSpeeds)
    }

    @Test
    fun `默认语速 - 走快路径不触发变速`() {
        val h = Harness()

        val result = h.handle(text = "正常语速")

        assertArrayEquals(fakeMp3, (result as TtsRequestHandler.TtsResult.Ok).mp3)
        assertTrue(h.pipeline.mappedSpeeds.isEmpty())
    }

    @Test
    fun `配置快照 - 每次请求只读取一次且全部字段生效`() {
        var snapshotCalls = 0
        val memoryConfig = InMemoryTtsRequestConfig(
            TtsRequestConfig.Snapshot(
                voice = "茉莉",
                backgroundAudioEnabled = true,
                styleControlEnabled = true,
                historyContextEnabled = true,
            )
        )
        val countingConfig = object : TtsRequestConfig {
            override suspend fun snapshot(): TtsRequestConfig.Snapshot {
                snapshotCalls++
                return memoryConfig.snapshot()
            }
        }
        val h = Harness(countingConfig)
        runBlocking {
            h.perVoiceStyle.setStyleInstruction(presetVoiceId, "情绪饱满")
            h.perVoiceStyle.setStyleTag(presetVoiceId, "平静")
        }
        h.history.record(presetVoiceId, "上文")

        h.handle(text = "下文")

        // 快照只读取一次（不再对每个字段分别 first()）
        assertEquals(1, snapshotCalls)
        val call = h.synthesizer.synthesizeCalls.single()
        assertEquals("下文", call.text)
        assertEquals("情绪饱满", call.styleInstruction)
        assertEquals(listOf("上文"), call.historyParagraphs)
        // 成功回调携带含背景音开关的快照，供 service 侧预热
        val snapshot = h.succeededSnapshots.single()
        assertTrue(snapshot.backgroundAudioEnabled)
        assertTrue(snapshot.historyContextEnabled)
    }

    @Test
    fun `段落间隔 - 成功响应拼接对应时长的静音`() {
        val h = Harness(
            InMemoryTtsRequestConfig(TtsRequestConfig.Snapshot(paragraphPauseDuration = 1500))
        )

        val result = h.handle(text = "带间隔的段落")

        // 成功响应 = 管线产物 MP3 + 段落间隔静音
        assertTrue(result is TtsRequestHandler.TtsResult.Ok)
        val expected = fakeMp3 + h.pauseSilentMp3
        assertArrayEquals(expected, (result as TtsRequestHandler.TtsResult.Ok).mp3)
        // 静音提供者收到配置的间隔毫秒数
        assertEquals(listOf(1500), h.silentRequests)
        // 成功回调不受影响
        assertEquals(1, h.succeededSnapshots.size)
    }

    @Test
    fun `段落间隔 - 零间隔与失败兜底不拼接静音`() {
        val h = Harness()

        // 默认 0 间隔：响应即管线产物，完全不走静音生成
        val okResult = h.handle(text = "无间隔段落")
        assertArrayEquals(fakeMp3, (okResult as TtsRequestHandler.TtsResult.Ok).mp3)
        assertTrue(h.silentRequests.isEmpty())

        // 失败兜底静音：传 0，不拼接间隔
        h.silentRequests.clear()
        h.synthesizer.synthesizeError = SynthesisException.UnknownError("boom")
        val failResult = h.handle(text = "会失败的文本")
        assertArrayEquals(h.silentMp3, (failResult as TtsRequestHandler.TtsResult.Ok).mp3)
        assertEquals(listOf(0), h.silentRequests)
    }

    @Test
    fun `空voice回退配置音色 - 阅读App未传voice时使用ConfigManager中的selectedVoice`() {
        val config = InMemoryTtsRequestConfig(
            TtsRequestConfig.Snapshot(voice = "茉莉")
        )
        val h = Harness(config)

        // request.voice 为空字符串（模拟阅读 App 未传 voice 参数）
        val result = h.handle(text = "测试文本", voice = "")

        assertTrue(result is TtsRequestHandler.TtsResult.Ok)
        assertEquals(1, h.synthesizer.synthesizeCalls.size)
        val call = h.synthesizer.synthesizeCalls.single()
        // 应回退使用 ConfigManager 中的 "茉莉"，而非空字符串
        assertEquals("茉莉", call.voice)
        // 历史也应按 "茉莉" 记录
        assertEquals(listOf("测试文本"), h.history.getHistory("茉莉"))
        assertTrue(h.history.getHistory("").isEmpty())
    }

    @Test
    fun `空voice回退配置音色 - 克隆音色也正确回退`() {
        val config = InMemoryTtsRequestConfig(
            TtsRequestConfig.Snapshot(voice = cloneVoiceId)
        )
        val h = Harness(config)

        val result = h.handle(text = "克隆测试", voice = "")

        assertTrue(result is TtsRequestHandler.TtsResult.Ok)
        assertEquals(1, h.synthesizer.cloneCalls.size)
        val call = h.synthesizer.cloneCalls.single()
        assertEquals(cloneVoiceId, call.cloneId)
        assertEquals(listOf("克隆测试"), h.history.getHistory(cloneVoiceId))
    }

    @Test
    fun `显式voice参数优先 - 阅读App传了voice时使用请求中的voice`() {
        val config = InMemoryTtsRequestConfig(
            TtsRequestConfig.Snapshot(voice = "茉莉")
        )
        val h = Harness(config)

        // request.voice 非空（模拟阅读 App 传了 voice 参数）
        val result = h.handle(text = "测试文本", voice = "阿来")

        assertTrue(result is TtsRequestHandler.TtsResult.Ok)
        val call = h.synthesizer.synthesizeCalls.single()
        // 应使用请求中的 "阿来"，而非配置中的 "茉莉"
        assertEquals("阿来", call.voice)
    }

    // ── HTTP 路径的风格测试 ──
    //
    // 作用域「应用内 / HTTP」的完整契约在 StyleResolverTest 中锁定（那里才有 fromApp 两个方向）；
    // 这里只验证 HTTP 路径（TtsRequestHandler 唯一的调用方）能正确应用风格。

    @Test
    fun `作用域ALL - HTTP请求应用风格`() {
        val h = Harness(
            InMemoryTtsRequestConfig(
                TtsRequestConfig.Snapshot(styleControlEnabled = true, paragraphPauseDuration = 0)
            )
        )
        runBlocking {
            h.perVoiceStyle.setStyleScope(presetVoiceId, "ALL")
            h.perVoiceStyle.setStyleInstruction(presetVoiceId, "温柔")
            h.perVoiceStyle.setStyleTag(presetVoiceId, "治愈")
        }

        h.handle(text = "测试")

        assertEquals(1, h.synthesizer.synthesizeCalls.size)
        assertEquals("温柔", h.synthesizer.synthesizeCalls.single().styleInstruction)
        // 自然语言模式：即使配置了标签也不注入文本
        assertEquals("测试", h.synthesizer.synthesizeCalls.single().text)
    }

    @Test
    fun `作用域HTTP_ONLY - HTTP请求应用风格`() {
        val h = Harness(
            InMemoryTtsRequestConfig(
                TtsRequestConfig.Snapshot(styleControlEnabled = true, paragraphPauseDuration = 0)
            )
        )
        runBlocking {
            h.perVoiceStyle.setStyleScope(presetVoiceId, "HTTP_ONLY")
            h.perVoiceStyle.setStyleInstruction(presetVoiceId, "温柔")
        }

        h.handle(text = "测试")

        assertEquals("温柔", h.synthesizer.synthesizeCalls.single().styleInstruction)
    }

    @Test
    fun `作用域APP_ONLY - HTTP请求不应用风格`() {
        val h = Harness(
            InMemoryTtsRequestConfig(
                TtsRequestConfig.Snapshot(styleControlEnabled = true, paragraphPauseDuration = 0)
            )
        )
        runBlocking {
            h.perVoiceStyle.setStyleScope(presetVoiceId, "APP_ONLY")
            h.perVoiceStyle.setStyleInstruction(presetVoiceId, "愤怒")
            h.perVoiceStyle.setStyleTag(presetVoiceId, "治愈")
        }

        h.handle(text = "测试")

        val call = h.synthesizer.synthesizeCalls.single()
        assertEquals("", call.styleInstruction)
        assertEquals("测试", call.text)
    }

    // ── 风格模式测试 ──

    private fun Harness.withStyle(
        mode: Int,
        instruction: String = "温柔",
        director: String = "",
        tag: String = "治愈"
    ) {
        runBlocking {
            perVoiceStyle.setStyleMode(presetVoiceId, mode)
            perVoiceStyle.setStyleInstruction(presetVoiceId, instruction)
            perVoiceStyle.setStyleDirector(presetVoiceId, director)
            perVoiceStyle.setStyleTag(presetVoiceId, tag)
        }
    }

    private fun styleHarness() = Harness(
        InMemoryTtsRequestConfig(
            TtsRequestConfig.Snapshot(styleControlEnabled = true, paragraphPauseDuration = 0)
        )
    )

    @Test
    fun `自然语言模式 - 只下发指令不注入标签`() {
        val h = styleHarness()
        h.withStyle(mode = PerVoiceStyleConfig.MODE_NATURAL)

        h.handle(text = "测试")

        val call = h.synthesizer.synthesizeCalls.single()
        assertEquals("温柔", call.styleInstruction)
        assertEquals("测试", call.text)
    }

    @Test
    fun `导演模式 - 只下发三段导演指令不注入标签`() {
        val h = styleHarness()
        val directorInstruction = "【角色】说书人\n\n【场景】深夜卧室\n\n【指导】语速放缓"
        h.withStyle(mode = PerVoiceStyleConfig.MODE_DIRECTOR, director = directorInstruction)

        h.handle(text = "测试")

        val call = h.synthesizer.synthesizeCalls.single()
        assertEquals(directorInstruction, call.styleInstruction)
        assertEquals("测试", call.text)
    }

    @Test
    fun `标签模式 - 只注入标签不下发指令`() {
        val h = styleHarness()
        h.withStyle(mode = PerVoiceStyleConfig.MODE_TAG)

        h.handle(text = "测试")

        val call = h.synthesizer.synthesizeCalls.single()
        assertEquals("(治愈)测试", call.text)
        assertEquals("", call.styleInstruction)
    }

    @Test
    fun `标签模式 - 克隆音色同样只注入标签`() {
        val h = styleHarness()
        runBlocking {
            h.perVoiceStyle.setStyleMode(cloneVoiceId, PerVoiceStyleConfig.MODE_TAG)
            h.perVoiceStyle.setStyleInstruction(cloneVoiceId, "温柔")
            h.perVoiceStyle.setStyleTag(cloneVoiceId, "治愈")
        }

        h.handle(text = "测试", voice = cloneVoiceId)

        val call = h.synthesizer.cloneCalls.single()
        assertEquals("(治愈)测试", call.text)
        assertEquals("", call.styleInstruction)
    }

    @Test
    fun `风格开关关闭 - 任何作用域均不应用风格`() {
        // 测试 fake 的快照默认关闭总开关（生产默认值见 ConfigManager.Defaults）
        val h = Harness()
        runBlocking {
            h.perVoiceStyle.setStyleScope(presetVoiceId, "ALL")
            h.perVoiceStyle.setStyleInstruction(presetVoiceId, "温柔")
            h.perVoiceStyle.setStyleTag(presetVoiceId, "治愈")
        }

        h.handle(text = "测试")

        val call = h.synthesizer.synthesizeCalls.single()
        assertEquals("", call.styleInstruction)
        assertEquals("测试", call.text)
    }

    @Test
    fun `导演模式 - 不会把自然语言内容当导演指令下发`() {
        // 两种模式的指令分开存储：导演模式下自然语言内容不得被下发
        val h = styleHarness()
        h.withStyle(
            mode = PerVoiceStyleConfig.MODE_DIRECTOR,
            instruction = "用温柔的声音读",
            director = "【角色】说书人"
        )

        h.handle(text = "测试")

        assertEquals("【角色】说书人", h.synthesizer.synthesizeCalls.single().styleInstruction)
    }
}