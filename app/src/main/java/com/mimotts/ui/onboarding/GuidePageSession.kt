package com.mimotts.ui.onboarding

import com.mimotts.core.OnboardingPage

/**
 * 页面侧引导的时序判定。
 *
 * 这里只放「什么时候该做什么」的判断，不碰 Compose、不碰协程——动作仍由
 * [PageGuideEffect] 执行，判定全部收到这里，于是每条规则都能用普通单测钉住。
 *
 * ## 为什么要单独抽出来
 *
 * 引导在真机上出过的 bug **没有一个是某一行写错**，全部是时序耦合：
 * 层级同步的 key 漏了 pendingIndex（整页 4 步被超时吞掉，表现为「从第 4 步直接跳到
 * 第 9 步」）、回退时没还原（文案与画面对不上）、自动首播与重播同时处在延迟里
 * （一轮被清场重开）、同一步重播不再演示（用户点了却没动）。
 *
 * 这些规则原来只写在 `LaunchedEffect` 的 key 组合里，key 少一个字段就是一次真机
 * 回归，而 key 本身无法断言。收进来之后，「换一步」「换一轮」「回退」「结束」
 * 各有明确入口，改错会被用例当场拦住。
 *
 * @param page 本页面
 * @param initialStepIndex 首次组合时控制器已停在第几步（`remember` 的初值口径）
 */
internal class GuidePageSession(
    private val page: OnboardingPage,
    initialStepIndex: Int = 0
) {

    /** 演示的身份：换一步或重播同一轮都会变。 */
    private data class StepToken(val activeKey: String?, val demoRunId: Int)

    /**
     * 层级同步的身份：比演示多一个 pendingIndex。
     *
     * 待定期间 `showCurrent()` 还没执行，activeKey 与 demoRunId 都不变，
     * 只有 pendingIndex 变了——漏掉它就是「二级页永远不打开」那次回归。
     */
    private data class SubpageToken(
        val activeKey: String?,
        val demoRunId: Int,
        val pendingIndex: Int
    )

    private var startPending = false
    private var lastStepIndex = initialStepIndex
    private var lastDemoToken: StepToken? = null
    private var lastSubpageToken: SubpageToken? = null

    /**
     * 本页此刻有没有资格自动开播。
     *
     * @param shown 已引导标记；null = DataStore 还没读出来，不动作
     * @param enabled 宿主全局开关（欢迎引导页显示期间为 false）
     * @param pageEnabled 页面自身是否值得讲（如日志页未开调试模式）
     * @param settledPage 台前落位页；**必须**等于本页
     *
     * 最后一条是真机两个报障的根因：pager 用 `beyondBoundsPageCount = 1` 预组合相邻页，
     * 离屏页的 effect 与台前页一样活着、一样有 250ms 延迟，谁先跑到谁就开播——
     * 首次进入停在实时页，遮罩里播的却是合成页第 1 步；而抢播那轮已经「开播即落盘」，
     * 用户真划过去时反而不弹了（「我明明第一次使用，划到对应页面怎么不弹出新手引导」）。
     */
    fun shouldAutoStart(
        shown: Boolean?,
        enabled: Boolean,
        pageEnabled: Boolean,
        settledPage: OnboardingPage?
    ): Boolean = shown == false && enabled && pageEnabled && settledPage == page

    /**
     * 中途划走时要不要立刻收尾。
     *
     * pager 的预组合页**不会**因为划走而销毁，页面侧的 DisposableEffect 收不到，
     * 遮罩会跟着新页面继续显示、讲的还是上一页的内容。
     */
    fun shouldFinishOnLeave(settledPage: OnboardingPage?, activePage: OnboardingPage?): Boolean {
        return settledPage != page && activePage == page
    }

    /**
     * 尝试占住「开播」入口。返回 true 表示这一轮归调用方启动，**必须**配对调用
     * [endStart]（开播是同步的，占位只为挡住同时处在延迟里的另一条路径）。
     *
     * @param activePage 控制器当前所属页面；已经是本页说明这一轮早就在播，
     *   不能再开一轮（会把已展示的那轮清场重开：闪一下，还多落一次盘）
     */
    fun beginStart(activePage: OnboardingPage?): Boolean {
        if (startPending) return false
        if (activePage == page) return false
        startPending = true
        return true
    }

    /** 释放 [beginStart] 占的位。 */
    fun endStart() {
        startPending = false
    }

    /**
     * 这次控制器变化是否需要重新切层级。返回 false = 与换步无关的重组，别动层级。
     *
     * 前进、回退、重播走同一条路：层级由**目标步**的 [GuideStep.subpage] 决定，
     * 不再是某一步演示的副作用（那样回退时 onRestore 会把页面关掉，而目标步正需要它开着）。
     */
    fun shouldSyncSubpage(activeKey: String?, demoRunId: Int, pendingIndex: Int): Boolean {
        val token = SubpageToken(activeKey, demoRunId, pendingIndex)
        if (token == lastSubpageToken) return false
        lastSubpageToken = token
        return true
    }

    /**
     * 这次控制器变化是否需要重演演示。返回 false = 同一步内的重组，不重演。
     *
     * 判定带 demoRunId：同一步再次高亮（重播、上一步再下一步）也要再演一遍，
     * 只看 activeKey 的话回到同一步什么都不动，用户点了下一步却看不到变化。
     */
    fun shouldRefreshDemo(activeKey: String?, demoRunId: Int): Boolean {
        val token = StepToken(activeKey, demoRunId)
        if (token == lastDemoToken) return false
        lastDemoToken = token
        return true
    }

    /**
     * 步号变化时要不要先还原演示改过的状态。
     *
     * **只认「步号变小」**（点了上一步）：不还原的话，上一步讲「切到克隆」时页面已经
     * 停在克隆，回去文案与画面对不上，用户也回不到演示前的操作状态。
     * 前进时**不能**还原：第 2 步切了分类，第 3 步才有一张能上下滑的克隆卡可演，
     * 前进就还原会把演示赖以成立的前提一起抹掉。
     */
    fun shouldRestoreOnStepChange(stepIndex: Int, isActive: Boolean): Boolean {
        val back = isActive && stepIndex < lastStepIndex
        lastStepIndex = stepIndex
        return back
    }

    /** 引导结束（走完 / 跳过 / 切页）时要还原：这一轮借走的界面状态该还回去。 */
    fun shouldRestoreOnEnd(isActive: Boolean, activePage: OnboardingPage?): Boolean {
        return !isActive || activePage != page
    }
}
