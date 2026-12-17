package com.mimotts.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [ParagraphSynthesizer] 单元测试。
 *
 * HTTP 朗读与系统 TTS 引擎共用的段落合成核心，契约必须同时满足两个调用方：
 * 覆盖：空文本短路、voice 回退、预置/克隆分流（预置必须 format="wav"）、
 * 历史门控与记录原文、唱歌拒绝、风格作用域（固定 fromApp=false）、异常向上抛。
 */
class ParagraphSynthesizerTest {

    companion object {
        private const val cloneVoiceId = "clone1"
        private const val presetVoiceId = "冰糖"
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
            synthesizeError?.let { throw it }
            cloneCalls += CloneCall(text, cloneId, styleInstruction, historyParagraphs)
            return "wav-of-clone".toByteArray()
        }

        override suspend fun synthesizeWithVoiceDesign(
            text: String,
            voiceDescription: String,
            format: String
        ): ByteArray = "wav-of-voice-design".toByteArray()
    }

    private class Harness(
        snapshot: TtsRequestConfig.Snapshot = TtsRequestConfig.Snapshot(),
    ) {
        val config = InMemoryTtsRequestConfig(snapshot)
        val perVoiceStyle = InMemoryPerVoiceStyleConfig()
        val synthesizer = FakeSynthesizer()
        val history = ParagraphHistory()

        val core = ParagraphSynthesizer(
            perVoiceStyle = perVoiceStyle,
            synthesizer = synthesizer,
            paragraphHistory = history,
            isCloneVoice = { it == cloneVoiceId },
            logTag = "Test",
        )

        fun synthesize(
            text: String,
            voice: String = presetVoiceId,
            cfg: TtsRequestConfig.Snapshot = config.snapshot,
        ): ParagraphSynthesizer.Outcome = runBlocking {
            core.synthesize(text, voice, cfg)
        }
    }

    @Test
    fun `空文本 - 返回空WAV不触发合成且回退配置音色`() {
        val h = Harness(TtsRequestConfig.Snapshot(voice = "茉莉"))

        val outcome = h.synthesize(text = "   ", voice = "")

        assertTrue(outcome is ParagraphSynthesizer.Outcome.Wav)
        val wav = (outcome as ParagraphSynthesizer.Outcome.Wav).wav
        assertEquals(0, wav.size)
        // 空文本也要给出回退后的生效音色，供系统 TTS 日志/统计使用
        assertEquals("茉莉", outcome.voice)
        assertTrue(h.synthesizer.synthesizeCalls.isEmpty())
        assertTrue(h.synthesizer.cloneCalls.isEmpty())
        assertTrue(h.history.getHistory("茉莉").isEmpty())
    }

    @Test
    fun `预置分流 - 必须以wav格式请求且指令与文本正确`() {
        val h = Harness(
            TtsRequestConfig.Snapshot(styleControlEnabled = true, historyContextEnabled = true)
        )
        runBlocking {
            h.perVoiceStyle.setStyleInstruction(presetVoiceId, "缓慢朗读")
            h.perVoiceStyle.setStyleTag(presetVoiceId, "温柔")
        }
        h.history.record(presetVoiceId, "上一段")

        val outcome = h.synthesize(text = "  你好，世界  ")

        assertTrue(outcome is ParagraphSynthesizer.Outcome.Wav)
        val call = h.synthesizer.synthesizeCalls.single()
        assertEquals("你好，世界", call.text)
        assertEquals(presetVoiceId, call.voice)
        // 系统引擎与本地变速都需要可解码的 WAV，预置音色必须显式要求 wav
        assertEquals("wav", call.format)
        assertEquals("缓慢朗读", call.styleInstruction)
        assertEquals(listOf("上一段"), call.historyParagraphs)
    }

    @Test
    fun `克隆分流 - 走synthesizeWithClone且预置未被调用`() {
        val h = Harness()

        val outcome = h.synthesize(text = "克隆段落", voice = cloneVoiceId)

        assertTrue(outcome is ParagraphSynthesizer.Outcome.Wav)
        assertTrue(h.synthesizer.synthesizeCalls.isEmpty())
        val call = h.synthesizer.cloneCalls.single()
        // 文本透传（克隆音色无风格配置时无指令）
        assertEquals("克隆段落", call.text)
        assertEquals("", call.styleInstruction)
    }

    @Test
    fun `克隆分流 - 克隆id与历史记录原文`() {
        val h = Harness(TtsRequestConfig.Snapshot(historyContextEnabled = true))

        val outcome = h.synthesize(text = "克隆段落", voice = cloneVoiceId)

        assertTrue(outcome is ParagraphSynthesizer.Outcome.Wav)
        val call = h.synthesizer.cloneCalls.single()
        assertEquals(cloneVoiceId, call.cloneId)
        // 历史记录原文（未 trim、未注入标签）
        assertEquals(listOf("克隆段落"), h.history.getHistory(cloneVoiceId))
    }

    @Test
    fun `历史门控 - 开关关闭时不携带历史但成功后仍记录`() {
        val h = Harness(TtsRequestConfig.Snapshot(historyContextEnabled = false))
        h.history.record(presetVoiceId, "上一段")

        h.synthesize(text = "当前段")

        val call = h.synthesizer.synthesizeCalls.single()
        assertTrue(call.historyParagraphs.isEmpty())
        // 记录仍然发生（预置的"上一段"仍在 TTL 内），下次开启开关时才有上下文
        assertEquals(listOf("上一段", "当前段"), h.history.getHistory(presetVoiceId))
    }

    @Test
    fun `voice回退 - 空voice回退配置音色且预置克隆都能回退`() {
        val presetHarness = Harness(TtsRequestConfig.Snapshot(voice = "茉莉"))
        val presetOutcome = presetHarness.synthesize(text = "测试", voice = "")
        assertEquals("茉莉", (presetOutcome as ParagraphSynthesizer.Outcome.Wav).voice)
        assertEquals("茉莉", presetHarness.synthesizer.synthesizeCalls.single().voice)

        val cloneHarness = Harness(TtsRequestConfig.Snapshot(voice = cloneVoiceId))
        cloneHarness.synthesize(text = "测试", voice = "")
        assertEquals(cloneVoiceId, cloneHarness.synthesizer.cloneCalls.single().cloneId)
    }

    @Test
    fun `显式voice优先 - 请求voice非空时不回退配置`() {
        val h = Harness(TtsRequestConfig.Snapshot(voice = "茉莉"))

        h.synthesize(text = "测试", voice = "阿来")

        assertEquals("阿来", h.synthesizer.synthesizeCalls.single().voice)
    }

    @Test
    fun `唱歌标签 - 返回Rejected且不记录历史不触发合成`() {
        val h = Harness(TtsRequestConfig.Snapshot(styleControlEnabled = true))
        runBlocking {
            h.perVoiceStyle.setStyleTag(presetVoiceId, "唱歌")
            h.perVoiceStyle.setStyleMode(presetVoiceId, PerVoiceStyleConfig.MODE_TAG)
        }

        val outcome = h.synthesize(text = "好汉歌")

        assertTrue(outcome is ParagraphSynthesizer.Outcome.Rejected)
        assertEquals(StyleResolver.REJECT_SINGING, (outcome as ParagraphSynthesizer.Outcome.Rejected).reason)
        assertTrue(h.synthesizer.synthesizeCalls.isEmpty())
        assertTrue(h.synthesizer.cloneCalls.isEmpty())
        assertTrue(h.history.getHistory(presetVoiceId).isEmpty())
    }

    @Test
    fun `作用域 - 系统TTS与HTTP同侧：HTTP_ONLY生效 APP_ONLY不生效`() {
        val httpOnly = Harness(TtsRequestConfig.Snapshot(styleControlEnabled = true))
        runBlocking {
            httpOnly.perVoiceStyle.setStyleScope(presetVoiceId, PerVoiceStyleConfig.SCOPE_HTTP_ONLY)
            httpOnly.perVoiceStyle.setStyleInstruction(presetVoiceId, "温柔")
        }
        httpOnly.synthesize(text = "测试")
        assertEquals("温柔", httpOnly.synthesizer.synthesizeCalls.single().styleInstruction)

        val appOnly = Harness(TtsRequestConfig.Snapshot(styleControlEnabled = true))
        runBlocking {
            appOnly.perVoiceStyle.setStyleScope(presetVoiceId, PerVoiceStyleConfig.SCOPE_APP_ONLY)
            appOnly.perVoiceStyle.setStyleInstruction(presetVoiceId, "愤怒")
        }
        appOnly.synthesize(text = "测试")
        assertEquals("", appOnly.synthesizer.synthesizeCalls.single().styleInstruction)
    }

    @Test
    fun `标签模式 - 合成文本注入标签但历史记录原文`() {
        val h = Harness(
            TtsRequestConfig.Snapshot(styleControlEnabled = true, historyContextEnabled = true)
        )
        runBlocking {
            h.perVoiceStyle.setStyleTag(presetVoiceId, "治愈")
            h.perVoiceStyle.setStyleMode(presetVoiceId, PerVoiceStyleConfig.MODE_TAG)
        }

        h.synthesize(text = "测试")

        // 标签注入到合成文本
        assertEquals("(治愈)测试", h.synthesizer.synthesizeCalls.single().text)
        // 历史记录原文，不带标签
        assertEquals(listOf("测试"), h.history.getHistory(presetVoiceId))
    }

    @Test
    fun `合成异常 - 原样向上抛出由调用方决定兜底`() {
        val h = Harness()
        h.synthesizer.synthesizeError = SynthesisException.UnknownError("boom")

        assertThrows(SynthesisException.UnknownError::class.java) {
            h.synthesize(text = "会失败的文本")
        }
        // 失败路径不记录历史
        assertTrue(h.history.getHistory(presetVoiceId).isEmpty())
    }
}
