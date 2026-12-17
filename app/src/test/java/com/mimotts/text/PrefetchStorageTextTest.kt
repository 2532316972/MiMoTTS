package com.mimotts.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 预制前存储文案：KB/MB/GB 三档边界与「预计新增 / 设备剩余」组合。
 */
class PrefetchStorageTextTest {

    @Test
    fun `体积格式按档位显示`() {
        assertEquals("0 KB", PrefetchText.formatStorage(0))
        assertEquals("1 KB", PrefetchText.formatStorage(1))
        assertEquals("1 MB", PrefetchText.formatStorage(1_048_576))
        assertEquals("10 MB", PrefetchText.formatStorage(10_800_000))
        assertEquals("1.20 GB", PrefetchText.formatStorage(1_288_490_188L))
    }

    @Test
    fun `预计新增与剩余空间拼接`() {
        val summary = PrefetchText.storageSummary(356L * 1024 * 1024, 8L * 1024 * 1024 * 1024)
        assertTrue(summary.contains("预计新增约 356 MB"))
        assertTrue(summary.contains("设备剩余 8.00 GB"))
    }

    @Test
    fun `空间不足文案明确报出两边数字`() {
        val text = PrefetchText.storageInsufficient(512L * 1024 * 1024, 120L * 1024 * 1024)
        assertEquals("预计新增约 512 MB，超过设备剩余 120 MB", text)
    }
}
