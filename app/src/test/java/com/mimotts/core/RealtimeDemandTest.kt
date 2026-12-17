package com.mimotts.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [RealtimeDemand] 单元测试。
 *
 * 覆盖：enter/leave 配对的状态切换、未配对 leave 的下限保护
 * （计数变负会让后续 enter 的 active 判定静默失效）。
 */
class RealtimeDemandTest {

    @Test
    fun `enter与leave配对 - active状态正确切换`() {
        val demand = RealtimeDemand()
        assertFalse(demand.active)

        demand.enter()
        assertTrue(demand.active)

        demand.leave()
        assertFalse(demand.active)
    }

    @Test
    fun `并发enter - 全部leave后active归位`() {
        val demand = RealtimeDemand()
        demand.enter()
        demand.enter()
        assertTrue(demand.active)

        demand.leave()
        assertTrue("仍有实时请求在处理", demand.active)

        demand.leave()
        assertFalse(demand.active)
    }

    @Test
    fun `未配对的leave - 不把计数打成负数`() {
        val demand = RealtimeDemand()
        // 模拟未来某处漏配对的 leave：计数若变负，下面 enter 后 active 永远为 false
        demand.leave()
        assertFalse(demand.active)

        demand.enter()
        assertTrue("负计数会让 enter 后的 active 判定失效", demand.active)
    }
}
