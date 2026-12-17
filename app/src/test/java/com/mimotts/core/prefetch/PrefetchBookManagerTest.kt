package com.mimotts.core.prefetch

import com.google.gson.Gson
import com.mimotts.audio.AudioPipeline
import com.mimotts.core.InMemoryPerVoiceStyleConfig
import com.mimotts.core.LogManager
import com.mimotts.core.ParagraphHistory
import com.mimotts.core.TtsRequestConfig
import com.mimotts.core.TtsSynthesizer
import com.mimotts.ui.book.dedupeChaptersByUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * [PrefetchBookManager] 单元测试。
 *
 * 用 MockWebServer 模拟阅读 Web 服务的正文接口、fake 合成器与音频管线，
 * 覆盖：批量预制闭环、断点续传、暂停恢复、同书任务合并、启动自愈、查表命中。
 */
class PrefetchBookManagerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var server: MockWebServer

    companion object {
        private const val BOOK_ID = "book-1"
        private const val BOOK_URL = "https://example.com/books/106562/"
        private const val VOICE = "冰糖"

        private fun contentJson(content: String): MockResponse =
            MockResponse().setBody(Gson().toJson(mapOf("isSuccess" to true, "errorMsg" to "", "data" to content)))

        private fun shelfJson(vararg bookUrls: String): MockResponse {
            val books = bookUrls.map { url ->
                mapOf(
                    "name" to "书@$url",
                    "author" to "作者",
                    "bookUrl" to url,
                    "coverUrl" to "",
                    "totalChapterNum" to 10,
                    "durChapterIndex" to 0,
                    "durChapterTitle" to "",
                )
            }
            return MockResponse().setBody(Gson().toJson(mapOf("isSuccess" to true, "errorMsg" to "", "data" to books)))
        }

        private fun chaptersJson(vararg titles: String): MockResponse {
            val chapters = titles.mapIndexed { i, t ->
                mapOf("index" to i, "title" to t, "url" to "https://a/1/c$i")
            }
            return MockResponse().setBody(Gson().toJson(mapOf("isSuccess" to true, "errorMsg" to "", "data" to chapters)))
        }

        private fun chapterRef(path: String, title: String, index: Int) =
            PrefetchChapterRef(PrefetchTextProcessor.safeDirName(path), title, index)
    }

    /** 记录合成调用的 fake 合成器：可指定失败文本、延时与「特定文本触发动作」门控 */
    private class FakeSynthesizer : TtsSynthesizer {
        val calls = mutableListOf<String>()
        var failTexts: Set<String> = emptySet()
        var delayMs: Long = 0

        /** true = 每次合成都抛 [com.mimotts.core.SynthesisException.ApiKeyMissing]（致命配置错误） */
        var apiKeyMissing: Boolean = false

        /** true = 克隆路径每次抛 [com.mimotts.core.SynthesisException.CloneAudioMissing]（致命） */
        var cloneAudioMissing: Boolean = false

        /** 合成该文本时先执行 [gateAction]（如请求暂停）再返回，用于确定性时序 */
        var gateText: String? = null
        var gateAction: (suspend () -> Unit)? = null

        /**
         * 指定文本「被实时朗读挤掉」的剩余次数：每合成一次抛一次
         * [com.mimotts.core.DebounceDropException]，抛完即正常返回。
         */
        val dropRemaining = mutableMapOf<String, Int>()

        /**
         * 指定文本「前 N 次合成抛异常」的剩余次数：模拟超时/服务端偶发错误这类
         * **瞬时失败**，用于验证章内补跑能把首轮失败的段补齐。
         */
        val transientFailRemaining = mutableMapOf<String, Int>()

        /**
         * 指定文本「每次都被服务端内容审核拒绝」：抛
         * [com.mimotts.core.SynthesisException.ContentRejected]（确定性失败，
         * 章内补跑不该把它再排进队列，否则每轮都是必然失败的空转）。
         */
        var rejectTexts: Set<String> = emptySet()

        /**
         * 本段合成前要等「一次正文请求」先失败（读 Web 服务失败路径）。
         * 只在第一次触发时入队，之后清空，避免每段都入队把队列撑爆。
         */
        var enqueueOfflineOn: String? = null
        var onEnqueueOffline: (() -> Unit)? = null

        override suspend fun synthesize(
            text: String,
            voice: String,
            format: String,
            styleInstruction: String?,
            historyParagraphs: List<String>
        ): ByteArray {
            delay(delayMs)
            if (text == gateText) gateAction?.invoke()
            if (text == enqueueOfflineOn) {
                enqueueOfflineOn = null
                onEnqueueOffline?.invoke()
            }
            calls += text
            val dropLeft = dropRemaining[text] ?: 0
            if (dropLeft > 0) {
                dropRemaining[text] = dropLeft - 1
                throw com.mimotts.core.DebounceDropException("防抖：已被更新的请求取代")
            }
            if (transientFailRemaining[text]?.let { it > 0 } == true) {
                transientFailRemaining[text] = transientFailRemaining.getValue(text) - 1
                throw RuntimeException("瞬时失败: $text")
            }
            if (text in rejectTexts) throw com.mimotts.core.SynthesisException.ContentRejected()
            if (cloneAudioMissing) throw com.mimotts.core.SynthesisException.CloneAudioMissing()
            if (apiKeyMissing) throw com.mimotts.core.SynthesisException.ApiKeyMissing()
            if (text in failTexts) throw RuntimeException("合成失败: $text")
            return "wav-of-$text".toByteArray()
        }

        override suspend fun synthesizeWithClone(
            text: String,
            cloneId: String,
            styleInstruction: String?,
            historyParagraphs: List<String>
        ): ByteArray {
            delay(delayMs)
            if (text == gateText) gateAction?.invoke()
            calls += text
            if (cloneAudioMissing) throw com.mimotts.core.SynthesisException.CloneAudioMissing()
            if (apiKeyMissing) throw com.mimotts.core.SynthesisException.ApiKeyMissing()
            if (text in failTexts) throw RuntimeException("合成失败: $text")
            return "wav-of-clone".toByteArray()
        }

        override suspend fun synthesizeWithVoiceDesign(text: String, voiceDescription: String, format: String): ByteArray =
            "wav-of-voice-design".toByteArray()
    }

    /** 可变的「预制音色」设置（模拟用户在 UI 更换音色） */
    private val voiceSetting = java.util.concurrent.atomic.AtomicReference("")

    /** 可变的「预制正文缓存章数」设置（0 = 关闭） */
    private val contentLimitSetting = java.util.concurrent.atomic.AtomicReference(0)

    private fun makeManager(
        synthesizer: FakeSynthesizer,
        root: java.io.File = tmp.newFolder(),
        realtimeDemand: com.mimotts.core.RealtimeDemand = com.mimotts.core.RealtimeDemand(),
        prefetchVoice: String = "",
        /** 应用内选中音色（首页那个），用于验证预制音色解析不再跟随它 */
        appVoice: String = "冰糖",
        /** 覆盖阅读 Web 服务地址（默认指向 MockWebServer；离线用例指向一个死端口） */
        baseUrl: String? = null,
        /** 「预制正文缓存」章数设置（0 = 关闭，默认关闭不影响既有用例） */
        prefetchContentLimit: Int = 0,
        /** 音色是否有效（默认全部有效；用例可模拟克隆音色被删除） */
        isKnownVoice: (String) -> Boolean = { true },
        /** 剩余空间探测（默认真实值；用例可注入 0 模拟磁盘写满） */
        freeSpaceBytes: (java.io.File) -> Long = { it.usableSpace },
    ): PrefetchBookManager {
        voiceSetting.set(prefetchVoice)
        contentLimitSetting.set(prefetchContentLimit)
        val url = baseUrl ?: server.url("/").toString().trimEnd('/')
        return PrefetchBookManager(
            store = PrefetchStore(root, freeSpaceBytes = freeSpaceBytes),
            legadoClient = LegadoWebClient(baseUrlProvider = { url }),
            perVoiceStyle = InMemoryPerVoiceStyleConfig(),
            synthesizer = synthesizer,
            paragraphHistory = ParagraphHistory(),
            isCloneVoice = { false },
            audioPipeline = AudioPipeline(
                wavDecoder = { wav -> wav },
                mp3Encoder = { byteArrayOf(1, 2, 3) },
            ),
            configSnapshot = { TtsRequestConfig.Snapshot(voice = appVoice, paragraphPauseDuration = 0) },
            prefetchVoiceProvider = { voiceSetting.get() },
            prefetchContentLimitProvider = { contentLimitSetting.get() },
            realtimeDemand = realtimeDemand,
            isKnownVoice = isKnownVoice,
        )
    }

    private suspend fun awaitTaskTerminal(manager: PrefetchBookManager, timeoutMs: Long = 10_000): PrefetchTask =
        awaitTask(manager, timeoutMs) { it.status.isFinished }

    private suspend fun awaitTask(
        manager: PrefetchBookManager,
        timeoutMs: Long = 10_000,
        predicate: (PrefetchTask) -> Boolean,
    ): PrefetchTask {
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < timeoutMs) {
            manager.task.value?.let { if (predicate(it)) return it }
            delay(20)
        }
        throw AssertionError(
            "任务未在超时内达到目标状态；最后状态=" +
                (manager.task.value?.status?.name ?: "null") +
                "，原因=" + (manager.task.value?.abortReason ?: "null") +
                "，章节=" + manager.task.value?.chapters?.joinToString { "${it.chapterTitle}:${it.status}" }.orEmpty()
        )
    }

    /** 轮询等待条件成立（正文缓存跑在 manager 的后台协程里，需要等它落盘） */
    private suspend fun waitFor(timeoutMs: Long = 10_000, condition: () -> Boolean) {
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < timeoutMs) {
            if (condition()) return
            delay(20)
        }
        throw AssertionError("条件未在超时内成立")
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        // 章内补跑冷却走指数退避（生产 3s→6s→12s）：单测把基数压到 10ms，
        // 只验证「会不会补跑、补几轮」，不真实等待
        PrefetchBookManager.segmentRetryDelayBaseMs = 10
    }

    @After
    fun tearDown() {
        // 测试体内可能已 shutdown（离线场景），重复关闭做兜底
        runCatching { server.shutdown() }
        PrefetchBookManager.segmentRetryDelayBaseMs = 3_000
    }

    @Test
    fun `批量预制闭环 - 两章完成后落盘索引音频并可查表命中`() = runBlocking {
        server.enqueue(contentJson("　　甲段。\n　　乙段。"))
        server.enqueue(contentJson("　　丙段。"))
        val synthesizer = FakeSynthesizer()
        val manager = makeManager(synthesizer)
        manager.awaitReady()

        val c1 = chapterRef("/ch/1", "第一章", 0)
        val c2 = chapterRef("/ch/2", "第二章", 1)
        val result = manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), listOf(c1, c2))
        assertTrue(result.isSuccess)

        val task = awaitTaskTerminal(manager)
        assertEquals(PrefetchTaskStatus.COMPLETED, task.status)
        assertEquals(setOf(c1.chapterId, c2.chapterId), manager.completedChapterIds(BOOK_ID))

        // 索引与音频落盘：标题为 seg_001，正文段落依次排布（经查表验证）
        val hitTitle = manager.findAudioByText("第一章")
        assertNotNull("章节标题应命中", hitTitle)
        val hitBody = manager.findAudioByText("　　乙段。")
        assertNotNull("正文段应命中（归一化去全角空格）", hitBody)
        assertEquals(1.0, hitBody!!.score, 1e-9)
        assertNotNull(manager.lookupSegment("丙段"))

        // 正文请求只发生一次/章
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `断点续传 - 失败段记错误并在恢复时单独重跑`() = runBlocking {
        val failText = "失败段。"
        server.enqueue(contentJson("　　甲段。\n　　失败段。\n　　乙段。"))
        val synthesizer = FakeSynthesizer().apply { failTexts = setOf(failText) }
        val manager = makeManager(synthesizer)
        manager.awaitReady()

        val c1 = chapterRef("/ch/1", "第一章", 0)
        manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), listOf(c1))
        val partial = awaitTaskTerminal(manager)
        assertEquals(PrefetchTaskStatus.PARTIAL, partial.status)
        // 标题 + 甲段 + 乙段 成功，失败段首轮 1 次 + 3 轮补跑 = 4 次 → 共 7 次调用
        assertEquals(7, synthesizer.calls.size)
        // 未完成章节要给用户看得见的原因（任务条副行直接引用它）
        val chapter = partial.chapters.first()
        assertTrue("章节状态应带失败原因，实际: ${chapter.error}", chapter.error!!.contains("1 段合成失败"))
        assertEquals(0, manager.completedChapterIds(BOOK_ID).size)

        synthesizer.failTexts = emptySet()
        manager.resumeTask()
        val completed = awaitTaskTerminal(manager)
        assertEquals(PrefetchTaskStatus.COMPLETED, completed.status)
        // 恢复后只重跑失败段：成功段断点跳过
        assertEquals(8, synthesizer.calls.size)
        assertEquals(setOf(c1.chapterId), manager.completedChapterIds(BOOK_ID))
        assertNotNull(manager.findAudioByText(failText))
    }

    /**
     * 章内补跑：首轮失败的段要在**同一次任务里**再补一轮（参考实现的「失败段重试一次」
     * 曾被移植漏掉）。没有这一轮，瞬时失败会直接把本章拖成 PARTIAL，而生成循环
     * 立刻开始下一章——真机反馈的「第一章 101/108 没做完，第二章已经开始做了」。
     */
    @Test
    fun `章内补跑 - 首轮瞬时失败的段在本章内补齐 章节不再半途而废`() = runBlocking {
        server.enqueue(contentJson("　　甲段。\n　　失败段。\n　　乙段。"))
        server.enqueue(contentJson("　　丙段。"))
        // 前两次都失败（超时/服务端偶发这类瞬时错误的形态），第 2 轮补跑才成功：
        // 补跑不是「只补一次」的一锤子买卖
        val synthesizer = FakeSynthesizer().apply { transientFailRemaining["失败段。"] = 2 }
        val manager = makeManager(synthesizer)
        manager.awaitReady()

        val c1 = chapterRef("/ch/1", "第一章", 0)
        val c2 = chapterRef("/ch/2", "第二章", 1)
        manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), listOf(c1, c2))
        val task = awaitTaskTerminal(manager)

        assertEquals(PrefetchTaskStatus.COMPLETED, task.status)
        // 第一章：标题、甲段、失败段（首轮抛）、乙段，随后补跑两轮失败段；第二章压到最后
        assertEquals(
            listOf("第一章", "甲段。", "失败段。", "乙段。", "失败段。", "失败段。", "第二章", "丙段。"),
            synthesizer.calls,
        )
        assertNotNull("补跑成功后该段要能被查表命中", manager.findAudioByText("失败段。"))
        assertEquals(setOf(c1.chapterId, c2.chapterId), manager.completedChapterIds(BOOK_ID))
    }

    /**
     * 内容审核拒绝是**服务端硬拒**（同一段重试多少次都会被再判），不该进补跑轮：
     * 否则每轮都是必然失败的空转，白白把整本书拖慢。同时章节状态必须带出原因，
     * 否则用户只看到一个 `101/108` 的数字，永远不知道这章为什么没做完。
     */
    @Test
    fun `内容审核拒绝 - 该段不补跑 且章节状态写出原因`() = runBlocking {
        server.enqueue(contentJson("　　甲段。\n　　敏感段。\n　　乙段。"))
        val synthesizer = FakeSynthesizer().apply { rejectTexts = setOf("敏感段。") }
        val manager = makeManager(synthesizer)
        manager.awaitReady()

        manager.startTask(
            PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL),
            listOf(chapterRef("/ch/1", "第一章", 0)),
        )
        val task = awaitTaskTerminal(manager)

        assertEquals(PrefetchTaskStatus.PARTIAL, task.status)
        // 硬拒不补跑：标题 + 甲段 + 敏感段 + 乙段，各一次，共 4 次
        assertEquals(listOf("第一章", "甲段。", "敏感段。", "乙段。"), synthesizer.calls)
        // 章节状态带出可读原因（任务条 PARTIAL 副行据此告诉用户「为什么」）
        val chapter = task.chapters.first()
        assertTrue(
            "章节反馈应写明内容审核原因，实际: ${chapter.error}",
            chapter.error!!.contains("内容安全审核"),
        )
    }

    @Test
    fun `断点续传 - 索引还在但磁盘文件已删的段落会重跑且不被查表命中`() = runBlocking {
        server.enqueue(contentJson("　　甲段。\n　　失败段。\n　　乙段。"))
        val synthesizer = FakeSynthesizer().apply { failTexts = setOf("失败段。") }
        val root = tmp.newFolder()
        val manager = makeManager(synthesizer, root = root)
        manager.awaitReady()

        val c1 = chapterRef("/ch/1", "第一章", 0)
        manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), listOf(c1))
        awaitTaskTerminal(manager)
        // 标题 + 甲段 + 乙段 成功，失败段首轮 + 3 轮补跑 = 4 次 → 共 7 次
        assertEquals(7, synthesizer.calls.size)

        // 模拟「index.json 还记着这段有音频，但文件被人删了」（清存储 / 手工删 / 系统清理）
        val store = PrefetchStore(root)
        val index = store.readIndex(BOOK_ID, c1.chapterId)!!
        val victim = index.segments.first { it.text.contains("甲段") }
        val victimFile = File(
            File(File(store.booksRoot(), PrefetchTextProcessor.safeDirName(BOOK_ID)), "chapters")
                .let { File(it, PrefetchTextProcessor.safeDirName(c1.chapterId)) },
            victim.audioFile!!,
        )
        assertTrue(victimFile.isFile)
        assertTrue(victimFile.delete())
        // 索引原样保留（这就是「只信索引」会出错的场景）
        assertNotNull(store.readIndex(BOOK_ID, c1.chapterId)!!.segments.first { it.segmentId == victim.segmentId }.audioFile)

        // 重启后重建查表索引：删掉的段不能再被命中（否则播放会哑），同章其它段照常命中
        val restarted = makeManager(FakeSynthesizer(), root = root)
        restarted.awaitReady()
        assertNull(restarted.findAudioByText("甲段。"))
        assertNotNull(restarted.findAudioByText("乙段。"))

        // 继续任务：删掉的段要按断点重做（不能因为索引记着 fileSize 就跳过）
        synthesizer.failTexts = emptySet()
        manager.resumeTask()
        val completed = awaitTaskTerminal(manager)
        assertEquals(PrefetchTaskStatus.COMPLETED, completed.status)
        // 失败段 + 被删的甲段各重跑一次 → 7 + 2，且顺序按段落序号
        assertEquals(9, synthesizer.calls.size)
        assertEquals(listOf("甲段。", "失败段。"), synthesizer.calls.drop(7))
        assertTrue(victimFile.isFile)
    }

    @Test
    fun `恢复后重建 - 查表和本地库采用同一份磁盘章节`() = runBlocking {
        val root = tmp.newFolder()
        val store = PrefetchStore(root)
        fun writeChapter(chapterId: String, text: String, withAudio: Boolean) {
            val segment = PrefetchSegment("seg_001", text, "audio/seg_001.mp3", 3, "now", null, null)
            val chapter = PrefetchChapterIndex(
                bookId = BOOK_ID, bookName = "测试书", chapterId = chapterId, chapterTitle = chapterId,
                voiceId = VOICE, speed = 10, content = text, segments = listOf(segment),
                metadata = PrefetchIndexMetadata(1, 1, "now", "now", "COMPLETED"),
            )
            store.writeIndex(chapter)
            if (withAudio) store.writeSegmentAudio(BOOK_ID, chapterId, segment.segmentId, byteArrayOf(1, 2, 3))
        }
        writeChapter("old", "旧章节正文", withAudio = true)
        val manager = makeManager(FakeSynthesizer(), root = root)
        manager.awaitReady()
        assertNotNull(manager.findAudioByText("旧章节正文"))
        assertEquals(listOf("old"), manager.localLibrary.value.getValue(BOOK_ID).chapters.map { it.chapterId })

        store.deleteChapter(BOOK_ID, "old")
        writeChapter("new", "新章节正文", withAudio = true)
        writeChapter("missing", "没有音频的章节", withAudio = false)
        manager.reloadAfterRestore()

        assertNull(manager.findAudioByText("旧章节正文"))
        assertNotNull(manager.findAudioByText("新章节正文"))
        assertNull(manager.findAudioByText("没有音频的章节"))
        assertEquals(listOf("new"), manager.localLibrary.value.getValue(BOOK_ID).chapters.map { it.chapterId })
    }

    @Test
    fun `恢复任务 - 没有任务或已完成时返回false 不假装启动`() = runBlocking {
        server.enqueue(contentJson("　　甲段。"))
        val manager = makeManager(FakeSynthesizer())
        manager.awaitReady()

        // 没有任务
        assertFalse(manager.resumeTask())

        manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), listOf(chapterRef("/ch/1", "第一章", 0)))
        assertEquals(PrefetchTaskStatus.COMPLETED, awaitTaskTerminal(manager).status)
        // 已完成：不该再起一轮循环（返回值让 UI 能给反馈，而不是静默无反应）
        assertFalse(manager.resumeTask())
    }

    @Test
    fun `并发开始预制 - 只启动一个循环，另一个被拒绝`() = runBlocking {
        server.enqueue(contentJson("　　甲段。"))
        val synthesizer = FakeSynthesizer()
        val manager = makeManager(synthesizer)
        manager.awaitReady()

        val book = PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL)
        val chapters = listOf(chapterRef("/ch/1", "第一章", 0))
        // 模拟「开始预制」被连点两下：两次调用真正并发进入 startTask
        val results = withContext(Dispatchers.Default) {
            val first = async { manager.startTask(book, chapters) }
            val second = async { manager.startTask(book, chapters) }
            listOf(first.await(), second.await())
        }
        assertEquals(1, results.count { it.isSuccess })
        assertEquals(1, results.count { it.isFailure })
        assertEquals(PrefetchTaskStatus.COMPLETED, awaitTaskTerminal(manager).status)
        // 只有一轮合成：标题 + 甲段（两个循环抢同一个任务会把每段跑两遍）
        assertEquals(listOf("第一章", "甲段。"), synthesizer.calls)
    }

    @Test
    fun `实时朗读挤掉段落 - 让位重试而不是记失败`() = runBlocking {
        server.enqueue(contentJson("　　甲段。"))
        // 甲段前两次合成都被「防抖丢弃」（实时朗读插队），第三次才真正发到 MiMo
        val synthesizer = FakeSynthesizer().apply { dropRemaining["甲段。"] = 2 }
        val manager = makeManager(synthesizer)
        manager.awaitReady()

        manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), listOf(chapterRef("/ch/1", "第一章", 0)))
        val task = awaitTaskTerminal(manager)
        // 被挤掉不是失败：章节仍算完成，进度不留空洞
        assertEquals(PrefetchTaskStatus.COMPLETED, task.status)
        assertEquals(listOf("第一章", "甲段。", "甲段。", "甲段。"), synthesizer.calls)
        assertNotNull(manager.findAudioByText("甲段。"))
    }

    @Test
    fun `封面缓存 - 超过上限按插入顺序淘汰并放开去重标记`() {
        val full = (1..5).associate { "https://c/$it" to byteArrayOf(it.toByte()) }
        // 超上限：淘汰最旧的，保留新的
        val (capped, evicted) = PrefetchShelfSync.capCovers(full, max = 3)
        assertEquals(listOf("https://c/1", "https://c/2"), evicted)
        assertEquals(setOf("https://c/3", "https://c/4", "https://c/5"), capped.keys)
        // 未超上限：原样返回、不淘汰（也不重建顺序）
        val (same, none) = PrefetchShelfSync.capCovers(full, max = 5)
        assertTrue(none.isEmpty())
        assertEquals(full.keys.toList(), same.keys.toList())
    }

    @Test
    fun `暂停与恢复 - 段间生效且断点保留`() = runBlocking {
        server.enqueue(contentJson("　　甲段。\n　　乙段。\n　　丙段。"))
        val synthesizer = FakeSynthesizer()
        val manager = makeManager(synthesizer)
        manager.awaitReady()

        // 在「乙段」合成时同步请求暂停（门控回调，确定性时序）
        synthesizer.gateText = "乙段。"
        synthesizer.gateAction = { manager.pauseTask() }

        manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), listOf(chapterRef("/ch/1", "第一章", 0)))

        // 暂停不是终态：等待任务进入 PAUSED 而非 isFinished
        val paused = awaitTask(manager) { it.status == PrefetchTaskStatus.PAUSED }
        assertEquals(PrefetchTaskStatus.PAUSED, paused.status)
        assertEquals(listOf("第一章", "甲段。", "乙段。"), synthesizer.calls)
        // 段级索引刷新：暂停章节的已合成段落立即可查（无需整章完成或重启）
        assertNotNull(manager.findAudioByText("甲段"))

        // 恢复后只跑剩余段
        synthesizer.gateText = null
        synthesizer.gateAction = null
        manager.resumeTask()
        val completed = awaitTaskTerminal(manager)
        assertEquals(PrefetchTaskStatus.COMPLETED, completed.status)
        assertEquals(listOf("第一章", "甲段。", "乙段。", "丙段。"), synthesizer.calls)
    }

    @Test
    fun `同书任务合并 - 已完成章节保留且不再拉正文`() = runBlocking {
        server.enqueue(contentJson("　　甲段。"))
        server.enqueue(contentJson("　　丙段。"))
        val manager = makeManager(FakeSynthesizer())
        manager.awaitReady()

        val c1 = chapterRef("/ch/1", "第一章", 0)
        val c2 = chapterRef("/ch/2", "第二章", 1)
        manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), listOf(c1))
        val first = awaitTaskTerminal(manager)
        assertEquals(PrefetchTaskStatus.COMPLETED, first.status)

        // 追加第二章：复用任务 id，第一章保持 COMPLETED
        manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), listOf(c1, c2))
        val second = awaitTaskTerminal(manager)
        assertEquals(first.taskId, second.taskId)
        assertEquals(PrefetchTaskStatus.COMPLETED, second.status)
        assertEquals(setOf(c1.chapterId, c2.chapterId), manager.completedChapterIds(BOOK_ID))
        assertEquals(2, server.requestCount) // 第一章未重复拉正文
    }

    @Test
    fun `启动自愈 - 遗留processing任务回退paused`() = runBlocking {
        val root = tmp.newFolder()
        val legacy = PrefetchTask(
            taskId = "task_legacy",
            book = PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL),
            chapters = listOf(PrefetchChapterState("c1", "第一章", 0, PrefetchChapterStatus.PROCESSING, 1, 4, null)),
            voiceId = VOICE,
            status = PrefetchTaskStatus.PROCESSING,
            createdAt = "2026-09-13T00:00:00Z",
            updatedAt = "2026-09-13T00:00:00Z",
        )
        PrefetchStore(root).saveTask(legacy)

        val manager = makeManager(FakeSynthesizer(), root)
        manager.awaitReady()

        assertEquals(PrefetchTaskStatus.PAUSED, manager.task.value!!.status)
        assertEquals(PrefetchTaskStatus.PAUSED, PrefetchStore(root).loadTask("task_legacy")!!.status)
    }

    /**
     * 回归：写盘异常不得让任务永久卡在 PROCESSING。
     *
     * 生成循环此前只 catch CancellationException / FatalSynthesisError / LegadoApiException，
     * 磁盘满或 tasks 目录不可写时 saveTask 抛的 IOException 会直接穿出协程——job 失败，
     * 但 `_task` 与磁盘任务文件仍是 PROCESSING。此时暂停（没有循环再读 pauseRequested）、
     * 继续（status==PROCESSING 直接 return）、开始预制（「已有任务进行中」）三个入口全部
     * 失效，界面永远显示「正在合成」，只能杀进程等重启自愈。
     */
    @Test
    fun `写盘异常逃逸 - 任务落成暂停并标内部原因 不会永久卡在处理中`() = runBlocking {
        val root = tmp.newFolder()
        val task = PrefetchTask(
            taskId = "task_diskfull",
            book = PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL),
            chapters = listOf(PrefetchChapterState("c1", "第一章", 0, PrefetchChapterStatus.PENDING, 0, 0, null)),
            voiceId = VOICE,
            status = PrefetchTaskStatus.PAUSED,
            createdAt = "2026-09-13T00:00:00Z",
            updatedAt = "2026-09-13T00:00:00Z",
        )
        PrefetchStore(root).saveTask(task)

        val manager = makeManager(FakeSynthesizer(), root)
        manager.awaitReady()
        assertEquals("task_diskfull", manager.task.value!!.taskId)

        // 任务已载入内存后把 tasks 目录换成同名文件：此后 saveTask 必然抛 IOException
        java.io.File(root, "tasks").deleteRecursively()
        java.io.File(root, "tasks").writeText("not a directory")

        manager.resumeTask()
        val aborted = awaitTask(manager) { it.abortKind == PrefetchAbortKind.INTERNAL }

        assertEquals(PrefetchTaskStatus.PAUSED, aborted.status)
        assertTrue(aborted.abortReason!!.contains("任务异常中止"))
    }

    /**
     * 磁盘写满时：任务必须停在 PAUSED 并给出中文原因（而不是英文 ENOSPC 原文），
     * 且不能一路空转跑完后面所有章节。
     */
    @Test
    fun `空间不足 - 预制中途写盘失败任务停成暂停并给出中文原因`() = runBlocking {
        server.enqueue(contentJson("　　第一段。\n　　第二段。"))
        var diskFull = false
        val synthesizer = FakeSynthesizer()
        synthesizer.gateText = "第一段。"
        synthesizer.gateAction = { diskFull = true }
        val manager = makeManager(
            synthesizer,
            freeSpaceBytes = { if (diskFull) 0L else 64L * 1024 * 1024 },
        )
        manager.awaitReady()

        manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), listOf(chapterRef("/ch/1", "第一章", 0)))
        val stopped = awaitTask(manager) { it.status == PrefetchTaskStatus.PAUSED }

        assertEquals(PrefetchAbortKind.INTERNAL, stopped.abortKind)
        val reason = stopped.abortReason ?: error("应记录中止原因")
        assertTrue("原因应是中文说明: $reason", reason.contains("存储空间不足"))
        assertFalse("不能把英文 ENOSPC 抛给用户: $reason", reason.contains("ENOSPC"))
        // 断点保留：该章回 PENDING，用户清完空间点「继续」可接着跑
        assertEquals(PrefetchChapterStatus.PENDING, stopped.chapters.single().status)
    }

    @Test
    fun `空间不足 - 创建任务时落盘失败返回失败原因而不抛异常`() = runBlocking {
        val manager = makeManager(FakeSynthesizer(), freeSpaceBytes = { 0L })
        manager.awaitReady()

        val result = manager.startTask(
            PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL),
            listOf(chapterRef("/ch/1", "第一章", 0)),
        )

        assertTrue("磁盘满时应返回失败而不是崩溃", result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("存储空间不足"))
        assertNull("任务不应被创建", manager.task.value)
    }

    @Test
    fun `查表 - 精确命中单字差异与未命中`() = runBlocking {
        server.enqueue(contentJson("　　夜色像一层薄薄的青纱缓缓地笼罩了整片寂静的山谷与村庄。"))
        val manager = makeManager(FakeSynthesizer())
        manager.awaitReady()
        manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), listOf(chapterRef("/ch/1", "第一章", 0)))
        awaitTaskTerminal(manager)

        // 归一化精确命中（忽略全角空格）
        assertNotNull(manager.findAudioByText("夜色像一层薄薄的青纱缓缓地笼罩了整片寂静的山谷与村庄。"))
        // 单字差异 ≥0.95 直接命中（25/26 ≈ 0.96）
        assertNotNull(manager.findAudioByText("夜色像一层薄薄的青纱缓缓地笼罩着整片寂静的山谷与村庄。"))
        // 完全无关文本未命中
        assertNull(manager.findAudioByText("一段完全无关的文本内容不存在于任何预制章节之中。"))
        // 归一化后为空的查询（纯标点）未命中
        assertNull(manager.findAudioByText("……"))
    }

    @Test
    fun `删除操作 - 单章与整书清理索引与缓存`() = runBlocking {
        server.enqueue(contentJson("　　甲段。"))
        val manager = makeManager(FakeSynthesizer())
        manager.awaitReady()
        val c1 = chapterRef("/ch/1", "第一章", 0)
        manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), listOf(c1))
        awaitTaskTerminal(manager)
        assertNotNull(manager.findAudioByText("甲段"))

        manager.deleteChapterAudio(BOOK_ID, c1.chapterId)
        assertNull(manager.findAudioByText("甲段"))
        assertTrue(manager.completedChapterIds(BOOK_ID).isEmpty())

        manager.deleteBookAudio(BOOK_ID)
        assertTrue(manager.completedChapterIds(BOOK_ID).isEmpty())
    }

    @Test
    fun `删除任务记录 - 同时清掉该书正文缓存`() = runBlocking {
        server.enqueue(contentJson("　　甲段。"))
        val root = tmp.newFolder()
        val store = PrefetchStore(root)
        val manager = makeManager(FakeSynthesizer(), root = root)
        manager.awaitReady()
        manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), listOf(chapterRef("/ch/1", "第一章", 0)))
        awaitTaskTerminal(manager)
        store.saveContent(BOOK_ID, "chapter-x", "第一章\\n\\n正文")
        store.saveContent("book-2", "chapter-y", "另一本\\n\\n正文")
        assertEquals(1, store.countContents(BOOK_ID))

        manager.deleteTask()

        // 任务记录没了就没有缓存轮再滚动淘汰它，必须一并清掉；其他书不受影响
        assertEquals(0, store.countContents(BOOK_ID))
        assertEquals(1, store.countContents("book-2"))
    }

    @Test
    fun `删除单章音频 - 已完成任务退回PARTIAL并可继续`() = runBlocking {
        server.enqueue(contentJson("　　甲段。"))
        server.enqueue(contentJson("　　甲段。"))
        val manager = makeManager(FakeSynthesizer())
        manager.awaitReady()
        val c1 = chapterRef("/ch/1", "第一章", 0)
        manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), listOf(c1))
        assertEquals(PrefetchTaskStatus.COMPLETED, awaitTaskTerminal(manager).status)

        assertTrue(manager.deleteChapterAudio(BOOK_ID, c1.chapterId))
        // COMPLETED 不退回 PARTIAL 的话 resumeTask 会拒绝，「继续」按钮点了没反应
        assertEquals(PrefetchTaskStatus.PARTIAL, manager.task.value!!.status)

        assertTrue(manager.resumeTask())
        assertEquals(PrefetchTaskStatus.COMPLETED, awaitTaskTerminal(manager).status)
    }

    @Test
    fun `正文缓存上限改为0 - 立即清空全部正文`() = runBlocking {
        val root = tmp.newFolder()
        val store = PrefetchStore(root)
        val manager = makeManager(FakeSynthesizer(), root = root)
        manager.awaitReady()
        store.saveContent(BOOK_ID, "c1", "一")
        store.saveContent("book-2", "c1", "二")
        assertEquals(2, store.countContents(BOOK_ID) + store.countContents("book-2"))

        manager.applyContentLimit(0)

        assertEquals(0, store.countContents(BOOK_ID))
        assertEquals(0, store.countContents("book-2"))
    }

    @Test
    fun `预制音色不存在 - 启动任务被拒绝且不留下任务`() = runBlocking {
        server.enqueue(contentJson("　　甲段。"))
        val manager = makeManager(FakeSynthesizer(), isKnownVoice = { false })
        manager.awaitReady()

        val result = manager.startTask(
            PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL),
            listOf(chapterRef("/ch/1", "第一章", 0)),
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("不存在"))
        assertNull(manager.task.value)
    }

    @Test
    fun `未选择章节或任务进行中 - startTask拒绝`() = runBlocking {
        server.enqueue(contentJson("　　甲段。"))
        val manager = makeManager(FakeSynthesizer())
        manager.awaitReady()

        assertTrue(manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), emptyList()).isFailure)
    }

    @Test
    fun `实时请求期间预制让位 - 需求结束后继续`() = runBlocking {
        server.enqueue(contentJson("　　甲段。"))
        val demand = com.mimotts.core.RealtimeDemand()
        val synthesizer = FakeSynthesizer()
        val manager = makeManager(synthesizer, realtimeDemand = demand)
        manager.awaitReady()

        // 模拟实时朗读进行中：预制循环段间挂起，不合成任何段落
        demand.enter()
        manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), listOf(chapterRef("/ch/1", "第一章", 0)))
        delay(800)
        assertTrue("实时需求期间不应合成任何段落", synthesizer.calls.isEmpty())
        assertEquals(PrefetchTaskStatus.PROCESSING, manager.task.value!!.status)

        // 需求结束后自动继续
        demand.leave()
        val completed = awaitTaskTerminal(manager)
        assertEquals(PrefetchTaskStatus.COMPLETED, completed.status)
    }

    @Test
    fun `清除记录后开新任务 - 旧循环被抢占不再复活`() = runBlocking {
        server.enqueue(contentJson("　　A1。\n　　A2。\n　　A3。"))
        server.enqueue(contentJson("　　B1。"))
        val synthesizer = FakeSynthesizer().apply { delayMs = 80 }
        val manager = makeManager(synthesizer)
        manager.awaitReady()

        // 书A 多章慢速任务，跑起来后清除记录并立刻开书B
        val bookA = PrefetchBookInfo("book-a", "书A", "https://a.example/")
        val bookB = PrefetchBookInfo("book-b", "书B", "https://b.example/")
        manager.startTask(
            bookA,
            listOf(chapterRef("/a/1", "A一", 0), chapterRef("/a/2", "A二", 1), chapterRef("/a/3", "A三", 2)),
        )
        awaitTask(manager) { it.status == PrefetchTaskStatus.PROCESSING }
        delay(120)
        manager.deleteTask()
        manager.startTask(bookB, listOf(chapterRef("/b/1", "B一", 0)))

        val b = awaitTaskTerminal(manager)
        assertEquals(bookB.bookId, b.book.bookId)
        assertEquals(PrefetchTaskStatus.COMPLETED, b.status)

        // 若旧循环复活，会继续合成 A 的后续章节并可能改写任务状态——这里两者都不应发生
        val callsAfterB = synthesizer.calls.size
        delay(600)
        assertEquals("旧循环不应复活继续合成", callsAfterB, synthesizer.calls.size)
        assertEquals("新任务状态不应被改写", PrefetchTaskStatus.COMPLETED, manager.task.value!!.status)
    }

    @Test
    fun `处理中的书拒绝整书删除 - 暂停后可删`() = runBlocking {
        server.enqueue(contentJson("　　甲段。"))
        val synthesizer = FakeSynthesizer().apply { delayMs = 60 }
        val manager = makeManager(synthesizer)
        manager.awaitReady()

        manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), listOf(chapterRef("/ch/1", "第一章", 0)))
        awaitTask(manager) { it.status == PrefetchTaskStatus.PROCESSING }
        assertEquals(false, manager.deleteBookAudio(BOOK_ID))

        manager.pauseTask()
        awaitTask(manager) { it.status == PrefetchTaskStatus.PAUSED }
        assertTrue(manager.deleteBookAudio(BOOK_ID))
        assertNull(manager.findAudioByText("甲段"))
    }

    @Test
    fun `处理中的书拒绝单章删除 - 暂停后可删`() = runBlocking {
        // 三段（标题+甲+乙）：门控在中间段触发暂停，保证暂停能在段间检查处生效
        server.enqueue(contentJson("　　甲段。\n　　乙段。"))
        val synthesizer = FakeSynthesizer().apply { delayMs = 60 }
        val manager = makeManager(synthesizer)
        manager.awaitReady()
        val c1 = chapterRef("/ch/1", "第一章", 0)

        synthesizer.gateText = "甲段。"
        synthesizer.gateAction = { manager.pauseTask() }

        manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), listOf(c1))
        awaitTask(manager) { it.status == PrefetchTaskStatus.PROCESSING }
        // 标题已合成进查表索引：处理中的书删单章被拒绝（与生成循环存在写竞争）
        val waitStart = System.currentTimeMillis()
        while (manager.findAudioByText("第一章") == null && System.currentTimeMillis() - waitStart < 5_000) {
            delay(20)
        }
        assertEquals(false, manager.deleteChapterAudio(BOOK_ID, c1.chapterId))
        assertNotNull(manager.findAudioByText("第一章"))

        // 暂停到位后单章可删
        awaitTask(manager) { it.status == PrefetchTaskStatus.PAUSED }
        assertTrue(manager.deleteChapterAudio(BOOK_ID, c1.chapterId))
        assertNull(manager.findAudioByText("第一章"))
    }

    @Test
    fun `音色过滤 - 查表只命中当前生效音色的章节`() = runBlocking {
        server.enqueue(contentJson("　　甲段。"))
        val manager = makeManager(FakeSynthesizer(), prefetchVoice = "冰糖")
        manager.awaitReady()
        manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), listOf(chapterRef("/ch/1", "第一章", 0)))
        awaitTaskTerminal(manager)

        // 当前音色（冰糖）命中
        assertNotNull(manager.findAudioByText("甲段", "冰糖"))
        // 其他音色（茉莉）不命中
        assertNull(manager.findAudioByText("甲段", "茉莉"))
        // 不传音色 = 全局搜索（兼容测试与全局语义）
        assertNotNull(manager.findAudioByText("甲段"))
    }

    @Test
    fun `effectiveVoice - 预制音色空白时用预制默认音色 不跟随应用选中音色`() = runBlocking {
        // 回归（真机 bug）：弹窗把空白设置展示成默认音色「冰糖」，而请求侧回退到应用内
        // 选中音色（用户当时是自建克隆）——窗口显示冰糖、实际发的是克隆，用户只能靠
        // 窗口判断该不该重新预制，两处解析必须同源。
        // 应用音色刻意取非默认值：若实现回退到 configSnapshot().voice，断言即失败。
        val manager = makeManager(FakeSynthesizer(), prefetchVoice = "", appVoice = "自建克隆")
        manager.awaitReady()
        assertEquals("冰糖", manager.effectiveVoice())

        // 用户亲手选过则以设置为准（空白的默认值不覆盖用户选择）
        voiceSetting.set("茉莉")
        assertEquals("茉莉", manager.effectiveVoice())
    }

    /**
     * 旧任务固化的是「上一版实现解析出的音色」——真机上就是应用内选中的克隆。
     * 恢复（[PrefetchBookManager.resumeTask]）沿用任务里的 voiceId，**不重新解析**
     * [PrefetchBookManager.effectiveVoice]；发往 API 的音色必须仍是任务固化的那个，
     * 否则同一份 index.json 会在新旧音色之间反复横跳（重新生成整章）。
     */
    @Test
    fun `恢复旧任务 - 沿用任务固化音色而非当前生效音色`() = runBlocking {
        server.enqueue(contentJson("　　甲段。"))
        val synthesizer = FakeSynthesizer().apply { apiKeyMissing = true }
        val root = tmp.newFolder()
        // 建任务时设置空白 → 固化为默认音色「冰糖」
        val manager = makeManager(synthesizer, root = root, prefetchVoice = "")
        manager.awaitReady()
        manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), listOf(chapterRef("/ch/1", "第一章", 0)))
        val paused = awaitTask(manager) { it.status == PrefetchTaskStatus.PAUSED }
        assertEquals("冰糖", paused.voiceId)

        // 之后用户改了预制音色（或应用音色）——恢复仍须用任务里固化的那个
        synthesizer.apiKeyMissing = false
        voiceSetting.set("茉莉")
        manager.resumeTask()
        awaitTaskTerminal(manager)

        val written = PrefetchStore(root).readIndex(BOOK_ID, chapterRef("/ch/1", "第一章", 0).chapterId)
        assertEquals("恢复不得改写任务固化音色", "冰糖", written?.voiceId)
        assertNotNull("按任务固化的音色应能查到", manager.findAudioByText("甲段", "冰糖"))
    }

    @Test
    fun `本地预制库 - 离线时也能看到已预制书籍与章节进度`() = runBlocking {
        server.enqueue(contentJson("　　甲段。\n　　乙段。"))
        val manager = makeManager(FakeSynthesizer())
        manager.awaitReady()
        assertTrue(manager.localLibrary.value.isEmpty())

        // 预制一章（三段落：标题 + 甲 + 乙）
        manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), listOf(chapterRef("/ch/1", "第一章", 0)))
        awaitTaskTerminal(manager)

        val local = manager.localLibrary.value[BOOK_ID]
        assertNotNull("离线库应包含已预制的书", local)
        assertEquals("测试书", local!!.bookName)
        assertEquals("冰糖", local.voiceId)
        val chapter = local.chapters.single()
        assertEquals("第一章", chapter.chapterTitle)
        assertEquals(0, chapter.chapterIndex)
        assertEquals(3, chapter.totalSegments)
        assertEquals(3, chapter.completedSegments)
        assertTrue(chapter.completed)
    }

    @Test
    fun `本地预制库 - 未完成的章节也列出并标出段落进度`() = runBlocking {
        // 四段中「失败段」必失败：章节停在 PARTIAL，离线库仍要列出它（有音频就有价值）
        server.enqueue(contentJson("　　甲段。\n　　失败段。\n　　乙段。"))
        val synthesizer = FakeSynthesizer().apply { failTexts = setOf("失败段。") }
        val root = tmp.newFolder()
        val manager = makeManager(synthesizer, root = root)
        manager.awaitReady()
        val c1 = chapterRef("/ch/1", "第一章", 0)
        manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), listOf(c1))
        val partial = awaitTaskTerminal(manager)
        assertEquals(PrefetchTaskStatus.PARTIAL, partial.status)

        // 盘上索引才是真实进度：4 段中 3 段有音频，失败段单独记了 error（可断点续跑）
        val index = PrefetchStore(root).readIndex(BOOK_ID, c1.chapterId)!!
        assertEquals(4, index.segments.size)
        assertEquals(3, index.segments.count { it.fileSize > 0 })
        assertNotNull("失败段应记录错误原因", index.segments.first { it.text == "失败段。" }.error)
        assertEquals(PrefetchIndexStatus.PROCESSING.name, index.metadata.status)

        // 离线库的分母必须用「真实分段总数」而非「查表索引里的段落数」：
        // 查表索引只收「有音频且无 error」的段，失败段不在其中——拿它当分母的话，
        // 这个 3/4 的 PARTIAL 章节会显示成 3/3（看起来已全部完成），正是要防的情况
        val chapter = manager.localLibrary.value[BOOK_ID]!!.chapters.single()
        assertEquals(4, chapter.totalSegments)
        assertEquals(3, chapter.completedSegments)
        assertFalse("段落没跑完不算整章完成", chapter.completed)
    }

    @Test
    fun `本地预制库 - 按章号排序且删除音频后从离线书架消失`() = runBlocking {
        server.enqueue(contentJson("　　甲段。"))
        server.enqueue(contentJson("　　乙段。"))
        server.enqueue(contentJson("　　丙段。"))
        val manager = makeManager(FakeSynthesizer())
        manager.awaitReady()
        // 逆序预制三章：离线列表必须按章号升序（bookId/chapterId 都是哈希，没有顺序可言）
        manager.startTask(
            PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL),
            listOf(
                chapterRef("/ch/3", "第三章", 2),
                chapterRef("/ch/1", "第一章", 0),
                chapterRef("/ch/2", "第二章", 1),
            ),
        )
        awaitTaskTerminal(manager)
        val titles = manager.localLibrary.value[BOOK_ID]!!.chapters.map { it.chapterTitle }
        assertEquals(listOf("第一章", "第二章", "第三章"), titles)

        manager.deleteChapterAudio(BOOK_ID, chapterRef("/ch/1", "第一章", 0).chapterId)
        assertFalse(
            "删除的章节不该再出现在离线列表",
            manager.localLibrary.value[BOOK_ID]!!.chapters.any { it.chapterTitle == "第一章" }
        )
    }

    /**
     * 阅读 Web 服务没开是**用户侧常态**（忘记在阅读内开启「我的 → Web 服务」），不是本程序
     * 故障：同一原因连续失败只记一条日志，且不记 W。否则进页面 / 点刷新 / 点「重新连接」
     * 每次都往调试日志里刷一条，真机反馈就是「日志老是弹连接阅读 Web 服务失败」。
     *
     * 降噪只作用于日志：UI 侧的错误状态（连接胶囊 / 指引弹窗）照旧拿到原因。
     */
    @Test
    fun `书架拉取失败 - 未开服务时同类失败只记一条且不记 W`() = runBlocking {
        LogManager.setDebugMode(true)
        try {
            val manager = makeManager(FakeSynthesizer(), baseUrl = "http://127.0.0.1:${unusedPort()}")
            manager.awaitReady()

            repeat(3) { assertTrue("未连接时刷新应失败", manager.refreshBookshelf().isFailure) }

            val failures = LogManager.logs.value.filter { it.message.startsWith("书架拉取失败") }
            assertEquals("同一原因连续失败只应记一条", 1, failures.size)
            assertEquals("未开服务属用户侧提示，不该记 W", "I", failures.single().level)
            assertTrue(
                "日志要说清该去开什么：${failures.single().message}",
                failures.single().message.contains("Web 服务") &&
                    failures.single().message.contains("127.0.0.1:1122"),
            )
            // 降噪不吞掉 UI 需要的错误原因
            assertNotNull(manager.bookshelfError.value)
        } finally {
            LogManager.setDebugMode(false)
            LogManager.clear()
        }
    }

    /** 取一个当前没人监听的本地端口（连上去必被拒 = 模拟「阅读 Web 服务没开」） */
    private fun unusedPort(): Int = java.net.ServerSocket(0).use { it.localPort }

    /**
     * 离开页面 / 切 tab 会取消 `refreshBookshelf()`，而 `runCatching` 会把
     * CancellationException 也吞成一次「书架拉取失败」——真机日志里出现过
     * `书架拉取失败: The coroutine scope left the composition`，并且还会把错误态写进 UI。
     * 取消不是失败：不写错误态、不记日志。
     */
    @Test
    fun `书架拉取 - 页面销毁导致的取消不算失败`() = runBlocking {
        LogManager.setDebugMode(true)
        try {
            // 不响应：请求会一直挂着，直到协程被取消
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val manager = makeManager(FakeSynthesizer())
            manager.awaitReady()

            val job = launch(Dispatchers.IO) { manager.refreshBookshelf() }
            var waited = 0
            while (server.requestCount == 0 && waited < 500) {
                delay(10)
                waited++
            }
            assertEquals("请求应已发出", 1, server.requestCount)
            job.cancelAndJoin()

            assertNull("取消不该被写成错误态", manager.bookshelfError.value)
            assertTrue(
                "取消不该记成拉取失败: ${LogManager.logs.value.map { it.message }}",
                LogManager.logs.value.none { it.message.startsWith("书架拉取失败") },
            )
        } finally {
            LogManager.setDebugMode(false)
            LogManager.clear()
        }
    }

    /**
     * 书架连接状态必须区分「还没试过」与「试过且成功」。
     *
     * 旧判据是「有没有错误」：进程刚起时还没试过连接，错误态是空的，而书架快照可能已从
     * 磁盘恢复了几十本书——那一瞬若按「无错误 = 已连接」算，整本书架（含没预制过的）
     * 会先渲染出来，等真实连接结果到达后又收缩成「只有盘上真有预制音频的书」，
     * 用户看到的就是「未预制的书封面一闪而过」（真机实测踩过）。
     */
    @Test
    fun `书架连接状态 - 未试过连接时不是已连接`() = runBlocking {
        val manager = makeManager(FakeSynthesizer())
        manager.awaitReady()

        assertEquals(
            "还没试过连接时不能算已连接",
            ShelfState.UNKNOWN,
            manager.shelfState.value,
        )
    }

    @Test
    fun `书架连接状态 - 拉取成功后为CONNECTED 失败后为FAILED`() = runBlocking {
        server.enqueue(shelfJson("https://a/1", "https://a/2"))
        val manager = makeManager(FakeSynthesizer())
        manager.awaitReady()

        assertTrue(manager.refreshBookshelf().isSuccess)
        assertEquals(ShelfState.CONNECTED, manager.shelfState.value)

        // 之后连不上：状态必须翻成 FAILED（不能停在 CONNECTED 装作还连着）
        val dead = makeManager(FakeSynthesizer(), baseUrl = "http://127.0.0.1:${unusedPort()}")
        dead.awaitReady()
        assertTrue(dead.refreshBookshelf().isFailure)
        assertEquals(ShelfState.FAILED, dead.shelfState.value)
    }

    /**
     * 离线浏览的根基：失联**不清空**书架快照。
     *
     * 快照还在，但状态是 FAILED —— UI 据此按离线口径过滤，只留盘上真有预制内容的书，
     * 而不是把整本快照的书当成在线书架。
     */
    @Test
    fun `书架连接状态 - 失联后快照仍在但状态为FAILED`() = runBlocking {
        val root = tmp.newFolder()
        server.enqueue(shelfJson("https://a/1", "https://a/2"))
        val manager = makeManager(FakeSynthesizer(), root = root)
        manager.awaitReady()
        assertTrue(manager.refreshBookshelf().isSuccess)

        val reloaded = makeManager(FakeSynthesizer(), root = root, baseUrl = "http://127.0.0.1:${unusedPort()}")
        reloaded.awaitReady()
        // 快照已从磁盘恢复
        assertEquals(2, reloaded.bookshelf.value.size)
        // 但还没试过连接 → UNKNOWN，不能算已连接
        assertEquals(ShelfState.UNKNOWN, reloaded.shelfState.value)

        assertTrue(reloaded.refreshBookshelf().isFailure)
        assertEquals(ShelfState.FAILED, reloaded.shelfState.value)
        // 失联不清空快照
        assertEquals(2, reloaded.bookshelf.value.size)
    }

    @Test
    fun `书架快照 - 在线拉取后离线书架可恢复`() = runBlocking {
        val root = tmp.newFolder()
        // 章节列表只在用户打开某本书时拉取（刷新书架不该为几十本书各发一次请求），
        // 后两条 enqueue 对应两本书的 fetchChapters——拉取成功即并回快照
        server.enqueue(shelfJson("https://a/1", "https://a/2"))
        server.enqueue(chaptersJson("一", "二"))
        server.enqueue(chaptersJson("三"))
        val manager = makeManager(FakeSynthesizer(), root = root)
        manager.awaitReady()
        assertTrue(manager.refreshBookshelf().isSuccess)
        assertEquals(1, server.requestCount) // 刷新书架只有 1 次请求

        manager.fetchChapters(LegadoWebClient.LegadoBook("书1", "", "https://a/1", "", 2, 0, ""))
        manager.fetchChapters(LegadoWebClient.LegadoBook("书2", "", "https://a/2", "", 1, 0, ""))

        // 重启（新实例）：离线书架 = 上次拉到的书架
        val reloaded = makeManager(FakeSynthesizer(), root = root)
        reloaded.awaitReady()
        assertEquals(
            listOf("https://a/1", "https://a/2"),
            reloaded.bookshelf.value.map { it.bookUrl }
        )
        // 章节随 fetchChapters 落盘，离线可直接读回（两本书互不覆盖）。
        // readChapters 按书籍目录哈希取，不是原 bookUrl
        assertEquals(
            listOf("一", "二"),
            PrefetchStore(root).readChapters(PrefetchTextProcessor.safeDirName("https://a/1"))!!.map { it.title }
        )
        assertEquals(
            listOf("三"),
            PrefetchStore(root).readChapters(PrefetchTextProcessor.safeDirName("https://a/2"))!!.map { it.title }
        )
    }

    /**
     * 章节目录去重：阅读侧书源损坏时 getChapterList 可能返回重复章节 url，
     * 章节页 LazyColumn 以 url 为 key，重复即「key was already used」崩溃
     * ——用户感知是「这本书一点开就闪退，再也进不去」。fetchChapters 必须
     * 在入口处去重（保首次出现），且落盘快照里同样没有重复。
     */
    @Test
    fun `fetchChapters - 重复章节url去重保首次 不落坏数据`() = runBlocking {
        val root = tmp.newFolder()
        server.enqueue(shelfJson("https://a/1"))
        server.enqueue(MockResponse().setBody(
            """{"isSuccess":true,"errorMsg":"","data":[
                {"index":0,"title":"一","url":"https://c/1"},
                {"index":1,"title":"二","url":"https://c/2"},
                {"index":2,"title":"一(重复)","url":"https://c/1"}
            ]}"""
        ))
        val manager = makeManager(FakeSynthesizer(), root = root)
        manager.awaitReady()
        assertTrue(manager.refreshBookshelf().isSuccess)

        val result = manager.fetchChapters(LegadoWebClient.LegadoBook("书1", "", "https://a/1", "", 3, 0, ""))
        assertTrue(result.isSuccess)
        val chapters = result.getOrThrow()
        assertEquals(listOf("https://c/1", "https://c/2"), chapters.map { it.url })
        assertEquals("一", chapters[0].title) // 保首次出现
        // 落盘的快照同样无重复
        val cached = PrefetchStore(root).readChapters(PrefetchTextProcessor.safeDirName("https://a/1"))!!
        assertEquals(listOf("https://c/1", "https://c/2"), cached.map { it.url })
    }

    /**
     * 换音色后续跑（默认处置）：旧音色章节的音频**保留**，不再整章删掉重做。
     *
     * 用户选定的语义是「当前进度继续」——旧章照样出声（[PrefetchBookManager.lookupSegment]
     * 严格匹配未命中后回退按文本命中），也算在「已预制」里（[PrefetchBookManager.completedChapterIds]
     * 不按音色过滤）。否则用户会看到「明明预制过却显示没预制、点重跑又要花几小时额度」。
     */
    @Test
    fun `换音色续跑 - 旧音色章节保留断点 只补没做过的段`() = runBlocking {
        server.enqueue(contentJson("　　甲段。"))
        val synthesizer = FakeSynthesizer()
        val manager = makeManager(synthesizer, prefetchVoice = "冰糖")
        manager.awaitReady()

        // 第一次：冰糖预制
        manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), listOf(chapterRef("/ch/1", "第一章", 0)))
        awaitTaskTerminal(manager)
        assertEquals(2, synthesizer.calls.size) // 标题 + 甲段
        val chapterId = chapterRef("/ch/1", "第一章", 0).chapterId
        assertEquals(setOf(chapterId), manager.completedChapterIds(BOOK_ID))
        assertEquals(mapOf(chapterId to "冰糖"), manager.completedChapterVoices(BOOK_ID))

        // 换茉莉续跑：不重做（不额外合成），旧章仍计入已预制
        voiceSetting.set("茉莉")
        assertEquals("茉莉", manager.effectiveVoice())
        manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), listOf(chapterRef("/ch/1", "第一章", 0)))
        awaitTaskTerminal(manager)
        assertEquals("旧章音频保留，不该重新合成", 2, synthesizer.calls.size)
        assertEquals("已预制标记不按音色过滤", setOf(chapterId), manager.completedChapterIds(BOOK_ID))
        assertEquals(mapOf(chapterId to "冰糖"), manager.completedChapterVoices(BOOK_ID))

        // 严格匹配（查表过滤接口）仍按音色：旧音色章节不冒充新音色
        assertNull(manager.findAudioByText("甲段", "茉莉"))
        assertNotNull(manager.findAudioByText("甲段", "冰糖"))
        assertNotNull(manager.findAudioByText("甲段"))

        // 播放侧两段式：旧音色章节回退命中，照旧出声（这正是「保留」的意义）
        assertNotNull("旧音色章节应回退命中播放", manager.lookupSegment("甲段。"))

        // 离线库同时给出「章级真值」与「本书混音色」的事实
        val local = manager.localLibrary.value[BOOK_ID]!!
        assertEquals(listOf("冰糖"), local.voiceIds)
        assertFalse(local.mixedVoice)
    }

    /**
     * 换音色重跑（用户选「重新预制」）：[PrefetchBookManager.startTask] 的
     * regenerateAll=true 才删旧音频整章重做——默认绝不删，用户的进度不能被默默清掉。
     */
    @Test
    fun `换音色重跑 - 选重新预制时旧音色章节整章重新生成`() = runBlocking {
        server.enqueue(contentJson("　　甲段。"))
        server.enqueue(contentJson("　　甲段。"))
        val synthesizer = FakeSynthesizer()
        val manager = makeManager(synthesizer, prefetchVoice = "冰糖")
        manager.awaitReady()

        manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), listOf(chapterRef("/ch/1", "第一章", 0)))
        awaitTaskTerminal(manager)
        assertEquals(2, synthesizer.calls.size)
        assertNotNull(manager.findAudioByText("甲段", "冰糖"))

        // 换茉莉 + 明确要求重做：断点不生效（音色不同），整章重新生成
        voiceSetting.set("茉莉")
        manager.startTask(
            PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL),
            listOf(chapterRef("/ch/1", "第一章", 0)),
            regenerateAll = true,
        )
        awaitTaskTerminal(manager)
        assertEquals(4, synthesizer.calls.size) // 重新合成标题 + 甲段
        assertNull(manager.findAudioByText("甲段", "冰糖")) // 旧音色不再命中
        assertNotNull(manager.findAudioByText("甲段", "茉莉")) // 新音色命中
        assertEquals("重做后该章音色即新音色", mapOf(chapterRef("/ch/1", "第一章", 0).chapterId to "茉莉"), manager.completedChapterVoices(BOOK_ID))
    }

    /**
     * 同音色「重新预制」回归（真机崩溃 ForegroundServiceDidNotStartInTimeException 的根因路径）：
     * 上一条 保留（regenerateAll=false）任务已把旧音色章复用成 COMPLETED，紧接着选「重新预制」
     * （regenerateAll=true）且任务音色仍与上一条相同时——必须真正删旧音频、按该音色重做，
     * 而不是把上一条任务的已完成章继承过来空转（旧音频不删、任务瞬间收尾）。
     */
    @Test
    fun `同音色重新预制 - 已COMPLETED任务选重做必须真重新生成 而非继承空转`() = runBlocking {
        server.enqueue(contentJson("　　甲段。")) // 冰糖首做读正文
        server.enqueue(contentJson("　　甲段。")) // 御姐「重新预制」删旧索引后重读正文
        val synthesizer = FakeSynthesizer()
        val manager = makeManager(synthesizer, prefetchVoice = "冰糖")
        manager.awaitReady()

        val book = PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL)
        val ch1 = chapterRef("/ch/1", "第一章", 0)

        // 旧章是冰糖：两次合成（标题 + 甲段）
        manager.startTask(book, listOf(ch1))
        awaitTaskTerminal(manager)
        assertEquals(2, synthesizer.calls.size)
        assertNotNull(manager.findAudioByText("甲段", "冰糖"))

        // 切到御姐，先「保留继续」：任务音色=御姐，沿用旧冰糖音频（不新增合成），任务瞬间 COMPLETED
        voiceSetting.set("御姐")
        manager.startTask(book, listOf(ch1), regenerateAll = false)
        val keep = awaitTaskTerminal(manager)
        assertEquals(PrefetchTaskStatus.COMPLETED, keep.status)
        assertEquals("保留不重做，沿用旧音色音频", 2, synthesizer.calls.size)
        assertEquals("御姐", keep.voiceId)

        // 选「重新预制」：任务音色仍=御姐（与上一条任务同音色，无修复时命中继承 bug），
        // 但必须删掉旧冰糖音频、按御姐重做——而不是继承 COMPLETED 章空转
        manager.startTask(book, listOf(ch1), regenerateAll = true)
        val redo = awaitTaskTerminal(manager)
        assertEquals(PrefetchTaskStatus.COMPLETED, redo.status)
        assertEquals("重新预制必须重新合成（标题 + 甲段）", 4, synthesizer.calls.size)
        assertNull("旧冰糖音频应被删除", manager.findAudioByText("甲段", "冰糖"))
        assertNotNull("应按御姐生成新音频", manager.findAudioByText("甲段", "御姐"))
        assertEquals("重做后该章音色即新音色", mapOf(ch1.chapterId to "御姐"), manager.completedChapterVoices(BOOK_ID))
    }

    /**
     * 「删了再预制整本」回归（真机 19ms 崩溃的另一条入口）：
     * 上一次任务已把所选章全部做完，再点「开始预制」时若无脑复用旧任务，生成循环对
     * COMPLETED 章全 `continue`，任务瞬间收尾，Application 观察者立刻 stop 前台服务，
     * 与刚发出的 startForegroundService 连击 → ForegroundServiceDidNotStartInTimeException。
     * 这里必须**直接拒绝**（并给用户可读原因），而不是起一个空转任务。
     */
    @Test
    fun `重复预制已完成章 - 直接拒绝而不是起空转任务`() = runBlocking {
        server.enqueue(contentJson("　　甲段。"))
        val synthesizer = FakeSynthesizer()
        val manager = makeManager(synthesizer, prefetchVoice = "冰糖")
        manager.awaitReady()

        val book = PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL)
        val ch1 = chapterRef("/ch/1", "第一章", 0)
        manager.startTask(book, listOf(ch1))
        val done = awaitTaskTerminal(manager)
        assertEquals(PrefetchTaskStatus.COMPLETED, done.status)
        assertEquals(2, synthesizer.calls.size)

        // 同样的章再点一次「开始预制」：应拒绝，且不产生任何新合成、任务状态不被拖回 PROCESSING
        val again = manager.startTask(book, listOf(ch1))
        assertTrue("所选章均已预制完成时不该起空转任务", again.isFailure)
        assertTrue(
            "拒绝原因要能直接显示给用户",
            again.exceptionOrNull()?.message.orEmpty().contains("均已预制完成"),
        )
        assertEquals("不该重新合成任何段落", 2, synthesizer.calls.size)
        assertEquals(PrefetchTaskStatus.COMPLETED, manager.task.value!!.status)
        assertNotNull("旧音频必须原样保留", manager.findAudioByText("甲段", "冰糖"))
    }

    /**
     * 换音色「重新预制」白删回归（先预制再改）：重做若在中途取不到正文（阅读 Web 服务未连接/超时），
     * 任务是暂停而非完成——此时旧音色音频必须仍保留、查表照常命中，不能被先删掉导致阅读「未命中预制音频」回退实时合成。
     */
    @Test
    fun `重新预制 - 取正文失败时保留旧音色音频 不白删`() = runBlocking {
        server.enqueue(contentJson("　　甲段。")) // 冰糖首做读正文
        server.enqueue( // 御姐重做时正文拉取失败（模拟阅读 Web 服务未连接/超时）
            MockResponse().setBody(
                Gson().toJson(mapOf("isSuccess" to false, "errorMsg" to "阅读 Web 服务未连接"))
            )
        )
        val synthesizer = FakeSynthesizer()
        val manager = makeManager(synthesizer, prefetchVoice = "冰糖")
        manager.awaitReady()
        val book = PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL)
        val ch1 = chapterRef("/ch/1", "第一章", 0)

        // 冰糖首做 → 旧音色已提交
        manager.startTask(book, listOf(ch1))
        awaitTaskTerminal(manager)
        assertEquals(2, synthesizer.calls.size)
        assertNotNull("首做后冰糖音频应已提交", manager.findAudioByText("甲段", "冰糖"))

        // 换御姐重做，但正文拉不到 → 任务暂停（新音色根本没合成）
        voiceSetting.set("御姐")
        manager.startTask(book, listOf(ch1), regenerateAll = true)
        val redo = awaitTask(manager) { it.status == PrefetchTaskStatus.PAUSED }
        assertEquals(PrefetchTaskStatus.PAUSED, redo.status)

        // 关键回归：旧冰糖音频仍保留（查表照常命中），未被先删；新御姐音频不进查表
        assertNotNull("重做失败时旧冰糖音频必须保留（先预制再改）", manager.findAudioByText("甲段", "冰糖"))
        assertNull("未成功的新御姐音频不该进入查表", manager.findAudioByText("甲段", "御姐"))
    }

    /**
     * 混音色：换音色后补的**新章**按新音色合成，与保留的旧章并存。
     * 本书会出现两种音色，[LocalBook.voiceIds] 必须如实全部列出；
     * 逐章真值走 [PrefetchBookManager.completedChapterVoices]。
     */
    @Test
    fun `混音色 - 换音色后新章按新音色合成 旧章原样保留`() = runBlocking {
        server.enqueue(contentJson("　　甲段。"))
        server.enqueue(contentJson("　　乙段。"))
        val synthesizer = FakeSynthesizer()
        val manager = makeManager(synthesizer, prefetchVoice = "冰糖")
        manager.awaitReady()

        manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), listOf(chapterRef("/ch/1", "第一章", 0)))
        awaitTaskTerminal(manager)

        // 换茉莉，预制第二章：旧章不动，新章用茉莉
        voiceSetting.set("茉莉")
        manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), listOf(chapterRef("/ch/2", "第二章", 1)))
        awaitTaskTerminal(manager)
        assertEquals(listOf("第一章", "甲段。", "第二章", "乙段。"), synthesizer.calls)
        assertNotNull("第一章仍是旧音色", manager.findAudioByText("甲段", "冰糖"))
        assertNotNull("第二章是新音色", manager.findAudioByText("乙段", "茉莉"))

        val c1 = chapterRef("/ch/1", "第一章", 0).chapterId
        val c2 = chapterRef("/ch/2", "第二章", 1).chapterId
        assertEquals(mapOf(c1 to "冰糖", c2 to "茉莉"), manager.completedChapterVoices(BOOK_ID))
        assertTrue("两章都算已预制", manager.completedChapterIds(BOOK_ID) == setOf(c1, c2))

        val local = manager.localLibrary.value[BOOK_ID]!!
        assertEquals(listOf("冰糖", "茉莉"), local.voiceIds)
        assertTrue("本书混音色，UI 必须能看出来", local.mixedVoice)
        // 查表：两个音色各自的章都能按当下生效音色命中（互不抢）
        assertNotNull(manager.lookupSegment("乙段。"))
        assertNotNull(manager.lookupSegment("甲段。"))
    }

    @Test
    fun `API Key缺失 - 首段即停任务不空转后续章节且断点保留`() = runBlocking {
        // 三章各两段：若逐段重跑，30 段全试完仍 FAILED（真机 4 秒空转 2000 段的 bug）
        server.enqueue(contentJson("　　甲段。"))
        server.enqueue(contentJson("　　乙段。"))
        server.enqueue(contentJson("　　丙段。"))
        val synthesizer = FakeSynthesizer().apply { apiKeyMissing = true }
        val manager = makeManager(synthesizer)
        manager.awaitReady()

        manager.startTask(
            PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL),
            listOf(
                chapterRef("/ch/1", "第一章", 0),
                chapterRef("/ch/2", "第二章", 1),
                chapterRef("/ch/3", "第三章", 2),
            ),
        )
        // PAUSED 而非 FAILED：配好 Key 后「继续」即从断点续跑，无需重新选章节
        val aborted = awaitTask(manager) { it.status == PrefetchTaskStatus.PAUSED }
        assertNotNull("应记录中止原因供 UI 显示", aborted.abortReason)
        assertEquals("请先在设置中配置 MiMo API Key", aborted.abortReason)

        // 第一章标题段（首段）失败即停：不再空转第一章剩余段，也不碰第二/三章
        assertEquals(listOf("第一章"), synthesizer.calls)
        // 中止章回退 PENDING（断点保留），不写 FAILED——它不是合成失败
        val c1 = aborted.chapters.first { it.chapterId == chapterRef("/ch/1", "第一章", 0).chapterId }
        assertEquals(PrefetchChapterStatus.PENDING, c1.status)
        assertEquals("中止不应给章节记错误", null, c1.error)
        // 后续章节从未开始
        assertTrue(aborted.chapters.drop(1).all { it.status == PrefetchChapterStatus.PENDING })
    }

    @Test
    fun `API Key缺失 - 配好后继续从断点跑完且不再重试空转`() = runBlocking {
        server.enqueue(contentJson("　　甲段。\n　　乙段。"))
        val synthesizer = FakeSynthesizer().apply { apiKeyMissing = true }
        val manager = makeManager(synthesizer)
        manager.awaitReady()

        manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), listOf(chapterRef("/ch/1", "第一章", 0)))
        val aborted = awaitTask(manager) { it.status == PrefetchTaskStatus.PAUSED }
        assertEquals("请先在设置中配置 MiMo API Key", aborted.abortReason)
        assertEquals(listOf("第一章"), synthesizer.calls)

        // 用户去设置配好 Key：恢复后断点续跑（标题段当时失败需重试 + 正文段）
        synthesizer.apiKeyMissing = false
        manager.resumeTask()
        val done = awaitTaskTerminal(manager)
        assertEquals(PrefetchTaskStatus.COMPLETED, done.status)
        assertEquals("中止原因应在恢复后清除", null, done.abortReason)
        assertEquals(listOf("第一章", "第一章", "甲段。", "乙段。"), synthesizer.calls)
        assertNotNull(manager.findAudioByText("甲段"))
    }

    @Test
    fun `克隆音色参考音频缺失 - 同属致命错误立即停任务`() = runBlocking {
        // 克隆音色被删 / 音频文件丢失：每段都会在同一处必败，重试无意义。
        // 若不识别为致命错误，会逐段空转把整本书刷成 FAILED（与 Key 缺失同形态）
        server.enqueue(contentJson("　　甲段。\n　　乙段。"))
        val synthesizer = FakeSynthesizer().apply { cloneAudioMissing = true }
        val manager = makeManager(synthesizer, prefetchVoice = "克隆A")
        manager.awaitReady()

        manager.startTask(
            PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL),
            listOf(chapterRef("/ch/1", "第一章", 0), chapterRef("/ch/2", "第二章", 1)),
        )
        val aborted = awaitTask(manager) { it.status == PrefetchTaskStatus.PAUSED }
        assertEquals("克隆音色的参考音频不可用，请重新上传或更换音色", aborted.abortReason)
        // 首段即停：不空转第一章剩余段，也不碰第二章
        assertEquals(listOf("第一章"), synthesizer.calls)
    }

    @Test
    fun `canResumeOffline - 未完成章都有断点索引时离线也能继续`() = runBlocking {
        // 第一章跑到一半（index.json 已写、含正文），第二章从未开始（无索引）
        server.enqueue(contentJson("　　甲段。\n　　乙段。"))
        val synthesizer = FakeSynthesizer()
        val manager = makeManager(synthesizer)
        manager.awaitReady()
        val c1 = chapterRef("/ch/1", "第一章", 0)
        val c2 = chapterRef("/ch/2", "第二章", 1)
        // 合成「乙段。」时请求暂停：第一章索引已写盘，第二章不会开始
        synthesizer.gateText = "乙段。"
        synthesizer.gateAction = { manager.pauseTask() }

        manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), listOf(c1, c2))
        val paused = awaitTask(manager) { it.status == PrefetchTaskStatus.PAUSED }

        // 单章有断点 ⇒ 可离线续跑；第二章从未开始（无索引）⇒ 也参与判定为 false
        assertEquals(PrefetchTaskStatus.PAUSED, paused.status)
        assertNotNull("暂停时第一章已有索引，段落可查", manager.findAudioByText("甲段"))
        assertFalse("第二章缺断点索引 ⇒ 离线不能继续", canResumeOfflineSafe(manager))

        // 把第二章从队列里去掉（模拟用户只续第一章）：只剩有断点的章 ⇒ 离线可继续
        val onlyFirst = paused.copy(
            chapters = paused.chapters.filter { it.chapterId == c1.chapterId },
        )
        val ok = withContext(Dispatchers.IO) {
            manager.isOfflineResumable(
                onlyFirst.book.bookId,
                onlyFirst.chapters,
                onlyFirst.voiceId,
                onlyFirst.regenerateAll,
            )
        }
        assertTrue("只剩有断点的第一章时应可离线继续", ok)
    }

    @Test
    fun `换音色重做 - 暂存断点可离线续跑且预检遵循同一取数规则`() = runBlocking {
        server.enqueue(contentJson("　　甲段。\n　　乙段。"))
        server.enqueue(contentJson("　　甲段。\n　　乙段。"))
        val root = tmp.newFolder()
        val store = PrefetchStore(root)
        val synthesizer = FakeSynthesizer()
        val manager = makeManager(synthesizer, root = root, prefetchVoice = "冰糖")
        manager.awaitReady()
        val book = PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL)
        val chapter = chapterRef("/ch/1", "第一章", 0)

        assertTrue(manager.startTask(book, listOf(chapter)).isSuccess)
        assertEquals(PrefetchTaskStatus.COMPLETED, awaitTaskTerminal(manager).status)
        assertNotNull(manager.findAudioByText("甲段", "冰糖"))

        // 新音色在暂存区合成两段后暂停，旧音频在提交前仍可播放。
        voiceSetting.set("御姐")
        synthesizer.gateText = "甲段。"
        synthesizer.gateAction = { manager.pauseTask() }
        assertTrue(manager.startTask(book, listOf(chapter), regenerateAll = true).isSuccess)
        val paused = awaitTask(manager) { it.status == PrefetchTaskStatus.PAUSED }
        val staged = store.readStagingIndex(BOOK_ID, chapter.chapterId)!!
        assertEquals("御姐", staged.voiceId)
        assertNotNull(manager.findAudioByText("甲段", "冰糖"))
        assertNull(manager.findAudioByText("甲段", "御姐"))

        suspend fun resumable(voice: String, redo: Boolean, states: List<PrefetchChapterState> = paused.chapters) =
            withContext(Dispatchers.IO) { manager.isOfflineResumable(BOOK_ID, states, voice, redo) }
        assertTrue("匹配的新音色暂存断点可供离线续跑", resumable("御姐", true))
        assertFalse("不匹配的暂存音色不能放行", resumable("茉莉", true))
        assertTrue("与已提交章同音色时优先复用已提交断点", resumable("冰糖", true))
        assertTrue("未选重做时优先复用已提交断点", resumable("茉莉", false))
        val orphan = chapterRef("/ch/2", "第二章", 1)
        store.writeStagingIndex(staged.copy(chapterId = orphan.chapterId, chapterTitle = orphan.chapterTitle))
        val orphanState = PrefetchChapterState(orphan.chapterId, orphan.chapterTitle, orphan.chapterIndex, PrefetchChapterStatus.PENDING, 0, 0, null)
        assertFalse("没有已提交章节时不能使用孤立暂存索引", resumable("御姐", true, listOf(orphanState)))

        // 真正断开阅读服务：只补最后一段，完成后查表切到新音色。
        server.shutdown()
        synthesizer.gateText = null
        val callsBeforeResume = synthesizer.calls.size
        waitFor { manager.resumeTask() }
        assertEquals(PrefetchTaskStatus.COMPLETED, awaitTaskTerminal(manager).status)
        assertEquals(listOf("乙段。"), synthesizer.calls.drop(callsBeforeResume))
        assertNull(manager.findAudioByText("甲段", "冰糖"))
        assertNotNull(manager.findAudioByText("甲段", "御姐"))
    }

    @Test
    fun `canResumeOffline - 全完成后空集合判 true 恢复为 no-op`() = runBlocking {
        server.enqueue(contentJson("　　甲段。"))
        val synthesizer = FakeSynthesizer()
        val manager = makeManager(synthesizer)
        manager.awaitReady()
        val c1 = chapterRef("/ch/1", "第一章", 0)
        manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), listOf(c1))
        val task = awaitTaskTerminal(manager)
        assertEquals(PrefetchTaskStatus.COMPLETED, task.status)
        // 无「未完成章」⇒ 空 all 为 true；resumeTask 本身对 COMPLETED 直接 return，无害
        assertTrue(manager.canResumeOffline())
        assertEquals(setOf(c1.chapterId), manager.completedChapterIds(BOOK_ID))
    }

    @Test
    fun `canResumeOffline - 从未开始的章只要正文缓存里有也能离线续跑`() = runBlocking {
        // 第二章从未预制（无断点索引），但正文缓存里有它（播放命中第一章后自动缓存）：
        // web 连不上时预制回退正文缓存 ⇒ 不需要联网也能合成 ⇒ 应判可离线续跑
        val synthesizer = FakeSynthesizer()
        val root = tmp.newFolder()
        val store = PrefetchStore(root)
        val manager = makeManager(synthesizer, root = root)
        manager.awaitReady()
        val c1 = chapterRef("/ch/1", "第一章", 0)
        val c2 = chapterRef("/ch/2", "第二章", 1)
        // 第一章有断点索引（写一个含正文的索引即可，不需要真合成）
        val index1 = PrefetchChapterIndex(
            bookId = BOOK_ID, bookName = "测试书", chapterId = c1.chapterId, chapterTitle = c1.chapterTitle,
            voiceId = "冰糖", speed = 10, content = "第一章\n\n正文", segments = emptyList(),
            metadata = PrefetchIndexMetadata(0, 0, "c", "u", "processing"),
        )
        store.writeIndex(index1)
        val states = listOf(
            PrefetchChapterState(c1.chapterId, c1.chapterTitle, c1.chapterIndex, PrefetchChapterStatus.PENDING, 0, 0, null),
            PrefetchChapterState(c2.chapterId, c2.chapterTitle, c2.chapterIndex, PrefetchChapterStatus.PENDING, 0, 0, null),
        )
        suspend fun resumable() = withContext(Dispatchers.IO) {
            manager.isOfflineResumable(BOOK_ID, states, VOICE, regenerateAll = false)
        }
        assertFalse("第二章缺索引缺缓存 ⇒ 不能离线", resumable())
        store.saveContent(BOOK_ID, c2.chapterId, "第二章\n\n缓存来的正文")
        assertTrue("正文缓存命中 ⇒ 可离线续跑", resumable())
    }

    @Test
    fun `正文缓存 - 播放命中后自动缓存后续章节 web断连时预制回退缓存`() = runBlocking {
        // 走完整闭环：预制第一章 → 查表命中（limit=2）→ 后台缓存第二、三章正文
        // → 再对第二章开预制任务但阅读 Web 服务断连：预制回退本地正文缓存照常合成；
        // 完成后该章缓存联动删除，未预制的第三章缓存保留
        val synthesizer = FakeSynthesizer()
        val root = tmp.newFolder()
        val store = PrefetchStore(root)
        val manager = makeManager(synthesizer, root = root, prefetchContentLimit = 2)
        manager.awaitReady()

        // 生产装配里 bookId = safeDirName(bookUrl)（PrefetchBookScreen），书架快照按它反查
        val bookId = PrefetchTextProcessor.safeDirName(BOOK_URL)
        val book = LegadoWebClient.LegadoBook(
            name = "测试书", author = "", bookUrl = BOOK_URL, coverUrl = "",
            totalChapterNum = 3, durChapterIndex = 0, durChapterTitle = "第一章",
        )
        val chapters = listOf(
            LegadoWebClient.LegadoChapter(0, "第一章", "$BOOK_URL/ch/1"),
            LegadoWebClient.LegadoChapter(1, "第二章", "$BOOK_URL/ch/2"),
            LegadoWebClient.LegadoChapter(2, "第三章", "$BOOK_URL/ch/3"),
        )
        store.saveBookshelf(listOf(book), mapOf(BOOK_URL to chapters))

        // 1) 预制第一章（一次正文请求 + 两次合成）
        server.enqueue(contentJson("　　甲段。"))
        val c1 = chapterRef("$BOOK_URL/ch/1", "第一章", 0)
        manager.startTask(PrefetchBookInfo(bookId, "测试书", BOOK_URL), listOf(c1))
        val done1 = awaitTaskTerminal(manager)
        assertEquals(PrefetchTaskStatus.COMPLETED, done1.status)

        // 2) 模拟朗读：查表命中（文件可读）→ 触发正文缓存（后台协程）
        assertNotNull(manager.lookupSegment("甲段"))
        // 后台缓存要拉两章正文 + 书架快照/章节列表都在本地，只有 getBookContent 走网络
        server.enqueue(contentJson("　　乙段。"))
        server.enqueue(contentJson("　　丙段。"))
        val c3 = chapterRef("$BOOK_URL/ch/3", "第三章", 2)
        waitFor { store.readContent(bookId, c3.chapterId) != null }

        // 3) 预制第二章：web 断连（含 OkHttp 自动重试共 2 个断连响应）→ 回退本地正文缓存
        val c2 = chapterRef("$BOOK_URL/ch/2", "第二章", 1)
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        manager.startTask(PrefetchBookInfo(bookId, "测试书", BOOK_URL), listOf(c2))
        val done2 = awaitTaskTerminal(manager)
        assertEquals("web 断连时预制应回退正文缓存完成", PrefetchTaskStatus.COMPLETED, done2.status)
        assertTrue("合成应来自缓存正文", synthesizer.calls.contains("乙段。"))
        // 章节完成 → 缓存联动删除；未预制的第三章缓存保留
        assertNull("已预制章的缓存正文应联动删除", store.readContent(bookId, c2.chapterId))
        assertNotNull("未预制章的缓存正文应保留", store.readContent(bookId, c3.chapterId))
        // 任务只预制了 c1、c2；c3 从未参与任务，只有缓存正文
        assertEquals(setOf(c1.chapterId, c2.chapterId), manager.completedChapterIds(bookId))
    }

    @Test
    fun `正文缓存 - 连上阅读服务即检查补缓存 不依赖播放命中`() = runBlocking {
        // 触发机制升级：不只是「朗读命中才缓存」——书架刷新连上阅读 Web 服务后，
        // 就主动为每本有任务的书检查缓存是否够 N 章，缺哪章补哪章。
        // 这里没有任何 lookupSegment 调用，缓存完全由连接事件驱动。
        val synthesizer = FakeSynthesizer()
        val root = tmp.newFolder()
        val store = PrefetchStore(root)
        val manager = makeManager(synthesizer, root = root, prefetchContentLimit = 2)
        manager.awaitReady()

        val bookId = PrefetchTextProcessor.safeDirName(BOOK_URL)
        val book = LegadoWebClient.LegadoBook(
            name = "测试书", author = "", bookUrl = BOOK_URL, coverUrl = "",
            totalChapterNum = 3, durChapterIndex = 0, durChapterTitle = "第一章",
        )
        val chapters = listOf(
            LegadoWebClient.LegadoChapter(0, "第一章", "$BOOK_URL/ch/1"),
            LegadoWebClient.LegadoChapter(1, "第二章", "$BOOK_URL/ch/2"),
            LegadoWebClient.LegadoChapter(2, "第三章", "$BOOK_URL/ch/3"),
        )
        store.saveBookshelf(listOf(book), mapOf(BOOK_URL to chapters))

        // 预制第一章：前沿=第一章，缓存目标为第二、三章
        server.enqueue(contentJson("　　甲段。"))
        val c1 = chapterRef("$BOOK_URL/ch/1", "第一章", 0)
        manager.startTask(PrefetchBookInfo(bookId, "测试书", BOOK_URL), listOf(c1))
        val done = awaitTaskTerminal(manager)
        assertEquals(PrefetchTaskStatus.COMPLETED, done.status)

        // 连接事件：刷新书架成功（=连上阅读 Web 服务）→ 应自动补缓存第二、三章
        server.enqueue(shelfJson(BOOK_URL))
        server.enqueue(contentJson("　　乙段。"))
        server.enqueue(contentJson("　　丙段。"))
        assertTrue(manager.refreshBookshelf().isSuccess)
        val c2 = chapterRef("$BOOK_URL/ch/2", "第二章", 1)
        val c3 = chapterRef("$BOOK_URL/ch/3", "第三章", 2)
        waitFor { store.readContent(bookId, c2.chapterId) != null && store.readContent(bookId, c3.chapterId) != null }
    }

    @Test
    fun `正文缓存 - 已缓存章连web比对 阅读侧正文变化时重写缓存`() = runBlocking {
        // 已缓存的章不是「缓存了就完事」——每轮命中都连 web 比对，阅读侧正文
        // 变化（换源/重新搜索缓存）时重写；一致则原样保留
        val synthesizer = FakeSynthesizer()
        val root = tmp.newFolder()
        val store = PrefetchStore(root)
        val manager = makeManager(synthesizer, root = root, prefetchContentLimit = 2)
        manager.awaitReady()
        val bookId = PrefetchTextProcessor.safeDirName(BOOK_URL)
        val book = LegadoWebClient.LegadoBook(
            name = "测试书", author = "", bookUrl = BOOK_URL, coverUrl = "",
            totalChapterNum = 3, durChapterIndex = 0, durChapterTitle = "第一章",
        )
        store.saveBookshelf(
            listOf(book),
            mapOf(BOOK_URL to listOf(
                LegadoWebClient.LegadoChapter(0, "第一章", "$BOOK_URL/ch/1"),
                LegadoWebClient.LegadoChapter(1, "第二章", "$BOOK_URL/ch/2"),
                LegadoWebClient.LegadoChapter(2, "第三章", "$BOOK_URL/ch/3"),
            )),
        )

        // 预制第一章（前沿=0，缓存轮目标=第二、三章）
        server.enqueue(contentJson("　　甲段。"))
        val c1 = chapterRef("$BOOK_URL/ch/1", "第一章", 0)
        val c2 = chapterRef("$BOOK_URL/ch/2", "第二章", 1)
        val c3 = chapterRef("$BOOK_URL/ch/3", "第三章", 2)
        manager.startTask(PrefetchBookInfo(bookId, "测试书", BOOK_URL), listOf(c1))
        awaitTaskTerminal(manager)

        // 手工铺「过期缓存」：第二章是旧正文、第三章与 web 一致
        store.saveContent(bookId, c2.chapterId, "第二章\n\n过期正文")
        store.saveContent(bookId, c3.chapterId, "第三章\n\n　　丙段。")

        // 命中 → 缓存轮：第二章比对不一致重写、第三章比对一致保留（各 1 次请求）
        server.enqueue(contentJson("　　乙段新版。"))
        server.enqueue(contentJson("　　丙段。"))
        assertNotNull(manager.lookupSegment("甲段"))
        waitFor {
            store.readContent(bookId, c2.chapterId) == "第二章\n\n　　乙段新版。"
        }
        assertEquals("不一致的缓存应被重写", "第二章\n\n　　乙段新版。", store.readContent(bookId, c2.chapterId))
        assertEquals("一致的缓存应原样保留", "第三章\n\n　　丙段。", store.readContent(bookId, c3.chapterId))
    }

    @Test
    fun `正文缓存 - 章节预制完成后联动删除其缓存正文`() = runBlocking {
        // 查表 index.content 就是全文，缓存正文留着只会在 trimContents 时被当
        // 「最旧」淘汰——完成即删，把窗口让给前沿之后的章
        val synthesizer = FakeSynthesizer()
        val root = tmp.newFolder()
        val store = PrefetchStore(root)
        val manager = makeManager(synthesizer, root = root)
        manager.awaitReady()
        val c1 = chapterRef("/ch/1", "第一章", 0)
        store.saveContent(BOOK_ID, c1.chapterId, "第一章\n\n旧缓存正文")
        server.enqueue(contentJson("　　甲段。"))

        manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), listOf(c1))
        assertEquals(PrefetchTaskStatus.COMPLETED, awaitTaskTerminal(manager).status)
        assertNull("完成后缓存正文应被删除", store.readContent(BOOK_ID, c1.chapterId))
    }

    @Test
    fun `正文缓存 - 关闭时播放命中不产生任何网络请求`() = runBlocking {
        val synthesizer = FakeSynthesizer()
        val root = tmp.newFolder()
        val store = PrefetchStore(root)
        val manager = makeManager(synthesizer, root = root, prefetchContentLimit = 0)
        manager.awaitReady()
        val book = LegadoWebClient.LegadoBook(
            name = "测试书", author = "", bookUrl = BOOK_URL, coverUrl = "",
            totalChapterNum = 2, durChapterIndex = 0, durChapterTitle = "第一章",
        )
        store.saveBookshelf(
            listOf(book),
            mapOf(BOOK_URL to listOf(LegadoWebClient.LegadoChapter(0, "第一章", "$BOOK_URL/ch/1"))),
        )

        server.enqueue(contentJson("　　甲段。"))
        val c1 = chapterRef("$BOOK_URL/ch/1", "第一章", 0)
        manager.startTask(PrefetchBookInfo(PrefetchTextProcessor.safeDirName(BOOK_URL), "测试书", BOOK_URL), listOf(c1))
        awaitTaskTerminal(manager)

        val count = server.requestCount
        assertNotNull(manager.lookupSegment("甲段"))
        delay(200) // 给误触发的后台缓存留窗口：若实现漏判关闭，这里会冒出额外请求
        assertEquals("limit=0 不应触发正文缓存", count, server.requestCount)
    }

    @Test
    fun `正文缓存 - 无任务的书命中后不缓存 直接跳过`() = runBlocking {
        // 锚点是预制进度前沿，前提是该书有预制任务。纯查表命中的书（曾预制过但任务
        // 记录已删）没有进度可延伸：直接跳过，不发任何网络请求。
        val synthesizer = FakeSynthesizer()
        val root = tmp.newFolder()
        val store = PrefetchStore(root)
        val bookId = PrefetchTextProcessor.safeDirName(BOOK_URL)
        val book = LegadoWebClient.LegadoBook(
            name = "测试书", author = "", bookUrl = BOOK_URL, coverUrl = "",
            totalChapterNum = 2, durChapterIndex = 0, durChapterTitle = "第一章",
        )
        store.saveBookshelf(
            listOf(book),
            mapOf(BOOK_URL to listOf(
                LegadoWebClient.LegadoChapter(0, "第一章", "$BOOK_URL/ch/1"),
                LegadoWebClient.LegadoChapter(1, "第二章", "$BOOK_URL/ch/2"),
            )),
        )
        // 不开任务，直接手工铺一章的断点索引 + 可读音频，让 lookupSegment 能命中
        // （查表索引只在 manager init 时重建一次，必须先落盘再建 manager）
        val c1 = chapterRef("$BOOK_URL/ch/1", "第一章", 0)
        store.writeIndex(
            PrefetchChapterIndex(
                bookId = bookId, bookName = book.name, chapterId = c1.chapterId,
                chapterTitle = c1.chapterTitle, voiceId = VOICE, speed = 10,
                content = "第一章\n\n　　甲段。",
                segments = listOf(
                    PrefetchSegment(
                        segmentId = "seg_001", text = "　　甲段。",
                        audioFile = "audio/seg_001.mp3", fileSize = 3,
                        generatedAt = null, error = null, voiceId = VOICE,
                    )
                ),
                metadata = PrefetchIndexMetadata(
                    totalSegments = 1, completedSegments = 1,
                    createdAt = "2026-11-02T00:00:00Z", updatedAt = "2026-11-02T00:00:00Z",
                    status = "COMPLETED",
                ),
            )
        )
        store.writeSegmentAudio(bookId, c1.chapterId, "seg_001", "abc".toByteArray())

        val manager = makeManager(synthesizer, root = root, prefetchContentLimit = 10)
        manager.awaitReady()

        val count = server.requestCount
        assertNotNull(manager.lookupSegment("甲段"))
        delay(200) // 若实现漏判「无任务」，会冒出 getBookContent 请求（server 没排队会直接失败）
        assertEquals("无任务的书命中后不应触发正文缓存", count, server.requestCount)
    }

    @Test
    fun `正文缓存 - 阅读服务连不上时立即中止并进入冷却 不逐章刷屏`() = runBlocking {
                // 先真实预制第一章（任务记录落盘，前沿=0），再让阅读 Web 服务「断连」：
        // 命中后缓存协程拉第二章正文必然连接类失败——前沿之后还有 3 章，若不中止
        // 会逐章硬试刷 3 条 WARN；正确行为是试 1 章即中止并冷却，冷却期内再次
        // 命中连请求都不发。
        PrefetchContentCache.contentPrefetchCooldownMs = 60_000
        try {
            val synthesizer = FakeSynthesizer()
            val root = tmp.newFolder()
            val store = PrefetchStore(root)
            val bookId = PrefetchTextProcessor.safeDirName(BOOK_URL)
            val book = LegadoWebClient.LegadoBook(
                name = "测试书", author = "", bookUrl = BOOK_URL, coverUrl = "",
                totalChapterNum = 4, durChapterIndex = 0, durChapterTitle = "第一章",
            )
            store.saveBookshelf(
                listOf(book),
                mapOf(BOOK_URL to listOf(
                    LegadoWebClient.LegadoChapter(0, "第一章", "$BOOK_URL/ch/1"),
                    LegadoWebClient.LegadoChapter(1, "第二章", "$BOOK_URL/ch/2"),
                    LegadoWebClient.LegadoChapter(2, "第三章", "$BOOK_URL/ch/3"),
                    LegadoWebClient.LegadoChapter(3, "第四章", "$BOOK_URL/ch/4"),
                )),
            )
            val manager = makeManager(synthesizer, root = root, prefetchContentLimit = 10)
            manager.awaitReady()

            // 真实预制第一章（一次正文请求）：任务记录落盘，前沿=0，音频可查表命中
            server.enqueue(contentJson("　　甲段。"))
            val c1 = chapterRef("$BOOK_URL/ch/1", "第一章", 0)
            manager.startTask(PrefetchBookInfo(bookId, "测试书", BOOK_URL), listOf(c1))
            awaitTaskTerminal(manager)
            val countBefore = server.requestCount

            // 之后所有请求一律「连接后被断开」= 服务突然连不上（IOException → 连接类失败）。
            // 排 2 个响应：OkHttp 对幂等 GET 的连接类失败会自动重试一次，重试同样撞断连
            // 后才放弃（第二次尝试 priorResponse 非空不再重试）——一轮失败消耗 2 个请求。
            server.enqueue(
                MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AFTER_REQUEST)
            )
            server.enqueue(
                MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AFTER_REQUEST)
            )

            assertNotNull(manager.lookupSegment("甲段"))
            delay(300) // 等后台缓存协程撞上断连并中止
            assertEquals("连接失败应在第二章后立即中止（只试了 1 章，含 OkHttp 自动重试）", countBefore + 2, server.requestCount)

            // 冷却期内再次命中：静默放弃，请求计数不动
            assertNotNull(manager.lookupSegment("甲段"))
            delay(200)
            assertEquals("冷却期内再次命中不应发请求", countBefore + 2, server.requestCount)
        } finally {
            PrefetchContentCache.contentPrefetchCooldownMs = 5 * 60_000L
        }
    }

    @Test
    fun `正文缓存 - 冷却过期后恢复正常缓存`() = runBlocking {
                // 冷却压到 100ms：第一次命中撞断连中止并冷却 ⇒ 等 300ms 冷却过期 ⇒
        // 再命中应重新尝试（此时服务恢复正常、返回正文，照常缓存）
        PrefetchContentCache.contentPrefetchCooldownMs = 100
        try {
            val synthesizer = FakeSynthesizer()
            val root = tmp.newFolder()
            val store = PrefetchStore(root)
            val bookId = PrefetchTextProcessor.safeDirName(BOOK_URL)
            val book = LegadoWebClient.LegadoBook(
                name = "测试书", author = "", bookUrl = BOOK_URL, coverUrl = "",
                totalChapterNum = 3, durChapterIndex = 0, durChapterTitle = "第一章",
            )
            store.saveBookshelf(
                listOf(book),
                mapOf(BOOK_URL to listOf(
                    LegadoWebClient.LegadoChapter(0, "第一章", "$BOOK_URL/ch/1"),
                    LegadoWebClient.LegadoChapter(1, "第二章", "$BOOK_URL/ch/2"),
                    LegadoWebClient.LegadoChapter(2, "第三章", "$BOOK_URL/ch/3"),
                )),
            )
            val manager = makeManager(synthesizer, root = root, prefetchContentLimit = 10)
            manager.awaitReady()

            // 真实预制第一章（一次正文请求）：任务记录落盘，前沿=0，音频可查表命中
            server.enqueue(contentJson("　　甲段。"))
            val c1 = chapterRef("$BOOK_URL/ch/1", "第一章", 0)
            manager.startTask(PrefetchBookInfo(bookId, "测试书", BOOK_URL), listOf(c1))
            awaitTaskTerminal(manager)
            val countBefore = server.requestCount

            // 第一次命中：撞断连 → 中止 + 冷却（排 2 个断连响应：一轮失败含 OkHttp 自动重试）
            server.enqueue(
                MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AFTER_REQUEST)
            )
            server.enqueue(
                MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AFTER_REQUEST)
            )
            assertNotNull(manager.lookupSegment("甲段"))
            delay(300)
            assertEquals("撞断连应在第二章后立即中止", countBefore + 2, server.requestCount)

            // 冷却（100ms）过期后再命中：服务恢复正常，应照常缓存两章
            server.enqueue(contentJson("　　乙段。"))
            server.enqueue(contentJson("　　丙段。"))
            val c3 = chapterRef("$BOOK_URL/ch/3", "第三章", 2)
            manager.lookupSegment("甲段")
            waitFor { store.readContent(bookId, c3.chapterId) != null }
            assertEquals("冷却过期后恢复正常缓存", countBefore + 4, server.requestCount)
        } finally {
            PrefetchContentCache.contentPrefetchCooldownMs = 5 * 60_000L
        }
    }

    @Test
    fun `正文缓存 - 连接多轮触发时窗口锚定在预制前沿 不随书目开头漂移`() = runBlocking {
        // 触发改造后（连上阅读服务即检查），每次连接都跑一轮补缓存。若每轮都从
        // 「缓存里最旧的章」起算前沿，窗口会沿书目向前滑：已缓存章因刚比对/重写
        // 变新，前沿滑过它们，旧章被 trim 淘汰，缓存跟着朗读进度脱节（截图中
        // 6/1865 前沿却缓存了 17-26 章）。前沿必须始终锚在预制进度上，缓存
        // 永远紧跟前沿之后的章。
        val synthesizer = FakeSynthesizer()
        val root = tmp.newFolder()
        val store = PrefetchStore(root)
        val manager = makeManager(synthesizer, root = root, prefetchContentLimit = 3)
        manager.awaitReady()

        val bookId = PrefetchTextProcessor.safeDirName(BOOK_URL)
        val book = LegadoWebClient.LegadoBook(
            name = "测试书", author = "", bookUrl = BOOK_URL, coverUrl = "",
            totalChapterNum = 7, durChapterIndex = 0, durChapterTitle = "第一章",
        )
        val chapters = (1..7).map { i ->
            LegadoWebClient.LegadoChapter(i - 1, "第${i}章", "$BOOK_URL/ch/$i")
        }
        store.saveBookshelf(listOf(book), mapOf(BOOK_URL to chapters))

        fun ch(i: Int) = chapterRef("$BOOK_URL/ch/$i", "第${i}章", i - 1)
        fun cn(i: Int) = contentJson("　　第${i}章正文。")

        // 预制第一、二章：前沿=第二章
        server.enqueue(cn(1))
        server.enqueue(cn(2))
        manager.startTask(PrefetchBookInfo(bookId, "测试书", BOOK_URL), listOf(ch(1), ch(2)))
        assertEquals(PrefetchTaskStatus.COMPLETED, awaitTaskTerminal(manager).status)

        // 第一轮连接：补缓存第三、四、五章（limit=3）
        server.enqueue(shelfJson(BOOK_URL))
        server.enqueue(cn(3)); server.enqueue(cn(4)); server.enqueue(cn(5))
        assertTrue(manager.refreshBookshelf().isSuccess)
        waitFor { store.readContent(bookId, ch(5).chapterId) != null }

        // 第二轮连接：预制前沿没动（仍=第二章），窗口必须原地不动；
        // 修复前的实现在比对后会继续往前抓 6、7 章凑满 limit，把旧窗口挤掉
        server.enqueue(shelfJson(BOOK_URL))
        server.enqueue(cn(3)); server.enqueue(cn(4)); server.enqueue(cn(5))
        assertTrue(manager.refreshBookshelf().isSuccess)
        // 比对完 3 章后，旧实现会继续抓 6、7 章凑满 limit——这正是漂移的燃料
        server.enqueue(cn(6)); server.enqueue(cn(7))
        waitFor { server.requestCount >= 10 }  // 2 预制 + 2 快照 + 3 补缓存 + 3 比对；旧实现会多抓 2 章到 12
        delay(500)  // 留给本轮真正收尾（含 trim），再断言盘面

        // 窗口锚定：5 章全在（不随连接轮次前漂到 6-8 章）
        for (i in 3..5) assertNotNull("第${i}章缓存不应被漂移淘汰", store.readContent(bookId, ch(i).chapterId))
        assertNull("窗口之外的新章不应被缓存", store.readContent(bookId, ch(6).chapterId))
    }

    @Test
    fun `正文缓存 - 书架快照缺失时回退任务章节表继续缓存 还原备份后不失效`() = runBlocking {
                // 还原备份后 cache/shelf.json 为空（快照是可再生的派生数据，不进备份包），
        // 但任务文件里有书籍地址与章节表：命中后应回退任务数据继续缓存，
        // 而不是整本书直接跳过。
        val synthesizer = FakeSynthesizer()
        val root = tmp.newFolder()
        val store = PrefetchStore(root)
        val bookId = PrefetchTextProcessor.safeDirName(BOOK_URL)
        val c1 = chapterRef("$BOOK_URL/ch/1", "第一章", 0)
        val c2 = chapterRef("$BOOK_URL/ch/2", "第二章", 1)
        val c3 = chapterRef("$BOOK_URL/ch/3", "第三章", 2)
        val c4 = chapterRef("$BOOK_URL/ch/4", "第四章", 3)
        // 只铺第一章的断点索引 + 可读音频，让 lookupSegment 能命中；**不写书架快照**
        store.writeIndex(
            PrefetchChapterIndex(
                bookId = bookId, bookName = "测试书", chapterId = c1.chapterId,
                chapterTitle = c1.chapterTitle, voiceId = VOICE, speed = 10,
                content = "第一章\n\n　　甲段。",
                segments = listOf(
                    PrefetchSegment(
                        segmentId = "seg_001", text = "　　甲段。",
                        audioFile = "audio/seg_001.mp3", fileSize = 3,
                        generatedAt = null, error = null, voiceId = VOICE,
                    )
                ),
                metadata = PrefetchIndexMetadata(
                    totalSegments = 1, completedSegments = 1,
                    createdAt = "2026-11-02T00:00:00Z", updatedAt = "2026-11-02T00:00:00Z",
                    status = "COMPLETED",
                ),
            )
        )
        store.writeSegmentAudio(bookId, c1.chapterId, "seg_001", "abc".toByteArray())
        // 还原备份后只剩任务记录：第一章完成，二～四章待跑
        store.saveTask(
            PrefetchTask(
                taskId = "task-restore",
                book = PrefetchBookInfo(bookId, "测试书", BOOK_URL),
                chapters = listOf(
                    PrefetchChapterState(c1.chapterId, c1.chapterTitle, c1.chapterIndex, PrefetchChapterStatus.COMPLETED, 1, 1, null),
                    PrefetchChapterState(c2.chapterId, c2.chapterTitle, c2.chapterIndex, PrefetchChapterStatus.PENDING, 0, 0, null),
                    PrefetchChapterState(c3.chapterId, c3.chapterTitle, c3.chapterIndex, PrefetchChapterStatus.PENDING, 0, 0, null),
                    PrefetchChapterState(c4.chapterId, c4.chapterTitle, c4.chapterIndex, PrefetchChapterStatus.PENDING, 0, 0, null),
                ),
                voiceId = VOICE,
                status = PrefetchTaskStatus.PAUSED,
                createdAt = "2026-11-02T00:00:00Z",
                updatedAt = "2026-11-02T00:00:00Z",
            )
        )

        val manager = makeManager(synthesizer, root = root, prefetchContentLimit = 2)
        manager.awaitReady()
        assertNull("前置：书架快照应确实缺失", store.readChapters(bookId))

        server.enqueue(contentJson("　　乙段。"))
        server.enqueue(contentJson("　　丙段。"))
        val count = server.requestCount
        assertNotNull(manager.lookupSegment("甲段"))
        waitFor { store.readContent(bookId, c3.chapterId) != null }

        assertEquals("回退任务章节表应缓存前沿之后的前两章", count + 2, server.requestCount)
        assertNotNull("第二章正文应落盘", store.readContent(bookId, c2.chapterId))
        assertNotNull("第三章正文应落盘", store.readContent(bookId, c3.chapterId))
        assertNull("超过 limit 的章不应缓存", store.readContent(bookId, c4.chapterId))
    }

    @Test
    fun `取正文失败 - 未连接阅读时暂停任务并给出连接原因 不逐章报错`() = runBlocking {
        // 阅读 Web 服务返回「业务失败」：isSuccess=false（这是阅读侧最常见的一种不可用：
        // 服务开着但章节取不到）。经 LegadoWebClient 归一为 LegadoApiException。
        // 让**第一章就取不到正文**：任务必须立即停成 PAUSED + 连接类原因，
        // 而不是一路往下跑、每章刷一条失败。已有断点只补段的场景由上面用例覆盖。
        server.enqueue(
            MockResponse().setBody(
                Gson().toJson(mapOf("isSuccess" to false, "errorMsg" to "阅读 Web 服务未开启"))
            )
        )
        val synthesizer = FakeSynthesizer()
        val manager = makeManager(synthesizer)
        manager.awaitReady()
        val c1 = chapterRef("/ch/1", "第一章", 0)

        manager.startTask(PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL), listOf(c1))

        val stopped = awaitTask(manager) { it.status == PrefetchTaskStatus.PAUSED }
        assertEquals(PrefetchTaskStatus.PAUSED, stopped.status)
        // 连接类原因（不是 Key 类）：UI 出口应是「去连接」而非「去设置」
        assertTrue("中止类别应为连接类", stopped.abortKind == PrefetchAbortKind.CONNECTION)
        assertNotNull("应记录连接类中止原因", stopped.abortReason)
        assertTrue(stopped.abortReason!!.contains("阅读"))
        // 章节保持 PENDING，不写 FAILED（离线不是章节合成失败）
        val c1State = stopped.chapters.first { it.chapterId == c1.chapterId }
        assertEquals(PrefetchChapterStatus.PENDING, c1State.status)
        assertNull("连接失败不应给章节记错误", c1State.error)
        // 正文都没拿到 ⇒ 一次合成也不该发生
        assertEquals(emptyList<String>(), synthesizer.calls)
        // 没有任何断点索引 ⇒ 离线不能继续（必须联网取正文）
        assertFalse(manager.canResumeOffline())
    }

    @Test
    fun `阅读重新连接 - 只清掉过期的连接中止原因 Key缺失原因保留`() = runBlocking {
        // 任务因「阅读未连接」停下后，原因写在任务文件里，只有点「继续」才清。
        // 之后用户把阅读 Web 服务打开、书架拉取成功：页头胶囊已经是「已连接」，
        // 任务条却还挂着「未连接阅读 Web 服务」+「去连接」（真机反馈同一屏两处说法相反）。
        val root = tmp.newFolder()
        val store = PrefetchStore(root)
        val connectionPaused = PrefetchTask(
            taskId = "task-conn",
            book = PrefetchBookInfo(BOOK_ID, "测试书", BOOK_URL),
            chapters = listOf(
                PrefetchChapterState(
                    chapterRef("/ch/1", "第一章", 0).chapterId,
                    "第一章",
                    0,
                    PrefetchChapterStatus.PENDING,
                    0,
                    0,
                    null,
                ),
            ),
            voiceId = VOICE,
            status = PrefetchTaskStatus.PAUSED,
            abortReason = "未连接阅读 Web 服务，无法获取章节正文",
            abortKind = PrefetchAbortKind.CONNECTION,
            createdAt = "2026-11-04T00:00:00Z",
            updatedAt = "2026-11-04T00:00:00Z",
        )
        store.saveTask(connectionPaused)

        server.enqueue(shelfJson("https://a/1"))
        val manager = makeManager(FakeSynthesizer(), root = root)
        manager.awaitReady()
        assertEquals("启动时应带着上次的连接原因", connectionPaused.abortReason, manager.task.value?.abortReason)

        assertTrue(manager.refreshBookshelf().isSuccess)
        assertEquals(ShelfState.CONNECTED, manager.shelfState.value)
        assertNull("连上之后任务条不该再显示过期的「未连接」", manager.task.value?.abortReason)
        assertEquals(PrefetchTaskStatus.PAUSED, manager.task.value?.status)
        // 落盘也要清：重启后不能又把旧原因读回来
        assertNull(store.loadTask("task-conn")?.abortReason)

        // 配置类原因和连接无关：连上书架也不该把它抹掉（Key 还是没配）
        val configRoot = tmp.newFolder()
        val configStore = PrefetchStore(configRoot)
        configStore.saveTask(
            connectionPaused.copy(
                abortReason = "请先在设置中配置 MiMo API Key",
                abortKind = PrefetchAbortKind.CONFIG,
            ),
        )
        server.enqueue(shelfJson("https://a/1"))
        val configManager = makeManager(FakeSynthesizer(), root = configRoot)
        configManager.awaitReady()
        assertTrue(configManager.refreshBookshelf().isSuccess)
        assertEquals("请先在设置中配置 MiMo API Key", configManager.task.value?.abortReason)
    }

    private suspend fun canResumeOfflineSafe(manager: PrefetchBookManager): Boolean =
        withContext(Dispatchers.IO) { manager.canResumeOffline() }
}