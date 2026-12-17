package com.mimotts.core

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 更新弹窗展示时机的单元测试：低于最新版每次弹，等于最新版只弹一次。
 */
class UpdatePromptPolicyTest {

    @Test
    fun `当前版本低于最新版本时每次都弹新版本`() {
        // 每次进入都弹：已展示记录不影响「有新版本」的判定
        assertEquals(
            UpdatePromptKind.NEW_VERSION,
            decideUpdatePrompt("1.0.1", "v1.1.0", forceShow = true, shownVersion = null)
        )
        assertEquals(
            UpdatePromptKind.NEW_VERSION,
            decideUpdatePrompt("1.0.1", "v1.1.0", forceShow = true, shownVersion = "v1.1.0")
        )
    }

    @Test
    fun `当前版本等于最新版本且未展示过时弹一次更新内容`() {
        assertEquals(
            UpdatePromptKind.CURRENT_CHANGELOG,
            decideUpdatePrompt("1.1.0", "v1.1.0", forceShow = true, shownVersion = null)
        )
    }

    @Test
    fun `当前版本等于最新版本但已展示过时不再弹`() {
        assertEquals(
            UpdatePromptKind.NONE,
            decideUpdatePrompt("1.1.0", "v1.1.0", forceShow = true, shownVersion = "v1.1.0")
        )
    }

    @Test
    fun `当前版本等于最新版本但未开启强制展示时不弹`() {
        assertEquals(
            UpdatePromptKind.NONE,
            decideUpdatePrompt("1.1.0", "v1.1.0", forceShow = false, shownVersion = null)
        )
    }

    @Test
    fun `当前版本高于最新版本时不弹`() {
        assertEquals(
            UpdatePromptKind.NONE,
            decideUpdatePrompt("1.2.0", "v1.1.0", forceShow = true, shownVersion = null)
        )
    }

    @Test
    fun `旧版本更新上来后再次进入只弹一次`() {
        // 第一次：旧版本 → 新版本
        assertEquals(
            UpdatePromptKind.NEW_VERSION,
            decideUpdatePrompt("1.0.1", "v1.1.0", forceShow = true, shownVersion = null)
        )
        // 升级完成（版本相等）后第一次进入：展示本次更新内容
        assertEquals(
            UpdatePromptKind.CURRENT_CHANGELOG,
            decideUpdatePrompt("1.1.0", "v1.1.0", forceShow = true, shownVersion = null)
        )
        // 记录已展示后：不再弹
        assertEquals(
            UpdatePromptKind.NONE,
            decideUpdatePrompt("1.1.0", "v1.1.0", forceShow = true, shownVersion = "v1.1.0")
        )
    }
}
