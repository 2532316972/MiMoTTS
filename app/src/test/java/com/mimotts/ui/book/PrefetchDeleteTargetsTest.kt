package com.mimotts.ui.book

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 批量删除的目标集合（[prefetchDeleteTargets]）口径测试。
 *
 * 缺陷背景：未连接阅读时章节页底部整卡被隐藏，章节行却照样可勾选——勾了没有任何后续，
 * 用户实测反馈为「死交互」。补上删除动作后，计数只算「盘上真有音频」的章节：
 * 索引里 PARTIAL 的章（有条目、没音频）删不动，算进按钮计数就会表现成「点了没反应」。
 * 缺陷背景二（真机）：把「有音频」错当成「音频齐全」之后，预制到一半暂停的章（例如 49/50）
 * 不进集合 → 勾了 10 章却不显示「已选 N 章」、删除按钮恒灰，那类章永远删不掉。
 * 在线态复用同一口径：删除动作本身与连接状态无关。
 */
class PrefetchDeleteTargetsTest {

    @Test
    fun `盘上有音频的章节集合含半成品章`() {
        val withAudio = chaptersWithAudioIds(
            completedIds = setOf("done"),
            localCompletedIds = setOf("local-done"),
            partialChapterIds = setOf("half"),
        )

        assertEquals(setOf("done", "local-done", "half"), withAudio)
    }

    @Test
    fun `半成品章能被勾选进删除目标`() {
        val withAudio = chaptersWithAudioIds(setOf("done"), emptySet(), setOf("half"))

        assertEquals(setOf("half"), prefetchDeleteTargets(setOf("half", "fresh"), withAudio))
    }

    @Test
    fun `三种来源都为空时集合为空 删除按钮保持禁用`() {
        assertEquals(emptySet<String>(), chaptersWithAudioIds(emptySet(), emptySet(), emptySet()))
    }

    @Test
    fun `勾选里盘上真有音频的章节才计入删除目标`() {
        val selected = setOf("a", "b", "c")
        val withAudio = setOf("a", "c", "d")

        assertEquals(setOf("a", "c"), prefetchDeleteTargets(selected, withAudio))
    }

    @Test
    fun `只勾了没音频的章时目标为空 删除按钮保持禁用`() {
        assertEquals(emptySet<String>(), prefetchDeleteTargets(setOf("b"), setOf("a", "c")))
    }

    @Test
    fun `没勾选时目标为空 不会因为盘上有音频就删除`() {
        assertEquals(emptySet<String>(), prefetchDeleteTargets(emptySet(), setOf("a", "b")))
    }

    @Test
    fun `盘上没有音频时任何勾选都不产生删除目标`() {
        assertEquals(emptySet<String>(), prefetchDeleteTargets(setOf("a", "b"), emptySet()))
    }
}
