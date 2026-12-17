package com.mimotts.ui.synthesis

import org.junit.Assert.assertEquals
import org.junit.Test

/** 播放进度时间格式化测试：不足 1 小时为 m:ss，满 1 小时为 h:mm:ss。 */
class PlaybackTimeFormatterTest {

    // ---- 分秒档 ----

    @Test
    fun `0毫秒显示为0比00`() {
        assertEquals("0:00", formatTime(0))
    }

    @Test
    fun `不足1秒向下取整到0秒`() {
        assertEquals("0:00", formatTime(999))
    }

    @Test
    fun `整1秒`() {
        assertEquals("0:01", formatTime(1_000))
    }

    @Test
    fun `不足1分钟显示秒数`() {
        assertEquals("0:59", formatTime(59_000))
        assertEquals("0:59", formatTime(59_999))
    }

    @Test
    fun `满1分钟进位`() {
        assertEquals("1:00", formatTime(60_000))
    }

    @Test
    fun `分钟与秒都补零到两位`() {
        assertEquals("1:01", formatTime(61_000))
        assertEquals("9:59", formatTime(599_000))
        assertEquals("10:00", formatTime(600_000))
    }

    @Test
    fun `不足1小时不显示小时位`() {
        assertEquals("59:59", formatTime(3_599_000))
        assertEquals("59:59", formatTime(3_599_999))
    }

    // ---- 时分秒档 ----

    @Test
    fun `满1小时进位为时分秒`() {
        assertEquals("1:00:00", formatTime(3_600_000))
    }

    @Test
    fun `超过1小时正常显示小时`() {
        assertEquals("1:01:01", formatTime(3_661_000))
        assertEquals("2:00:00", formatTime(7_200_000))
        assertEquals("10:30:05", formatTime(37_805_000))
    }

    // ---- 非法输入 ----

    @Test
    fun `无效时长-1显示为0比00`() {
        // MediaPlayer.getDuration() 在拿不到时长时返回 -1
        assertEquals("0:00", formatTime(-1))
    }

    @Test
    fun `负值时长按0处理`() {
        // 负值不得渲染成 "0:-1" / "-1:00" 这类负号时间
        assertEquals("0:00", formatTime(-1_000))
        assertEquals("0:00", formatTime(-60_000))
    }

    @Test
    fun `极小负值也不会溢出为负数`() {
        // 换播放器实现时可能遇到 Long/Int 的哨兵值（如 C.TIME_UNSET）
        assertEquals("0:00", formatTime(Int.MIN_VALUE))
    }
}
