package com.mimotts.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [StyleResolver] 单元测试。
 *
 * 覆盖：全局总开关、三种作用域 × 请求来源、三种模式取哪份指令、唱歌标签拒绝、未知作用域退化。
 */
class StyleResolverTest {

    private fun snapshot(
        instruction: String = "温柔",
        director: String = "【角色】说书人\n\n【场景】深夜",
        tag: String = "治愈",
        scope: String = PerVoiceStyleConfig.SCOPE_ALL,
        mode: Int = PerVoiceStyleConfig.MODE_NATURAL,
    ) = PerVoiceStyleConfig.StyleSnapshot(
        styleInstruction = instruction,
        styleDirector = director,
        styleTag = tag,
        styleScope = scope,
        styleMode = mode,
    )

    private fun resolve(
        snapshot: PerVoiceStyleConfig.StyleSnapshot,
        text: String = "测试",
        enabled: Boolean = true,
        source: StyleResolver.StyleSource = StyleResolver.StyleSource.EXTERNAL,
    ) = StyleResolver.resolve(text, snapshot, enabled, source)

    // ── 总开关 ──

    @Test
    fun `总开关关闭 - 文本与指令均不应用`() {
        val d = resolve(snapshot(), enabled = false)

        assertEquals("测试", d.text)
        assertEquals("", d.styleInstruction)
        assertNull(d.rejectedReason)
    }

    @Test
    fun `总开关开启 - 应用风格`() {
        val d = resolve(snapshot(), enabled = true)

        assertEquals("温柔", d.styleInstruction)
    }

    // ── 作用域 ──

    @Test
    fun `作用域ALL - HTTP与应用内均生效`() {
        val http = resolve(snapshot(scope = PerVoiceStyleConfig.SCOPE_ALL), source = StyleResolver.StyleSource.EXTERNAL)
        val app = resolve(snapshot(scope = PerVoiceStyleConfig.SCOPE_ALL), source = StyleResolver.StyleSource.APP)

        assertEquals("温柔", http.styleInstruction)
        assertEquals("温柔", app.styleInstruction)
    }

    @Test
    fun `作用域HTTP_ONLY - 仅HTTP请求生效`() {
        val http = resolve(snapshot(scope = PerVoiceStyleConfig.SCOPE_HTTP_ONLY), source = StyleResolver.StyleSource.EXTERNAL)
        val app = resolve(snapshot(scope = PerVoiceStyleConfig.SCOPE_HTTP_ONLY), source = StyleResolver.StyleSource.APP)

        assertEquals("温柔", http.styleInstruction)
        assertEquals("", app.styleInstruction)
        assertEquals("测试", app.text)
    }

    @Test
    fun `作用域APP_ONLY - 仅应用内合成生效`() {
        val http = resolve(snapshot(scope = PerVoiceStyleConfig.SCOPE_APP_ONLY), source = StyleResolver.StyleSource.EXTERNAL)
        val app = resolve(snapshot(scope = PerVoiceStyleConfig.SCOPE_APP_ONLY), source = StyleResolver.StyleSource.APP)

        assertEquals("", http.styleInstruction)
        assertEquals("测试", http.text)
        assertEquals("温柔", app.styleInstruction)
    }

    @Test
    fun `未知作用域 - 退化为全部生效并给出告警`() {
        val d = resolve(snapshot(scope = "ALL_ONLINE"), source = StyleResolver.StyleSource.APP)

        assertEquals("温柔", d.styleInstruction)
        assertNotNull(d.scopeWarning)
        assertTrue(d.scopeWarning!!.contains("未知风格作用域"))
    }

    // ── 三种模式 ──

    @Test
    fun `自然语言模式 - 只下发自然语言指令不注入标签`() {
        val d = resolve(snapshot(mode = PerVoiceStyleConfig.MODE_NATURAL))

        assertEquals("测试", d.text)
        assertEquals("温柔", d.styleInstruction)
    }

    @Test
    fun `导演模式 - 只下发导演指令不注入标签`() {
        val director = "【角色】说书人\n\n【场景】深夜\n\n【指导】语速放缓"
        val d = resolve(snapshot(director = director, mode = PerVoiceStyleConfig.MODE_DIRECTOR))

        assertEquals("测试", d.text)
        assertEquals(director, d.styleInstruction)
    }

    @Test
    fun `导演模式 - 不会误用自然语言指令`() {
        // 两种模式的指令分开存放：导演模式下自然语言内容不得被下发
        val d = resolve(
            snapshot(instruction = "用温柔的声音读", director = "【角色】说书人", mode = PerVoiceStyleConfig.MODE_DIRECTOR)
        )

        assertEquals("【角色】说书人", d.styleInstruction)
    }

    @Test
    fun `自然语言模式 - 不会误用导演指令`() {
        val d = resolve(
            snapshot(instruction = "用温柔的声音读", director = "【角色】说书人", mode = PerVoiceStyleConfig.MODE_NATURAL)
        )

        assertEquals("用温柔的声音读", d.styleInstruction)
    }

    @Test
    fun `标签模式 - 只注入标签不下发指令`() {
        val d = resolve(snapshot(mode = PerVoiceStyleConfig.MODE_TAG))

        assertEquals("(治愈)测试", d.text)
        assertEquals("", d.styleInstruction)
    }

    @Test
    fun `标签模式 - 两份指令残留内容都不会下发`() {
        val d = resolve(
            snapshot(instruction = "残留的自然语言", director = "残留的导演指令", mode = PerVoiceStyleConfig.MODE_TAG)
        )

        assertEquals("", d.styleInstruction)
        assertEquals("(治愈)测试", d.text)
    }

    // ── 唱歌标签 ──

    @Test
    fun `标签模式 - 唱歌标签被拒绝`() {
        val d = resolve(snapshot(tag = "唱歌", mode = PerVoiceStyleConfig.MODE_TAG))

        assertNotNull(d.rejectedReason)
        assertEquals(StyleResolver.REJECT_SINGING, d.rejectedReason)
    }

    @Test
    fun `非标签模式 - 唱歌标签不会被注入也不拒绝`() {
        val d = resolve(snapshot(tag = "唱歌", mode = PerVoiceStyleConfig.MODE_NATURAL))

        assertNull(d.rejectedReason)
        assertEquals("测试", d.text)
    }
}
