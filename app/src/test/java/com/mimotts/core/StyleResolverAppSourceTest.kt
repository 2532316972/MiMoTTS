package com.mimotts.core

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 应用内合成（App 自己点朗读）的风格路径单元测试。
 *
 * 这一段此前由独立的 [AppStyleResolver] 承载；该类已并入 [StyleResolver]
 * （取快照 + 决策合并为一个入口），因此用例改为直接调 [StyleResolver.resolveForVoice]。
 *
 * 覆盖：三种作用域在「应用内」来源下的表现、全局总开关、没有 voiceId 的文字设计音色。
 */
class StyleResolverAppSourceTest {

    private val perVoiceStyle = InMemoryPerVoiceStyleConfig()

    private suspend fun prepare(
        scope: String = PerVoiceStyleConfig.SCOPE_ALL,
        mode: Int = PerVoiceStyleConfig.MODE_NATURAL,
        instruction: String = "温柔",
        director: String = "",
    ) {
        perVoiceStyle.setStyleScope("冰糖", scope)
        perVoiceStyle.setStyleMode("冰糖", mode)
        perVoiceStyle.setStyleInstruction("冰糖", instruction)
        perVoiceStyle.setStyleDirector("冰糖", director)
    }

    private suspend fun resolve(
        voiceId: String? = "冰糖",
        globalEnabled: Boolean = true,
        text: String = "测试"
    ) = StyleResolver.resolveForVoice(
        text = text,
        voiceId = voiceId,
        styleControlEnabled = globalEnabled,
        source = StyleResolver.StyleSource.APP,
        perVoiceStyle = perVoiceStyle,
    )

    @Test
    fun `作用域ALL - 应用内合成应用风格`() = runTest {
        prepare(scope = PerVoiceStyleConfig.SCOPE_ALL)

        val d = resolve()

        assertEquals("温柔", d.styleInstruction)
        assertEquals("测试", d.text)
    }

    @Test
    fun `作用域APP_ONLY - 应用内合成应用风格`() = runTest {
        prepare(scope = PerVoiceStyleConfig.SCOPE_APP_ONLY)

        assertEquals("温柔", resolve().styleInstruction)
    }

    @Test
    fun `作用域HTTP_ONLY - 应用内合成不应用风格`() = runTest {
        // 反过来证明这确实是「应用内」的那条路径
        prepare(scope = PerVoiceStyleConfig.SCOPE_HTTP_ONLY)

        val d = resolve()

        assertEquals("", d.styleInstruction)
        assertEquals("测试", d.text)
    }

    @Test
    fun `全局总开关关闭 - 应用内合成不应用风格`() = runTest {
        prepare()

        assertEquals("", resolve(globalEnabled = false).styleInstruction)
    }

    @Test
    fun `文字设计音色没有voiceId - 不应用任何风格`() = runTest {
        prepare()

        val d = resolve(voiceId = null)

        assertEquals("测试", d.text)
        assertEquals("", d.styleInstruction)
    }

    @Test
    fun `导演模式 - 应用内合成下发导演指令而非自然语言`() = runTest {
        prepare(
            mode = PerVoiceStyleConfig.MODE_DIRECTOR,
            instruction = "用温柔的声音读",
            director = "【角色】说书人\n\n【场景】深夜"
        )

        assertEquals("【角色】说书人\n\n【场景】深夜", resolve().styleInstruction)
    }

    @Test
    fun `标签模式 - 应用内合成只注入标签不下发指令`() = runTest {
        prepare(mode = PerVoiceStyleConfig.MODE_TAG, instruction = "残留指令")
        perVoiceStyle.setStyleTag("冰糖", "治愈")

        val d = resolve()

        assertEquals("(治愈)测试", d.text)
        assertEquals("", d.styleInstruction)
    }
}
