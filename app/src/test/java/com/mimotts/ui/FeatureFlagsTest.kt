package com.mimotts.ui

import com.mimotts.BuildConfig
import com.mimotts.core.prefetch.PREFETCH_NEW_FEATURES_ENABLED
import com.mimotts.ui.onboarding.ONBOARDING_GUIDE_ENABLED
import com.mimotts.ui.settings.EXPERIMENTAL_SETTINGS_ENABLED
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 编译期功能开关的显隐契约：
 *
 * - 预制书入口**不再有开关**（2026-11 用户拍板删除死常量）：`MainActivity` 的
 *   `when (page)` 直接挂载，两包都显示真实页面。要重新藏入口只能改 `MainActivity`
 *   本身（并补占位分支），不再有「改一个常量」的回退口。
 *
 * - [EXPERIMENTAL_SETTINGS_ENABLED] 仍**跟随构建类型**——设置页「听书背景音」
 *   入口卡 debug 包放出、release 包隐藏（「调试模式」「段落历史上下文」
 *   「合成结果缓存」三张卡已成熟放开，两种包都显示，不在其管辖）。「系统 TTS」
 *   卡与其页面已于 2026-11 整体删除，不再受本开关控制。断言的是「同源」而非某个固定值：单测本身会同时以 debug / release
 *   两个变体编译运行，写死 true 或 false 都会让其中一个变体失败。这样可以挡住
 *   日后有人把它改回硬编码常量、导致显隐脱钩。
 *
 * - [ONBOARDING_GUIDE_ENABLED] 同样**跟随构建类型**——新手引导 2 个入口
 *   （各页面遮罩级分步引导、设置页重看入口）debug 包放出、release 包隐藏。
 *   首次启动欢迎页不受本开关控制（已成熟，debug / release 均展示）。断言与
 *   `BuildConfig.DEBUG` 同源（理由同上）。
 *
 * - [PREFETCH_NEW_FEATURES_ENABLED] 已钉死 true：辖「备份/恢复支持预制书音频」
 *   一项，2026-11 用户拍板放出，debug / release 都显示入口并生效。这里断言固定值
 *   true，挡住日后有人把它改回 `BuildConfig.DEBUG` 偷偷把 release 的勾选项藏回去
 *   （要回退须同步改本测试）。
 *   「预制正文缓存」不经过本开关（两包恒生效）。
 */
class FeatureFlagsTest {

    @Test
    fun `实验性设置开关跟随构建类型`() {
        assertEquals(BuildConfig.DEBUG, EXPERIMENTAL_SETTINGS_ENABLED)
    }

    @Test
    fun `新手引导开关跟随构建类型`() {
        assertEquals(BuildConfig.DEBUG, ONBOARDING_GUIDE_ENABLED)
    }

    @Test
    fun `预制新功能开关恒为 true（预制书音频备份已放出）`() {
        assertTrue(PREFETCH_NEW_FEATURES_ENABLED)
    }
}
