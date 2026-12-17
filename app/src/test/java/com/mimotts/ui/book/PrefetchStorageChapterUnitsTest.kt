package com.mimotts.ui.book

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [pendingStorageChapterUnits]：预制前存储预估的「本次新增」口径。
 *
 * 已完整预制的章不能再算一遍；半成品只算剩余段数；没有进度的章按整章保守估。
 */
class PrefetchStorageChapterUnitsTest {

    @Test
    fun `空选择返回零`() {
        assertEquals(0.0, pendingStorageChapterUnits(emptySet(), emptySet(), emptySet(), emptyMap()), 1e-9)
    }

    @Test
    fun `已完整预制章不计入`() {
        val units = pendingStorageChapterUnits(
            selectedIds = setOf("done", "pending"),
            completedIds = setOf("done"),
            localCompletedIds = emptySet(),
            partialSegments = emptyMap(),
        )
        assertEquals(1.0, units, 1e-9)
    }

    @Test
    fun `本地索引完成也算完成`() {
        val units = pendingStorageChapterUnits(
            selectedIds = setOf("doneLocal"),
            completedIds = emptySet(),
            localCompletedIds = setOf("doneLocal"),
            partialSegments = mapOf("doneLocal" to (50 to 50)),
        )
        assertEquals(0.0, units, 1e-9)
    }

    @Test
    fun `半成品按剩余段比例折算`() {
        val units = pendingStorageChapterUnits(
            selectedIds = setOf("half", "full"),
            completedIds = emptySet(),
            localCompletedIds = emptySet(),
            partialSegments = mapOf("half" to (40 to 50)),
        )
        // 半成品剩 10/50 = 0.2 章，另一个按整章 1.0
        assertEquals(1.2, units, 1e-9)
    }

    @Test
    fun `进度异常按整章保守估`() {
        val units = pendingStorageChapterUnits(
            selectedIds = setOf("bad"),
            completedIds = emptySet(),
            localCompletedIds = emptySet(),
            partialSegments = mapOf("bad" to (0 to 0)),
        )
        assertEquals(1.0, units, 1e-9)
    }
}
