package com.mimotts.ui.log

import com.mimotts.core.LogEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LogItemKeysTest {

    private fun entry(epoch: Long, tag: String = "AndroidRuntime", message: String) =
        LogEntry.create(epoch, "E", tag, message)

    @Test
    fun `keys stay unique for identical repeated log lines`() {
        // 回归：崩溃堆栈中完全相同的相邻行（同时间戳同内容）曾使 LazyColumn key 冲突，
        // 在滚动时抛 IllegalArgumentException 导致应用崩溃
        val repeatedFrame = "\tat androidx.compose.foundation.lazy.LazyListState\$scrollableState\$1.invoke(LazyList.kt:162)"
        val logs = listOf(
            entry(1L, message = "FATAL EXCEPTION: main"),
            entry(2L, message = repeatedFrame),
            entry(2L, message = repeatedFrame),
        )

        val keys = buildLogItemKeys(logs)

        assertEquals(3, keys.toSet().size)
    }

    @Test
    fun `keys are deterministic for the same input`() {
        val logs = listOf(
            entry(1L, tag = "TtsServer", message = "same time same tag"),
            entry(1L, tag = "TtsServer", message = "same time same tag"),
            entry(1L, tag = "MiMoApiClient", message = "same time other tag"),
        )

        assertEquals(buildLogItemKeys(logs), buildLogItemKeys(logs))
    }

    @Test
    fun `appending entries keeps existing keys stable`() {
        val initial = listOf(
            entry(1L, tag = "TtsServer", message = "a"),
            entry(1L, tag = "TtsServer", message = "a"),
        )
        val extended = initial + entry(2L, tag = "TtsServer", message = "a")

        val before = buildLogItemKeys(initial)
        val after = buildLogItemKeys(extended)

        assertEquals(before, after.take(before.size))
    }

    @Test
    fun `keys differ for different content even when base hash collides`() {
        // 两个不同消息若 hash 恰好相同（构造上用不同消息验证不互相吞并），序号后缀也能区分
        val logs = listOf(
            entry(1L, tag = "TtsServer", message = "message one"),
            entry(1L, tag = "TtsServer", message = "message two"),
        )

        val keys = buildLogItemKeys(logs)

        assertEquals(2, keys.toSet().size)
        assertTrue(keys[0] != keys[1])
    }
}
