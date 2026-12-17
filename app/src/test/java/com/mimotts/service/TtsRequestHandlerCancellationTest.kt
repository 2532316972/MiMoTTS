package com.mimotts.service

import com.mimotts.audio.AudioPipeline
import com.mimotts.audio.PcmSpeedConverter
import com.mimotts.core.DebounceDropException
import com.mimotts.core.InMemoryPerVoiceStyleConfig
import com.mimotts.core.InMemoryTtsRequestConfig
import com.mimotts.core.LogManager
import com.mimotts.core.ParagraphHistory
import com.mimotts.core.PerVoiceStyleConfig
import com.mimotts.core.SynthesisException
import com.mimotts.core.TtsRequestConfig
import com.mimotts.core.TtsSynthesizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [TtsRequestHandler] 的「取消不是失败」边界测试。
 *
 * 覆盖三类易被误当作失败的特殊情形：
 * - 取消（[CancellationException]）：必须原样抛出以便协程正常结束，且不产生兜底静音
 * - 空文本：阅读 App 常发空段，直接短路返回静音
 * - 唱歌策略拒绝：本应用主动关闭（听书场景），属策略取舍而非故障
 *
 * 依赖注入方式与 [TtsRequestHandlerTest] 保持一致（InMemory 配置 + fake 合成器/管线）。
 */
class TtsRequestHandlerCancellationTest {

    private companion object {
        const val PRESET_VOICE_ID = "冰糖"
    }

    /** 可注入异常的 fake 合成器 */
    private class FakeSynthesizer : TtsSynthesizer {
        var synthesizeError: Exception? = null
        val synthesizeCalls = mutableListOf<String>()

        override suspend fun synthesize(
            text: String,
            voice: String,
            format: String,
            styleInstruction: String?,
            historyParagraphs: List<String>
        ): ByteArray {
            synthesizeError?.let { throw it }
            synthesizeCalls += text
            return "wav-of-$voice".toByteArray()
        }

        override suspend fun synthesizeWithClone(
            text: String,
            cloneId: String,
            styleInstruction: String?,
            historyParagraphs: List<String>
        ): ByteArray = "wav-of-clone".toByteArray()

        override suspend fun synthesizeWithVoiceDesign(
            text: String,
            voiceDescription: String,
            format: String
        ): ByteArray = "wav-of-voice-design".toByteArray()
    }

    /** 组装被测对象与 fake 依赖 */
    private class Harness(
        config: TtsRequestConfig = InMemoryTtsRequestConfig(
            TtsRequestConfig.Snapshot(paragraphPauseDuration = 0)
        ),
    ) {
        val perVoiceStyle = InMemoryPerVoiceStyleConfig()
        val synthesizer = FakeSynthesizer()
        val history = ParagraphHistory()
        val silentMp3 = byteArrayOf(9, 9, 9)
        /** 兜底静音生成次数（取消时不应产生） */
        val silentRequests = mutableListOf<Int>()

        val handler = TtsRequestHandler(
            config = config,
            perVoiceStyle = perVoiceStyle,
            synthesizer = synthesizer,
            audioPipeline = AudioPipeline(
                wavDecoder = { it },
                pcmSpeedConverter = PcmSpeedConverter { pcm, _, _, _ -> pcm },
                mp3Encoder = { it },
            ),
            paragraphHistory = history,
            isCloneVoice = { false },
            resolveVoiceDisplayName = { it },
            fallbackSilentMp3 = { silentRequests += 0; silentMp3 },
            pauseSilentMp3 = { silentMp3 },
        )

        fun handle(text: String, speed: Int = 10): TtsRequestHandler.TtsResult = runBlocking {
            handler.handle(
                TtsRequestHandler.TtsRequest(text = text, voice = PRESET_VOICE_ID, speed = speed)
            )
        }
    }

    // ---------- 取消 ----------

