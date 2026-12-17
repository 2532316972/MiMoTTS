package com.mimotts.core.prefetch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [PrefetchTextProcessor] 单元测试：分段规则、归一化、LCS 相似度、目录名哈希。
 *
 * 分段规则是「预制能对上阅读 App 请求」的根基，短行合并与空行处理在此锁定。
 */
class PrefetchTextProcessorTest {

    // ---- splitTextByNewline ----

    @Test
    fun `按换行切分并过滤空行与首尾空白`() {
        val content = "　　第一段内容。\n\n　　第二段内容。\r\n第三段\r第四段\n"
        val segments = PrefetchTextProcessor.splitTextByNewline(content)
        assertEquals(listOf("第一段内容。", "第二段内容。", "第三段", "第四段"), segments)
    }

    @Test
    fun `绝不合并短行 - 短段落独立成段`() {
        // 参考实现踩过的坑：合并短行会让「但是」「……」这类段永远匹配不上
        val segments = PrefetchTextProcessor.splitTextByNewline("前一段。\n但是\n……\n后一段。")
        assertEquals(listOf("前一段。", "但是", "……", "后一段。"), segments)
    }

    @Test
    fun `空内容返回空列表`() {
        assertTrue(PrefetchTextProcessor.splitTextByNewline("").isEmpty())
        assertTrue(PrefetchTextProcessor.splitTextByNewline("\n\n  \n").isEmpty())
    }

    // ---- stripUnspokenMarkup / 图片段 ----

    @Test
    fun `插图行整段丢弃 - 不当作可合成段落`() {
        // 章节正文里的插图原样是 <img src="…">，送合成会被内容安全审核拒绝
        val content = "正文一。\n<img src=\"https://img.example.com/1.jpg\">\n正文二。"
        assertEquals(
            listOf("正文一。", "正文二。"),
            PrefetchTextProcessor.splitTextByNewline(content),
        )
    }

    @Test
    fun `内嵌 base64 的插图行也整段丢弃`() {
        val content = "<img src=\"data:image/jpeg;base64,/9j/4AAQSkZJRgABAQAAAQ==\">\n正文。"
        assertEquals(listOf("正文。"), PrefetchTextProcessor.splitTextByNewline(content))
    }

    @Test
    fun `裸链接行整段丢弃`() {
        assertEquals(
            listOf("正文。"),
            PrefetchTextProcessor.splitTextByNewline("https://example.com/a.jpg\n正文。"),
        )
    }

    @Test
    fun `标签包住正文时只保留正文`() {
        assertEquals("他说：走吧。", PrefetchTextProcessor.stripUnspokenMarkup("<p>他说：走吧。</p>"))
    }

    @Test
    fun `HTML 实体被剥离 - 只剩实体标记的行整段丢弃`() {
        assertEquals("你好世界", PrefetchTextProcessor.stripUnspokenMarkup("你好&nbsp;世界"))
        assertTrue(PrefetchTextProcessor.splitTextByNewline("&nbsp;").isEmpty())
    }

    @Test
    fun `正文里的比较符号不被误删`() {
        // 「<」后不是字母，不是标签，必须原样保留
        assertEquals("1 < 2 且 3 > 2", PrefetchTextProcessor.stripUnspokenMarkup("1 < 2 且 3 > 2"))
    }

    @Test
    fun `纯标点段落仍保留 - 分段规则不变`() {
        // 本次只剥标记，不动「短行/纯标点独立成段」的既有语义
        assertEquals(
            listOf("前一段。", "……", "后一段。"),
            PrefetchTextProcessor.splitTextByNewline("前一段。\n……\n后一段。"),
        )
    }

    // ---- contentWithTitle ----

    @Test
    fun `章节标题拼为第一段`() {
        val content = PrefetchTextProcessor.contentWithTitle("第一章 起点", "　　正文开始。\n　　继续。")
        val segments = PrefetchTextProcessor.splitTextByNewline(content)
        assertEquals(listOf("第一章 起点", "正文开始。", "继续。"), segments)
    }

    @Test
    fun `标题为空时原样返回正文`() {
        assertEquals("正文", PrefetchTextProcessor.contentWithTitle("  ", "正文"))
    }

    // ---- normalizeText ----

