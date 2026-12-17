package com.mimotts.ui.onboarding

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import com.mimotts.core.OnboardingPage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 目标步在二级页里时，等二级页完成入场动画与首帧布局的时间。
 *
 * 要盖过章节页的推入动画（280ms）：动画播到一半就挖孔，孔会跟着页面一起滑、气泡也在飞。
 */
private const val GUIDE_SUBPAGE_READY_MS = 420L

/**
 * 待定步骤的等待上限（毫秒）。超过就认为锚点真的不会来了，跳过这一步。
 *
 * 必须盖过「二级页入场动画（280ms）+ 首帧布局 + 章节数据落位」的总耗时：
 * 定得太短会在慢机上抢在 registerAnchor 之前触发，把整页步骤全跳过
 * （真机表现为「从第 4 步直接跳到第 9 步」）。
 */
private const val GUIDE_PENDING_TIMEOUT_MS = 2000L

/**
 * 页面接入引导的统一入口：首次进入时自动开始 + 响应「重新查看引导」的重播请求。
 *
 * 引导**不自动翻页**：每一步都停着，等用户点「下一步」或「跳过」。
 * 自动播放曾让「讲解」变成「刚看清就被推走」——看清一句话要两三秒，
 * 而旧节奏是一秒半就翻页，用户读到的永远是半句。
 *
 * 本文件只负责「把判定翻译成副作用」；所有「什么时候该做什么」的判断都在
 * [GuidePageSession] 里，能单测的部分不留在 Composable 中。
 *
 * @param page 本页身份，同时用作已引导标记
 * @param steps 本页步骤
 * @param shown 已引导标记；传 null 表示 DataStore 还没读出来（此时不动作，避免每次冷启动都弹）
 * @param onShown 引导**开播**时落盘标记（开播即记「已引导」，不等走完——走完才落的
 *   旧链路在欢迎页覆盖 / 按返回退出 / 切页竞态下都漏标记，用户会反复被重播）
 * @param onDemonstrate 演示回调：高亮到某一步时让**真实控件**动起来（切分类、滑卡片、
 *   滚列表、打字）。参数是当前步的演示描述；为 [GuideDemo.None] 时不会调用。
 *   返回值无意义，页面自己保证动画由控件自带。
 * @param onRestore 引导结束（走完 / 跳过 / 切页）时把演示改过的状态还原成用户原值。
 *   与 [onDemonstrate] 成对出现：引导是把界面「借」来演示一下，不能真的改掉用户的配置。
 * @param onDemoCancel 换步时立刻停掉上一步还在跑的演示动画（**不**还原状态）。
 *   演示 Job 挂在页面自己的 scope 上，effect 重启不会连带取消它；页面若把动画
 *   拆成「请求 → 控件自己播」（如首页的左右探、上下滑），必须在这里清掉请求，
 *   否则上一步的动画会一路演到下一步里。
 * @param pageEnabled 页面此刻是否值得讲（如日志页未开调试模式时只有占位文案）。
 *   false 时既不自动开播，也不响应重播请求；它与 [shown] 是两件事——后者是
 *   「已经讲过」，前者是「这次不讲」，所以不能拿「这次不讲」去冒充已读标记。
 * @param onSubpageChange 换到某一步时要求页面切到对应层级（true = 打开二级页）。
 *   由目标步的 [GuideStep.subpage] 驱动，**前进、回退、重播走同一条路**。
 *   曾经把「打开二级页」写成演示的副作用，回退时 `onRestore` 会把页面关掉、
 *   而目标步正需要它开着，表现为「点上一页后那一步框不住控件」（真机反馈）。
 */
