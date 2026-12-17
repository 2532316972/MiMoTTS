package com.mimotts.core.prefetch

import com.google.gson.Gson
import com.mimotts.core.BackupData
import com.mimotts.core.BackupFormatException
import com.mimotts.core.BackupManager
import com.mimotts.core.LogManager
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * [PrefetchBackup] 单元测试。
 *
 * 用真实 [PrefetchStore]（临时目录）承载磁盘布局，[BackupManager] 走 mockk 桩
 * （JSON 往返直接用 Gson 模拟），覆盖：ZIP 导出→恢复往返、按章合并跳过、
 * 两阶段预览不落盘、清单校验拒收、staging/临时文件排除、路径穿越防护。
 */
class PrefetchBackupTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var store: PrefetchStore
    private lateinit var backup: PrefetchBackup
    private val backupManager = mockk<BackupManager>()

    companion object {
        private const val BOOK_ID = "book-1"
        private const val CHAPTER_ID = "chapter-1"
        private const val SEG_ID = "seg_001"
        private val SEG_BYTES = "fake-mp3-bytes".toByteArray() + ByteArray(96)
        private val COVER_BYTES = "fake-cover-png".toByteArray() + ByteArray(32)

        private val gson = Gson()

        /** 往 store 写一章「磁盘已完整」的预制章节（1 段音频） */
        private fun seedCompleteChapter(store: PrefetchStore) {
            val written = store.writeSegmentAudio(BOOK_ID, CHAPTER_ID, SEG_ID, SEG_BYTES)
            store.writeIndex(
                PrefetchChapterIndex(
                    bookId = BOOK_ID,
                    bookName = "测试书",
                    chapterId = CHAPTER_ID,
                    chapterTitle = "第一章",
                    voiceId = "冰糖",
                    speed = 10,
                    chapterIndex = 0,
                    content = "第一章\n第一段",
                    segments = listOf(
                        PrefetchSegment(SEG_ID, "第一段", "audio/$SEG_ID.mp3", written, "t", null)
                    ),
                    metadata = PrefetchIndexMetadata(1, 1, "t", "t", "COMPLETED"),
                )
            )
        }

        private fun seedTask(store: PrefetchStore) = store.saveTask(
            PrefetchTask(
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
        )

        private fun manifestJson(
            version: Int = PrefetchBackup.MANIFEST_VERSION,
            backupJson: Boolean = false,
            chapters: Int = 0,
            audio: Int = 0,
            tasks: Int = 0,
            covers: Int = 0,
            bookMeta: Int = 0,
        ) = gson.toJson(
            linkedMapOf(
                "version" to version,
                "backupJson" to backupJson,
                "books" to 0,
                "chapters" to chapters,
                "audio" to audio,
                "tasks" to tasks,
                "covers" to covers,
                "bookMeta" to bookMeta,
            )
        ).toByteArray(Charsets.UTF_8)

        private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
            val out = ByteArrayOutputStream()
            ZipOutputStream(out).use { zip ->
                entries.forEach { (name, bytes) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
            return out.toByteArray()
        }
    }

    @Before
    fun setUp() {
        mockkObject(LogManager)
        every { LogManager.d(any(), any()) } returns Unit
        every { LogManager.i(any(), any()) } returns Unit
        every { LogManager.w(any(), any()) } returns Unit
        every { LogManager.e(any(), any()) } returns Unit
        every { LogManager.e(any(), any(), any<Throwable>()) } returns Unit

        // BackupManager 桩：JSON 往返用 Gson 直接模拟（被测对象是 ZIP 打包逻辑）
        every { backupManager.serialize(any()) } answers { gson.toJson(firstArg<BackupData>()) }
        every { backupManager.parse(any<String>()) } answers {
            gson.fromJson(firstArg<String>(), BackupData::class.java)
        }
        coEvery { backupManager.collect(any(), any()) } returns
            BackupData(version = 1, exportedAt = 42L, appVersion = "test")

        store = PrefetchStore(tmp.newFolder())
        backup = PrefetchBackup(store, backupManager)
    }

    @After
    fun tearDown() {
        unmockkObject(LogManager)
    }

    @Test
    fun 导出后恢复还原章节任务与配置() = runTest {
        seedCompleteChapter(store)
        seedTask(store)
        store.saveCover(BOOK_ID, COVER_BYTES)

        val out = ByteArrayOutputStream()
        val summary = backup.export(out, PrefetchBackup.PrefetchOptions(includePrefetch = true))
        assertEquals(1, summary.bookCount)
        assertEquals(1, summary.chapterCount)
        assertEquals(1, summary.audioCount)
        assertEquals(1, summary.taskCount)
        assertEquals(1, summary.coverCount)
        assertTrue(summary.totalBytes > 0)

        // 模拟换机：清空本机后整包恢复
        store.deleteAllAudio()
        store.deleteTask("task_1")
        store.deleteCover(BOOK_ID)

        val result = backup.restore(ByteArrayInputStream(out.toByteArray()), commit = true)
        assertEquals(1, result.chaptersImported)
        assertEquals(0, result.chaptersSkipped)
        assertEquals(1, result.tasksImported)
        assertEquals(1, result.coversImported)
        assertNotNull(result.backupData)

        val restoredIndex = store.readIndex(BOOK_ID, CHAPTER_ID)
        assertNotNull(restoredIndex)
        assertEquals("测试书", restoredIndex?.bookName)

        val segFile = store.resolveSegmentFile(BOOK_ID, CHAPTER_ID, "audio/$SEG_ID.mp3")!!
        assertTrue(segFile.readBytes().contentEquals(SEG_BYTES))

        assertNotNull(store.loadTask("task_1"))
        assertTrue(store.readCover(BOOK_ID)!!.contentEquals(COVER_BYTES))
    }

    @Test
    fun 恢复任务按更新时间取新且音色缺失被计数() = runTest {
        seedTask(store)
        val out = ByteArrayOutputStream()
        backup.export(out, PrefetchBackup.PrefetchOptions(includePrefetch = true))

        // 本机同任务进度更新：旧备份包不得把进度倒回去
        store.saveTask(store.loadTask("task_1")!!.copy(updatedAt = "z"))
        val kept = backup.restore(ByteArrayInputStream(out.toByteArray()), commit = true)
        assertEquals(1, kept.tasksSkipped)
        assertEquals(0, kept.tasksImported)
        assertEquals("z", store.loadTask("task_1")!!.updatedAt)

        // 包内任务音色在本机不存在：照常落盘，但要计数给摘要提示
        val otherStore = PrefetchStore(tmp.newFolder())
        val otherBackup = PrefetchBackup(otherStore, backupManager, isKnownVoice = { false })
        val missing = otherBackup.restore(ByteArrayInputStream(out.toByteArray()), commit = true)
        assertEquals(1, missing.tasksImported)
        assertEquals(1, missing.tasksVoiceMissing)
        assertEquals("冰糖", otherStore.loadTask("task_1")!!.voiceId)
    }

    @Test
    fun 合并语义_本机已完整章节整章跳过() = runTest {
        seedCompleteChapter(store)

        val out = ByteArrayOutputStream()
        backup.export(out, PrefetchBackup.PrefetchOptions(includePrefetch = true))

        // 对源机重放同一份包：索引判磁盘已完整 → 整章跳过，音频不覆盖
        val result = backup.restore(ByteArrayInputStream(out.toByteArray()), commit = true)
        assertEquals(0, result.chaptersImported)
        assertEquals(1, result.chaptersSkipped)

        val segFile = store.resolveSegmentFile(BOOK_ID, CHAPTER_ID, "audio/$SEG_ID.mp3")!!
        assertTrue(segFile.readBytes().contentEquals(SEG_BYTES))
    }

    @Test
    fun 预览阶段只计数不落盘() = runTest {
        seedCompleteChapter(store)
        seedTask(store)

        val out = ByteArrayOutputStream()
        backup.export(out, PrefetchBackup.PrefetchOptions(includePrefetch = true))

        store.deleteAllAudio()
        store.deleteTask("task_1")

        val preview = backup.restore(ByteArrayInputStream(out.toByteArray()), commit = false)
        // 预览计「将导入」，给确认对话框用
        assertEquals(1, preview.chaptersImported)
        assertEquals(1, preview.tasksImported)
        assertNull(store.readIndex(BOOK_ID, CHAPTER_ID))
        assertNull(store.loadTask("task_1"))

        val result = backup.restore(ByteArrayInputStream(out.toByteArray()), commit = true)
        assertEquals(1, result.chaptersImported)
        assertEquals(1, result.tasksImported)
        assertNotNull(store.readIndex(BOOK_ID, CHAPTER_ID))
        assertNotNull(store.loadTask("task_1"))
    }

    @Test
    fun 不勾选设置与音色时包内无_backup_json() = runTest {
        seedCompleteChapter(store)

        val out = ByteArrayOutputStream()
        backup.export(
            out,
            PrefetchBackup.PrefetchOptions(includeSettings = false, includeVoices = false, includePrefetch = true)
        )

        store.deleteAllAudio()
        val result = backup.restore(ByteArrayInputStream(out.toByteArray()), commit = true)
        assertNull(result.backupData)
        assertNotNull(store.readIndex(BOOK_ID, CHAPTER_ID))
    }

    @Test
    fun staging与临时文件不进包且预估排除() = runTest {
        seedCompleteChapter(store)
        seedTask(store)

        // 布局外产物：章节目录下的 staging 半成品 + 任务目录的 .tmp 残留
        val bookHash = PrefetchTextProcessor.safeDirName(BOOK_ID)
        val chapterHash = PrefetchTextProcessor.safeDirName(CHAPTER_ID)
        val storeRoot = store.booksRoot().parentFile
        File(store.booksRoot(), "$bookHash/chapters/$chapterHash/staging")
            .apply { mkdirs() }
            .resolve("$SEG_ID.mp3")
            .writeBytes(byteArrayOf(9, 9, 9))
        File(storeRoot, "tasks/task_1.json.tmp").writeBytes(byteArrayOf(1))

        val out = ByteArrayOutputStream()
        val summary = backup.export(out, PrefetchBackup.PrefetchOptions(includePrefetch = true))
        assertEquals(1, summary.audioCount)
        assertEquals(1, summary.taskCount)

        // 预估口径同样排除 staging 与 .tmp：等于索引文件 + 段音频 + 任务文件之和
        val indexFile = File(store.booksRoot(), "$bookHash/chapters/$chapterHash/index.json")
        val expected = SEG_BYTES.size.toLong() + indexFile.length() + File(storeRoot, "tasks/task_1.json").length()
        assertEquals(expected, backup.estimatePrefetchBytes())
    }

    @Test
    fun 拒收缺少清单的包() = runTest {
        val bytes = zipOf("readme.txt" to "hi".toByteArray())
        try {
            backup.restore(ByteArrayInputStream(bytes), commit = true)
            fail("缺清单的包应被拒收")
        } catch (e: PrefetchBackup.PrefetchBackupFormatException) {
            assertEquals("备份包缺少清单（manifest.json），不是本应用导出的备份", e.message)
        }
    }

    @Test
    fun 拒收非_ZIP_垃圾字节() = runTest {
        try {
            // ZipInputStream 读到非法头不抛异常，安静产出空流，由「缺清单」校验兜底拒收
            backup.restore(ByteArrayInputStream("这不是一个zip包".toByteArray()), commit = true)
            fail("垃圾字节应被拒收")
        } catch (e: PrefetchBackup.PrefetchBackupFormatException) {
            assertEquals("备份包缺少清单（manifest.json），不是本应用导出的备份", e.message)
        }
    }

    @Test
    fun 拒收清单版本不符的包() = runTest {
        val bytes = zipOf(PrefetchBackup.ENTRY_MANIFEST to manifestJson(version = 99))
        try {
            backup.restore(ByteArrayInputStream(bytes), commit = true)
            fail("版本不符应被拒收")
        } catch (e: PrefetchBackup.PrefetchBackupFormatException) {
            assertEquals("不支持的备份包版本: 99，请先升级应用", e.message)
        }
    }

    @Test
    fun 拒收清单与内容不符的包() = runTest {
        val bytes = zipOf(
            PrefetchBackup.ENTRY_MANIFEST to manifestJson(chapters = 5, backupJson = true)
        )
        try {
            backup.restore(ByteArrayInputStream(bytes), commit = true)
            fail("计数不符应被拒收")
        } catch (e: PrefetchBackup.PrefetchBackupFormatException) {
            assertEquals("备份包不完整（清单与实际内容不符），请重新导出", e.message)
        }
    }

    @Test
    fun 拒收封面清单计数不符的包() = runTest {
        // 包内 1 张封面，清单却记 0 → 计数对不上，按截包/漏包拒收
        val bytes = zipOf(
            PrefetchBackup.ENTRY_MANIFEST to manifestJson(covers = 0),
            "prefetch/covers/${PrefetchTextProcessor.safeDirName(BOOK_ID)}.img" to COVER_BYTES,
        )
        try {
            backup.restore(ByteArrayInputStream(bytes), commit = true)
            fail("封面计数不符应被拒收")
        } catch (e: PrefetchBackup.PrefetchBackupFormatException) {
            assertEquals("备份包不完整（清单与实际内容不符），请重新导出", e.message)
        }
    }

    @Test
    fun 包内_backup_json损坏时异常向外传播() = runTest {
        every { backupManager.parse(any<String>()) } throws BackupFormatException("备份文件缺少版本信息")
        val bytes = zipOf(
            PrefetchBackup.ENTRY_MANIFEST to manifestJson(backupJson = true),
            PrefetchBackup.ENTRY_BACKUP_JSON to "{\"broken\"".toByteArray(),
        )
        try {
            backup.restore(ByteArrayInputStream(bytes), commit = true)
            fail("backup.json 损坏应把解析异常传出去")
        } catch (e: BackupFormatException) {
            assertEquals("备份文件缺少版本信息", e.message)
        }
    }

    @Test
    fun 路径穿越条目被拒之门外() = runTest {
        val bytes = zipOf(
            PrefetchBackup.ENTRY_MANIFEST to manifestJson(),
            "prefetch/books/../../evil.json" to "x".toByteArray(),
        )
        val result = backup.restore(ByteArrayInputStream(bytes), commit = true)
        assertEquals(0, result.chaptersImported)
        // 包内 ../ 路径不匹配 16 位哈希白名单，只记日志跳过，不在 store 外落文件
        assertFalse(File(tmp.root, "evil.json").exists())
        assertFalse(File(tmp.root.parentFile, "evil.json").exists())
    }


    // ---- 书架目录与封面：备份恢复后的离线可见性 ----

    @Test
    fun 导出带上书架目录条目_恢复后离线目录完整() = runTest {
        // bookUrl 用 BOOK_ID：与 seedCompleteChapter 落盘的书目录同名，导出才会扫到这棵目录
        val book = LegadoWebClient.LegadoBook(
            name = "遮天", author = "辰东", bookUrl = BOOK_ID, coverUrl = "",
            totalChapterNum = 300, durChapterIndex = 4, durChapterTitle = "第四章 荒古铜刻",
        )
        val chapters = listOf(
            LegadoWebClient.LegadoChapter(index = 0, title = "第一章", url = "https://a/1/c1"),
            LegadoWebClient.LegadoChapter(index = 1, title = "第二章", url = "https://a/1/c2"),
            LegadoWebClient.LegadoChapter(index = 2, title = "第三章", url = "https://a/1/c3"),
        )
        // 只预制了第 0 章；整本目录只在 cache/shelf.json 里
        seedCompleteChapter(store)
        store.saveBookshelf(books = listOf(book), chapters = mapOf(book.bookUrl to chapters))

        val out = ByteArrayOutputStream()
        val summary = backup.export(out, PrefetchBackup.PrefetchOptions(includePrefetch = true))
        assertEquals(1, summary.bookMetaCount)

        // 换机：音频、快照全清
        store.deleteAllAudio()
        store.saveBookshelf(books = emptyList(), chapters = emptyMap())
        assertNull(store.readChapters(book.bookUrl))

        val result = backup.restore(ByteArrayInputStream(out.toByteArray()), commit = true)
        assertEquals(1, result.bookMetaImported)
        // 恢复后整本 3 章目录都在，而不是只剩盘上那 1 章
        assertEquals(
            listOf("第一章", "第二章", "第三章"),
            store.readChapters(book.bookUrl)!!.map { it.title },
        )
        assertEquals("遮天", store.readCachedBook(PrefetchTextProcessor.safeDirName(book.bookUrl))?.name)
    }

    @Test
    fun 恢复目录不覆盖本机已有的更新章节列表() = runTest {
        val book = LegadoWebClient.LegadoBook(
            name = "遮天", author = "辰东", bookUrl = BOOK_ID, coverUrl = "",
            totalChapterNum = 300, durChapterIndex = 0, durChapterTitle = "",
        )
        seedCompleteChapter(store)
        store.saveBookshelf(
            books = listOf(book),
            chapters = mapOf(
                book.bookUrl to listOf(
                    LegadoWebClient.LegadoChapter(0, "旧一", "https://a/1/c1"),
                    LegadoWebClient.LegadoChapter(1, "旧二", "https://a/1/c2"),
                )
            ),
        )
        val out = ByteArrayOutputStream()
        backup.export(out, PrefetchBackup.PrefetchOptions(includePrefetch = true))

        // 本机在线刷新过，目录比包里新
        store.updateBookChapters(
            book,
            listOf(
                LegadoWebClient.LegadoChapter(0, "旧一", "https://a/1/c1"),
                LegadoWebClient.LegadoChapter(1, "旧二", "https://a/1/c2"),
                LegadoWebClient.LegadoChapter(2, "新三", "https://a/1/c3"),
            ),
        )
        val result = backup.restore(ByteArrayInputStream(out.toByteArray()), commit = true)
        assertEquals(0, result.bookMetaImported)
        assertEquals(3, store.readChapters(book.bookUrl)!!.size)
    }

    @Test
    fun 预览阶段报告待补目录数但不落盘() = runTest {
        val book = LegadoWebClient.LegadoBook(
            name = "遮天", author = "辰东", bookUrl = BOOK_ID, coverUrl = "",
            totalChapterNum = 2, durChapterIndex = 0, durChapterTitle = "",
        )
        seedCompleteChapter(store)
        store.saveBookshelf(
            books = listOf(book),
            chapters = mapOf(
                book.bookUrl to listOf(LegadoWebClient.LegadoChapter(0, "第一章", "https://a/1/c1"))
            ),
        )
        val out = ByteArrayOutputStream()
        backup.export(out, PrefetchBackup.PrefetchOptions(includePrefetch = true))
        store.saveBookshelf(books = emptyList(), chapters = emptyMap())

        val preview = backup.restore(ByteArrayInputStream(out.toByteArray()), commit = false)
        assertEquals(1, preview.bookMetaImported)
        // 预览不动盘
        assertNull(store.readChapters(book.bookUrl))
    }

    @Test
    fun 包内_book_json损坏只丢目录不影响音频() = runTest {
        seedCompleteChapter(store)
        val out = ByteArrayOutputStream()
        backup.export(out, PrefetchBackup.PrefetchOptions(includePrefetch = true))
        val bookHash = PrefetchTextProcessor.safeDirName(BOOK_ID)
        // 手搓一个只含坏目录条目的包：清单计数与内容一致（1 条 bookMeta、0 章），
        // 校验能过，但条目解析失败——目录该丢、其它条目照常处理
        val broken = zipOf(
            PrefetchBackup.ENTRY_MANIFEST to manifestJson(bookMeta = 1),
            "prefetch/books/$bookHash/${PrefetchBackup.ENTRY_BOOK_JSON}" to "{ broken".toByteArray(),
        )
        val result = backup.restore(ByteArrayInputStream(broken), commit = true)
        assertEquals(0, result.bookMetaImported)
        assertNull(store.readChapters(bookHash))
    }

    @Test
    fun 清单_bookMeta计数不含进包时被拒收() = runTest {
        val bookHash = PrefetchTextProcessor.safeDirName(BOOK_ID)
        val bytes = zipOf(
            PrefetchBackup.ENTRY_MANIFEST to manifestJson(bookMeta = 0),
            "prefetch/books/$bookHash/${PrefetchBackup.ENTRY_BOOK_JSON}" to
                gson.toJson(BookSnapshotEntry(bookId = bookHash)).toByteArray(),
        )
        try {
            backup.restore(ByteArrayInputStream(bytes), commit = true)
            fail("目录条目计数不符应被拒收")
        } catch (e: PrefetchBackup.PrefetchBackupFormatException) {
            assertEquals("备份包不完整（清单与实际内容不符），请重新导出", e.message)
        }
    }

    private fun runTest(block: suspend () -> Unit) = kotlinx.coroutines.runBlocking { block() }
}
