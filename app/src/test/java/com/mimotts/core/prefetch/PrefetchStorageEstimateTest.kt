package com.mimotts.core.prefetch

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 预制存储估算：锁住「按每章 3000 字 × 每字 3.6KB」的量级口径与边界。
 *
 * 这不是精确预言，而是让控制卡/确认弹窗有一个不会随口编数字的下限：
 * 空选择、负数必须返回 0；半成品章按剩余段比例由 UI 口径传入。
 */
class PrefetchStorageEstimateTest {

    @Test
    fun `空选择或非正输入不产生估算`() {
        assertEquals(0L, PrefetchStorageEstimate.estimateBytes(0.0))
        assertEquals(0L, PrefetchStorageEstimate.estimateBytes(-1.0))
        assertEquals(0L, PrefetchStorageEstimate.estimateBytes(1.0, bytesPerChar = 0))
        assertEquals(0L, PrefetchStorageEstimate.estimateBytes(1.0, charsPerChapter = 0))
    }

    @Test
    fun `一章按三千字与每字三点六KB估算`() {
        // 3000 字 × 3600 字节 = 10,800,000 字节
        assertEquals(10_800_000L, PrefetchStorageEstimate.estimateBytes(1.0))
        assertEquals(108_000_000L, PrefetchStorageEstimate.estimateBytes(10.0))
        // 半章只算一半
        assertEquals(5_400_000L, PrefetchStorageEstimate.estimateBytes(0.5))
    }

    @Test
    fun `自定义参数按乘法生效`() {
        assertEquals(6_000L, PrefetchStorageEstimate.estimateBytes(1.0, bytesPerChar = 2, charsPerChapter = 3_000))
    }
}
