package com.mimotts.core

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * InMemoryTtsRequestConfig 单元测试：验证默认快照、自定义快照与快照更新语义。
 */
class InMemoryTtsRequestConfigTest {

    @Test
    fun `默认快照 - 各字段返回默认值`() = runTest {
        val config = InMemoryTtsRequestConfig()

        val snapshot = config.snapshot()
        assertEquals("冰糖", snapshot.voice)
        assertFalse(snapshot.backgroundAudioEnabled)
        assertFalse(snapshot.historyContextEnabled)
        assertEquals(TtsRequestConfig.Snapshot(), snapshot)
    }

    @Test
    fun `自定义快照 - 读取与构造快照一致`() = runTest {
        val snapshot = TtsRequestConfig.Snapshot(
            voice = "阿来",
            backgroundAudioEnabled = true,
            historyContextEnabled = true,
        )
        val config = InMemoryTtsRequestConfig(snapshot)

        assertEquals("阿来", config.snapshot().voice)
        assertTrue(config.snapshot().backgroundAudioEnabled)
        assertTrue(config.snapshot().historyContextEnabled)
        assertEquals(snapshot, config.snapshot())
    }

    @Test
    fun `快照更新 - 替换快照后读取随之变化`() = runTest {
        val config = InMemoryTtsRequestConfig()

        config.snapshot = config.snapshot.copy(voice = "龙小葵", historyContextEnabled = true)

        assertEquals("龙小葵", config.snapshot().voice)
        assertTrue(config.snapshot().historyContextEnabled)
    }
}
