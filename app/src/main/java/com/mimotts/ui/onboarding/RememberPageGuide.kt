package com.mimotts.ui.onboarding

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.mimotts.MiMoTTSApplication
import com.mimotts.core.OnboardingPage

/**
 * 页面接入引导的唯一入口：一行声明「我是哪一页、怎么演示」，其余全部由这里接线。
 *
 * 五个页面的接入曾经是逐字重复的样板——各自读一遍已读标记、各自写一遍
 * `configManager.setOnboardingShown(pageKey)`、各自把 [rememberGuideDemoRunner] 的三个
 * 回调转给 [PageGuideEffect]。样板多了就必然漂移：日志页一度用 `shown == true || !debugMode`
 * 把「没开调试模式」伪装成「已经引导过」，页面 key 与落盘 key 靠人肉保持一致。
 *
 * 现在页面只说三件事：**怎么拍快照**（[snapshot]）、**怎么还原**（[restore]）、
 * **这一步怎么让控件动**（[play]）。已读标记的读取与落盘都在这里，键就是 [page]。
 *
 * @param page 本页身份，同时用作已读标记的键（与 [com.mimotts.core.ConfigManager] 的落盘键同源）
 * @param steps 本页步骤
 * @param snapshot 第一次真正演示前拍一次状态快照（见 [GuideDemoRunner]）
 * @param restore 引导结束或回退时把演示动过的状态写回去
 * @param play 一步的演示动作；由页面让**真实控件**自己动，不画 mock
 * @param pageEnabled 页面本身此刻是否值得讲（如日志页未开调试模式时只有占位文案）。
 *   false 时不自动开播，也不响应重播请求；**不影响**已读标记——它只表达
 *   「这次不讲」，不表达「已经讲过」，所以不能拿它冒充 [PageGuideEffect] 的 shown
 * @param onDemoCancel 换步时立刻停掉上一步还在跑的演示（不还原状态）
 * @param onSubpageChange 目标步在哪一层就切到哪一层（true = 打开二级页）
 */
@Composable
fun rememberPageGuide(
    page: OnboardingPage,
    steps: List<GuideStep>,
    snapshot: () -> Unit = {},
    restore: () -> Unit = {},
    play: suspend (GuideDemo) -> Unit = {},
    pageEnabled: Boolean = true,
    onDemoCancel: () -> Unit = {},
    onSubpageChange: (Boolean) -> Unit = {}
) {
    // release 包不接引导：整条链路在这里断掉，页面侧不留任何门控
    if (!ONBOARDING_GUIDE_ENABLED) return

    val context = LocalContext.current
    val configManager = remember(context) {
        (context.applicationContext as MiMoTTSApplication).configManager
    }

    // 已读标记走热快照（禁冷 Flow + collectAsState(initial = …)：切页回来会闪一帧默认值）
    val shown = configManager.uiSnapshot.collectAsState().value.onboarding[page]

    val runner = rememberGuideDemoRunner(
        snapshot = snapshot,
        restore = restore,
        play = play
    )

    PageGuideEffect(
        page = page,
        steps = steps,
        shown = shown,
        pageEnabled = pageEnabled,
        // 开播即落盘：键与 page 同源，页面不再手写
        onShown = { configManager.setOnboardingShown(page) },
        onDemonstrate = runner::demonstrate,
        onRestore = runner::restore,
        onDemoCancel = onDemoCancel,
        onSubpageChange = onSubpageChange
    )
}
