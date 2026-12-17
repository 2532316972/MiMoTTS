package com.mimotts.ui.log

import com.mimotts.core.LogEntry
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [filterDebugLogs] 行为锁定（自 core/LogManagerTest 迁入：
 * 调试页过滤属 UI 展示策略，测试随实现搬到 ui/log）。
 */
class LogDisplayFilterTest {

    @Test
    fun `filterDebugLogs keeps whitelist tags error level and exception messages`() {
        val logs = listOf(
            LogEntry.create(1L, "I", "AudioConverter", "not kept - wrong tag"),
            LogEntry.create(2L, "I", "TtsServer", "kept - whitelist tag"),
            LogEntry.create(3L, "E", "MiMoApiClient", "kept - error level"),
            LogEntry.create(4L, "W", "SomeTag", "kept - contains Exception"),
            LogEntry.create(5L, "I", "SomeTag", "skipped")
        )

        val filtered = filterDebugLogs(logs)
        assertEquals(
            listOf("kept - whitelist tag", "kept - error level", "kept - contains Exception"),
            filtered.map { it.message }
        )
    }

    @Test
    fun `filterDebugLogs keeps prefetch tags for prefetch book diagnostics`() {
        val logs = listOf(
            LogEntry.create(1L, "I", "PrefetchBook", "kept - manager tag"),
            LogEntry.create(2L, "W", "PrefetchServe", "kept - serve tag")
        )

        val filtered = filterDebugLogs(logs)
        assertEquals(listOf("kept - manager tag", "kept - serve tag"), filtered.map { it.message })
    }

    @Test
    fun `filterDebugLogs sorts by epochMillis regardless of input order`() {
        val logs = listOf(
            LogEntry.create(30L, "I", "TtsServer", "third"),
            LogEntry.create(10L, "I", "TtsServer", "first"),
            LogEntry.create(20L, "I", "TtsServer", "second")
        )

        val filtered = filterDebugLogs(logs)
        assertEquals(listOf("first", "second", "third"), filtered.map { it.message })
    }
}
