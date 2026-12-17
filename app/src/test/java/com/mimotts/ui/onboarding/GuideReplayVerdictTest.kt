package com.mimotts.ui.onboarding

import com.mimotts.core.OnboardingPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 重播请求的裁决契约（反馈回路）。
 *
 * 钉的是真机报障：「回播时因为不在对应页面或状态，无法正确按照预期播放引导」
 * （用户原话，2026-11 反复出现）。症状是**点了重播 chip 什么都没发生，也没有任何提示**。
 *
 * 根因不在某一行写错，而在重播这套机制本身：
 * `GuideHost.request` 只是一个可空字段，五个页面各自 `delay + awaitSceneSettled +
 * awaitSettledPage` 轮询猜时机，然后**无条件** `consume`。于是下面四种失败长得一模一样：
 *
 * 1. 页面此刻不可讲（日志页没开调试模式，`pageEnabled = false`）
 * 2. 落位页迟迟不是本页（关设置页 280ms + 翻页 220ms，慢机更久）
 * 3. 等超时（`awaitSettledPage(maxFrames = 180)` 静默返回）
 * 4. 开播瞬间锚点一个都没登记（`start()` 里 `advanceSkippingUnregistered` 直接 finish）
 *
 * 四种都是「请求被吃掉、遮罩不出现、用户不知道发生了什么」。
 *
 * 这里把「这个请求此刻该怎么处理」收成纯判定 [GuideHost.replayVerdict]，
 * 让四种失败各有明确结论，能被单测钉住、也能在界面上给出提示。
 */
class GuideReplayVerdictTest {

    private fun host() = GuideHost()

    /** 让 [page] 成为台前落位页（pager 侧，无二级页盖着）。 */
    private fun GuideHost.settleOn(page: OnboardingPage) {
        markSecondaryPage(null, covers = false)
        markPagerPage(page)
    }

    @Test
    fun `请求不是本页时什么都不做`() {
        val h = host()
        h.settleOn(OnboardingPage.HOME)
        h.requestGuide(OnboardingPage.BOOK)

        assertEquals(
            ReplayVerdict.NotMine,
            h.replayVerdict(OnboardingPage.HOME, pageEnabled = true, waitedMs = 0)
        )
        assertEquals("非目标页不许碰别人的请求", OnboardingPage.BOOK, h.request)
    }

    @Test
    fun `落位页还不是本页时要等，绝不能消费请求`() {
        // 真机主路径：在设置页点「首页」重播，此刻落位页还是设置页。
        // 旧实现 awaitSettledPage 等不到就 consume —— 请求没了，用户什么也没看到。
        val h = host()
        h.settleOn(OnboardingPage.SETTINGS)
        h.requestGuide(OnboardingPage.HOME)

        assertEquals(
            ReplayVerdict.Wait,
            h.replayVerdict(OnboardingPage.HOME, pageEnabled = true, waitedMs = 0)
        )
        assertEquals("等待期间请求必须留着，否则目标页到了也没得播", OnboardingPage.HOME, h.request)
    }

    @Test
    fun `场景还在动时不开播`() {
        // 转场/翻页没停就开播，登记到的是半路坐标（见 GuideHost.sceneSettled 的注释）
        val h = host()
        h.settleOn(OnboardingPage.HOME)
        h.requestGuide(OnboardingPage.HOME)
        h.setBusy("secondary", true)

        assertEquals(
            ReplayVerdict.Wait,
            h.replayVerdict(OnboardingPage.HOME, pageEnabled = true, waitedMs = 0)
        )
    }

    @Test
    fun `落位页是本页且场景停稳才开播`() {
        val h = host()
        h.settleOn(OnboardingPage.HOME)
        h.requestGuide(OnboardingPage.HOME)

        assertEquals(
            ReplayVerdict.Claim,
            h.replayVerdict(OnboardingPage.HOME, pageEnabled = true, waitedMs = 0)
        )
    }

