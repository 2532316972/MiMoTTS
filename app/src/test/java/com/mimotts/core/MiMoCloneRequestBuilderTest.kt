package com.mimotts.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MiMoCloneRequestBuilderTest {

    @Test
    fun `默认 styleInstruction 为空时 user content 为空串`() {
        val content = TextPreprocessor.buildCloneUserContent(
            styleInstruction = null,
            historyParagraphs = emptyList()
        )

        assertEquals("", content)
    }

    @Test
    fun `自定义 styleInstruction 非空时仅使用自定义指令`() {
        val content = TextPreprocessor.buildCloneUserContent(
            styleInstruction = "用低沉沙哑的男声朗读",
            historyParagraphs = emptyList()
        )

        assertTrue("应使用自定义指令", content.contains("低沉沙哑"))
        assertFalse("不应包含内置稳定指令", content.contains("音色稳定"))
    }

    @Test
    fun `历史段落为空时不输出历史段落提示`() {
        val content = TextPreprocessor.buildCloneUserContent(
            styleInstruction = null,
            historyParagraphs = emptyList()
        )

        assertFalse("空历史不应输出历史段落提示", content.contains("历史段落"))
    }

    @Test
    fun `非空历史段落时拼接到指令后并按顺序标号`() {
        val content = TextPreprocessor.buildCloneUserContent(
            styleInstruction = "稳定音色指令",
            historyParagraphs = listOf("第一段历史", "第二段历史")
        )

        assertTrue("应包含历史段落提示", content.contains("历史段落"))
        assertTrue("应包含第一段", content.contains("第一段历史"))
        assertTrue("应包含第二段", content.contains("第二段历史"))
        assertTrue("应先出现第一段再出现第二段",
            content.indexOf("第一段历史") < content.indexOf("第二段历史"))
    }

    @Test
    fun `预置音色无指令无历史时 user content 为空串`() {
        val content = TextPreprocessor.buildUserContent(
            styleInstruction = null,
            historyParagraphs = emptyList()
        )

        assertEquals("", content)
    }

    @Test
    fun `预置音色只带历史时不注入默认克隆指令`() {
        val content = TextPreprocessor.buildUserContent(
            styleInstruction = null,
            historyParagraphs = listOf("第一段历史")
        )

        assertTrue("应包含历史段落", content.contains("【1】第一段历史"))
        assertTrue("应包含历史段落提示", content.contains("历史段落"))
        assertFalse("不应包含克隆稳定指令", content.contains("参考音频"))
    }

    @Test
    fun `预置音色带历史时历史段落排在最后按顺序标号`() {
        val content = TextPreprocessor.buildUserContent(
            styleInstruction = null,
            historyParagraphs = listOf("段一", "段二", "段三")
        )

        assertTrue(content.indexOf("【1】段一") < content.indexOf("【2】段二"))
        assertTrue(content.indexOf("【2】段二") < content.indexOf("【3】段三"))
    }

}
