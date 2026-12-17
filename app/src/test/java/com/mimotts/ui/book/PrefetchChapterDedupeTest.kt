package com.mimotts.ui.book

import com.mimotts.core.prefetch.LegadoWebClient
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 章节目录去重（[dedupeChaptersByUrl]）口径测试。
 *
 * 缺陷背景：章节页 LazyColumn 以章节 `url` 为 key，阅读侧书源/目录数据损坏时
 * 同一份目录里会混进两条相同 url，Compose 直接抛「key was already used」崩溃
 * ——用户感知是「这本书一点开就闪退，再也进不去」。去重必须保首次出现
 * （同一 url 的两条章节指向同一个正文），且单条/空列表原样返回。
 */
class PrefetchChapterDedupeTest {

    private fun chapter(index: Int, title: String, url: String) =
        LegadoWebClient.LegadoChapter(index = index, title = title, url = url)

    @Test
    fun `重复url保首次出现 丢掉后面重复的`() {
        val chapters = listOf(
            chapter(0, "第一章", "https://a/1"),
            chapter(1, "第二章", "https://a/2"),
            chapter(2, "第一章(重复)", "https://a/1"),
            chapter(3, "第三章", "https://a/3"),
            chapter(4, "第二章(重复)", "https://a/2"),
        )
        val deduped = dedupeChaptersByUrl(chapters)
        assertEquals(listOf("https://a/1", "https://a/2", "https://a/3"), deduped.map { it.url })
        // 保的是首次出现的记录（标题为证）
        assertEquals("第一章", deduped[0].title)
        assertEquals("第二章", deduped[1].title)
    }

    @Test
    fun `全部重复时只留一条`() {
        val chapters = listOf(
            chapter(0, "第一章", "https://a/1"),
            chapter(1, "第一章镜像", "https://a/1"),
            chapter(2, "第一章镜像2", "https://a/1"),
        )
        assertEquals(1, dedupeChaptersByUrl(chapters).size)
    }

    @Test
    fun `无重复时原样返回不丢章`() {
        val chapters = listOf(
            chapter(0, "第一章", "https://a/1"),
            chapter(1, "第二章", "https://a/2"),
        )
        assertEquals(chapters, dedupeChaptersByUrl(chapters))
    }

    @Test
    fun `空目录与单章原样返回`() {
        assertEquals(emptyList<LegadoWebClient.LegadoChapter>(), dedupeChaptersByUrl(emptyList()))
        val one = listOf(chapter(0, "第一章", "https://a/1"))
        assertEquals(one, dedupeChaptersByUrl(one))
    }
}
