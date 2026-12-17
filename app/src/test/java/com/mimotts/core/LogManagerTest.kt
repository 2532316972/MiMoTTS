package com.mimotts.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LogManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Before
    fun setUp() {
        LogManager.setDebugMode(false)
        LogManager.clear()
    }

    @Test
    fun `debug mode off - logs buffer stays empty`() {
        LogManager.d("TestTag", "debug message")
        LogManager.i("TestTag", "info message")
        LogManager.w("TestTag", "warn message")
        LogManager.e("TestTag", "error message")

        assertEquals(emptyList<LogEntry>(), LogManager.logs.value)
    }

    @Test
    fun `debug mode on - logs accumulate in buffer`() {
        LogManager.setDebugMode(true)
        LogManager.i("TtsServer", "server started")

        val logs = LogManager.logs.value
        assertEquals(1, logs.size)
        assertEquals("TtsServer", logs[0].tag)
        assertEquals("I", logs[0].level)
        assertEquals("server started", logs[0].message)
        LogManager.setDebugMode(false)
    }

    @Test
    fun `debug mode off after on - buffer is cleared`() {
        LogManager.setDebugMode(true)
        LogManager.i("TtsServer", "some log")
        LogManager.setDebugMode(false)

        assertEquals(emptyList<LogEntry>(), LogManager.logs.value)
    }

    @Test
    fun `error log with throwable includes stack trace in message`() {
        LogManager.setDebugMode(true)
        val exception = RuntimeException("boom")
        LogManager.e("TtsServer", "request failed", exception)

        val entry = LogManager.logs.value.single()
        assertTrue(entry.message.contains("RuntimeException: boom"))
        assertTrue(entry.message.contains("LogManagerTest"))
        LogManager.setDebugMode(false)
    }

    @Test
    fun `very long message is truncated to avoid unbounded memory`() {
        LogManager.setDebugMode(true)
        LogManager.i("TtsServer", "x".repeat(100_000))

        val entry = LogManager.logs.value.single()
        // 截断上限为 MAX_MESSAGE_LENGTH（8000），且确实发生了截断
        assertTrue(entry.message.length <= 8000)
        assertTrue(entry.message.length > 2000)
        LogManager.setDebugMode(false)
    }

    @Test
    fun `buffer evicts oldest entries when exceeding cap`() {
        LogManager.setDebugMode(true)
        for (i in 1..1050) {
            LogManager.d("TtsServer", "log $i")
        }

        val logs = LogManager.logs.value
        assertEquals(1000, logs.size)
        assertEquals("log 51", logs.first().message)
        assertEquals("log 1050", logs.last().message)
        LogManager.setDebugMode(false)
    }

    @Test
    fun `crash context is kept even when debug mode is off`() {
        LogManager.i("TtsServer", "before crash one")
        LogManager.e("TtsServer", "before crash two")

        val recent = LogManager.getRecentLogs(10)
        assertEquals(2, recent.size)
        assertEquals("before crash one", recent[0].message)
        assertEquals("before crash two", recent[1].message)
    }

    @Test
    fun `getRecentLogs returns only requested count`() {
        for (i in 1..5) {
            LogManager.d("TtsServer", "log $i")
        }

        val recent = LogManager.getRecentLogs(2)
        assertEquals(listOf("log 4", "log 5"), recent.map { it.message })
    }

    @Test
    fun `formatEntry is the single source of the unified line format`() {
        val entry = LogEntry.create(12345L, "W", "SomeTag", "msg")

        assertEquals("${entry.timestamp} W/SomeTag: msg", LogManager.formatEntry(entry))
    }

    @Test
    fun `formatFileEntry includes full date for disk output`() {
        val entry = LogEntry.create(0L, "E", "Tag", "boom")

        assertTrue(
            LogManager.formatFileEntry(entry).matches(
                Regex("""^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3} E/Tag: boom$""")
            )
        )
    }

    // ---- 连续重复日志折叠（调试页 / 悬浮窗内存缓冲）----
    // 阅读 App 的连发请求会反复打出同一句「克隆请求…」，折叠后日志页不被刷屏。

    @Test
    fun `consecutive identical log lines merge into one buffer entry`() {
        LogManager.setDebugMode(true)
        val message = "克隆请求: 内容=第二章 素问, 指令长度=1014, 历史段数=0"
        repeat(3) { LogManager.d("MiMoApiClient", message) }

        val logs = LogManager.logs.value
        assertEquals(1, logs.size)
        assertEquals(3, logs[0].repeatCount)
        assertEquals("MiMoApiClient", logs[0].tag)
        LogManager.setDebugMode(false)
    }

    @Test
    fun `merge keeps the first entry's timestamp and epoch for stable list keys`() {
        LogManager.setDebugMode(true)
        LogManager.d("MiMoApiClient", "msg")
        val first = LogManager.logs.value.single()
        // 折叠保留首条时间戳：key 里含 timestamp，若每条重复都刷新时间戳，
        // 日志页最后一项的 key 会反复重建导致列表闪烁
        LogManager.d("MiMoApiClient", "msg")
        val entry = LogManager.logs.value.single()
        assertEquals(first.epochMillis, entry.epochMillis)
        assertEquals(first.timestamp, entry.timestamp)
        assertEquals(2, entry.repeatCount)
        LogManager.setDebugMode(false)
    }

    @Test
    fun `non-adjacent repeats stay separate - only consecutive runs merge`() {
        LogManager.setDebugMode(true)
        LogManager.d("TtsServer", "a")
        LogManager.d("TtsServer", "a")
        LogManager.d("TtsServer", "b")
        LogManager.d("TtsServer", "a")

        val logs = LogManager.logs.value
        assertEquals(listOf("a", "b", "a"), logs.map { it.message })
        assertEquals(listOf(2, 1, 1), logs.map { it.repeatCount })
        LogManager.setDebugMode(false)
    }

    @Test
    fun `repeats with different level or tag do not merge`() {
        LogManager.setDebugMode(true)
        LogManager.i("TtsServer", "same")
        LogManager.w("TtsServer", "same")
        LogManager.i("OtherTag", "same")

        val logs = LogManager.logs.value
        assertEquals(3, logs.size)
        assertEquals(listOf(1, 1, 1), logs.map { it.repeatCount })
        LogManager.setDebugMode(false)
    }

    @Test
    fun `buffer eviction still applies after merging`() {
        LogManager.setDebugMode(true)
        for (i in 1..999) {
            LogManager.d("TtsServer", "log $i")
        }
        // 999 条不同日志后，再打 2 次同一句：应折叠进末条而不是挤出 1 条
        LogManager.d("TtsServer", "log 999")
        LogManager.d("TtsServer", "log 999")

        val logs = LogManager.logs.value
        assertEquals(999, logs.size)
        assertEquals(3, logs.last().repeatCount)
        assertEquals("log 999", logs.last().message)
        LogManager.setDebugMode(false)
    }

    @Test
    fun `crash context keeps every raw event despite merging`() {
        repeat(3) { LogManager.d("TtsServer", "ping") }

        val recent = LogManager.getRecentLogs(10)
        assertEquals(3, recent.size)
        assertEquals(listOf(1, 1, 1), recent.map { it.repeatCount })
    }

    @Test
    fun `log file writer receives raw events despite merging`() {
        val dir = tempFolder.newFolder()
        val writer = LogFileWriter(dir)
        LogManager.initForTest(writer)
        LogManager.setDebugMode(true)
        repeat(3) { LogManager.d("TtsServer", "ping") }
        LogManager.flushToDisk()

        // 折叠只作用于内存展示；日志文件必须保留每一次原始事件，供事后回溯
        val lines = File(dir, "log.txt").readLines()
        assertEquals(3, lines.count { it.contains("ping") })
        LogManager.setDebugMode(false)
        LogManager.clear()
        LogManager.initForTest(null)
    }

    @Test
    fun `formatEntry appends repeat count for merged entries`() {
        val entry = LogEntry.create(12345L, "D", "MiMoApiClient", "克隆请求: 内容=第二章 素问").copy(repeatCount = 5)

        assertEquals(
            "${entry.timestamp} D/MiMoApiClient: ${entry.message} ×5",
            LogManager.formatEntry(entry)
        )
    }

    // ---- parseSystemErrors：logcat 系统错误解析（readSystemErrors 的纯逻辑部分）----

    /** 构造 logcat 默认线程时间格式行：`09-13 01:31:01.237  3061  3061 E AndroidRuntime: xxx` */
    private fun logcatLine(
        time: String,
        pid: Int,
        tid: Int = pid,
        level: String = "E",
        tag: String = "AndroidRuntime",
        message: String,
    ): String = "09-13 $time  $pid  $tid $level $tag: $message"

    @Test
    fun `parseSystemErrors keeps full crash dump of our app`() {
        val lines = listOf(
            "--------- beginning of crash",
            logcatLine("01:31:01.237", 3061, message = "FATAL EXCEPTION: main"),
            logcatLine("01:31:01.237", 3061, message = "Process: com.mimotts, PID: 3061"),
            logcatLine("01:31:01.237", 3061, message = "java.lang.IllegalStateException: activity destroyed"),
            logcatLine("01:31:01.237", 3061, message = "\tat android.app.ActivityThread.performLaunchActivity(ActivityThread.java:4000)"),
            logcatLine("01:31:01.237", 3061, message = "\tat com.mimotts.MainActivity.onCreate(MainActivity.kt:10)"),
        )

        val entries = LogManager.parseSystemErrors(lines, "com.mimotts", 8000, currentPid = 0)

        // 回归：崩溃堆栈里只有 Process: 一行含包名，按行内容过滤会把其余全部砍掉
        assertEquals(
            listOf(
                "FATAL EXCEPTION: main",
                "Process: com.mimotts, PID: 3061",
                "java.lang.IllegalStateException: activity destroyed",
                "\tat android.app.ActivityThread.performLaunchActivity(ActivityThread.java:4000)",
                "\tat com.mimotts.MainActivity.onCreate(MainActivity.kt:10)"
            ),
            entries.map { it.message }
        )
        assertTrue(entries.all { it.tag == "AndroidRuntime" && it.level == "E" })
    }

    @Test
    fun `parseSystemErrors recognizes our sub-process crash reports`() {
        val lines = listOf(
            logcatLine("01:31:01.500", 4100, message = "FATAL EXCEPTION: pool-1-thread-1"),
            logcatLine("01:31:01.500", 4100, message = "Process: com.mimotts:service, PID: 4100"),
            logcatLine("01:31:01.500", 4100, message = "java.lang.RuntimeException: sub-process boom"),
        )

        val entries = LogManager.parseSystemErrors(lines, "com.mimotts", 8000, currentPid = 0)

        assertEquals(
            listOf(
                "FATAL EXCEPTION: pool-1-thread-1",
                "Process: com.mimotts:service, PID: 4100",
                "java.lang.RuntimeException: sub-process boom"
            ),
            entries.map { it.message }
        )
    }

    @Test
    fun `parseSystemErrors drops other apps crash dumps`() {
        val lines = listOf(
            logcatLine("01:31:01.237", 4242, message = "FATAL EXCEPTION: main"),
            logcatLine("01:31:01.237", 4242, message = "Process: com.example.other, PID: 4242"),
            logcatLine("01:31:01.237", 4242, message = "java.lang.RuntimeException: not our crash"),
            logcatLine("01:31:01.237", 4242, message = "\tat com.example.other.MainActivity.onCreate(MainActivity.kt:1)"),
        )

        assertEquals(
            emptyList<LogEntry>(),
            LogManager.parseSystemErrors(lines, "com.mimotts", 8000, currentPid = 0)
        )
    }

    @Test
    fun `parseSystemErrors keeps system process lines that name our app`() {
        val lines = listOf(
            logcatLine("01:31:02.000", 1234, 5678, tag = "ActivityManager", message = "ANR in com.mimotts (com.mimotts/.MainActivity)"),
            logcatLine("01:31:02.100", 1234, 5678, tag = "ActivityManager", message = "ANR in com.example.other (com.example.other/.Main)"),
        )

        val entries = LogManager.parseSystemErrors(lines, "com.mimotts", 8000, currentPid = 0)

        assertEquals(1, entries.size)
        assertEquals("ANR in com.mimotts (com.mimotts/.MainActivity)", entries[0].message)
    }

    @Test
    fun `parseSystemErrors keeps current process stderr lines without package name`() {
        val lines = listOf(
            logcatLine("01:31:03.000", 999, 999, level = "W", tag = "System.err", message = "java.net.SocketTimeoutException: timeout"),
        )

        assertEquals(1, LogManager.parseSystemErrors(lines, "com.mimotts", 8000, currentPid = 999).size)
        assertEquals(
            emptyList<LogEntry>(),
            LogManager.parseSystemErrors(lines, "com.mimotts", 8000, currentPid = 0)
        )
    }

    @Test
    fun `parseSystemErrors truncates messages to maxMessageLength`() {
        val lines = listOf(
            logcatLine("01:31:04.000", 3061, message = "Process: com.mimotts, PID: 3061"),
            logcatLine("01:31:04.000", 3061, message = "x".repeat(500)),
        )

        val entries = LogManager.parseSystemErrors(lines, "com.mimotts", 200, currentPid = 0)

        assertEquals(2, entries.size)
        assertEquals(200, entries[1].message.length)
    }

    @Test
    fun `parseSystemErrors sorts by time and caps at 100 entries`() {
        val lines = (
            listOf(logcatLine("01:31:00.000", 3061, message = "Process: com.mimotts, PID: 3061")) +
                (0 until 120).map { i ->
                    logcatLine("01:31:%02d.%03d".format(i / 10 + 1, (i % 10) * 100), 3061, message = "crash line $i")
                }
            ).reversed()

        val entries = LogManager.parseSystemErrors(lines, "com.mimotts", 8000, currentPid = 0)

        assertEquals(100, entries.size)
        assertEquals("crash line 20", entries.first().message)
        assertEquals("crash line 119", entries.last().message)
    }

    @Test
    fun `parseSystemErrors skips malformed lines`() {
        val lines = listOf(
            "--------- beginning of main",
            "not a logcat line",
            logcatLine("01:31:05.000", 3061, message = "Process: com.mimotts, PID: 3061"),
        )

        val entries = LogManager.parseSystemErrors(lines, "com.mimotts", 8000, currentPid = 0)

        assertEquals(1, entries.size)
        assertEquals("Process: com.mimotts, PID: 3061", entries[0].message)
    }

    @Test
    fun `parseSystemErrors returns empty when package name is blank`() {
        val lines = listOf(
            logcatLine("01:31:01.237", 3061, message = "Process: com.mimotts, PID: 3061"),
        )

        assertEquals(
            emptyList<LogEntry>(),
            LogManager.parseSystemErrors(lines, "", 8000, currentPid = 0)
        )
    }

    // ---- 系统错误「已查看」标记：历史崩溃只在日志页展示一次 ----

    @Test
    fun `seen baseline is only written when absent`() {
        val prefs = FakeSharedPreferences()
        LogManager.initForTest(null, prefs)
        try {
            LogManager.ensureSystemErrorsSeenBaseline(1000L)
            LogManager.ensureSystemErrorsSeenBaseline(9999L)

            // 已有基线时不得覆盖，否则每次启动都会把进度重置到安装时间
            assertEquals(1000L, LogManager.getSystemErrorsSeenUntil())
        } finally {
            LogManager.initForTest(null, null)
        }
    }

    @Test
    fun `markSystemErrorsSeen persists the marker`() {
        val prefs = FakeSharedPreferences()
        LogManager.initForTest(null, prefs)
        try {
            LogManager.markSystemErrorsSeen(5000L)

            assertEquals(5000L, LogManager.getSystemErrorsSeenUntil())
        } finally {
            LogManager.initForTest(null, null)
        }
    }

    @Test
    fun `filterUnseenEntries keeps only entries newer than the marker`() {
        val prefs = FakeSharedPreferences()
        LogManager.initForTest(null, prefs)
        try {
            LogManager.markSystemErrorsSeen(1000L)
            val entries = listOf(
                LogEntry.create(999L, "E", "AndroidRuntime", "old dump"),
                LogEntry.create(1000L, "E", "AndroidRuntime", "boundary"),
                LogEntry.create(1001L, "E", "AndroidRuntime", "new dump"),
            )

            assertEquals(listOf("new dump"), LogManager.filterUnseenEntries(entries).map { it.message })
        } finally {
            LogManager.initForTest(null, null)
        }
    }

    @Test
    fun `filterUnseenEntries keeps everything when marker is unset`() {
        val prefs = FakeSharedPreferences()
        LogManager.initForTest(null, prefs)
        try {
            val entries = listOf(
                LogEntry.create(1L, "E", "AndroidRuntime", "a"),
                LogEntry.create(2L, "E", "AndroidRuntime", "b"),
            )

            assertEquals(entries, LogManager.filterUnseenEntries(entries))
        } finally {
            LogManager.initForTest(null, null)
        }
    }

    @Test
    fun `seen marker is no-op and sees nothing when prefs are unavailable`() {
        LogManager.initForTest(null, null)

        LogManager.markSystemErrorsSeen(5000L)

        assertEquals(0L, LogManager.getSystemErrorsSeenUntil())
    }

    @Test
    fun `flushToDisk writes pending lines synchronously to file`() {
        val dir = tempFolder.newFolder()
        // no-op executor：后台 drain 永不跑，flush() 是唯一写路径，测试变确定性
        LogManager.initForTest(LogFileWriter(dir), executor = java.util.concurrent.Executor { })
        LogManager.setDebugMode(true)
        LogManager.i("TtsServer", "hello disk")
        LogManager.flushToDisk()

        val content = File(dir, "log.txt").readText()
        assertTrue(content.contains("I/TtsServer: hello disk"))

        LogManager.setDebugMode(false)
        LogManager.clear()
        LogManager.initForTest(null)
    }
}