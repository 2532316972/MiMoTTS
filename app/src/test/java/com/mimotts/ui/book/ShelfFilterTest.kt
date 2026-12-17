package com.mimotts.ui.book

import com.mimotts.core.prefetch.LegadoWebClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 书架找书：分类筛选 + 关键词搜索的纯函数口径。
 *
 * 这两个函数是「书架一多就找不到书」的唯一解药，行为必须稳：
 * 分类走阅读的 `Book.group` 位掩码（一本书可属多个分类），搜索走书名/作者。
 */
class ShelfFilterTest {

    private fun book(
        name: String,
        author: String = "",
        group: Long = 0L,
    ) = LegadoWebClient.LegadoBook(
        name = name,
        author = author,
        bookUrl = "book://$name",
        coverUrl = "",
        totalChapterNum = 10,
        durChapterIndex = 0,
        durChapterTitle = "",
        group = group,
    )

    @Test
    fun `分类筛选 - 顺序固定为 全部 未分类 各分类升序`() {
        val books = listOf(
            book("甲", group = 1L),   // 位 0
            book("乙", group = 4L),   // 位 2
            book("丙", group = 0L),   // 未分类
            book("丁", group = 3L),   // 位 0 + 位 1
        )
        val filters = buildShelfGroupFilters(books, mapOf(0 to "修仙"))
        assertEquals("全部", filters[0].label)
        assertTrue(filters[0].all)
        assertEquals("未分类", filters[1].label)
        assertEquals("修仙", filters[2].label)
        assertEquals("分类 2", filters[3].label)
        assertEquals("分类 3", filters[4].label)
    }

    @Test
    fun `分类筛选 - 计数按位累加 一本书可计入多个分类`() {
        val books = listOf(
            book("甲", group = 3L),  // 位 0 与位 1 都算
            book("乙", group = 1L),
            book("丙", group = 0L),
        )
        val filters = buildShelfGroupFilters(books, emptyMap())
        assertEquals(3, filters.first { it.label == "全部" }.count)
        assertEquals(1, filters.first { it.label == "未分类" }.count)
        assertEquals(2, filters.first { it.label == "分类 1" }.count)
        assertEquals(1, filters.first { it.label == "分类 2" }.count)
    }

    @Test
    fun `分类筛选 - 没有未分类的书时不出未分类项`() {
        val filters = buildShelfGroupFilters(listOf(book("甲", group = 1L)), emptyMap())
        assertTrue(filters.none { it.label == "未分类" })
    }

    @Test
    fun `分类筛选 - 空书架不产生任何项`() {
        assertTrue(buildShelfGroupFilters(emptyList(), emptyMap()).isEmpty())
    }

    @Test
    fun `过滤 - 全部原样返回`() {
        val books = listOf(book("甲", group = 1L), book("乙"))
        val all = buildShelfGroupFilters(books, emptyMap()).first()
        assertEquals(books, filterBooksByGroup(books, all))
        assertEquals(books, filterBooksByGroup(books, null))
    }

    @Test
    fun `过滤 - 未分类只留 group 为 0 的书`() {
        val books = listOf(book("甲", group = 1L), book("乙", group = 0L))
        val filters = buildShelfGroupFilters(books, emptyMap())
        val ungrouped = filters.first { it.label == "未分类" }
        assertEquals(listOf("乙"), filterBooksByGroup(books, ungrouped).map { it.name })
    }

    @Test
    fun `过滤 - 具体分类按位与 多分类的书都命中`() {
        val books = listOf(
            book("甲", group = 1L),
            book("乙", group = 2L),
            book("丙", group = 3L),
            book("丁", group = 0L),
        )
        val filters = buildShelfGroupFilters(books, emptyMap())
        val bit0 = filters.first { it.bitIndex == 0 }
        assertEquals(listOf("甲", "丙"), filterBooksByGroup(books, bit0).map { it.name })
    }

    @Test
    fun `搜索 - 书名或作者包含关键词 大小写不敏感`() {
        val books = listOf(
            book("Perfect World", author = "辰东"),
            book("遮天", author = "辰东"),
            book("斗破苍穹", author = "天蚕土豆"),
        )
        assertEquals(listOf("Perfect World"), searchBooks(books, "perfect").map { it.name })
        assertEquals(listOf("Perfect World", "遮天"), searchBooks(books, "辰东").map { it.name })
    }

    @Test
    fun `搜索 - 空关键词原样返回 空格也算空`() {
        val books = listOf(book("甲"), book("乙"))
        assertEquals(books, searchBooks(books, ""))
        assertEquals(books, searchBooks(books, "   "))
    }

    @Test
    fun `组合 - 先分类后搜索`() {
        val books = listOf(
            book("遮天", author = "辰东", group = 1L),
            book("完美世界", author = "辰东", group = 1L),
            book("斗破苍穹", author = "天蚕土豆", group = 2L),
        )
        val filters = buildShelfGroupFilters(books, emptyMap())
        val bit0 = filters.first { it.bitIndex == 0 }
        val result = searchBooks(filterBooksByGroup(books, bit0), "完美")
        assertEquals(listOf("完美世界"), result.map { it.name })
    }
}
