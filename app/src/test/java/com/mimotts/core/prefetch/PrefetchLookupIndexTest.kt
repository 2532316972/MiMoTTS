package com.mimotts.core.prefetch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * [PrefetchLookupIndex] 单元测试：查表匹配算法与本地预制库派生。
 *
 * 这个模块原先埋在 [PrefetchBookManager] 里（匹配算法、索引结构、离线库派生
 * 混在任务编排中间），单独抽出来后可以**不启动任何任务**直接验证匹配规则：
 * 精确等值、相似度、变体、音色过滤、磁盘为准的收录判据。
 */
class PrefetchLookupIndexTest {

    private fun index(
        bookId: String = "book-1",
        chapterId: String = "ch-1",
        chapterTitle: String = "第一章",
        voiceId: String = "冰糖",
        chapterIndex: Int? = 0,
        segments: List<PrefetchSegment>,
    ) = PrefetchChapterIndex(
        bookId = bookId,
        bookName = "测试书",
        chapterId = chapterId,
        chapterTitle = chapterTitle,
        voiceId = voiceId,
        speed = 10,
        chapterIndex = chapterIndex,
        content = segments.joinToString("\n") { it.text },
        segments = segments,
        metadata = PrefetchIndexMetadata(segments.size, segments.size, "2026-01-01", "2026-01-01", "COMPLETED"),
    )

    private fun seg(
        id: String,
        text: String,
        fileSize: Long = 100,
        error: String? = null,
        voiceId: String? = null,
    ) = PrefetchSegment(id, text, "audio/$id.mp3", fileSize, "2026-01-01", error, voiceId)

    /** 构造一个收录了给定段落的索引（磁盘清单与 fileSize 一致） */
    private fun indexWith(vararg segments: PrefetchSegment): PrefetchLookupIndex {
        val index = PrefetchLookupIndex()
        val ch = index(bookId = "book-1", chapterId = "ch-1", segments = segments.toList())
        val onDisk = ch.segments.filter { it.error == null && it.fileSize > 0 }
            .associate { "audio/${it.segmentId}.mp3" to it.fileSize }
        index.upsertChapter(ch, onDisk)
        return index
    }

    // ---- 精确等值 ----

    @Test
    fun `精确等值 - 归一化后相同即命中`() {
        val index = indexWith(seg("seg_001", "夜色像一层薄薄的青纱"))

        val hit = index.find("夜色像一层薄薄的青纱")

        assertNotNull(hit)
        assertEquals("seg_001", hit!!.segmentId)
        assertEquals(1.0, hit.score, 0.0001)
    }

    @Test
    fun `精确等值 - 首尾空白与全角空格不影响命中`() {
        val index = indexWith(seg("seg_001", "夜色像一层薄薄的青纱"))

        assertNotNull(index.find("　　夜色像一层薄薄的青纱"))
        assertNotNull(index.find("  夜色像一层薄薄的青纱  "))
    }

    @Test
    fun `空文本 - 归一化后为空不命中`() {
        val index = indexWith(seg("seg_001", "夜色像一层薄薄的青纱"))

        assertNull(index.find(""))
        assertNull(index.find("……"))
    }

    // ---- 相似度 ----

    @Test
    fun `相似度 - 差一两个字仍能命中`() {
        val index = indexWith(seg("seg_001", "夜色像一层薄薄的青纱缓缓地笼罩了整片寂静的山谷与村庄"))

        val hit = index.find("夜色像一层薄薄的青纱缓缓地笼罩了整片寂静的山谷与村庄")

        assertNotNull(hit)
    }

    @Test
    fun `完全无关的文本 - 不命中`() {
        val index = indexWith(seg("seg_001", "夜色像一层薄薄的青纱"))

        assertNull(index.find("一段完全无关的文本内容不存在于任何预制章节之中"))
    }

    // ---- 音色过滤 ----

