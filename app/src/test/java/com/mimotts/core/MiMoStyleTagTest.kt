package com.mimotts.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MiMoStyleTagTest {

    private fun tagged(text: String, tag: String = ""): String? =
        when (val result = TextPreprocessor.applyStyleTag(text, tag)) {
            is TextPreprocessor.TagApplyResult.Tagged -> result.text
            TextPreprocessor.TagApplyResult.SingingNotSupported -> null
        }

    @Test
    fun `全局标签为空时文本原样返回`() {
        assertEquals("原文内容", tagged("原文内容"))
    }

    @Test
    fun `全局标签未带括号时自动补全半角括号前置`() {
        assertEquals("(温柔)原文内容", tagged("原文内容", "温柔"))
    }

    @Test
    fun `全局标签自带括号时保持原样`() {
        assertEquals("（东北话）原文内容", tagged("原文内容", "（东北话）"))
    }

    @Test
    fun `文本已以标签起始符开头时跳过全局注入`() {
        assertEquals("(愤怒)原文内容", tagged("(愤怒)原文内容", "温柔"))
        assertEquals("（原文内容", tagged("（原文内容", "温柔"))
        assertEquals("[原文内容", tagged("[原文内容", "温柔"))
    }

    @Test
    fun `唱歌标签一律拒绝（预置与克隆均不允许）`() {
        val preset = TextPreprocessor.applyStyleTag("歌词内容", "(唱歌)")
        val clone = TextPreprocessor.applyStyleTag("歌词内容", "(唱歌)")
        assertTrue(preset is TextPreprocessor.TagApplyResult.SingingNotSupported)
        assertTrue(clone is TextPreprocessor.TagApplyResult.SingingNotSupported)
    }

    @Test
    fun `用户文本自带的唱歌标签同样拒绝`() {
        val result = TextPreprocessor.applyStyleTag("(sing)歌词内容")
        assertTrue(result is TextPreprocessor.TagApplyResult.SingingNotSupported)
    }

    @Test
    fun `识别全角括号与唱歌等效取值`() {
        val fullWidth = TextPreprocessor.applyStyleTag("（singing）歌词")
        val bracket = TextPreprocessor.applyStyleTag("[唱歌]歌词")
        assertTrue(fullWidth is TextPreprocessor.TagApplyResult.SingingNotSupported)
        assertTrue(bracket is TextPreprocessor.TagApplyResult.SingingNotSupported)
    }

    @Test
    fun `识别组合标签中的唱歌标记`() {
        val result = TextPreprocessor.applyStyleTag("(温柔 唱歌)歌词")
        assertTrue(result is TextPreprocessor.TagApplyResult.SingingNotSupported)
    }

    @Test
    fun `非唱歌标签正常合成`() {
        assertEquals("(温柔)原文内容", tagged("原文内容", "温柔"))
    }
}
