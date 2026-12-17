package com.mimotts.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [TextPreprocessor] 单元测试。
 *
 * 覆盖 buildUserContent、buildCloneUserContent、applyStyleTag。
 * 全部为纯函数测试，无 I/O 依赖。
 */
class TextPreprocessorTest {

    // ========== buildUserContent ==========

    @Test
    fun `buildUserContent - null 指令无历史返回空串`() {
        assertEquals("", TextPreprocessor.buildUserContent(null, emptyList()))
    }

    @Test
    fun `buildUserContent - 空白指令无历史返回空串`() {
        assertEquals("", TextPreprocessor.buildUserContent("  ", emptyList()))
        assertEquals("", TextPreprocessor.buildUserContent("", emptyList()))
    }

    @Test
    fun `buildUserContent - 有指令无历史返回指令本身`() {
        assertEquals("温柔", TextPreprocessor.buildUserContent("温柔", emptyList()))
    }

    @Test
    fun `buildUserContent - 无指令有历史返回历史上下文`() {
        val result = TextPreprocessor.buildUserContent(null, listOf("段落一", "段落二"))
        assertTrue(result.contains("【1】段落一"))
        assertTrue(result.contains("【2】段落二"))
        assertTrue(result.contains("历史段落"))
        assertTrue(result.contains("请勿复述"))
    }

    @Test
    fun `buildUserContent - 有指令有历史返回指令加历史上下文`() {
        val result = TextPreprocessor.buildUserContent("开心", listOf("你好"))
        assertTrue(result.startsWith("开心"))
        assertTrue(result.contains("【1】你好"))
        assertTrue(result.contains("历史段落"))
    }

    @Test
    fun `buildUserContent - 多段历史按序编号`() {
        val result = TextPreprocessor.buildUserContent(null, listOf("甲", "乙", "丙"))
        assertTrue(result.contains("【1】甲"))
        assertTrue(result.contains("【2】乙"))
        assertTrue(result.contains("【3】丙"))
    }

    // ========== buildCloneUserContent ==========

    @Test
    fun `buildCloneUserContent - 委托给 buildUserContent`() {
        val instruction = "悲伤"
        val history = listOf("过去的事")
        assertEquals(
            TextPreprocessor.buildUserContent(instruction, history),
            TextPreprocessor.buildCloneUserContent(instruction, history)
        )
    }

    @Test
    fun `buildCloneUserContent - null 指令无历史返回空串`() {
        assertEquals("", TextPreprocessor.buildCloneUserContent(null, emptyList()))
    }

    // ========== applyStyleTag ==========

    @Test
    fun `applyStyleTag - 空全局标签返回原文`() {
        assertTagged("你好世界", TextPreprocessor.applyStyleTag("你好世界", ""), "你好世界")
    }

    @Test
    fun `applyStyleTag - 纯空白标签返回原文`() {
        assertTagged("你好", TextPreprocessor.applyStyleTag("你好", "   "), "你好")
    }

    @Test
    fun `applyStyleTag - 非括号标签自动补全半角括号`() {
        assertTagged("你好", TextPreprocessor.applyStyleTag("你好", "温柔"), "(温柔)你好")
    }

    @Test
    fun `applyStyleTag - 已有半角括号开头不重复注入`() {
        assertTagged("(温柔)你好", TextPreprocessor.applyStyleTag("(温柔)你好", "开心"), "(温柔)你好")
    }

    @Test
    fun `applyStyleTag - 已有全角括号开头不重复注入`() {
        assertTagged("（温柔）你好", TextPreprocessor.applyStyleTag("（温柔）你好", "开心"), "（温柔）你好")
    }

    @Test
    fun `applyStyleTag - 已有方括号开头不重复注入`() {
        assertTagged("[温柔]你好", TextPreprocessor.applyStyleTag("[温柔]你好", "开心"), "[温柔]你好")
    }

    @Test
    fun `applyStyleTag - 全角括号标签保留全角`() {
        assertTagged("你好", TextPreprocessor.applyStyleTag("你好", "（温柔）"), "（温柔）你好")
    }

    @Test
    fun `applyStyleTag - 唱歌中文标签返回不支持`() {
        assertTrue(TextPreprocessor.applyStyleTag("[唱歌]啦啦啦", "") is TextPreprocessor.TagApplyResult.SingingNotSupported)
    }

