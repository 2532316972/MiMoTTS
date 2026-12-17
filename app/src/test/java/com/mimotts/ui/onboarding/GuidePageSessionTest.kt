package com.mimotts.ui.onboarding

import com.mimotts.core.OnboardingPage
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 页面侧引导时序判定的单测。
 *
 * 这里钉的都是**真机上出过的回归**——每条用例的注释写着当时的表现，
 * 改判定时先看它坏了会怎样。
 */
class GuidePageSessionTest {

    private fun session(page: OnboardingPage = OnboardingPage.HOME, initialStepIndex: Int = 0) =
        GuidePageSession(page, initialStepIndex)

    @Test
    fun `开播占位挡住同时处在延迟里的另一条路径`() {
        // 自动首播（等 250ms）与重播（等 150ms）同时挂着时，后启动的那条会把
        // 已开播的一轮清场重开：用户看到遮罩闪一下，还多落一次盘
        val s = session()
        assertTrue(s.beginStart(activePage = null))
        // 占位期间另一条路径来了
        assertFalse(s.beginStart(activePage = null))
        s.endStart()
        // 放掉之后才允许再开
        assertTrue(s.beginStart(activePage = null))
    }

    @Test
    fun `本页已在进行时不重开一轮`() {
        // 控制器已经属于本页 = 这一轮早就在播，再 start 一次等于清场重开
        val s = session(page = OnboardingPage.HOME)
        assertFalse(s.beginStart(activePage = OnboardingPage.HOME))
        // 别的页面在播不影响本页开播
        assertTrue(s.beginStart(activePage = OnboardingPage.SETTINGS))
    }

    @Test
    fun `离屏页不许自动开播`() {
        // 真机表现：首次进入停在实时页，遮罩里播的却是合成页第 1 步。
        // pager 用 beyondBoundsPageCount=1 预组合相邻页，离屏页的 effect 一样活着、
        // 一样有 250ms 延迟，谁先跑到谁开播
        val s = session(page = OnboardingPage.SYNTHESIS)
        assertTrue(
            s.shouldAutoStart(
                shown = false,
                enabled = true,
                pageEnabled = true,
                settledPage = OnboardingPage.SYNTHESIS
            )
        )
        assertFalse(
            "落位页是实时页，合成页不该抢播",
            s.shouldAutoStart(
                shown = false,
                enabled = true,
                pageEnabled = true,
                settledPage = OnboardingPage.HOME
            )
        )
        assertFalse(
            "落位页还没上报（冷启动第一帧）时按未就绪处理，不许抢跑",
            s.shouldAutoStart(
                shown = false,
                enabled = true,
                pageEnabled = true,
                settledPage = null
            )
        )
    }

    @Test
    fun `已读标记、宿主开关、页面开关任一不满足都不自动开播`() {
        val s = session(page = OnboardingPage.HOME)
        // 抢播那轮已「开播即落盘」，真划过去时 shown 已是 true
        assertFalse(s.shouldAutoStart(true, enabled = true, pageEnabled = true, settledPage = OnboardingPage.HOME))
        // DataStore 还没读出来
        assertFalse(s.shouldAutoStart(null, enabled = true, pageEnabled = true, settledPage = OnboardingPage.HOME))
        // 欢迎引导页盖着
        assertFalse(s.shouldAutoStart(false, enabled = false, pageEnabled = true, settledPage = OnboardingPage.HOME))
        // 日志页没开调试模式
        assertFalse(s.shouldAutoStart(false, enabled = true, pageEnabled = false, settledPage = OnboardingPage.HOME))
    }