@Composable
fun PageGuideEffect(
    page: OnboardingPage,
    steps: List<GuideStep>,
    shown: Boolean?,
    pageEnabled: Boolean = true,
    onShown: suspend () -> Unit,
    onDemonstrate: (GuideDemo) -> Unit = {},
    onRestore: () -> Unit = {},
    onDemoCancel: () -> Unit = {},
    onSubpageChange: (Boolean) -> Unit = {}
) {
    // release 包隐藏全部引导入口：5 个调用页的 PageGuideEffect 统一在此收口，
    // 不在各页面逐个门控（门控口径详见 GuideHost.kt 的 ONBOARDING_GUIDE_ENABLED）
    if (!ONBOARDING_GUIDE_ENABLED) return
    val host = LocalGuideHost.current ?: return
    val controller = host.controller

    // 演示回调每秒都可能被新的一步替换，用 rememberUpdatedState 拿最新值，
    // 否则 LaunchedEffect 里捕获的是首帧那个闭包（页面状态变化后就成了旧的）
    val demonstrate = rememberUpdatedState(onDemonstrate)
    val restore = rememberUpdatedState(onRestore)
    val cancelDemo = rememberUpdatedState(onDemoCancel)

    // 时序判定全在 GuidePageSession 里（见该文件的类注释）。remember(page)：
    // 页面换了就是另一轮接入，上一页的「上次停在第几步」不能带过来。
    val session = remember(page) { GuidePageSession(page, controller.stepIndex) }

    // 开播即落盘：自动播与重播共用同一条回调链。任何一轮真的展示出来就记「已引导」，
    // 之后无论走完、跳过、按返回关闭还是进程被杀，都不会再重播这一页——
    // 「走完才落盘」的旧链路在任何中断下都漏标记，用户实测表现为
    // 「每次进入那个页面都会卡片上左右滑」（每次都当首播）。
    val launchGuide: () -> Unit = {
        controller.start(page, steps) { host.scope.launch { onShown() } }
    }

    // 自动首播：**只有落位页才开播**。
    //
    // pager 用 beyondBoundsPageCount = 1 预组合相邻页，离屏页的 effect 与台前页
    // 一模一样地活着、一样有 250ms 延迟——谁先跑到谁就 start()。真机两个报障
    // 是同一根因的两面：首次进入停在实时页，遮罩里播的却是合成页第 1 步；
    // 而抢播的那轮已「开播即落盘」，用户真划过去时反而不弹了。
    // 门控收在宿主（GuideHost.settledPage），五个页面接入点不必各自判断台前。
    LaunchedEffect(page, shown, host.enabled, pageEnabled, host.settledPage) {
        if (session.shouldAutoStart(shown, host.enabled, pageEnabled, host.settledPage)) {
            // 等一帧让页面完成首次布局，锚点才有坐标
            delay(250)
            // 再等转场与翻页真正停下：固定延迟和动画时长没有关系，
            // 页面还在滑进来就开播，登记到的是半路坐标（见 GuideHost.sceneSettled）
            host.awaitSceneSettled()
            // 「场景停稳」与「落位页落定」是两个独立的 snapshotFlow，各写各的字段；
            // 再等一帧让后者落地，否则可能按上一页的判断抢跑
            withFrameNanos { }
            // 延迟期间又划走了（落位页已经换人）：这一轮作废，等回到本页再说
            if (host.settledPage != page) return@LaunchedEffect
            // 防双开：自动播（等 250ms）与重播（等 150ms）都在延迟中时，
            // 后启动的那条会把已开播的一轮清场重开，闪一下还浪费落盘回调
            if (session.beginStart(controller.page)) {
                launchGuide()
                session.endStart()
            }
        }
    }

    // 重播：逐帧裁决，直到有明确结论。
    //
    // 旧实现是「delay(150) → awaitSceneSettled() → awaitSettledPage(3s) → **无条件** consume」，
    // 于是四种失败长得一模一样：页面此刻不可讲（日志页没开调试模式）、落位页迟迟不来
    // （关设置页 280ms + 翻页 220ms，慢机更久）、等超时、开播瞬间一个锚点都没登记。
    // 四种都是「请求被吃掉、遮罩不出现、用户不知道发生了什么」——这正是用户反复报的
    // 「回播时因为不在对应页面或状态，无法正确按照预期播放引导」。
    //
    // 现在交给 [GuideHost.replayVerdict] 每帧裁决：Wait 继续等（请求留着）、
    // Expired / Unavailable 明确收场并让宿主记下原因，界面层据此提示用户。
    LaunchedEffect(host.request, host.enabled, pageEnabled) {
        if (host.request != page) return@LaunchedEffect
        var waitedMs = 0L
        var lastFrameNanos = 0L
        while (true) {
            val frameNanos = withFrameNanos { it }
            if (lastFrameNanos != 0L) waitedMs += (frameNanos - lastFrameNanos) / 1_000_000
            lastFrameNanos = frameNanos
            when (val verdict = host.replayVerdict(page, pageEnabled, waitedMs)) {
                // 不是发给本页的：一个字都别动
                ReplayVerdict.NotMine -> return@LaunchedEffect
                // 条件还不齐：继续等，请求必须留着
                ReplayVerdict.Wait -> Unit
                ReplayVerdict.Claim -> {
                    // 用户明确点了重播：正在播的那一轮让位，别让 beginStart 白白返回 false
                    host.preemptForReplay()
                    if (session.beginStart(controller.page)) {
                        launchGuide()
                        session.endStart()
                        // 一个锚点都没登记 = 遮罩会是空的：与其播一块空白，不如说清楚
                        if (!controller.isActive) host.rejectReplay(page, ReplayRejection.NO_ANCHOR)
                        host.consumeIfSettled(page, verdict)
                        return@LaunchedEffect
                    }
                    // 起手被挡（本页自动首播正好在起手）：请求留着，下一帧再试
                }
                ReplayVerdict.Expired -> {
                    host.consumeIfSettled(page, verdict)
                    host.rejectReplay(page, ReplayRejection.NAVIGATION_TIMEOUT)
                    return@LaunchedEffect
                }
                is ReplayVerdict.Unavailable -> {
                    host.consumeIfSettled(page, verdict)
                    host.rejectReplay(page, verdict.reason)
                    return@LaunchedEffect
                }
            }
        }
    }

    // 待定步骤的超时兜底：锚点一到（registerAnchor）就会立刻认领，这里只兜
    // 「锚点永远不会来」的情况——release 隐藏的卡片、或页面确实没有这个控件。
    //
    // 超时值要**盖过二级页入场动画 + 布局**（280ms 推入 + 首帧 + 章节数据落位）：
    // 太短会在慢机 / 首帧卡顿时抢在锚点登记之前就跳过，用户看到的是「整页 4 步被吞」。
    // 取 2s：正常情况根本走不到这里，异常时也不会让用户干等太久。
    LaunchedEffect(controller.pendingIndex) {
        if (controller.pendingIndex < 0) return@LaunchedEffect
        delay(GUIDE_PENDING_TIMEOUT_MS)
        controller.skipPending()
    }

    // 层级同步：按「目标步」立即切换，与演示解耦。
    //
    // 必须独立成 effect，且身份里带上 pendingIndex（判定见 GuidePageSession）。
    // 踩过的坑：层级同步原来写在演示 effect 里、只以 (activeKey, demoRunId) 为 key。
    // 而「待定」时 showCurrent() 并没有执行，activeKey 与 demoRunId 都不变 →
    // 演示 effect 不重跑 → 二级页永远不被打开 → 那一页的锚点永远登记不上 →
    // 超时后把整页 4 步全跳过，用户看到的就是「从第 4 步直接跳到第 9 步」。
    // 待定时 index 已经指向目标步（next() 先 index++ 再置 pending），
    // 所以 currentStep() 拿到的正是「需要二级页的那一步」，可以立刻把层级切过去。
    //
    // **整页说明（key 为 null）也要走**：预制书的「点进书里」就是无锚点步骤，
    // 它要做的正是「打开章节页」——那一页的控件此刻还不存在，没有锚点可框。
    // 曾经这里以 key == null 直接 return，导致这类步骤的演示永远不触发。
    LaunchedEffect(controller.activeKey, controller.demoRunId, controller.pendingIndex) {
        if (controller.page != page) return@LaunchedEffect
        if (!session.shouldSyncSubpage(
                controller.activeKey,
                controller.demoRunId,
                controller.pendingIndex
            )
        ) {
            return@LaunchedEffect
        }
        val step = controller.currentStep() ?: return@LaunchedEffect
        onSubpageChange(step.subpage)
    }

    LaunchedEffect(controller.activeKey, controller.demoRunId) {
        // 换步第一件事：停掉上一步还在跑的动作。演示 Job 挂在页面自己的 scope 上，
        // 不会随这个 effect 重启而取消——不先停，上一步的「切分类 / 打字 / 滑动」
        // 会一路演到下一步里（真机反馈：进入下一步时控件还在自己走完）
        cancelDemo.value()
        demonstrate.value(GuideDemo.None)
        if (controller.page != page) return@LaunchedEffect
        if (!session.shouldRefreshDemo(controller.activeKey, controller.demoRunId)) {
            return@LaunchedEffect
        }
        val step = controller.currentStep() ?: return@LaunchedEffect
        // 等一拍：让上一步的状态先收干净、层级切换完成，也避开刚启动那一帧的重组
        delay(if (step.subpage) GUIDE_SUBPAGE_READY_MS else 120)
        demonstrate.value(step.demo)
    }

    // 回退（上一步）时先把演示改过的状态还原，再重演上一步（判定见 GuidePageSession）。
    LaunchedEffect(controller.stepIndex) {
        if (session.shouldRestoreOnStepChange(controller.stepIndex, controller.isActive)) {
            restore.value()
        }
    }

    // 引导结束（含切页收尾）→ 还原演示改过的状态
    LaunchedEffect(controller.isActive, controller.page) {
        if (session.shouldRestoreOnEnd(controller.isActive, controller.page)) {
            restore.value()
        }
    }

    // 中途划走：立刻收尾，不等页面 dispose。
    //
    // pager 的预组合页**不会**因为划走而销毁（beyondBoundsPageCount = 1），所以下面
    // 那个 DisposableEffect 对「切 tab 走开」根本不触发——遮罩会跟着新页面继续显示，
    // 讲的还是上一页的内容。这里以落位页变化为准：一旦台前不是本页，而本页的引导
    // 还在播，立刻 finish（结束会走 shouldRestoreOnEnd 把演示改过的状态还原回去）。
    LaunchedEffect(host.settledPage, controller.page) {
        if (session.shouldFinishOnLeave(host.settledPage, controller.page)) {
            controller.finish()
        }
    }

    // 页面离开（切 tab / 返回）时收掉本页未走完的引导，避免遮罩滞留。
    //
    // 延迟一帧再收：从设置页点「首页」重播时，是「设置页 dispose → 首页 start」的
    // 顺序，同步收尾会把紧接着启动的那轮引导一起 finish 掉（表现为点了没反应）。
    // 落盘与此无关——开播那一刻就已经落过盘，这里纯粹是清遮罩。
    DisposableEffect(page) {
        onDispose {
            val target = controller.page
            if (target == page) {
                // 必须用宿主 scope：页面 dispose 后本页的 rememberCoroutineScope 已被取消，
                // 用它的协程永远跑不到 finish()，遮罩就留在新页面上了
                host.scope.launch {
                    delay(50)
                    // 期间若新页面已接管（page 变了），说明是正常换页，交给新页面
                    if (controller.page == target) controller.finish()
                }
            }
        }
    }
}