    @Test
    fun `页面此刻不可讲要明确拒绝，不能静默吞掉`() {
        // 日志页引导跟 debugMode 走（默认 false）。旧实现这里直接 consume，
        // 用户点了「日志页」chip、页面也切过去了，但没有任何引导、没有任何提示。
        val h = host()
        h.settleOn(OnboardingPage.LOG)
        h.requestGuide(OnboardingPage.LOG)

        val verdict = h.replayVerdict(OnboardingPage.LOG, pageEnabled = false, waitedMs = 0)
        assertEquals(
            ReplayVerdict.Unavailable(ReplayRejection.PAGE_DISABLED),
            verdict
        )
    }

    @Test
    fun `等太久要过期，不能一直挂着`() {
        // 挂着的请求会在用户几分钟后无意间划到该页时突然播一遍（旧 KDoc 的顾虑），
        // 所以必须有上限；但过期要能说出来，不能又变成一次静默消失。
        val h = host()
        h.settleOn(OnboardingPage.SETTINGS)
        h.requestGuide(OnboardingPage.HOME)

        assertEquals(
            ReplayVerdict.Wait,
            h.replayVerdict(OnboardingPage.HOME, pageEnabled = true, waitedMs = REPLAY_WAIT_MS - 1)
        )
        assertEquals(
            ReplayVerdict.Expired,
            h.replayVerdict(OnboardingPage.HOME, pageEnabled = true, waitedMs = REPLAY_WAIT_MS)
        )
    }

    @Test
    fun `宿主全局关闭时既不拒绝也不开播`() {
        // 欢迎引导页盖着的时候（enabled = false）不该弹「不可讲」的提示去打扰用户，
        // 但也不能趁机开播——只是继续等，等欢迎页走完再说。
        val h = host()
        h.settleOn(OnboardingPage.HOME)
        h.requestGuide(OnboardingPage.HOME)
        h.enabled = false

        assertEquals(
            ReplayVerdict.Wait,
            h.replayVerdict(OnboardingPage.HOME, pageEnabled = true, waitedMs = 0)
        )
    }

    @Test
    fun `重播要能打断正在播的那一轮`() {
        // 真机路径：从设置页点「首页」重播时，设置页那轮引导可能还没收尾（划走收尾是异步的），
        // 首页的 beginStart 会因为「已经有别的页面在播」返回 false —— 请求被消费、什么都不播。
        // 同一页连点两次重播也一样：第二次会被自己的上一轮挡住。
        val h = host()
        h.controller.start(OnboardingPage.SETTINGS, SETTINGS_GUIDE_STEPS)
        assertTrue("前置：设置页那一轮确实在播", h.controller.isActive)

        h.preemptForReplay()
        assertFalse("重播必须让旧的一轮让位", h.controller.isActive)
        assertNull(h.controller.page)
    }

    @Test
    fun `重播落位后能正常开播，不会一直被挡住`() {
        val h = host()
        h.settleOn(OnboardingPage.HOME)
        h.controller.start(OnboardingPage.HOME, HOME_GUIDE_STEPS)

        // 同一页再点一次重播：先让位，再起手
        h.requestGuide(OnboardingPage.HOME)
        assertEquals(
            ReplayVerdict.Claim,
            h.replayVerdict(OnboardingPage.HOME, pageEnabled = true, waitedMs = 0)
        )
        h.preemptForReplay()
        h.controller.start(OnboardingPage.HOME, HOME_GUIDE_STEPS)
        assertTrue("重播后引导必须真的在播", h.controller.isActive)
    }

    @Test
    fun `只有三种终局才消费请求`() {
        // 契约的另一半：NotMine / Wait 不许 consume，否则又回到「静默吞掉」。
        val h = host()
        h.settleOn(OnboardingPage.SETTINGS)
        h.requestGuide(OnboardingPage.HOME)

        // 等待中：不消费
        h.consumeIfSettled(OnboardingPage.HOME, ReplayVerdict.Wait)
        assertEquals(OnboardingPage.HOME, h.request)

        // 别人的请求：不消费
        h.consumeIfSettled(OnboardingPage.HOME, ReplayVerdict.NotMine)
        assertEquals(OnboardingPage.HOME, h.request)

        // 拒绝：消费
        h.consumeIfSettled(OnboardingPage.HOME, ReplayVerdict.Unavailable(ReplayRejection.PAGE_DISABLED))
        assertNull(h.request)
    }
}