    @Test
    fun `applyStyleTag - 唱歌英文标签返回不支持`() {
        assertTrue(TextPreprocessor.applyStyleTag("[sing]la la la", "") is TextPreprocessor.TagApplyResult.SingingNotSupported)
    }

    @Test
    fun `applyStyleTag - 唱歌标签带空格返回不支持`() {
        assertTrue(TextPreprocessor.applyStyleTag("[ singing ]la la la", "") is TextPreprocessor.TagApplyResult.SingingNotSupported)
    }

    @Test
    fun `applyStyleTag - 非唱歌标签正常返回 Tagged`() {
        assertTagged("[旁白]你好", TextPreprocessor.applyStyleTag("[旁白]你好", ""), "[旁白]你好")
    }

    @Test
    fun `applyStyleTag - 文本开头空格后有标签不重复注入`() {
        assertTagged("  (温柔)你好", TextPreprocessor.applyStyleTag("  (温柔)你好", "开心"), "  (温柔)你好")
    }

    /** 断言 [result] 为 Tagged 且文本等于 [expected]，附带可读的失败消息 [label]。 */
    private fun assertTagged(label: String, result: TextPreprocessor.TagApplyResult, expected: String) {
        assertTrue("$label: 期望 Tagged 但得到 $result", result is TextPreprocessor.TagApplyResult.Tagged)
        assertEquals(label, expected, (result as TextPreprocessor.TagApplyResult.Tagged).text)
    }

    // ---- 朗读前清洗：图片/链接/标记（content_filter 的已知诱因） ----

    @Test
    fun `spokeableText - 插图标签整段不可朗读`() {
        // 这类行送合成会被服务端内容安全审核拒绝（HTTP 200 + content_filter、无音频）
        assertEquals("", TextPreprocessor.spokeableText("<img src=\"https://img.example.com/1.jpg\">"))
    }

    @Test
    fun `spokeableText - 内嵌 base64 的插图也不可朗读`() {
        assertEquals(
            "",
            TextPreprocessor.spokeableText("<img src=\"data:image/jpeg;base64,/9j/4AAQSkZJRgABAQAAAQ==\">"),
        )
    }

    @Test
    fun `spokeableText - 裸链接不可朗读`() {
        assertEquals("", TextPreprocessor.spokeableText("https://example.com/a.jpg"))
    }

    @Test
    fun `spokeableText - 标签与实体只剥标记、保留正文`() {
        assertEquals("他说：走吧。", TextPreprocessor.spokeableText("<p>他说：走吧。</p>"))
        assertEquals("你好世界", TextPreprocessor.spokeableText("你好&nbsp;世界"))
    }

    @Test
    fun `spokeableText - 正文里的比较符号与普通文本不受影响`() {
        // 「<」后不是字母，不是标签：不能误删
        assertEquals("1 < 2 且 3 > 2", TextPreprocessor.spokeableText("1 < 2 且 3 > 2"))
        // 前后空白照旧 trim（与空文本判断口径一致）
        assertEquals("普通一段话。", TextPreprocessor.spokeableText("  普通一段话。  "))
    }

    // ---- 带原文下标的清洗：系统 TTS 逐字区间依赖它 ----

    @Test
    fun `spokeableTextWithOrigins - 文本与原清洗结果逐字一致`() {
        val inputs = listOf(
            "<p>他说：走吧。</p>",
            "你好&nbsp;世界",
            "<img src=\"https://img.example.com/1.jpg\">",
            "https://example.com/a.jpg 正文",
            "  普通一段话。  ",
            "",
        )
        for (input in inputs) {
            assertEquals(
                "input=" + input,
                TextPreprocessor.spokeableText(input),
                TextPreprocessor.spokeableTextWithOrigins(input).text,
            )
        }
    }

    @Test
    fun `spokeableTextWithOrigins - 下标跳过被删掉的标记`() {
        val spoken = TextPreprocessor.spokeableTextWithOrigins("<p>你好</p>")

        assertEquals("你好", spoken.text)
        assertEquals(listOf(3, 4), spoken.origins.toList())
        assertEquals(9, spoken.sourceLength)
    }

    @Test
    fun `spokeableTextWithOrigins - 空串与纯标记没有保留字符`() {
        val empty = TextPreprocessor.spokeableTextWithOrigins("")
        assertEquals("", empty.text)
        assertEquals(0, empty.origins.size)

        val markup = TextPreprocessor.spokeableTextWithOrigins("<img src=\"x.png\">")
        assertEquals("", markup.text)
        assertEquals(0, markup.origins.size)
    }
}
