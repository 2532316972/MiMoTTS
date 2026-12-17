package com.mimotts.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

/** 备份页体积文案测试：量级划分与「约」的口径。 */
class BackupSizeFormatterTest {

    // ---- 档位边界 ----

    @Test
    fun `零字节显示占位符`() {
        assertEquals("—", formatApproxSize(0))
    }

    @Test
    fun `负数同样显示占位符`() {
        // 体积不可能为负；出现即异常，不要渲染成负值
        assertEquals("—", formatApproxSize(-1))
        assertEquals("—", formatApproxSize(Long.MIN_VALUE))
    }

    @Test
    fun `不足1KB按1KB显示`() {
        // 1 字节的备份没有意义，但也不该显示「约 0.0 KB」
        assertEquals("约 1 KB", formatApproxSize(1))
        assertEquals("约 1 KB", formatApproxSize(1023))
    }

    @Test
    fun `刚好1KB进位`() {
        assertEquals("约 1.0 KB", formatApproxSize(1024))
    }

    @Test
    fun `KB档保留一位小数`() {
        assertEquals("约 1.5 KB", formatApproxSize(1536))
        assertEquals("约 512.0 KB", formatApproxSize(512L * 1024))
    }

    @Test
    fun `KB档上界不超过1024`() {
        // 1023.999 KB 应仍显示 KB，四舍五入后为 1024.0 KB（与 BackgroundAudioSettingsScreen 同口径）
        assertEquals("约 1024.0 KB", formatApproxSize(1024L * 1024 - 1))
    }

    // ---- MB 档 ----

    @Test
    fun `刚好1MB进位为MB`() {
        assertEquals("约 1.00 MB", formatApproxSize(1024L * 1024))
    }

    @Test
    fun `MB档保留两位小数`() {
        // 备份文件通常 0.1~3 MB，两位小数才看得出「少勾一个音色能省多少」
        assertEquals("约 1.50 MB", formatApproxSize(1024L * 1024 * 3 / 2))
        assertEquals("约 10.00 MB", formatApproxSize(10L * 1024 * 1024))
    }

    @Test
    fun `内置克隆音色的体积量级`() {
        // yujie_lazy.mp3 实际 457 KB WAV → Base64 约 610 KB，应在 KB 档
        assertEquals("约 609.4 KB", formatApproxSize(624_000L))
    }

    // ---- 档位连续 ----

    @Test
    fun `从字节到MB档位连续无跳变`() {
        // 体积从 1 B 递增到 2 MB，每档都能给出非空文案
        val sizes = listOf(1L, 1023L, 1024L, 1536L, 1024L * 1024 - 1, 1024L * 1024, 2L * 1024 * 1024)
        sizes.forEach { size ->
            val label = formatApproxSize(size)
            assertEquals("$size 应显示约", true, label.startsWith("约"))
            assertEquals("$size 应有单位", true, label.endsWith("KB") || label.endsWith("MB"))
        }
    }
}
