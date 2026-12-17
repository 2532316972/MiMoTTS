package com.mimotts.ui.settings

import com.mimotts.core.UpdateCheckResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 检查更新三分支决策的锁定测试：UI 只认 [UpdateCheckOutcome] 枚举，不再嗅探中文文案。
 */
class UpdateCheckOutcomeTest {

    @Test
    fun `没拿到远端数据判为检查失败`() {
        val outcome = resolveUpdateCheckOutcome(UpdateCheckResult(fetchFailed = true))
        assertEquals(UpdateCheckOutcome.FETCH_FAILED, outcome)
    }

    @Test
    fun `失败位优先于新版本位`() {
        // 语义上二者不应同时为真，但决策必须把失败放在最前，绝不误报新版本
        val outcome = resolveUpdateCheckOutcome(
            UpdateCheckResult(fetchFailed = true, hasNewVersion = true)
        )
        assertEquals(UpdateCheckOutcome.FETCH_FAILED, outcome)
    }

    @Test
    fun `有新版本判为弹窗分支`() {
        val outcome = resolveUpdateCheckOutcome(UpdateCheckResult(hasNewVersion = true))
        assertEquals(UpdateCheckOutcome.NEW_VERSION, outcome)
    }

    @Test
    fun `无新版本且无失败判为已是最新`() {
        val outcome = resolveUpdateCheckOutcome(UpdateCheckResult())
        assertEquals(UpdateCheckOutcome.UP_TO_DATE, outcome)
    }

    @Test
    fun `仅展示更新内容的分支仍走弹窗`() {
        val outcome = resolveUpdateCheckOutcome(
            UpdateCheckResult(hasNewVersion = true, showChangesOnly = true)
        )
        assertEquals(UpdateCheckOutcome.NEW_VERSION, outcome)
    }

    @Test
    fun `检查失败与已是最新都有用户文案 新版本走弹窗不落字`() {
        assertEquals("检查失败，请检查网络", UpdateCheckOutcome.FETCH_FAILED.userMessage())
        assertEquals("已是最新版本", UpdateCheckOutcome.UP_TO_DATE.userMessage())
        assertNull(UpdateCheckOutcome.NEW_VERSION.userMessage())
    }
}