    @Test
    fun `音色过滤 - 指定音色只命中该音色的章`() {
        val index = PrefetchLookupIndex()
        val bing = index(chapterId = "ch-bing", voiceId = "冰糖", segments = listOf(seg("seg_001", "甲段")))
        val moli = index(chapterId = "ch-moli", voiceId = "茉莉", segments = listOf(seg("seg_001", "乙段")))
        index.upsertChapter(bing, mapOf("audio/seg_001.mp3" to 100L))
        index.upsertChapter(moli, mapOf("audio/seg_001.mp3" to 100L))

        assertNotNull(index.find("甲段", "冰糖"))
        assertNull(index.find("甲段", "茉莉"))
        // 不指定音色时两章都能查到
        assertNotNull(index.find("甲段"))
        assertNotNull(index.find("乙段"))
    }

    // ---- 收录判据以磁盘为准 ----

    @Test
    fun `收录判据 - 盘上没有文件的段不收录`() {
        val index = PrefetchLookupIndex()
        val ch = index(segments = listOf(seg("seg_001", "甲段", fileSize = 100)))
        // 磁盘清单为空：文件已被删
        index.upsertChapter(ch, emptyMap())

        assertNull(index.find("甲段"))
        assertEquals(0, index.chapterCount)
    }

    @Test
    fun `收录判据 - 盘上文件大小与索引不一致时不收录`() {
        val index = PrefetchLookupIndex()
        val ch = index(segments = listOf(seg("seg_001", "甲段", fileSize = 100)))
        // 文件只落了一半
        index.upsertChapter(ch, mapOf("audio/seg_001.mp3" to 50L))

        assertNull(index.find("甲段"))
    }

    @Test
    fun `收录判据 - 有 error 的段不收录`() {
        val index = PrefetchLookupIndex()
        val ch = index(segments = listOf(seg("seg_001", "甲段", error = "合成失败")))
        index.upsertChapter(ch, mapOf("audio/seg_001.mp3" to 100L))

        assertNull(index.find("甲段"))
    }

    @Test
    fun `增量刷新 - 最后一个有效段失效时移除旧章并保留其他章节`() {
        val chapter = index(chapterId = "ch-1", segments = listOf(seg("seg_001", "甲段")))
        val other = index(chapterId = "ch-2", segments = listOf(seg("seg_001", "乙段")))
        val invalidCases = listOf(
            chapter to emptyMap(),
            chapter to mapOf("audio/seg_001.mp3" to 50L),
            chapter.copy(segments = listOf(seg("seg_001", "甲段", error = "合成失败"))) to
                mapOf("audio/seg_001.mp3" to 100L),
        )

        for ((invalid, onDisk) in invalidCases) {
            val lookup = PrefetchLookupIndex()
            assertTrue(lookup.upsertChapter(chapter, mapOf("audio/seg_001.mp3" to 100L)))
            assertTrue(lookup.upsertChapter(other, mapOf("audio/seg_001.mp3" to 100L)))

            assertTrue("移除旧章节也应通知调用方刷新本地库", lookup.upsertChapter(invalid, onDisk))
            assertNull(lookup.find("甲段"))
            assertNotNull(lookup.find("乙段"))
            assertEquals(listOf("ch-2"), lookup.localLibrary().getValue("book-1").chapters.map { it.chapterId })
            assertEquals(1, lookup.chapterCount)
            assertFalse("再次刷新同一个空章节不应报告变更", lookup.upsertChapter(invalid, onDisk))
        }
    }

    @Test
    fun `增量刷新 - 部分段失效时同步更新命中与本地进度`() {
        val lookup = PrefetchLookupIndex()
        val chapter = index(segments = listOf(seg("seg_001", "甲段"), seg("seg_002", "乙段")))
        lookup.upsertChapter(chapter, mapOf("audio/seg_001.mp3" to 100L, "audio/seg_002.mp3" to 100L))

        assertTrue(lookup.upsertChapter(chapter, mapOf("audio/seg_002.mp3" to 100L)))
        assertNull(lookup.find("甲段"))
        assertNotNull(lookup.find("乙段"))
        val localChapter = lookup.localLibrary().getValue("book-1").chapters.single()
        assertEquals(1, localChapter.completedSegments)
        assertEquals(2, localChapter.totalSegments)
    }

