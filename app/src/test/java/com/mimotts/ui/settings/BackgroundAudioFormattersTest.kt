package com.mimotts.ui.settings

import com.mimotts.audio.PlayMode
import org.junit.Assert.assertEquals
import org.junit.Test

/** 背景音设置页的纯逻辑测试：文件大小格式化与播放模式轮转。 */
class BackgroundAudioFormattersTest {

    // ---- formatFileSize：B 档 ----

    @Test
    fun `0字节显示为B`() {
        assertEquals("0 B", formatFileSize(0))
    }

    @Test
    fun `不足1KB按B显示`() {
        assertEquals("1 B", formatFileSize(1))
        assertEquals("1023 B", formatFileSize(1023))
    }

    // ---- formatFileSize：KB 档 ----

    @Test
    fun `刚好1KB进位`() {
        assertEquals("1.0 KB", formatFileSize(1024))
    }

    @Test
    fun `KB档保留一位小数`() {
        // 与 MB 档口径一致：不再把 1.5 KB 截断成 1 KB
        assertEquals("1.5 KB", formatFileSize(1536))
    }

    @Test
    fun `不足1MB的临界值仍按KB显示`() {
        // 1048575B = 1023.999KB，四舍五入后显示为 1024.0 KB
        assertEquals("1024.0 KB", formatFileSize(1024 * 1024 - 1))
    }

    // ---- formatFileSize：MB 档 ----

    @Test
    fun `刚好1MB进位为MB`() {
        assertEquals("1.0 MB", formatFileSize(1024 * 1024))
    }

    @Test
    fun `MB档保留一位小数`() {
        assertEquals("1.5 MB", formatFileSize(1024 * 1024 * 3 / 2))
        assertEquals("10.0 MB", formatFileSize(1024 * 1024 * 10))
    }

    // ---- formatFileSize：非法输入 ----

    @Test
    fun `负数显示为占位符而不是负的文件大小`() {
        assertEquals("—", formatFileSize(-1))
        assertEquals("—", formatFileSize(-1024))
        assertEquals("—", formatFileSize(Long.MIN_VALUE))
    }

    // ---- nextPlayMode ----

    @Test
    fun `顺序播放之后是随机播放`() {
        assertEquals(PlayMode.SHUFFLE, nextPlayMode(PlayMode.SEQUENCE))
    }

    @Test
    fun `随机播放之后是列表循环`() {
        assertEquals(PlayMode.LOOP, nextPlayMode(PlayMode.SHUFFLE))
    }

    @Test
    fun `列表循环之后回到顺序播放`() {
        assertEquals(PlayMode.SEQUENCE, nextPlayMode(PlayMode.LOOP))
    }

    @Test
    fun `连按三次回到起点`() {
        val modes = generateSequence(PlayMode.SEQUENCE) { nextPlayMode(it) }.take(4).toList()
        assertEquals(
            listOf(PlayMode.SEQUENCE, PlayMode.SHUFFLE, PlayMode.LOOP, PlayMode.SEQUENCE),
            modes
        )
    }
}
