package com.mimotts.ui.log

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 日志页等级筛选：LogContent 里「筛选 chip → 过滤列表」的核心判定抽成纯函数，
 * 便于 JVM 单测（等级比较 + 「全部」语义 + 降级说明）。
 */
class LogLevelFilterTest {

    @Test
    fun `全部等级不做过滤`() {
        assertEquals(true, matchesLevelFilter("E", null))
        assertEquals(true, matchesLevelFilter("I", null))
        assertEquals(true, matchesLevelFilter("W", null))
        assertEquals(true, matchesLevelFilter("D", null))
    }

    @Test
    fun `选E只显示E`() {
        assertEquals(true, matchesLevelFilter("E", "E"))
        assertEquals(false, matchesLevelFilter("I", "E"))
        assertEquals(false, matchesLevelFilter("W", "E"))
    }

    @Test
    fun `选W包含W和E`() {
        assertEquals(true, matchesLevelFilter("W", "W"))
        assertEquals(true, matchesLevelFilter("E", "W"))
        assertEquals(false, matchesLevelFilter("I", "W"))
        assertEquals(false, matchesLevelFilter("D", "W"))
    }

    @Test
    fun `选I包含I和W和E`() {
        assertEquals(true, matchesLevelFilter("I", "I"))
        assertEquals(true, matchesLevelFilter("W", "I"))
        assertEquals(true, matchesLevelFilter("E", "I"))
        assertEquals(false, matchesLevelFilter("D", "I"))
    }

    @Test
    fun `未知等级按不匹配处理`() {
        assertEquals(false, matchesLevelFilter("V", "I"))
        assertEquals(false, matchesLevelFilter("V", "E"))
    }
}