    @Test
    fun `全量重建 - 读者只看见旧表或完成后的新表`() {
        val lookup = PrefetchLookupIndex()
        val old = index(chapterId = "old", segments = listOf(seg("seg_001", "旧章节正文")))
        val first = index(chapterId = "new-1", segments = listOf(seg("seg_001", "新的第一段")))
        val second = index(chapterId = "new-2", segments = listOf(seg("seg_001", "新的第二段")))
        val files = mapOf("audio/seg_001.mp3" to 100L)
        lookup.upsertChapter(old, files)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val rebuild = executor.submit {
                lookup.replaceAll({ listOf(first, second) }) { chapter ->
                    if (chapter.chapterId == second.chapterId) {
                        started.countDown()
                        check(release.await(5, TimeUnit.SECONDS))
                    }
                    files
                }
            }
            assertTrue("全量重建未进入第二章", started.await(5, TimeUnit.SECONDS))
            assertNotNull(lookup.find("旧章节正文"))
            assertNull(lookup.find("新的第一段"))
            assertEquals(listOf("old"), lookup.localLibrary().getValue("book-1").chapters.map { it.chapterId })
            release.countDown()
            rebuild.get(5, TimeUnit.SECONDS)
            assertNull(lookup.find("旧章节正文"))
            assertNotNull(lookup.find("新的第一段"))
            assertNotNull(lookup.find("新的第二段"))
            assertEquals(2, lookup.chapterCount)
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun `全量重建 - 加载失败时保留旧表`() {
        val lookup = indexWith(seg("seg_001", "旧章节正文"))
        val replacement = index(chapterId = "new", segments = listOf(seg("seg_001", "新的章节正文")))
        val error = IllegalStateException("模拟读取失败")
        try {
            lookup.replaceAll({ listOf(replacement) }) { throw error }
            fail("应传播读取失败")
        } catch (actual: IllegalStateException) {
            assertTrue(actual === error)
        }
        assertNotNull(lookup.find("旧章节正文"))
        assertNull(lookup.find("新的章节正文"))
        assertEquals(1, lookup.chapterCount)
    }

    @Test
    fun `全量重建 - 与增量写入串行避免覆盖后续更新`() {
        val lookup = PrefetchLookupIndex()
        val original = index(chapterId = "ch-1", segments = listOf(seg("seg_001", "旧章节正文")))
        val latest = index(chapterId = "ch-1", segments = listOf(seg("seg_001", "更新后的正文")))
        val files = mapOf("audio/seg_001.mp3" to 100L)
        val loading = CountDownLatch(1)
        val release = CountDownLatch(1)
        val writing = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val rebuild = executor.submit {
                lookup.replaceAll({
                    loading.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                    listOf(original)
                }) { files }
            }
            assertTrue(loading.await(5, TimeUnit.SECONDS))
            val update = executor.submit<Boolean> {
                writing.countDown()
                lookup.upsertChapter(latest, files)
            }
            assertTrue(writing.await(5, TimeUnit.SECONDS))
            try {
                update.get(100, TimeUnit.MILLISECONDS)
                fail("全量加载期间的增量写入不应提前完成")
            } catch (_: TimeoutException) {
                // 确认写入等待重建结束，而不是被旧快照覆盖。
            }
            release.countDown()
            rebuild.get(5, TimeUnit.SECONDS)
            assertTrue(update.get(5, TimeUnit.SECONDS))
            assertNull(lookup.find("旧章节正文"))
            assertNotNull(lookup.find("更新后的正文"))
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
    }

    // ---- 本地预制库派生 ----

    @Test
    fun `本地预制库 - 按书聚合并按章号排序`() {
        val index = PrefetchLookupIndex()
        val ch2 = index(chapterId = "ch-2", chapterTitle = "第二章", chapterIndex = 1, segments = listOf(seg("seg_001", "乙段")))
        val ch1 = index(chapterId = "ch-1", chapterTitle = "第一章", chapterIndex = 0, segments = listOf(seg("seg_001", "甲段")))
        index.upsertChapter(ch2, mapOf("audio/seg_001.mp3" to 100L))
        index.upsertChapter(ch1, mapOf("audio/seg_001.mp3" to 100L))

        val library = index.localLibrary()
        val book = library["book-1"]!!
        assertEquals("测试书", book.bookName)
        assertEquals(listOf("第一章", "第二章"), book.chapters.map { it.chapterTitle })
    }

    @Test
    fun `本地预制库 - 不按音色过滤但逐章标注音色`() {
        val index = PrefetchLookupIndex()
        val bing = index(chapterId = "ch-1", voiceId = "冰糖", segments = listOf(seg("seg_001", "甲段")))
        val moli = index(chapterId = "ch-2", voiceId = "茉莉", segments = listOf(seg("seg_001", "乙段")))
        index.upsertChapter(bing, mapOf("audio/seg_001.mp3" to 100L))
        index.upsertChapter(moli, mapOf("audio/seg_001.mp3" to 100L))

        val book = index.localLibrary()["book-1"]!!
        // 两章都在（离线视图回答「盘上有什么」）
        assertEquals(2, book.chapters.size)
        // 逐章音色如实标注
        assertEquals("冰糖", book.chapters.first { it.chapterId == "ch-1" }.voiceId)
        assertEquals("茉莉", book.chapters.first { it.chapterId == "ch-2" }.voiceId)
        // 概览是混音色
        assertTrue(book.mixedVoice)
    }

    @Test
    fun `本地预制库 - 段级音色一并列出`() {
        val index = PrefetchLookupIndex()
        val ch = index(
            voiceId = "冰糖",
            segments = listOf(
                seg("seg_001", "甲段", voiceId = "冰糖"),
                seg("seg_002", "乙段", voiceId = "茉莉"),
            ),
        )
        index.upsertChapter(ch, mapOf("audio/seg_001.mp3" to 100L, "audio/seg_002.mp3" to 100L))

        val chapter = index.localLibrary()["book-1"]!!.chapters.single()
        assertEquals(listOf("冰糖", "茉莉"), chapter.voiceIds)
    }

    @Test
    fun `本地预制库 - 完成度分母含失败段`() {
        val index = PrefetchLookupIndex()
        // 一段成功、一段失败：分母是真实分段总数 2，不能显示成已完成
        val ch = index(segments = listOf(seg("seg_001", "甲段"), seg("seg_002", "乙段", error = "失败")))
        index.upsertChapter(ch, mapOf("audio/seg_001.mp3" to 100L))

        val chapter = index.localLibrary()["book-1"]!!.chapters.single()
        assertEquals(1, chapter.completedSegments)
        assertEquals(2, chapter.totalSegments)
        assertFalse(chapter.completed)
    }

    // ---- 删除 ----

    @Test
    fun `删除整书 - 只清掉该书的章节`() {
        val index = PrefetchLookupIndex()
        val b1 = index(bookId = "book-1", chapterId = "ch-1", segments = listOf(seg("seg_001", "甲段")))
        val b2 = index(bookId = "book-2", chapterId = "ch-1", segments = listOf(seg("seg_001", "甲段")))
        index.upsertChapter(b1, mapOf("audio/seg_001.mp3" to 100L))
        index.upsertChapter(b2, mapOf("audio/seg_001.mp3" to 100L))

        index.removeBook("book-1")

        assertEquals(1, index.chapterCount)
        assertNull(index.localLibrary()["book-1"])
        assertNotNull(index.localLibrary()["book-2"])
    }

    @Test
    fun `删除单章 - 只清掉该章`() {
        val index = PrefetchLookupIndex()
        val c1 = index(chapterId = "ch-1", segments = listOf(seg("seg_001", "甲段")))
        val c2 = index(chapterId = "ch-2", segments = listOf(seg("seg_001", "乙段")))
        index.upsertChapter(c1, mapOf("audio/seg_001.mp3" to 100L))
        index.upsertChapter(c2, mapOf("audio/seg_001.mp3" to 100L))

        index.removeChapter("book-1", "ch-1")

        assertEquals(1, index.chapterCount)
        assertNull(index.find("甲段"))
        assertNotNull(index.find("乙段"))
    }
}
