package com.mimotts.ui.onboarding

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 引导演示：**让真实控件自己动**，不放任何 mock。
 *
 * 历史教训：曾经在气泡里自绘一套「长得像控件的控件」来演示操作，用户两句否掉了——
 * ① 画得再像也不是真的，和页面上的控件对不上；② 演示的是「手指按下去」，
 * 而用户想看的是「这个控件会变成什么样」。所以演示描述退化成一层薄薄的语义：
 * **这一步要真实控件做什么**，动作由页面自己执行，动画是控件自带的（Pager 的滑动、
 * Switch 的拨动、输入框的光标），不用我们再写。
 *
 * 两条纪律：
 * 1. **只演纯 UI 状态的动作**（切分类、滑卡片、滚列表、打字）。开关、按钮这类会
 *    落盘 / 发起请求 / 启停服务的控件一律不真动——引导是为了让人看懂，不是替他决定；
 * 2. **演示动过的状态必须能还原**：页面在第一次演示前快照，引导结束（走完、跳过、
 *    切页）时还原，见 [PageGuideEffect] 的 onDemonstrate / onRestore。
 */
sealed class GuideDemo {
    /** 本步不演示，只讲文案（按钮、开关、会改真实状态的控件都归这里）。 */
    data object None : GuideDemo()

    /**
     * 切到 [target] 指定的分类 / 模式（pill、chip 真的切过去）。
     *
     * [target] 用界面上的显示名（"克隆音色" / "文字设计"…），由页面自己映射成本页的枚举。
     * 各页面的分类本来就不是同一套类型，硬收进一个枚举只会把耦合搬个地方。
     */
    data class SelectTab(val target: String) : GuideDemo()

    /**
     * 首页音色卡的**左右滑**：中央卡向右让一下、回位，再向左让一下、回位。
     *
     * **一步只演一个动作**。这里曾经一步里连演「横滑一张 + 切到克隆分类」，
     * 用户的原话是「一个步骤展示的动作太多」；再往前还按「翻页阈值 × 2.2」
     * 去演，卡片直接飞出屏幕（「动作幅度太大了」）。现在只探一小段、不换页，
     * 切分类另有 [SelectTab] 的步骤。
     */
    data object SwipeHorizontal : GuideDemo()

    /**
     * 卡片上下滑：上滑露出「松手编辑」、下滑露出「松手删除」，各停一拍再收回。
     *
     * 这是界面本身没有任何提示的手势，只能靠引导讲。仅非内置克隆音色挂了这个手势，
     * 没有可滑的卡片时本步不演（文案照讲）。
     */
    data object SwipeVertical : GuideDemo()

    /** 轮播卡片滑到第 [index] 张（Pager 自带滑动动画）。 */
    data class ScrollCarousel(val index: Int) : GuideDemo()

    /** 列表向下滚 [rows] 行，展示「这里还能往下翻」。 */
    data class ScrollList(val rows: Int) : GuideDemo()

    /** 给输入框逐字打入 [text]，展示「这里填什么」。 */
    data class TypeText(val text: String) : GuideDemo()

    /**
     * 勾选前 [count] 章，展示「这些行是可以勾的」。
     *
     * 光靠文案说「点一行勾一章」，用户看到的是一排毫无变化的行——看不出可勾。
     * 演一遍勾选，序号徽标从空心描边变成主色实心，可勾性才有视觉证据。
     * 引导结束时由页面还原成用户原来的勾选。
     */
    data class SelectChapters(val count: Int) : GuideDemo()
}

/**
 * 让真实输入框「自己打字」：逐字写入 [text]，演示结束后由页面还原成用户原来的内容。
 *
 * 只在引导期间调用；每写完一个字停一小段，节奏接近真人输入，比一次性铺满更容易
 * 让人看懂「这里是填这个的」。
 */
suspend fun guideTypeInto(
    text: String,
    totalMs: Long = 1200L,
    onUpdate: (String) -> Unit
) {
    if (text.isEmpty()) return
    val perChar = (totalMs / text.length).coerceAtLeast(30L)
    onUpdate("")
    for (i in text.indices) {
        delay(perChar)
        onUpdate(text.take(i + 1))
    }
}

/**
 * 演示运行时：五个页面共用，负责「谁在动」之外的一切琐事。
 *
 * 页面只提供三件事——怎么拍快照 [snapshot]、怎么还原 [restore]、这一步怎么让控件动 [play]；
 * 剩下的**拍一次就够、切步要打断、结束要还原**都由这里统一管：
 *
 * - **快照只在第一次真正演示前拍一次**：连播多步时，第 2 步拍到的会是第 1 步演示后的状态，
 *   那样的「还原」等于把演示结果固化下来，正好违背「演示完自动还原」；
 * - **换步即打断**：上一步的打字 / 滚动还在跑就切下一步，必须取消，否则两个动作会打架
 *   （上一幕的输入框还在被逐字写入，下一幕已经滚走了）；
 * - **还原幂等**：没演示过（[dirty] 为 false）就什么都不做，避免无谓地把状态覆写一遍；
 * - **离开组合即取消**：页面被切走时协程没了，残留的 Job 会继续写已经不存在的状态。
 */
class GuideDemoRunner internal constructor(private val scope: CoroutineScope) {
    private var job: Job? = null

    /** 是否已经因为演示改过状态（决定还原时是否真的要写回）。 */
    private var dirty = false

    internal var onSnapshot: () -> Unit = {}
    internal var onRestore: () -> Unit = {}
    internal var onPlay: suspend (GuideDemo) -> Unit = {}

    /** 由 [PageGuideEffect] 的 onDemonstrate 调用：播放一步的演示。 */
    fun demonstrate(demo: GuideDemo) {
        job?.cancel()
        job = null
        if (demo is GuideDemo.None) return
        if (!dirty) {
            dirty = true
            onSnapshot()
        }
        job = scope.launch { onPlay(demo) }
    }

    /** 由 [PageGuideEffect] 的 onRestore 调用：把演示动过的状态还原回去。 */
    fun restore() {
        job?.cancel()
        job = null
        if (!dirty) return
        dirty = false
        onRestore()
    }

    /** 组合退出时调用：停掉在跑的演示（还原由 PageGuideEffect 的 onRestore 负责）。 */
    fun cancel() {
        job?.cancel()
        job = null
    }
}

/**
 * 记住一个跟组合同生命周期的 [GuideDemoRunner]，并把页面给的三个回调接到它身上。
 *
 * 回调都走 [rememberUpdatedState]，因此页面重组后捕获到的是**最新的状态读写**，
 * 不会拿着第一次组合时的旧值去还原。
 */
@Composable
fun rememberGuideDemoRunner(
    snapshot: () -> Unit = {},
    restore: () -> Unit = {},
    play: suspend (GuideDemo) -> Unit
): GuideDemoRunner {
    val scope = rememberCoroutineScope()
    val runner = remember(scope) { GuideDemoRunner(scope) }
    val currentSnapshot = rememberUpdatedState(snapshot)
    val currentRestore = rememberUpdatedState(restore)
    val currentPlay = rememberUpdatedState(play)
    SideEffect {
        runner.onSnapshot = currentSnapshot.value
        runner.onRestore = currentRestore.value
        runner.onPlay = { currentPlay.value(it) }
    }
    DisposableEffect(runner) {
        onDispose { runner.cancel() }
    }
    return runner
}
