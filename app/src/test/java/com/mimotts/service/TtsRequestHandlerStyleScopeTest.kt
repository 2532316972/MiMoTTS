package com.mimotts.service

import com.mimotts.audio.AudioPipeline
import com.mimotts.audio.PcmSpeedConverter
import com.mimotts.core.InMemoryPerVoiceStyleConfig
import com.mimotts.core.InMemoryTtsRequestConfig
import com.mimotts.core.ParagraphHistory
import com.mimotts.core.PerVoiceStyleConfig
import com.mimotts.core.TtsRequestConfig
import com.mimotts.core.TtsSynthesizer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [TtsRequestHandler] 的风格作用域（scope）专项测试。
 *
 * 作用域取值此前是散落在判断点与 UI 里的裸字符串，只有 `ALL` 有常量。
 * 一旦某处拼错（如把 `HTTP` 写成 `HTTP_ONLY`），编译器不报错、日志无提示，
 * 用户选了「仅 HTTP 生效」后风格却完全不生效，且肉眼无从排查。
 *
 * 本类只覆盖 HTTP 路径（handler 唯一的真实调用方）：应用内方向的契约由
 * StyleResolverTest / StyleResolverAppSourceTest 锁定，避免保留无调用方的死分支。
 *
 * 这里锁定的契约：未知 / 拼写错误的取值**不得静默失效**，应退化为全部生效。
 */
class TtsRequestHandlerStyleScopeTest {

    private companion object {
        const val PRESET_VOICE_ID = "冰糖"
        const val STYLE_INSTRUCTION = "用慵懒御姐音朗读"
    }

    private class RecordingSynthesizer : TtsSynthesizer {
        /** 每次合成实际下发的风格指令 */
        val instructions = mutableListOf<String?>()

        override suspend fun synthesize(
            text: String,
            voice: String,
            format: String,
            styleInstruction: String?,
            historyParagraphs: List<String>
        ): ByteArray {
            instructions += styleInstruction
            return "wav".toByteArray()
        }

        override suspend fun synthesizeWithClone(
            text: String,
            cloneId: String,
            styleInstruction: String?,
            historyParagraphs: List<String>
        ): ByteArray = "wav".toByteArray()

        override suspend fun synthesizeWithVoiceDesign(
            text: String,
            voiceDescription: String,
            format: String
        ): ByteArray = "wav".toByteArray()
    }

    private class Harness {
        val perVoiceStyle = InMemoryPerVoiceStyleConfig()
        val synthesizer = RecordingSynthesizer()

        val handler = TtsRequestHandler(
            config = InMemoryTtsRequestConfig(
                TtsRequestConfig.Snapshot(styleControlEnabled = true, paragraphPauseDuration = 0)
            ),
            perVoiceStyle = perVoiceStyle,
            synthesizer = synthesizer,
            audioPipeline = AudioPipeline(
                wavDecoder = { it },
                pcmSpeedConverter = PcmSpeedConverter { pcm, _, _, _ -> pcm },
                mp3Encoder = { it },
            ),
            paragraphHistory = ParagraphHistory(),
            isCloneVoice = { false },
            resolveVoiceDisplayName = { it },
            fallbackSilentMp3 = { byteArrayOf() },
            pauseSilentMp3 = { byteArrayOf() },
        )

        fun setScope(scope: String) {
            runBlocking {
                perVoiceStyle.setStyleInstruction(PRESET_VOICE_ID, STYLE_INSTRUCTION)
                perVoiceStyle.setStyleMode(PRESET_VOICE_ID, PerVoiceStyleConfig.MODE_NATURAL)
                perVoiceStyle.setStyleScope(PRESET_VOICE_ID, scope)
            }
        }

        fun handle() = runBlocking {
            handler.handle(
                TtsRequestHandler.TtsRequest(
                    text = "测试文本",
                    voice = PRESET_VOICE_ID,
                    speed = 10,
                )
            )
        }
    }

    @Test
    fun `作用域ALL - HTTP请求应用风格`() {
        val h = Harness().apply { setScope(PerVoiceStyleConfig.SCOPE_ALL) }

        h.handle()

        assertEquals(listOf(STYLE_INSTRUCTION), h.synthesizer.instructions)
    }

    @Test
    fun `作用域HTTP_ONLY - HTTP请求应用风格`() {
        val h = Harness().apply { setScope(PerVoiceStyleConfig.SCOPE_HTTP_ONLY) }

        h.handle()

        assertEquals(listOf(STYLE_INSTRUCTION), h.synthesizer.instructions)
    }

    @Test
    fun `作用域APP_ONLY - HTTP请求不应用风格`() {
        val h = Harness().apply { setScope(PerVoiceStyleConfig.SCOPE_APP_ONLY) }

        h.handle()

        assertEquals(listOf(""), h.synthesizer.instructions)
    }

    @Test
    fun `未知作用域取值 - HTTP请求仍应用风格而不是静默失效`() {
        // 模拟将来某处拼错（如把 HTTP_ONLY 写成 HTTP、或大小写写成 http_only）
        val h = Harness().apply { setScope("HTTP") }

        h.handle()

        assertEquals(
            "未知取值若静默失效，用户会看到「选了风格却不生效」且无从排查",
            listOf(STYLE_INSTRUCTION),
            h.synthesizer.instructions
        )
    }

}
