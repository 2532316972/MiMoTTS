package com.mimotts.ui.onboarding

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import com.mimotts.BuildConfig
import com.mimotts.core.OnboardingPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * 新手引导功能开关：**跟随构建类型**——debug 包放出 2 个入口（各页面遮罩级
 * 分步引导、设置页重看引导），release 包隐藏这 2 个入口。
 *
 * 首次启动欢迎页（`WelcomeOnboardingScreen`）**不受本开关控制**：它已成熟，
 * debug / release 均在首次启动展示（`MainActivity` 按 `onboarding[OnboardingPage.WELCOME]`
 * 门控，与构建类型无关）。
 *
 * 受本开关控制的两个入口收口：页面级引导统一收口在 [PageGuideEffect] 开头
 * （5 个调用页不逐个改）；设置页 `GuideReplayCard` 重看入口由 `SettingsScreen`
 * 按本开关门控。隐藏入口不影响落盘：`onboarding` 标记照常读写（开播即落盘），
 * 日后放开入口无状态残留。
 *
 * 不能写成 `const val`：BuildConfig.DEBUG 不是 Kotlin 编译期常量。
 * `FeatureFlagsTest` 锁定本开关与 `BuildConfig.DEBUG` 同源。
 */
val ONBOARDING_GUIDE_ENABLED = BuildConfig.DEBUG

/**
 * 重播请求最多挂多久（毫秒）。
 *
 * 必须有上限：请求挂着不放，用户过几分钟无意间划到该页，会突然被播一遍他早就
 * 忘了点过的东西。取 8s：正常路径（关设置页 280ms + 翻页 220ms + 首帧布局）
 * 远远够用，慢机掉帧也留了余量；真等到这个上限说明导航根本没走到目标页。
 */
internal const val REPLAY_WAIT_MS = 8000L

/**
 * 重播此刻该怎么处理（由 [GuideHost.replayVerdict] 逐帧裁决）。
 *
 * 这个类型的存在就是为了把「静默失败」变成「有结论的失败」：旧实现无论哪种
 * 情况都只是把请求 consume 掉，界面上什么都看不到。
 */
internal sealed interface ReplayVerdict {
    /** 请求不是发给本页的：不消费、不动作。 */
    data object NotMine : ReplayVerdict

    /** 条件还不齐（导航没走到、场景还在动、宿主被关）：继续等，请求必须留着。 */
    data object Wait : ReplayVerdict

    /** 等太久了：放弃，并告诉用户。 */
    data object Expired : ReplayVerdict

    /** 条件齐了：本页开播。 */
    data object Claim : ReplayVerdict

    /** 页面此刻讲不了，且等下去也不会变：立刻放弃并告诉用户原因。 */
    data class Unavailable(val reason: ReplayRejection) : ReplayVerdict
}

/** 一次重播被拒：哪一页、为什么。界面据此显示提示文案。 */
data class ReplayNotice(val page: OnboardingPage, val reason: ReplayRejection)

/** 重播被拒的原因；界面据此显示提示文案。 */
enum class ReplayRejection {
    /** 页面此刻没有值得讲的内容（日志页未开调试模式）。 */
    PAGE_DISABLED,

    /** 导航一直没走到目标页（页面被别的二级页盖着 / 页面根本不存在）。 */
    NAVIGATION_TIMEOUT,

    /** 开播瞬间一个锚点都没登记：遮罩会是空的，不如不播。 */
    NO_ANCHOR
}

/**
 * 引导宿主：一个进程内一份，挂在 MainActivity 顶层。
 *
 * 同时承担三件事：
 * - 持有 [GuideController]（当前高亮哪个锚点、第几步）
 * - 承接「重新查看引导」的重播请求（[requestGuide]）
 * - 全局开关 [enabled]：欢迎引导页显示期间关闭，避免引导叠引导
 */
class GuideHost {
    val controller = GuideController()

    /**
     * 宿主级协程域（与进程同寿）。
     *
     * 页面收尾**不能**用页面自己的 `rememberCoroutineScope()`：页面 dispose 时那个 scope
     * 先被取消，「延迟 50ms 再 finish」的协程根本跑不到，遮罩就滞留在新页面上
     * （从设置页点「首页」重播、切 tab 都能复现）。写引导标记的 onShown 同理——
     * 半路被取消会让用户下次又看一遍引导。
     */
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** 待消费的重播请求，由目标页面自行认领。 */
    var request: OnboardingPage? by mutableStateOf(null)
        private set

