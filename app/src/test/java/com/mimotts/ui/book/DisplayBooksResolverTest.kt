package com.mimotts.ui.book

import com.mimotts.core.prefetch.LegadoWebClient
import com.mimotts.core.prefetch.PrefetchBookManager
import com.mimotts.core.prefetch.LocalBook
import com.mimotts.core.prefetch.LocalChapter
import com.mimotts.core.prefetch.PrefetchTextProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 书架网格展示集合（[resolveDisplayBooks]）的过滤口径测试。
 *
 * 缺陷背景：旧实现把「在线书架 ∪ 本地预制书」**无条件**并起来展示，未连接时
 * 「本地已有 · N 本」会把整本书架快照冒充成本机内容——用户在阅读书架里放了 50 本
 * 书却一本都没预制过，离线视图照样显示 50 本，点进去只能看到连接错误。
 *
 * 锁定语义（两态口径不同，都不能退化）：
 * - 在线：仍列**全部**书架书，否则用户没法挑一本新书去预制；
 * - 未连接：只列盘上确有预制段落的书（`localLibrary` 有键 = 至少一条有效段落）。
 */
class DisplayBooksResolverTest {

    // ---- 夹具 ----

    private fun shelfBook(name: String, url: String, coverUrl: String = "", total: Int = 100) =
        LegadoWebClient.LegadoBook(
            name = name,
            author = "作者",
            bookUrl = url,
            coverUrl = coverUrl,
            totalChapterNum = total,
            durChapterIndex = 0,
            durChapterTitle = "",
        )

    private fun localBook(name: String, bookId: String, chapters: Int = 1) =
        LocalBook(
            bookId = bookId,
            bookName = name,
            voiceId = "冰糖",
            chapters = List(chapters) { index ->
                LocalChapter(
                    chapterId = "chapter-$index",
                    chapterTitle = "第 ${index + 1} 章",
                    chapterIndex = index,
                    completedSegments = 3,
                    totalSegments = 3,
                )
            },
        )

    private val shelfUrl = "https://example.com/books/106562/"
    private val otherUrl = "https://example.com/books/207874/"

    private val shelfBookId = PrefetchTextProcessor.safeDirName(shelfUrl)
    private val otherBookId = PrefetchTextProcessor.safeDirName(otherUrl)

    // ---- 在线：全部书架书 + 本地预制书 ----

    @Test
    fun `在线时列出全部书架书（未预制的也要在）`() {
        val result = resolveDisplayBooks(
            books = listOf(shelfBook("测试书", shelfUrl), shelfBook("没预制过", otherUrl)),
            localLibrary = emptyMap(),
            connected = true,
        )

        assertEquals(listOf("测试书", "没预制过"), result.map { it.name })
    }

    @Test
    fun `在线时补上盘上有但书架里没有的书`() {
        val result = resolveDisplayBooks(
            books = listOf(shelfBook("测试书", shelfUrl)),
            localLibrary = mapOf(otherBookId to localBook("已下架的书", otherBookId)),
            connected = true,
        )

        assertEquals(listOf("测试书", "已下架的书"), result.map { it.name })
    }

    @Test
    fun `在线时同一本书只出现一次且保留书架元数据`() {
        val result = resolveDisplayBooks(
            books = listOf(shelfBook("测试书", shelfUrl, coverUrl = "https://img/1.jpg", total = 120)),
            localLibrary = mapOf(shelfBookId to localBook("本地索引里的名字", shelfBookId)),
            connected = true,
        )

        assertEquals(1, result.size)
        // 书架那份更准（有封面 URL、真实总章数），本地索引只作兜底
        assertEquals("测试书", result[0].name)
        assertEquals("https://img/1.jpg", result[0].coverUrl)
        assertEquals(120, result[0].totalChapterNum)
    }

    @Test
    fun `离线派生的条目用本地书名与章节数兜底`() {
        val result = resolveDisplayBooks(
            books = emptyList(),
            localLibrary = mapOf(otherBookId to localBook("已下架的书", otherBookId, chapters = 4)),
            connected = true,
        )

        assertEquals(1, result.size)
        val book = result[0]
        assertEquals("已下架的书", book.name)
        assertEquals(otherBookId, book.bookUrl)
        assertEquals(4, book.totalChapterNum)
        // 离线派生条目没有封面 URL：封面缓存按 URL 为键，这里不应凭空造一个
        assertEquals("", book.coverUrl)
    }