    @Test
    fun `合成中取消 - 原样抛出CancellationException而非返回静音`() {
        val h = Harness()
        h.synthesizer.synthesizeError = CancellationException("阅读App翻页取消")

        val thrown = assertThrows(CancellationException::class.java) {
            h.handle(text = "会被取消的文本")
        }

        assertEquals("阅读App翻页取消", thrown.message)
    }

    @Test
    fun `取消请求 - 不产生兜底静音`() {
        val h = Harness()
        h.synthesizer.synthesizeError = CancellationException("阅读App翻页取消")

        assertThrows(CancellationException::class.java) { h.handle(text = "会被取消的文本") }

        assertTrue("取消不应生成兜底静音，实际: ${h.silentRequests}", h.silentRequests.isEmpty())
    }

    // ---------- 空文本 / 防抖：正常行为，不是失败 ----------

    @Test
    fun `空文本 - 返回静音不触发合成`() {
        val h = Harness()

        val result = h.handle(text = "   ")

        assertTrue(result is TtsRequestHandler.TtsResult.Ok)
        assertArrayEquals(h.silentMp3, (result as TtsRequestHandler.TtsResult.Ok).mp3)
        assertTrue(h.synthesizer.synthesizeCalls.isEmpty())
    }

    /**
     * 回归保护：防抖放弃（翻页/改语速连发时被更新请求取代）是**预期事件**，
     * 不是失败。历史上 `/api/tts` 少了这一支 `catch`，它落进 `catch (Exception)`
     * 被记成 ERROR，违反项目红线「被放弃的请求不记错误日志」。
     */
    @Test
    fun `防抖放弃 - 兜底静音且不记错误日志`() {
        val h = Harness()
        h.synthesizer.synthesizeError = DebounceDropException("被更新的朗读请求取代")

        LogManager.setDebugMode(true)
        try {
            LogManager.clear()

            val result = h.handle(text = "会被防抖丢弃的文本")

            assertArrayEquals(h.silentMp3, (result as TtsRequestHandler.TtsResult.Ok).mp3)
            assertTrue("防抖放弃仍须返回可播放静音", h.silentRequests.isNotEmpty())

            val errors = LogManager.logs.value.filter { it.level == "E" }
            assertTrue(
                "防抖放弃是预期事件，不应记错误日志。实际: ${errors.map { it.message }}",
                errors.isEmpty()
            )
            assertTrue(
                "应留下 debug 级别的防抖放弃记录，实际: " +
                    LogManager.logs.value.map { "${it.level}/${it.message}" },
                LogManager.logs.value.any { it.level == "D" && it.message.contains("防抖放弃") }
            )
        } finally {
            LogManager.setDebugMode(false)
            LogManager.clear()
        }
    }


    // ---------- 唱歌：本应用主动关闭，属策略取舍 ----------

    @Test
    fun `唱歌标签 - 返回BadRequest且文案说明是本应用取舍`() {
        val h = Harness(
            InMemoryTtsRequestConfig(
                TtsRequestConfig.Snapshot(styleControlEnabled = true, paragraphPauseDuration = 0)
            )
        )
        runBlocking {
            h.perVoiceStyle.setStyleTag(PRESET_VOICE_ID, "唱歌")
            h.perVoiceStyle.setStyleMode(PRESET_VOICE_ID, PerVoiceStyleConfig.MODE_TAG)
        }

        val result = h.handle(text = "好汉歌")

        assertTrue(result is TtsRequestHandler.TtsResult.BadRequest)
        val reason = (result as TtsRequestHandler.TtsResult.BadRequest).reason
        // 本应用主动关闭唱歌（听书场景），文案须说明这一点，避免用户误以为小米 API 不支持
        assertEquals("本应用不予支持唱歌模式", reason)
    }

    // ---------- 回归保护：真实失败仍然兜底 ----------

    @Test
    fun `真实合成失败 - 兜底静音原样返回`() {
        val h = Harness()
        h.synthesizer.synthesizeError = SynthesisException.UnknownError("boom")

        val result = h.handle(text = "会失败的文本")

        assertArrayEquals(h.silentMp3, (result as TtsRequestHandler.TtsResult.Ok).mp3)
    }
}