    /** 全局开关；欢迎引导页显示期间为 false。 */
    var enabled: Boolean by mutableStateOf(true)

    /**
     * 台前那一页（供开播资格判断）。
     *
     * 为什么开播资格要收口到宿主：pager 用 `beyondBoundsPageCount = 1` 预组合相邻页，
     * 那些离屏页的引导 effect 与台前页一模一样地活着、一样有 250ms 延迟——谁先跑到
     * 谁就 `start()`。真机两个报障是同一根因的两面：首次进入停在实时页，遮罩里播的
     * 却是合成页第 1 步；而抢播的那一轮已经「开播即落盘」，用户真划过去时反而不弹了
     * （「我明明第一次使用，划到对应页面怎么不弹出新手引导」）。
     *
     * 收在这里之后**只有落位页能开播**，五个页面接入点不必各自判断台前。
     *
     * 两个来源分开存、读的时候合并（而不是让两个写入方抢同一个字段）：pager 落位与
     * 二级页开关是两个互不相干的状态机，各自结束都会写一次，单字段会被后写的盖掉——
     * 与 [busySources] 用集合而非单布尔是同一个理由。二级页优先：它盖在主界面上面。
     */
    var pagerPage: OnboardingPage? by mutableStateOf(null)
        private set

    /** 栈顶二级页**自己**对应的引导页；没有引导的二级页（如风格控制）为 null。 */
    var secondaryPage: OnboardingPage? by mutableStateOf(null)
        private set

    /** 栈顶是否有二级页盖住主界面（不论它自己有没有引导）。 */
    var secondaryCovers: Boolean by mutableStateOf(false)
        private set

    /**
     * 台前落位页：二级页盖住主界面时以它为准（没引导就是 null = 谁都别播），
     * 否则取 pager 落位页。null 一律表示「此刻没有可开播的页」。
     */
    val settledPage: OnboardingPage? get() = if (secondaryCovers) secondaryPage else pagerPage

    /** 由持有导航状态的一方写入（MainActivity：pager 落位页 / 栈顶二级页）。 */
    fun markPagerPage(page: OnboardingPage?) { pagerPage = page }

    fun markSecondaryPage(page: OnboardingPage?, covers: Boolean) {
        secondaryPage = page
        secondaryCovers = covers
    }

    /**
     * 正在跑位移动画的来源（二级页转场、tab 翻页……）。空 = 场景已停稳。
     *
     * 用「来源集合」而不是单个布尔：转场与翻页是两个互不相干的状态机，
     * 各自结束时都会写一次；单布尔会被后结束的那个抢先置回 false，
     * 于是引导在另一个动画还在跑的时候就开播了。
     */
    private val busySources = mutableStateMapOf<String, Boolean>()

    /**
     * 场景是否已经停稳：没有任何位移动画在跑。
     *
     * 为什么引导需要它：开播用固定延迟（自动 250ms / 重播 150ms），这个时长跟
     * 转场毫无关系。从设置页点「重播 → 预制书」时，pager 翻到第 3 页要 220ms、
     * 设置页滑出要 280ms，两者都还在动的时候引导就已经开播了——那一刻登记到的
     * 锚点坐标带着半路位移，而 `graphicsLayer` 平移**不会**触发 `onGloballyPositioned`，
     * 错坐标永久留在缓存里：遮罩停在终点、孔和气泡停在半路，完全对不上
     * （用户报障「页面还没划过去就开始播放引导，都没框对位置」）。
     */
    val sceneSettled: Boolean get() = busySources.none { it.value }

    /** 由持有动画的一方写入（MainActivity 的转场与 pager 各占一个 key）。 */
    fun setBusy(source: String, busy: Boolean) { busySources[source] = busy }

    fun requestGuide(page: OnboardingPage) { request = page }

    fun consume(page: OnboardingPage) { if (request == page) request = null }

    /**
     * 最近一次重播被拒的记录。界面据此给用户一句明确的话，而不是「点了没反应」。
     *
     * 用一次性事件而不是「上次失败」的常驻状态：提示弹过一次就该清掉，
     * 否则用户再进设置页会被一句早已过时的提示再打扰一遍。
     */
    var replayNotice: ReplayNotice? by mutableStateOf(null)
        private set

    /** 页面判定「这一轮重播讲不了」时调用：记下原因，由界面层取走并提示。 */
    internal fun rejectReplay(page: OnboardingPage, reason: ReplayRejection) {
        replayNotice = ReplayNotice(page, reason)
    }