    // ---- 未连接：只留盘上真有预制内容的书（本次修复的核心） ----

    @Test
    fun `未连接时剔除没有预制段落的书架书`() {
        val result = resolveDisplayBooks(
            books = listOf(shelfBook("测试书", shelfUrl), shelfBook("没预制过", otherUrl)),
            localLibrary = mapOf(shelfBookId to localBook("测试书", shelfBookId)),
            connected = false,
        )

        assertEquals(listOf("测试书"), result.map { it.name })
    }

    @Test
    fun `未连接时书架快照非空但盘上什么都没预制则为空`() {
        val result = resolveDisplayBooks(
            books = listOf(shelfBook("甲", shelfUrl), shelfBook("乙", otherUrl)),
            localLibrary = emptyMap(),
            connected = false,
        )

        assertTrue(result.isEmpty())
    }

    @Test
    fun `未连接时盘上有预制但书架里没有的书仍然出现`() {
        val result = resolveDisplayBooks(
            books = emptyList(),
            localLibrary = mapOf(otherBookId to localBook("已下架的书", otherBookId)),
            connected = false,
        )

        assertEquals(listOf("已下架的书"), result.map { it.name })
    }

    @Test
    fun `未连接时保留的书仍用书架元数据（封面不丢）`() {
        val result = resolveDisplayBooks(
            books = listOf(shelfBook("测试书", shelfUrl, coverUrl = "https://img/1.jpg", total = 120)),
            localLibrary = mapOf(shelfBookId to localBook("本地索引里的名字", shelfBookId)),
            connected = false,
        )

        assertEquals(1, result.size)
        assertEquals("测试书", result[0].name)
        assertEquals("https://img/1.jpg", result[0].coverUrl)
    }

    @Test
    fun `未连接时只收录键存在于本地索引的书`() {
        // 判定依据就是「localLibrary 里有这个 bookId」——一本书只要有 ≥1 条有效段落
        // 就会进 localLibrary；伪造一个只有空章节列表的条目也应被视为存在（键即证据）
        val emptyChapters = LocalBook(
            bookId = shelfBookId,
            bookName = "测试书",
            voiceId = "冰糖",
            chapters = emptyList(),
        )
        val result = resolveDisplayBooks(
            books = listOf(shelfBook("测试书", shelfUrl)),
            localLibrary = mapOf(shelfBookId to emptyChapters),
            connected = false,
        )

        assertEquals(listOf("测试书"), result.map { it.name })
    }

    // ---- 顺序与边界 ----

    @Test
    fun `保持书架顺序、离线补入的书追加在后`() {
        val thirdUrl = "https://example.com/books/333333/"
        val result = resolveDisplayBooks(
            books = listOf(shelfBook("甲", shelfUrl), shelfBook("乙", otherUrl)),
            localLibrary = mapOf(
                PrefetchTextProcessor.safeDirName(thirdUrl) to
                    localBook("丙", PrefetchTextProcessor.safeDirName(thirdUrl)),
            ),
            connected = true,
        )

        assertEquals(listOf("甲", "乙", "丙"), result.map { it.name })
    }

    @Test
    fun `两态输入均为空时返回空列表`() {
        assertTrue(resolveDisplayBooks(emptyList(), emptyMap(), connected = true).isEmpty())
        assertTrue(resolveDisplayBooks(emptyList(), emptyMap(), connected = false).isEmpty())
    }

    @Test
    fun `未连接分支的判定不依赖书架快照（失联时快照仍在也不放行）`() {
        // refreshBookshelf() 失败不清空快照：connected=false 但 books 非空是常态，
        // 正是这条容易漏掉的半开状态——快照里的书必须逐个过 localLibrary 检查
        val result = resolveDisplayBooks(
            books = listOf(shelfBook("测试书", shelfUrl), shelfBook("没预制过", otherUrl)),
            localLibrary = mapOf(otherBookId to localBook("没预制过", otherBookId)),
            connected = false,
        )

        assertEquals(listOf("没预制过"), result.map { it.name })
    }
}
