package com.mimotts.ui.log

import com.mimotts.core.LogEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LogCopyFormatTest {

    @Test
    fun `copy text includes system error entries shown in the list`() {
        // 回归：「复制全部日志」曾只复制 LogManager 内存缓冲，
        // 崩溃堆栈（系统错误条目，存于页面状态）全部丢失，导致复制内容不完整
        val logs = listOf(
            LogEntry.create(1L, "I", "TtsServer", "server started"),
            LogEntry.create(2L, "E", "AndroidRuntime", "FATAL EXCEPTION: main"),
            LogEntry.create(2L, "E", "AndroidRuntime", "java.lang.IllegalStateException: boom"),
        )

        val text = formatLogsForCopy(logs)

        assertTrue(text.contains("I/TtsServer: server started"))
        assertTrue(text.contains("FATAL EXCEPTION: main"))
        assertTrue(text.contains("java.lang.IllegalStateException: boom"))
    }

    @Test
    fun `copy text uses unified line format joined by newline`() {
        val logs = listOf(
            LogEntry.create(1L, "I", "TtsServer", "first"),
            LogEntry.create(2L, "E", "TtsServer", "second"),
        )

        val lines = formatLogsForCopy(logs).split("\n")

        assertEquals(2, lines.size)
        assertEquals("${logs[0].timestamp} I/TtsServer: first", lines[0])
        assertEquals("${logs[1].timestamp} E/TtsServer: second", lines[1])
    }

    @Test
    fun `copy text keeps full message beyond visible five lines`() {
        // 列表里单条消息最多展示 5 行（超出省略号），但复制内容必须带完整消息
        val longMessage = "x".repeat(6000)
        val logs = listOf(LogEntry.create(1L, "E", "AndroidRuntime", longMessage))

        assertEquals(longMessage, formatLogsForCopy(logs).substringAfter("E/AndroidRuntime: "))
    }
}
