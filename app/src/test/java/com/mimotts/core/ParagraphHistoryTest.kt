package com.mimotts.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ParagraphHistoryTest {

    @Test
    fun `record 单段后 getHistory 返回该段`() {
        val history = ParagraphHistory()

        history.record("voice-1", "第一段内容")

        assertEquals(listOf("第一段内容"), history.getHistory("voice-1"))
    }

    @Test
    fun `不同 voiceId 历史相互隔离`() {
        val history = ParagraphHistory()

        history.record("voice-A", "段落A1")
        history.record("voice-B", "段落B1")

        assertEquals(listOf("段落A1"), history.getHistory("voice-A"))
        assertEquals(listOf("段落B1"), history.getHistory("voice-B"))
    }

    @Test
    fun `getHistory 未记录的 voiceId 返回空列表`() {
        val history = ParagraphHistory()

        val result = history.getHistory("never-recorded")

        assertTrue(result.isEmpty())
    }

    @Test
    fun `超过最大段数时 FIFO 滚动只保留最后 maxParagraphs 段`() {
        val history = ParagraphHistory(maxParagraphs = 3)

        history.record("v", "段1")
        history.record("v", "段2")
        history.record("v", "段3")
        history.record("v", "段4")

        assertEquals(listOf("段2", "段3", "段4"), history.getHistory("v"))
    }

    @Test
    fun `连续记录相同文本只保留一条`() {
        val history = ParagraphHistory()

        history.record("v", "同一段")
        history.record("v", "同一段")

        assertEquals(listOf("同一段"), history.getHistory("v"))
    }

    @Test
    fun `超过 TTL 的历史段不再返回`() {
        var now = 1_000L
        val history = ParagraphHistory(nowMillis = { now })

        history.record("v", "段1")
        now += 10 * 60 * 1000L + 1

        assertTrue(history.getHistory("v").isEmpty())
    }

    @Test
    fun `TTL 内的历史段正常返回`() {
        var now = 1_000L
        val history = ParagraphHistory(nowMillis = { now })

        history.record("v", "段1")
        now += 10 * 60 * 1000L - 1

        assertEquals(listOf("段1"), history.getHistory("v"))
    }

    @Test
    fun `段落超过字符限制时截断为段尾内容并以省略号开头`() {
        val longText = "aaaaaaaa" + "bbbbbbbb".repeat(36) + "cccccccc"
        val history = ParagraphHistory(maxParagraphs = 5, maxCharsPerParagraph = 100)

        history.record("v", longText)

        val result = history.getHistory("v")
        assertEquals(1, result.size)
        assertTrue("截断后长度不应超过 maxCharsPerParagraph", result[0].length <= 100)
        assertTrue("截断后应以省略号开头", result[0].startsWith("…"))
        assertTrue("应保留段尾而非段头", result[0].contains("cccccccc"))
        assertTrue("段头不应保留", !result[0].contains("aaaaaaaa"))
    }

    @Test
    fun `超长段落按句边界截断保留最后一句完整句`() {
        val longText = "开头铺垫句。" + "中间过渡句。".repeat(20) + "结尾情绪句。"
        val history = ParagraphHistory(maxParagraphs = 5, maxCharsPerParagraph = 100)

        history.record("v", longText)

        assertEquals(listOf("…结尾情绪句。"), history.getHistory("v"))
    }
}