    /** 提示已展示，清掉。 */
    fun clearReplayNotice() { replayNotice = null }

    /**
     * 此刻该怎么处理 [page] 的重播请求。
     *
     * 为什么要有这个裁决：重播原来是「delay(150) → awaitSceneSettled() →
     * awaitSettledPage(3s) → **无条件** consume」。四种失败长得一模一样——
     * 页面此刻不可讲（日志页没开调试模式）、落位页迟迟不来（关设置页 280ms +
     * 翻页 220ms，慢机更久）、等超时、开播瞬间一个锚点都没登记——全都是
     * 「请求被吃掉、遮罩不出现、用户不知道发生了什么」，也就是用户反复报的
     * 「回播时因为不在对应页面或状态，无法正确按照预期播放引导」。
     *
     * 现在每一帧重新裁决一次，四种失败各有明确结论：[Wait] 继续等、
     * [ReplayVerdict.Expired] 过期、[ReplayVerdict.Unavailable] 明确拒绝并提示。
     *
     * @param waitedMs 这一轮已经等了多少毫秒（调用方按帧累计）
     */
    internal fun replayVerdict(
        page: OnboardingPage,
        pageEnabled: Boolean,
        waitedMs: Long
    ): ReplayVerdict {
        // 不是发给本页的：一个字都别动（用户在设置页连点两个页面时，第二个才是自己的）
        if (request != page) return ReplayVerdict.NotMine
        // 挂着的请求必须有寿命：否则用户几分钟后无意间划到该页，会突然被播一遍
        if (waitedMs >= REPLAY_WAIT_MS) return ReplayVerdict.Expired
        // 欢迎引导页盖着时既不播也不报错，安静地等它走完
        if (!enabled) return ReplayVerdict.Wait
        // 页面此刻没有值得讲的东西（日志页未开调试模式）：这不是「等一会儿就好」，
        // 等到天荒地老也不会变，必须立刻明确告诉用户，不能静默吞掉
        if (!pageEnabled) return ReplayVerdict.Unavailable(ReplayRejection.PAGE_DISABLED)
        // 转场/翻页还在动：开播会登记到半路坐标（见 sceneSettled 的注释）
        if (!sceneSettled) return ReplayVerdict.Wait
        if (settledPage != page) return ReplayVerdict.Wait
        return ReplayVerdict.Claim
    }

    /**
     * 重播开播前，先把正在进行的那一轮收掉（不管它属于哪一页）。
     *
     * 用户点重播是一次明确指令，必须赢过任何「还没来得及收尾」的旧一轮：
     * - 从设置页点「首页」chip 时，设置页那轮引导可能还在（划走收尾是异步的），
     *   controller.start 会把它覆盖掉，但覆盖前那一刻 GuidePageSession.beginStart
     *   会因为「已经有别的页面在播」直接返回 false，于是请求被消费、什么都不播。
     * - 同一页的引导正在播时再点一次重播，也应该从头再讲一遍，而不是被
     *   beginStart 一直挡着直到 8s 后报一个「导航超时」的错原因。
     *
     * 先 finish 让 controller.page 归空，本页随即稳稳拿到开播权。
     */
    internal fun preemptForReplay() {
        if (controller.isActive || controller.page != null) controller.finish()
    }

    /**
     * 只有终局才消费请求：[ReplayVerdict.Wait] / [ReplayVerdict.NotMine] 必须留着，
     * 否则又回到「请求被静默吃掉」的老路。
     */
    internal fun consumeIfSettled(page: OnboardingPage, verdict: ReplayVerdict) {
        when (verdict) {
            ReplayVerdict.Claim, ReplayVerdict.Expired, is ReplayVerdict.Unavailable -> consume(page)
            ReplayVerdict.Wait, ReplayVerdict.NotMine -> Unit
        }
    }

    /**
     * 挂起到场景停稳为止（最多等 [maxFrames] 帧，约 2s）。
     *
     * 上限是必须的：动画若因为异常一直没停（比如某个 Animatable 卡在中途），
     * 无上限的等待会让引导永远不开播，比位置略偏更糟。
     */
    internal suspend fun awaitSceneSettled(maxFrames: Int = 120) {
        var frames = 0
        while (!sceneSettled && frames < maxFrames) {
            withFrameNanos { }
            frames++
        }
    }
}

internal val LocalGuideHost = compositionLocalOf<GuideHost?> { null }