    @Test
    fun `划走要立刻收尾，没在播就不用管`() {
        // pager 预组合页划走不会 dispose，页面侧 DisposableEffect 收不到，
        // 遮罩会跟着新页面继续讲上一页的内容
        val s = session(page = OnboardingPage.SYNTHESIS)
        assertTrue(
            "从合成页划到实时页，正在播的那轮要收掉",
            s.shouldFinishOnLeave(settledPage = OnboardingPage.HOME, activePage = OnboardingPage.SYNTHESIS)
        )
        assertFalse(
            "本页还在台前，不动作",
            s.shouldFinishOnLeave(settledPage = OnboardingPage.SYNTHESIS, activePage = OnboardingPage.SYNTHESIS)
        )
        assertFalse(
            "本页不在播（控制器属于别页），没东西可收",
            s.shouldFinishOnLeave(settledPage = OnboardingPage.HOME, activePage = OnboardingPage.BOOK)
        )
        assertFalse(
            "已收尾（activePage=null）不重复收",
            s.shouldFinishOnLeave(settledPage = OnboardingPage.HOME, activePage = null)
        )
    }

    @Test
    fun `层级同步必须认 pendingIndex`() {
        // 真机表现：从第 4 步直接跳到第 9 步。
        // 待定期间 showCurrent() 没执行，activeKey 与 demoRunId 都不变，
        // 只有 pendingIndex 变了——漏掉它二级页就永远不打开
        val s = session()
        assertTrue(s.shouldSyncSubpage(activeKey = "shelf", demoRunId = 3, pendingIndex = -1))
        // 同一步内的重组：不重复切层级
        assertFalse(s.shouldSyncSubpage(activeKey = "shelf", demoRunId = 3, pendingIndex = -1))
        // 进入待定：activeKey / demoRunId 一个没变，只有 pendingIndex 变了
        assertTrue(s.shouldSyncSubpage(activeKey = "shelf", demoRunId = 3, pendingIndex = 5))
        // 待定认领：又是新的一格
        assertTrue(s.shouldSyncSubpage(activeKey = "picker", demoRunId = 4, pendingIndex = -1))
    }

    @Test
    fun `同一步重播也要重演演示`() {
        // 用户点了重播 / 上一步再下一步，回到同一步时若只看 activeKey，
        // 控件一动不动，看着像「点了没反应」
        val s = session()
        assertTrue(s.shouldRefreshDemo(activeKey = "voice", demoRunId = 7))
        assertFalse(s.shouldRefreshDemo(activeKey = "voice", demoRunId = 7))
        assertTrue(s.shouldRefreshDemo(activeKey = "voice", demoRunId = 8))
    }

    @Test
    fun `回退要还原，前进不还原`() {
        // 前进时不能还原：第 2 步切了分类，第 3 步才有一张能上下滑的克隆卡可演，
        // 前进就还原会把演示赖以成立的前提一起抹掉
        val s = session(initialStepIndex = 1)
        assertFalse("前进到第 3 步不该还原", s.shouldRestoreOnStepChange(3, isActive = true))
        assertTrue("退回第 2 步要还原", s.shouldRestoreOnStepChange(2, isActive = true))
        assertFalse("同一步不重复还原", s.shouldRestoreOnStepChange(2, isActive = true))
    }

    @Test
    fun `引导已结束时的步号变化不触发还原`() {
        // finish() 会把 stepIndex 归零，那不是「用户点了上一步」，
        // 不该走回退还原那条路（还原交给结束还原统一做，只做一次）
        val s = session(initialStepIndex = 3)
        assertFalse(s.shouldRestoreOnStepChange(0, isActive = false))
    }

    @Test
    fun `引导结束或换页都要还原`() {
        val s = session(page = OnboardingPage.HOME)
        assertFalse(s.shouldRestoreOnEnd(isActive = true, activePage = OnboardingPage.HOME))
        // 走完 / 跳过 / 按返回：控制器不再 active
        assertTrue(s.shouldRestoreOnEnd(isActive = false, activePage = null))
        // 切到别的页面：本页要把借来的状态还回去
        assertTrue(s.shouldRestoreOnEnd(isActive = true, activePage = OnboardingPage.SETTINGS))
    }
}
