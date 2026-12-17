package com.mimotts.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [DebouncedStyleSaver] 单元测试。
 *
 * 背景：风格控制页每敲一个字符写一次 DataStore，且用的是组合级 scope——
 * 退出页面时协程被取消，最后几个字就丢了。这里锁定防抖与「退出前立即落盘」的契约。
 *
 * 落盘单位是**整份快照**（[PerVoiceStyleConfig.StyleSnapshot]）：
 * 一次编辑涉及 5 个字段，若分多次写，中途失败会留下半截状态。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DebouncedStyleSaverTest {

    /** 记录落盘次数的内存版（委托出去的方法无法用 super 调用，故持有实例） */
    private class CountingConfig : PerVoiceStyleConfig {
        private val delegate = InMemoryPerVoiceStyleConfig()

        var writes = 0
            private set

        override suspend fun styleSnapshot(voiceId: String) = delegate.styleSnapshot(voiceId)

        override suspend fun saveStyle(voiceId: String, snapshot: PerVoiceStyleConfig.StyleSnapshot) {
            writes++
            delegate.saveStyle(voiceId, snapshot)
        }

        override suspend fun updateStyle(
            voiceId: String,
            transform: PerVoiceStyleConfig.StyleSnapshot.() -> PerVoiceStyleConfig.StyleSnapshot,
        ) {
            writes++
            delegate.updateStyle(voiceId, transform)
        }

        override suspend fun removeVoice(voiceId: String) = delegate.removeVoice(voiceId)
    }

    private val config = CountingConfig()

    private fun draft(instruction: String) = PerVoiceStyleConfig.StyleSnapshot(
        styleInstruction = instruction,
    )

    @Test
    fun `连续编辑 - 防抖窗口内只落盘一次且保留最后一次内容`() = runTest {
        val saver = DebouncedStyleSaver(this, config, delayMs = 300)

        repeat(5) { saver.schedule("冰糖", draft("温柔$it")) }
        advanceUntilIdle()

        assertEquals("只应落盘一次", 1, config.writes)
        assertEquals("温柔4", config.styleSnapshot("冰糖").styleInstruction)
    }

    @Test
    fun `防抖窗口内 - 尚未落盘`() = runTest {
        val saver = DebouncedStyleSaver(this, config, delayMs = 300)

        saver.schedule("冰糖", draft("温柔"))
        advanceTimeBy(100)

        assertEquals(0, config.writes)
    }

    @Test
    fun `flush - 立即落盘且撤销待执行的防抖写入`() = runTest {
        val saver = DebouncedStyleSaver(this, config, delayMs = 300)

        saver.schedule("冰糖", draft("被打断的中间态"))
        saver.flush("冰糖", draft("最后一个字"))
        advanceUntilIdle()

        assertEquals("flush 后只剩一次写入", 1, config.writes)
        assertEquals("最后一个字", config.styleSnapshot("冰糖").styleInstruction)
    }

    @Test
    fun `cancelPending - 丢弃未落盘的草稿`() = runTest {
        val saver = DebouncedStyleSaver(this, config, delayMs = 300)

        saver.schedule("冰糖", draft("要被丢弃"))
        saver.cancelPending()
        advanceUntilIdle()

        assertEquals(0, config.writes)
    }

    @Test
    fun `草稿整体落盘 - 模式与两份指令都写进去`() = runTest {
        val store = InMemoryPerVoiceStyleConfig()
        val saver = DebouncedStyleSaver(this, store, delayMs = 10)

        saver.schedule(
            "冰糖",
            PerVoiceStyleConfig.StyleSnapshot(
                styleInstruction = "用温柔的声音读",
                styleDirector = "【角色】说书人",
                styleTag = "治愈",
                styleScope = PerVoiceStyleConfig.SCOPE_APP_ONLY,
                styleMode = PerVoiceStyleConfig.MODE_DIRECTOR,
            )
        )
        advanceUntilIdle()

        val snap = store.styleSnapshot("冰糖")
        assertEquals("用温柔的声音读", snap.styleInstruction)
        assertEquals("【角色】说书人", snap.styleDirector)
        assertEquals("治愈", snap.styleTag)
        assertEquals(PerVoiceStyleConfig.SCOPE_APP_ONLY, snap.styleScope)
        assertEquals(PerVoiceStyleConfig.MODE_DIRECTOR, snap.styleMode)
    }
}