    @Test
    fun `归一化去除空白全角空格标点并转小写`() {
        assertEquals("abc123你好", PrefetchTextProcessor.normalizeText("  ABC　　，。123 你好！ "))
        assertEquals("hello", PrefetchTextProcessor.normalizeText("He, llo……"))
    }

    @Test
    fun `归一化后相等的文本判定为完全命中`() {
        // 预制段首带全角空格缩进，阅读请求不带，归一化后必须相等
        val stored = PrefetchTextProcessor.normalizeText("　　上古之人，春秋皆度百岁。")
        val query = PrefetchTextProcessor.normalizeText("上古之人春秋皆度百岁")
        assertEquals(1.0, PrefetchTextProcessor.calculateMatchScore(stored, query), 1e-9)
    }

    // ---- LCS 与相似度 ----

    @Test
    fun `LCS 基本用例`() {
        assertEquals(3, PrefetchTextProcessor.lcsLength("abcde", "ace"))
        assertEquals(0, PrefetchTextProcessor.lcsLength("abc", "xyz"))
        assertEquals(5, PrefetchTextProcessor.lcsLength("上下五千年", "上下五千年"))
    }

    @Test
    fun `相似度相等为1否则按LCS比例`() {
        assertEquals(1.0, PrefetchTextProcessor.calculateMatchScore("同一句话", "同一句话"), 1e-9)
        // "abcde" vs "ace"：LCS=3，max=5 → 0.6
        assertEquals(0.6, PrefetchTextProcessor.calculateMatchScore("abcde", "ace"), 1e-9)
        assertEquals(0.0, PrefetchTextProcessor.calculateMatchScore("", "abc"), 1e-9)
    }

    @Test
    fun `单字改动仍高于直接命中阈值`() {
        // 26 字长句仅 1 字之差：LCS=25，score≈0.96 ≥ 0.95（短句 1 字之差达不到阈值）
        val a = PrefetchTextProcessor.normalizeText("夜色像一层薄薄的青纱缓缓地笼罩了整片寂静的山谷与村庄")
        val b = PrefetchTextProcessor.normalizeText("夜色像一层薄薄的青纱缓缓地笼罩着整片寂静的山谷与村庄")
        assertTrue(PrefetchTextProcessor.calculateMatchScore(a, b) >= PrefetchTextProcessor.SCORE_EXACT)
    }

    @Test
    fun `长度上界剪枝 - 不可能达到阈值时返回值低于阈值`() {
        val short = "短句"
        val long = "这是一段非常长的完全不同的文本内容，与短句没有任何公共子序列可言"
        assertTrue(PrefetchTextProcessor.lcsUpperBoundScore(short, long) < PrefetchTextProcessor.SCORE_VARIANT)
    }

    // ---- 变体匹配 ----

    @Test
    fun `变体匹配 - 去标点去空白后相等`() {
        val stored = "“你好，”他说。"
        assertEquals("你好他说", PrefetchTextProcessor.variantNoPunctuation(stored))
        assertEquals("“你好，”他说。", PrefetchTextProcessor.variantNoWhitespace("“你 好，”他说。"))
        assertEquals("你好他说。", PrefetchTextProcessor.variantNoWhitespace("你好 他说。"))
        assertEquals("你好他说", PrefetchTextProcessor.variantStripped("“你 好，”他说。"))
    }

    // ---- segmentId / safeDirName ----

    @Test
    fun `segmentId 零填充序号`() {
        assertEquals("seg_001", PrefetchTextProcessor.segmentId(0))
        assertEquals("seg_042", PrefetchTextProcessor.segmentId(41))
        assertEquals("seg_1000", PrefetchTextProcessor.segmentId(999))
    }

    @Test
    fun `safeDirName 对中文名生成16位hex且幂等`() {
        val hashed = PrefetchTextProcessor.safeDirName("https://example.com/book/106562/?a=1")
        assertTrue(hashed.matches(Regex("^[a-f0-9]{16}$")))
        assertEquals(hashed, PrefetchTextProcessor.safeDirName(hashed))
        assertEquals(hashed, PrefetchTextProcessor.safeDirName(hashed.uppercase()))
        assertEquals("unknown", PrefetchTextProcessor.safeDirName(""))
    }

    @Test
    fun `safeDirName 不同输入不同哈希`() {
        val a = PrefetchTextProcessor.safeDirName("book-a")
        val b = PrefetchTextProcessor.safeDirName("book-b")
        assertTrue(a != b)
    }
}
