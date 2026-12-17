package com.mimotts.core.prefetch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * [PrefetchStore] 单元测试：临时目录覆盖索引读写、段落音频落盘、
 * 任务持久化、封面缓存、正文缓存与删除语义。
 */
class PrefetchStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun newIndex(
        bookId: String = "book-1",
        chapterId: String = "chapter-1",
        completed: Int = 1,
        total: Int = 1,
    ): PrefetchChapterIndex = PrefetchChapterIndex(
        bookId = bookId,
        bookName = "测试书",
        chapterId = chapterId,
        chapterTitle = "第一章",
        voiceId = "冰糖",
        speed = 10,
        content = "第一章\n\n正文",
        segments = listOf(
            PrefetchSegment("seg_001", "第一章", "audio/seg_001.mp3", 1234L, "2026-09-13T00:00:00Z", null),
        ),
        metadata = PrefetchIndexMetadata(total, completed, "2026-09-13T00:00:00Z", "2026-09-13T00:00:00Z", "completed"),
    )

    @Test
    fun `索引写读往返 - 字段完整保留`() {
        val store = PrefetchStore(tmp.newFolder())
        val index = newIndex()
        store.writeIndex(index)

        val loaded = store.readIndex("book-1", "chapter-1")
        assertNotNull(loaded)
        assertEquals("book-1", loaded!!.bookId)
        assertEquals("冰糖", loaded.voiceId)
        assertEquals(10, loaded.speed)
        assertEquals(1, loaded.segments.size)
        assertEquals("seg_001", loaded.segments[0].segmentId)
        assertEquals(1234L, loaded.segments[0].fileSize)
        assertNull(loaded.segments[0].error)
    }

    @Test
    fun `索引原子写 - 覆盖后内容更新且不残留临时文件`() {
        val store = PrefetchStore(tmp.newFolder())
        store.writeIndex(newIndex())
        store.writeIndex(newIndex().copy(voiceId = "小雅"))

        assertEquals("小雅", store.readIndex("book-1", "chapter-1")!!.voiceId)
        // 原子写是「同目录临时文件 + rename」，成功路径不能把临时文件留在盘上
        val chapterDir = File(
            File(store.booksRoot(), PrefetchTextProcessor.safeDirName("book-1")),
            "chapters/${PrefetchTextProcessor.safeDirName("chapter-1")}",
        )
        assertEquals(listOf("index.json"), chapterDir.listFiles()!!.map { it.name }.sorted())
    }

    @Test
    fun `任务文件原子写 - 覆盖后内容更新且不残留临时文件`() {
        val root = tmp.newFolder()
        val store = PrefetchStore(root)
        val task = PrefetchTask(
            taskId = "task_1",
            book = PrefetchBookInfo("b1", "书一", "u1"),
            chapters = emptyList(),
            voiceId = "冰糖",
            status = PrefetchTaskStatus.PROCESSING,
            abortReason = null,
            abortKind = PrefetchAbortKind.CONFIG,
            createdAt = "2026-09-13T01:00:00Z",
            updatedAt = "u",
        )
        store.saveTask(task)
        store.saveTask(task.copy(status = PrefetchTaskStatus.PAUSED))

        assertEquals(PrefetchTaskStatus.PAUSED, store.loadTask("task_1")!!.status)
        assertEquals(listOf("task_1.json"), File(root, "tasks").listFiles()!!.map { it.name }.sorted())
    }

    @Test
    fun `磁盘音频清单 - key 与索引相对路径同构且跳过空文件`() {
        val store = PrefetchStore(tmp.newFolder())
        store.writeSegmentAudio("book-1", "chapter-1", "seg_001", byteArrayOf(1, 2, 3, 4))
        store.writeSegmentAudio("book-1", "chapter-1", "seg_002", byteArrayOf(9))
        // 0 字节残文件（写一半被打断）不算存在
        val audioDir = File(File(store.booksRoot(), PrefetchTextProcessor.safeDirName("book-1")), "chapters")
            .let { File(it, PrefetchTextProcessor.safeDirName("chapter-1")) }
            .let { File(it, "audio") }
        File(audioDir, "seg_003.mp3").writeBytes(ByteArray(0))

        val onDisk = store.audioFilesWithSize("book-1", "chapter-1")
        assertEquals(setOf(PrefetchStore.segmentAudioPath("seg_001"), PrefetchStore.segmentAudioPath("seg_002")), onDisk.keys)
        assertEquals(4L, onDisk[PrefetchStore.segmentAudioPath("seg_001")])
        // 与索引里 audioFile 的拼法必须一致，否则判据永远对不上
        assertEquals("audio/seg_001.mp3", PrefetchStore.segmentAudioPath("seg_001"))
        assertTrue(store.audioFilesWithSize("book-1", "不存在的章节").isEmpty())
    }

    @Test
    fun `书架快照 - 覆盖写并可按书读回元数据与章节`() {
        val store = PrefetchStore(tmp.newFolder())
        assertEquals(0, store.readCachedBooks().size)

        val book1 = LegadoWebClient.LegadoBook(
            name = "遮天", author = "辰东", bookUrl = "https://a/1", coverUrl = "https://c/1.jpg",
            totalChapterNum = 100, durChapterIndex = 3, durChapterTitle = "第四章 荒古铜刻",
        )
        val book2 = LegadoWebClient.LegadoBook(
            name = "斗破苍穹", author = "", bookUrl = "https://a/2", coverUrl = "",
            totalChapterNum = 0, durChapterIndex = 0, durChapterTitle = "",
        )
        val chapters1 = listOf(
            LegadoWebClient.LegadoChapter(index = 0, title = "第一章", url = "https://a/1/c1"),
            LegadoWebClient.LegadoChapter(index = 1, title = "第二章", url = "https://a/1/c2"),
        )

        store.saveBookshelf(
            books = listOf(book1, book2),
            chapters = mapOf(book1.bookUrl to chapters1),
        )

        // 元数据全量读回
        val read = store.readCachedBooks()
        assertEquals(2, read.size)
        assertTrue(read.any { it.bookUrl == "https://a/1" && it.name == "遮天" && it.durChapterTitle == "第四章 荒古铜刻" })
        assertTrue(read.any { it.bookUrl == "https://a/2" && it.name == "斗破苍穹" })
        // 章节列表按书隔离，未提供的书为空
        assertEquals(listOf("第一章", "第二章"), store.readChapters(book1.bookUrl)!!.map { it.title })
        assertNull(store.readChapters(book2.bookUrl))
        assertNull(store.readChapters("https://a/3"))
        // 也支持按哈希 bookId 查询（UI 侧拿到的是 safeDirName 后的 id）
        assertEquals(2, store.readChapters(PrefetchTextProcessor.safeDirName(book1.bookUrl))!!.size)
        assertEquals("遮天", store.readCachedBook(PrefetchTextProcessor.safeDirName(book1.bookUrl))?.name)

        // 覆盖写：整份替换而非累积——离线书架不该显示阅读里已删掉的书
        store.saveBookshelf(books = listOf(book2), chapters = emptyMap())
        assertEquals(listOf("https://a/2"), store.readCachedBooks().map { it.bookUrl })
        assertNull(store.readChapters(book1.bookUrl))
    }

    @Test
    fun `书架快照 - 全量刷新保留未提供章节的书的旧章节列表`() {
        val store = PrefetchStore(tmp.newFolder())
        val book = LegadoWebClient.LegadoBook(
            name = "遮天", author = "辰东", bookUrl = "https://a/1", coverUrl = "",
            totalChapterNum = 100, durChapterIndex = 0, durChapterTitle = "",
        )
        val chapters = listOf(LegadoWebClient.LegadoChapter(index = 0, title = "第一章", url = "https://a/1/c1"))

        // 打开某本书时落盘章节
        store.saveBookshelf(books = listOf(book), chapters = emptyMap())
        store.updateBookChapters(book, chapters)
        assertEquals(1, store.readChapters(book.bookUrl)!!.size)

        // 刷新书架（只带书目、不带章节）：章节列表必须原样保留，否则离线浏览就空了
        store.saveBookshelf(books = listOf(book), chapters = emptyMap())
        assertEquals(listOf("第一章"), store.readChapters(book.bookUrl)!!.map { it.title })

        // 显式给空列表 = 清空（语义与「没提供」区分开）
        store.saveBookshelf(books = listOf(book), chapters = mapOf(book.bookUrl to emptyList()))
        assertNull(store.readChapters(book.bookUrl))
    }

    @Test
    fun `书架快照 - 备份条目并回只补没有目录的书`() {
        val store = PrefetchStore(tmp.newFolder())
        val book = LegadoWebClient.LegadoBook(
            name = "遮天", author = "辰东", bookUrl = "https://a/1", coverUrl = "",
            totalChapterNum = 3, durChapterIndex = 0, durChapterTitle = "",
        )
        val incoming = listOf(
            LegadoWebClient.LegadoChapter(0, "第一章", "https://a/1/c1"),
            LegadoWebClient.LegadoChapter(1, "第二章", "https://a/1/c2"),
            LegadoWebClient.LegadoChapter(2, "第三章", "https://a/1/c3"),
        )
        val bookId = PrefetchTextProcessor.safeDirName(book.bookUrl)

        // 本机没有这本书：补齐元数据 + 目录
        assertEquals(1, store.mergeBookEntries(listOf(BookSnapshotEntry(bookId, book, incoming))))
        assertEquals(3, store.readChapters(bookId)!!.size)
        assertEquals("遮天", store.readCachedBook(bookId)?.name)

        // 本机已有目录：保留本机，不再计入
        store.updateBookChapters(book, incoming.take(1))
        assertEquals(0, store.mergeBookEntries(listOf(BookSnapshotEntry(bookId, book, incoming))))
        assertEquals(1, store.readChapters(bookId)!!.size)

        // 缺元数据或空目录的条目不写：快照读回时会丢掉无书的条目，写进去也读不到
        val noBook = BookSnapshotEntry(
            bookId = PrefetchTextProcessor.safeDirName("https://a/2"),
            book = null,
            chapters = listOf(LegadoWebClient.LegadoChapter(0, "仅目录", "https://a/2/c1")),
        )
        val noChapters = BookSnapshotEntry(
            bookId = PrefetchTextProcessor.safeDirName("https://a/3"),
            book = LegadoWebClient.LegadoBook("空", "", "https://a/3", "", 0, 0, ""),
            chapters = emptyList(),
        )
        assertEquals(0, store.mergeBookEntries(listOf(noBook, noChapters)))
        assertNull(store.readChapters("https://a/2"))
    }

    @Test
    fun `书架快照 - 损坏文件读回空而不抛出`() {
        val root = tmp.newFolder()
        val store = PrefetchStore(root)
        store.saveBookshelf(
            books = listOf(
                LegadoWebClient.LegadoBook("书", "", "https://a/1", "", 1, 0, "")
            ),
            chapters = emptyMap(),
        )
        File(root, "cache/shelf.json").writeText("{ broken")
        assertEquals(0, store.readCachedBooks().size)
    }

    @Test
    fun `存储占用 - 分书统计与封面缓存分类`() {
        val root = tmp.newFolder()
        val store = PrefetchStore(root)
        // 两本书各写一章音频
        store.writeIndex(newIndex(bookId = "https://a/1", chapterId = "c1"))
        store.writeSegmentAudio("https://a/1", "c1", "seg_001", byteArrayOf(1, 2, 3, 4))
        store.writeIndex(newIndex(bookId = "https://a/2", chapterId = "c1"))
        store.writeSegmentAudio("https://a/2", "c1", "seg_001", byteArrayOf(1, 2, 3))
        store.saveCover("https://a/1", byteArrayOf(9, 9))

        val perBook = store.bookAudioUsage()
        assertEquals(2, perBook.size)
        // 章节目录里还有 index.json（>0 字节），只断言相对关系：音频大的书占用更大
        val size1 = perBook[PrefetchTextProcessor.safeDirName("https://a/1")]!!
        val size2 = perBook[PrefetchTextProcessor.safeDirName("https://a/2")]!!
        assertTrue("应至少包含音频字节", size1 >= 4L && size2 >= 3L)
        assertTrue("音频大的书占用更大", size1 > size2)
        assertEquals("总占用 = 分书之和", perBook.values.sum(), store.diskUsageBytes())
        assertEquals(2L, store.coversUsageBytes())
        assertEquals(0L, store.cacheUsageBytes())
    }

    @Test
    fun `读取不存在的索引返回null`() {
        val store = PrefetchStore(tmp.newFolder())
        assertNull(store.readIndex("book-x", "chapter-x"))
    }

    @Test
    fun `损坏的索引文件返回null而不抛出`() {
        val store = PrefetchStore(tmp.newFolder())
        store.writeIndex(newIndex())
        val bookHash = PrefetchTextProcessor.safeDirName("book-1")
        val chapterHash = PrefetchTextProcessor.safeDirName("chapter-1")
        File(store.booksRoot(), "$bookHash/chapters/$chapterHash/index.json").writeText("{ broken")
        assertNull(store.readIndex("book-1", "chapter-1"))
    }

    @Test
    fun `段落音频落盘并按相对路径读回`() {
        val store = PrefetchStore(tmp.newFolder())
        val size = store.writeSegmentAudio("book-1", "chapter-1", "seg_001", byteArrayOf(1, 2, 3))
        assertEquals(3L, size)

        val bytes = store.readSegmentAudio("book-1", "chapter-1", "audio/seg_001.mp3")
        assertTrue(bytes contentEquals byteArrayOf(1, 2, 3))
        assertNull(store.readSegmentAudio("book-1", "chapter-1", "audio/seg_999.mp3"))
    }

    @Test
    fun `段落音频为空时写入抛出`() {
        val store = PrefetchStore(tmp.newFolder())
        try {
            store.writeSegmentAudio("book-1", "chapter-1", "seg_001", ByteArray(0))
            throw AssertionError("应当抛出异常")
        } catch (e: IllegalStateException) {
            assertEquals("段落音频为空: seg_001", e.message)
        }
    }

    @Test
    fun `已完成章节集合与磁盘占用统计`() {
        val store = PrefetchStore(tmp.newFolder())
        store.writeIndex(newIndex(chapterId = "c1"))
        store.writeIndex(newIndex(chapterId = "c2", completed = 1, total = 2))
        store.writeSegmentAudio("book-1", "c1", "seg_001", ByteArray(1234))
        store.writeSegmentAudio("book-1", "c2", "seg_001", ByteArray(50))

        assertEquals(setOf("c1"), store.listCompletedChapterIds("book-1"))
        // 磁盘占用统计包含索引文件本身，段落音频至少 1234 + 50 字节
        assertTrue(store.diskUsageBytes() >= 1284L)
        assertTrue(store.listAllIndexes().size == 2)
    }

    @Test
    fun `剩余空间读取 - 注入值生效且异常时返回 null`() {
        val store = PrefetchStore(tmp.newFolder(), freeSpaceBytes = { 12_345L })
        assertEquals(12_345L, store.usableSpaceBytes())

        val failing = PrefetchStore(tmp.newFolder(), freeSpaceBytes = { error("磁盘探测失败") })
        assertNull(failing.usableSpaceBytes())
    }

    @Test
    fun `章节完成度以磁盘实际文件为准 - 文件被删或大小不符都不算已预制`() {
        val store = PrefetchStore(tmp.newFolder())
        val bookDir = PrefetchTextProcessor.safeDirName("book-1")
        val audioFile = File(
            store.booksRoot(),
            "$bookDir/chapters/${PrefetchTextProcessor.safeDirName("c1")}/audio/seg_001.mp3",
        )
        store.writeIndex(newIndex(chapterId = "c1"))
        store.writeSegmentAudio("book-1", "c1", "seg_001", ByteArray(1234))
        assertEquals(setOf("c1"), store.listCompletedChapterIds("book-1"))
        assertEquals(1, store.listCompletedCounts()[bookDir])

        // 索引仍写着「完成」，但盘上的文件被截断 → 不算已预制（否则界面显示已预制、朗读却回退实时合成）
        store.writeSegmentAudio("book-1", "c1", "seg_001", ByteArray(10))
        assertTrue(store.listCompletedChapterIds("book-1").isEmpty())
        assertEquals(0, store.listCompletedCounts()[bookDir])

        // 文件整个被删 → 同样不算已预制
        assertTrue(audioFile.delete())
        assertTrue(store.listCompletedChapterIds("book-1").isEmpty())
        assertEquals(0, store.listCompletedCounts()[bookDir])
    }

    @Test
    fun `删除章节与整书`() {
        val store = PrefetchStore(tmp.newFolder())
        store.writeIndex(newIndex(chapterId = "c1"))
        store.writeIndex(newIndex(bookId = "book-2", chapterId = "c1"))

        assertTrue(store.deleteChapter("book-1", "c1"))
        assertNull(store.readIndex("book-1", "c1"))
        assertNotNull(store.readIndex("book-2", "c1"))

        assertTrue(store.deleteBook("book-2"))
        assertNull(store.readIndex("book-2", "c1"))
    }

    @Test
    fun `清空全部音频保留任务与封面`() {
        val store = PrefetchStore(tmp.newFolder())
        store.writeIndex(newIndex())
        store.saveTask(
            PrefetchTask(
                taskId = "t1",
                book = PrefetchBookInfo("b", "n", "u"),
                chapters = emptyList(),
                voiceId = "冰糖",
                status = PrefetchTaskStatus.PAUSED,
                abortReason = null,
                abortKind = PrefetchAbortKind.CONFIG,
                createdAt = "c",
                updatedAt = "u",
            )
        )
        store.saveCover("book-1", byteArrayOf(9))

        assertTrue(store.deleteAllAudio())
        assertTrue(store.listAllIndexes().isEmpty())
        assertEquals(1, store.listTasks().size)
        assertNotNull(store.readCover("book-1"))
    }

    @Test
    fun `任务持久化与按创建时间倒序`() {
        val store = PrefetchStore(tmp.newFolder())
        val task1 = PrefetchTask(
            taskId = "task_1",
            book = PrefetchBookInfo("b1", "书一", "u1"),
            chapters = emptyList(),
            voiceId = "冰糖",
            status = PrefetchTaskStatus.PAUSED,
            abortReason = null,
            abortKind = PrefetchAbortKind.CONFIG,
            createdAt = "2026-09-13T01:00:00Z",
            updatedAt = "u",
        )
        val task2 = PrefetchTask(
            taskId = "task_2",
            book = PrefetchBookInfo("b2", "书二", "u2"),
            chapters = emptyList(),
            voiceId = "冰糖",
            status = PrefetchTaskStatus.PAUSED,
            abortReason = null,
            abortKind = PrefetchAbortKind.CONFIG,
            createdAt = "2026-09-13T02:00:00Z",
            updatedAt = "u",
        )
        store.saveTask(task1)
        store.saveTask(task2)

        assertEquals(listOf("task_2", "task_1"), store.listTasks().map { it.taskId })
        assertEquals(PrefetchTaskStatus.PAUSED, store.loadTask("task_1")!!.status)
        store.deleteTask("task_1")
        assertNull(store.loadTask("task_1"))
    }

    @Test
    fun `封面缓存读写`() {
        val store = PrefetchStore(tmp.newFolder())
        assertNull(store.readCover("book-1"))
        store.saveCover("book-1", byteArrayOf(1, 2, 3))
        assertTrue(store.readCover("book-1")!! contentEquals byteArrayOf(1, 2, 3))
    }

    @Test
    fun `哈希目录名与直接传入哈希一致 - 跨组件目录对齐`() {
        val hash = PrefetchTextProcessor.safeDirName("book-1")
        val store = PrefetchStore(tmp.newFolder())
        store.writeIndex(newIndex())
        assertTrue(File(store.booksRoot(), "$hash/chapters/${PrefetchTextProcessor.safeDirName("chapter-1")}/index.json").isFile)
    }

    @Test
    fun `全量完成计数按书籍哈希目录统计`() {
        val store = PrefetchStore(tmp.newFolder())
        store.writeIndex(newIndex(chapterId = "c1"))
        store.writeIndex(newIndex(chapterId = "c2", completed = 1, total = 2))
        store.writeIndex(newIndex(bookId = "book-2", chapterId = "c1"))
        store.writeSegmentAudio("book-1", "c1", "seg_001", ByteArray(1234))
        store.writeSegmentAudio("book-2", "c1", "seg_001", ByteArray(1234))

        val counts = store.listCompletedCounts()
        assertEquals(1, counts[PrefetchTextProcessor.safeDirName("book-1")])
        assertEquals(1, counts[PrefetchTextProcessor.safeDirName("book-2")])
    }

    @Test
    fun `封面删除与全部清空`() {
        val store = PrefetchStore(tmp.newFolder())
        store.saveCover("book-1", byteArrayOf(1))
        store.deleteCover("book-1")
        assertNull(store.readCover("book-1"))

        store.saveCover("book-2", byteArrayOf(2))
        assertTrue(store.clearCovers())
        assertNull(store.readCover("book-2"))
    }

    @Test
    fun `正文缓存 - 读写往返且空文本忽略`() {
        val store = PrefetchStore(tmp.newFolder())
        assertNull(store.readContent("book-1", "c1"))

        store.saveContent("book-1", "c1", "第一章\n\n正文")
        assertEquals("第一章\n\n正文", store.readContent("book-1", "c1"))

        // 空文本与纯空白直接忽略，不产生缓存文件
        store.saveContent("book-1", "c2", "")
        store.saveContent("book-1", "c3", "  \n ")
        assertNull(store.readContent("book-1", "c2"))
        assertNull(store.readContent("book-1", "c3"))
        assertEquals(1, store.countContents("book-1"))
    }

    @Test
    fun `正文缓存 - listContentIds 列出已缓存章节id且分书隔离`() {
        val store = PrefetchStore(tmp.newFolder())
        // 无缓存的书返回空集，不抛错
        assertTrue(store.listContentIds("book-1").isEmpty())

        // 章节 id 走 safeDirName 落盘（生产里 UI 传的就是 16 位 hex，幂等原样返回）；
        // 测试同样先映射再比对，与真实键形态一致
        val c1 = PrefetchTextProcessor.safeDirName("book-1/ch/1")
        val c2 = PrefetchTextProcessor.safeDirName("book-1/ch/2")
        store.saveContent("book-1", c1, "第一章\n\n正文")
        store.saveContent("book-1", c2, "第二章\n\n正文")
        store.saveContent("book-2", c1, "另一本")
        // 空文本不落盘，不计入
        store.saveContent("book-1", "c3", "")

        assertEquals(setOf(c1, c2), store.listContentIds("book-1"))
        assertEquals(setOf(c1), store.listContentIds("book-2"))

        // 删除一章后集合同步收缩
        store.deleteContent("book-1", c1)
        assertEquals(setOf(c2), store.listContentIds("book-1"))
    }

    @Test
    fun `正文缓存 - 空白文件视为未缓存`() {
        val root = tmp.newFolder()
        val store = PrefetchStore(root)
        store.saveContent("book-1", "c1", "第一章\n\n正文")

        // 盘上出现纯空白文件（写一半的退化场景由原子写防住；纯文本缓存没有
        // 可检测的「损坏」形态，读取只防不可读与空白两种）
        val dir = File(File(root, "cache/contents"), PrefetchTextProcessor.safeDirName("book-1"))
        File(dir, "${PrefetchTextProcessor.safeDirName("c2")}.txt").writeText("  ")

        assertNotNull(store.readContent("book-1", "c1"))
        assertNull(store.readContent("book-1", "c2"))
    }

    @Test
    fun `正文缓存 - trimContents 保留最新 keep 章`() {
        val root = tmp.newFolder()
        val store = PrefetchStore(root)
        val bookDir = File(File(root, "cache/contents"), PrefetchTextProcessor.safeDirName("book-1"))
        repeat(4) { i ->
            store.saveContent("book-1", "c$i", "第${i}章正文")
            // 手动拉开修改时间，保证「最旧」判据稳定
            File(bookDir, "${PrefetchTextProcessor.safeDirName("c$i")}.txt").setLastModified(1_000_000L + i * 60_000L)
        }
        assertEquals(4, store.countContents("book-1"))

        store.trimContents("book-1", keep = 2)
        assertEquals(2, store.countContents("book-1"))
        // 剩下的必须是最新的两章（c2、c3），最旧的 c0/c1 被淘汰
        assertNotNull(store.readContent("book-1", "c2"))
        assertNotNull(store.readContent("book-1", "c3"))
        assertNull(store.readContent("book-1", "c0"))
        assertNull(store.readContent("book-1", "c1"))

        // 数量不超上限时不动
        store.trimContents("book-1", keep = 10)
        assertEquals(2, store.countContents("book-1"))
    }

    @Test
    fun `正文缓存 - 上限设为0时 trimContents 清空该书全部正文`() {
        val root = tmp.newFolder()
        val store = PrefetchStore(root)
        store.saveContent("book-1", "c1", "一")
        store.saveContent("book-1", "c2", "二")
        store.saveContent("book-2", "c1", "另一本")
        assertEquals(2, store.countContents("book-1"))

        store.trimContents("book-1", keep = 0)

        // 0 = 关闭：该书正文缓存全删，其他书不受影响
        assertEquals(0, store.countContents("book-1"))
        assertEquals(1, store.countContents("book-2"))
    }

    @Test
    fun `正文缓存 - 删除联动按章按书与清空`() {
        val store = PrefetchStore(tmp.newFolder())
        store.saveContent("book-1", "c1", "一")
        store.saveContent("book-1", "c2", "二")
        store.saveContent("book-2", "c1", "另一本")

        // 单章删除（随单章音频删除联动）
        store.deleteContent("book-1", "c1")
        assertNull(store.readContent("book-1", "c1"))
        assertNotNull(store.readContent("book-1", "c2"))

        // 整书删除（随删整书联动），不影响别的书
        assertTrue(store.deleteBookContents("book-1"))
        assertNull(store.readContent("book-1", "c2"))
        assertEquals("另一本", store.readContent("book-2", "c1"))

        // 清空全部（随「清空全部预制音频」联动）
        assertTrue(store.clearContents())
        assertNull(store.readContent("book-2", "c1"))
        assertEquals(0, store.countContents("book-2"))
    }

    @Test
    fun `正文缓存 - 分书占用并入 cache 目录口径`() {
        val store = PrefetchStore(tmp.newFolder())
        store.saveContent("book-1", "c1", "第一章正文")
        store.saveContent("book-2", "c1", "另一本书的正文")

        val usage = store.bookContentUsage()
        assertEquals(2, usage.size)
        val size1 = usage[PrefetchTextProcessor.safeDirName("book-1")]!!
        val size2 = usage[PrefetchTextProcessor.safeDirName("book-2")]!!
        assertTrue("应至少包含正文字节", size1 > 0L && size2 > 0L)

        // 正文缓存位于 cache/ 下：cacheUsageBytes 会随之上账（与 shelf.json 同口径）
        assertTrue(store.cacheUsageBytes() >= size1 + size2)
        // 删整书正文缓存后分书占用同步消失
        store.deleteBookContents("book-1")
        assertEquals(setOf(PrefetchTextProcessor.safeDirName("book-2")), store.bookContentUsage().keys)
    }
    // ---- 空间预检（磁盘写满不再抛英文 ENOSPC，也不留半截文件）----

    @Test
    fun `空间不足 - 段落音频写盘抛中文异常且不落文件`() {
        val root = tmp.newFolder()
        val store = PrefetchStore(root, freeSpaceBytes = { 0L })

        val e = assertThrows(PrefetchStore.InsufficientStorageException::class.java) {
            store.writeSegmentAudio("book-1", "chapter-1", "seg_001", ByteArray(1024))
        }
        assertTrue("原因必须是给用户看的中文", e.message!!.contains("存储空间不足"))
        assertTrue("原因里不能出现英文 ENOSPC", !e.message!!.contains("ENOSPC"))
        assertEquals(0L, e.availableBytes)
        assertTrue("应要求额外余量", e.requiredBytes >= 1024L)

        // 半截音频会变成查得到却读不出的孤儿段落，必须一个字节都不写
        val audioDir = File(store.booksRoot(), "${PrefetchTextProcessor.safeDirName("book-1")}/chapters/" +
            "${PrefetchTextProcessor.safeDirName("chapter-1")}/audio")
        assertEquals(0, audioDir.listFiles()?.size ?: 0)
    }

    @Test
    fun `空间不足 - 索引写入抛异常且不残留临时文件并保留旧内容`() {
        val root = tmp.newFolder()
        PrefetchStore(root).writeIndex(newIndex())          // 先用充足空间落一份旧索引
        val tight = PrefetchStore(root, freeSpaceBytes = { 0L })

        val e = assertThrows(PrefetchStore.InsufficientStorageException::class.java) {
            tight.writeIndex(newIndex(completed = 0))
        }
        assertTrue(e.message!!.contains("存储空间不足"))

        // 旧索引必须原样可读（半截 JSON 会让整章在离线书架消失）
        val loaded = PrefetchStore(root).readIndex("book-1", "chapter-1")
        assertNotNull(loaded)
        assertEquals(1, loaded!!.metadata.completedSegments)
        // tmp 不能残留（残留会被下一次写入当成自己的临时文件覆盖，也可能占满空间）
        val chapterDir = File(File(tight.booksRoot(), PrefetchTextProcessor.safeDirName("book-1")), "chapters")
            .let { File(it, PrefetchTextProcessor.safeDirName("chapter-1")) }
        assertFalse(File(chapterDir, "index.json.tmp").exists())
    }

    @Test
    fun `空间不足 - 封面写入抛异常且不落半截图片`() {
        val root = tmp.newFolder()
        val store = PrefetchStore(root, freeSpaceBytes = { 0L })

        assertThrows(PrefetchStore.InsufficientStorageException::class.java) {
            store.saveCover("book-1", byteArrayOf(1, 2, 3))
        }
        assertNull(store.readCover("book-1"))
    }

    @Test
    fun `空间充足 - 注入探测值时正常写入`() {
        val root = tmp.newFolder()
        val store = PrefetchStore(root, freeSpaceBytes = { 64L * 1024 * 1024 })

        val size = store.writeSegmentAudio("book-1", "chapter-1", "seg_001", ByteArray(2048))
        assertEquals(2048L, size)
        assertNotNull(store.readSegmentAudio("book-1", "chapter-1", "audio/seg_001.mp3"))
        store.writeIndex(newIndex())
        assertNotNull(store.readIndex("book-1", "chapter-1"))
    }
}