package com.mimotts.ui.synthesis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 播放进度换算测试。
 *
 * 进度值最终会喂给 Compose Slider（要求落在 0..1 且非 NaN），
 * 因此除法的分母为 0 或 -1（MediaPlayer 拿不到时长）时必须兜底。
 */
class PlaybackProgressTest {

    private fun assertValidProgress(progress: Float) {
        assertTrue("进度必须是有限数，实际为 $progress", progress.isFinite())
        assertTrue("进度必须落在 0..1，实际为 $progress", progress in 0f..1f)
    }

    @Test
    fun `时长未知时进度为0`() {
        // MediaPlayer.getDuration() 返回 -1 表示拿不到时长
        assertEquals(0f, computePlaybackProgress(0, -1), 0.0001f)
        assertEquals(0f, computePlaybackProgress(500, -1), 0.0001f)
    }

    @Test
    fun `时长为0时不产生NaN`() {
        val progress = computePlaybackProgress(0, 0)
        assertValidProgress(progress)
        assertEquals(0f, progress, 0.0001f)
    }

    @Test
    fun `正常换算为比例`() {
        assertEquals(0f, computePlaybackProgress(0, 1_000), 0.0001f)
        assertEquals(0.5f, computePlaybackProgress(500, 1_000), 0.0001f)
        assertEquals(1f, computePlaybackProgress(1_000, 1_000), 0.0001f)
    }

    @Test
    fun `播放位置超过时长时截断为1`() {
        assertEquals(1f, computePlaybackProgress(1_500, 1_000), 0.0001f)
    }

    @Test
    fun `播放位置为负数时截断为0`() {
        assertEquals(0f, computePlaybackProgress(-100, 1_000), 0.0001f)
    }

    @Test
    fun `任意输入都产出Slider可接受的进度值`() {
        val durations = listOf(-1, 0, 1, 1_000, Int.MAX_VALUE)
        val positions = listOf(Int.MIN_VALUE, -100, 0, 500, 1_000, Int.MAX_VALUE)
        for (duration in durations) {
            for (position in positions) {
                assertValidProgress(computePlaybackProgress(position, duration))
            }
        }
    }
}
