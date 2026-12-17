package com.mimotts.ui.onboarding

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.unit.IntRect
import com.mimotts.core.OnboardingPage

/**
 * 引导控制器：管理步骤推进与锚点坐标。
 *
 * 锚点坐标以窗口坐标（[LayoutCoordinates.boundsInWindow]）保存，遮罩绘制时再换算到本地坐标，
 * 因此 [GuideOverlay] 放在页面层级的哪一层都不会错位。
 */
class GuideController internal constructor() {

    /** 当前高亮的锚点 key；null 表示未启动或已结束。 */
    var activeKey: String? by mutableStateOf(null)
        private set

    /** 当前第几步（从 1 开始），未启动时为 0。 */
    var stepIndex: Int by mutableStateOf(0)
        private set

    /** 本轮总步数，未启动时为 0。 */
    var stepTotal: Int by mutableStateOf(0)
        private set

    /** 当前轮次所属的页面，页面销毁时用于判断要不要收尾。 */
    var page: OnboardingPage? by mutableStateOf(null)
        private set

    /** 锚点抖动（滚动、软键盘）时自增，驱动遮罩重算。 */
    var measureVersion by mutableStateOf(0)
        private set

    /**
     * 演示轮次 id：换步骤时自增。
     *
     * 演示动作用 `remember(runId)` 持有，id 一变就重新演一遍——比在动作内部
     * 判断「是不是同一步」可靠，也不会出现上一段动作的尾巴追上来。
     */
    var demoRunId by mutableStateOf(0)
        private set

    val isActive: Boolean get() = activeKey != null || stepIndex > 0

    /**
     * 遮罩 + 气泡的渲染门槛。
     *
     * 必须看「本轮是否还在进行」（[isActive]），**不能只看 activeKey**：
     * 整页说明步骤的 anchorKey 为 null，此时 activeKey 也是 null，但引导明明在进行。
     * 用 activeKey 当门槛会连气泡一起吞掉——每页第一步（整页说明）
     * 什么都看不到，用户侧的表现就是「点了重播只有页面跳转」。
     */
    internal val shouldRender: Boolean get() = isActive

    private var steps: List<GuideStep> = emptyList()
    private var index = -1
    private val anchors = mutableMapOf<String, IntRect>()

    /**
     * 锚点控件的坐标源，用来在页面位移之后重算孔位。
     *
     * 为什么必须有它：[LayoutCoordinates.boundsInWindow] 会把祖先 graphicsLayer 的平移
     * 算进去，但**图层平移不会触发 onGloballyPositioned**——转场动画期间登记一次，
     * 之后页面滑到位了也不会再报一次，错坐标就永久留在 [anchors] 里。
     * 真机表现：页面还在滑进来，引导已经开播，孔和气泡停在滑动途中的位置，
     * 而遮罩停在了终点，两者完全对不上（用户报障「页面还没划过去就开始播放引导」）。
     */
    private val anchorSources = mutableMapOf<String, LayoutCoordinates>()

    /**
     * 启动一轮引导。
     *
     * 锚点尚未登记（例如 release 包隐藏的卡片、还在列表下方的控件）的步骤会被自动跳过；
     * 全部不可用时直接结束，不会留下一个空遮罩。
     *
     * **开播即回调 [onLaunched]**：只要这一轮真的展示出来（停在了某一步上），
     * 就立刻通知调用方记「已引导」——不等走完。曾经「走完 / 跳过才落盘」，而引导
     * 中途被欢迎页盖住、按返回键退出、切页竞态收尾时，回调永远轮不到执行，
     * 标记不落盘的代价是下次进页从头重播整套引导（用户实测报障：
     * 「每次进入那个页面都会卡片上左右滑」）。中途关闭不撤销、走完不追加——
     * 落盘只有开播这一次，想重看走设置页的重看入口。
     */
    fun start(
        page: OnboardingPage,
        steps: List<GuideStep>,
        onLaunched: (() -> Unit)? = null
    ) {
        finish()
        this.page = page
        this.steps = steps
        stepTotal = steps.size
        index = -1
        // 开播用「同步跳过」而不是 next()：此刻页面已经布局过一轮，锚点要么在、
        // 要么这一轮确实没有（release 隐藏的卡片）。挂起等待会让引导停在空白遮罩上。
        // 挂起语义只服务「运行中打开二级页」那种锚点稍后才出现的情形。
        advanceSkippingUnregistered()
        if (isActive) onLaunched?.invoke()
    }

    /**
     * 因锚点尚未登记而**待定**的步骤下标；-1 = 没有待定步骤。
     *
     * 与「锚点永远不存在的步骤」（release 隐藏的卡片）区别在时间：刚打开的二级页
     * 要过一两帧才完成布局并登记锚点，此时若照旧立刻跳过，那一整页的步骤会被全部吞掉
     * （用户侧表现就是「点进书里什么都没讲，直接跳到最后一步」）。
     * 待定期间由 [PageGuideEffect] 起一个超时兜底，超时仍没有锚点才真的跳过。
     */
    var pendingIndex: Int by mutableStateOf(-1)
        private set

    /** 待定步骤的锚点 key（null = 没有待定）。 */
    val pendingAnchorKey: String? get() = steps.getOrNull(pendingIndex)?.anchorKey

    /**
     * 推进到下一步；已是最后一步则结束。
     *
     * 锚点尚未登记时**挂起等待**（见 [pendingIndex]）：刚打开的二级页要过一两帧才布局完，
     * 当场跳过会把那一整页的步骤全吞掉。等待期间由 [PageGuideEffect] 起超时兜底。
     */
    fun next() {
        while (index + 1 < steps.size) {
            index++
            val key = steps[index].anchorKey
            if (key == null || anchors.containsKey(key)) {
                showCurrent()
                return
            }
            pendingIndex = index
            return
        }
        finish()
    }

    /** 同步跳过未登记锚点的推进（[start] 与超时兜底用）：不等、直接找到下一个可用步骤。 */
    private fun advanceSkippingUnregistered() {
        pendingIndex = -1
        while (index + 1 < steps.size) {
            index++
            val key = steps[index].anchorKey
            if (key == null || anchors.containsKey(key)) {
                showCurrent()
                return
            }
        }
        finish()
    }

    /**
     * 待定步骤的锚点已登记 → 真正显示它。
     *
     * 由 [registerAnchor] 在坐标到位时直接调用，所以二级页一完成布局就会自动接上。
     */
    internal fun resolvePending() {
        if (pendingIndex < 0) return
        if (anchors.containsKey(pendingAnchorKey)) {
            index = pendingIndex
            pendingIndex = -1
            showCurrent()
        }
    }

    /** 超时兜底：锚点确实不存在（如 release 隐藏的卡片）→ 按老规矩跳过。 */
    internal fun skipPending() {
        if (pendingIndex < 0) return
        index = pendingIndex
        advanceSkippingUnregistered()
    }

    /**
     * 退回上一步；已在第一步则不动（不结束引导——回退不是退出）。
     *
     * 同样跳过锚点不可用的步骤，否则会退到一块没有孔、没有文案的遮罩上。
     */
    fun previous() {
        while (index > 0) {
            index--
            val key = steps[index].anchorKey
            if (key == null || anchors.containsKey(key)) {
                showCurrent()
                return
            }
        }
    }

    private fun showCurrent() {
        val key = steps[index].anchorKey
        activeKey = key
        stepIndex = index + 1
        measureVersion++
        // 换步骤就换一段新演示：页面侧的演示回调以 runId 为 key，id 不变的话
        // 「重播同一步」不会重新动，用户点了下一步却什么都没变
        demoRunId++
    }

    /**
     * 结束本轮引导。落盘发生在 [start] 开播时，这里只负责清干净状态。
     *
     * 不再区分「重启前清场」与「用户主动关闭」：曾经「走完才落盘」依赖这里的回调，
     * 那条链路在任何中断下都会漏标记，已废弃。
     */
    fun finish() {
        activeKey = null
        pendingIndex = -1
        index = steps.size
        stepIndex = 0
        stepTotal = 0
        page = null
        steps = emptyList()
    }

    internal fun currentStep(): GuideStep? = steps.getOrNull(index)

    internal fun anchorRect(key: String): IntRect? = anchors[key]

    /**
     * 登记锚点窗口坐标。引导未启动时也照常登记，这样 [start] 能立刻判断哪些步骤可用，
     * 不必先空跑一帧测量。
     */
    internal fun registerAnchor(key: String, rect: IntRect?) {
        if (rect == null) anchors.remove(key) else anchors[key] = rect
        if (activeKey == key) measureVersion++
        // 待定步骤的锚点刚登记上来（刚打开的二级页）→ 立刻接上，不必等超时兜底
        if (rect != null && key == pendingAnchorKey) resolvePending()
    }

    /**
     * 登记锚点控件，并**记住它的坐标源**（[Modifier.guideAnchor] 用）。
     *
     * 与 [registerAnchor] 的区别：这里留着 [LayoutCoordinates]，页面被图层平移过之后
     * 还能用 [refreshAnchors] 重算。只存坐标不够——见 [anchorSources] 的注释。
     */
    internal fun attachAnchor(key: String, coords: LayoutCoordinates?) {
        if (coords == null) {
            anchorSources.remove(key)
            registerAnchor(key, null)
            return
        }
        anchorSources[key] = coords
        registerAnchor(key, coords.windowRect())
    }

    /**
     * 用记下的坐标源重算全部锚点（转场 / 翻页动画每帧调用）。
     *
     * 为什么必须重算：转场是靠 `graphicsLayer.translationX` 做的，图层平移**不会**触发
     * `onGloballyPositioned`，而 `boundsInWindow()` 又把图层平移算了进去——于是转场开始
     * 那一刻登记到的坐标带着偏移，页面滑到位后再没人纠正，孔与气泡就永久停在半路上。
     * 每帧重算一次，孔跟着页面一起滑；动画停下的那一帧算出的就是最终坐标。
     *
     * 只有当前高亮锚点真的动了才自增 [measureVersion]，避免无谓重组。
     */
    internal fun refreshAnchors() {
        var activeMoved = false
        anchorSources.forEach { (key, coords) ->
            val rect = coords.windowRect() ?: return@forEach
            if (anchors[key] == rect) return@forEach
            anchors[key] = rect
            if (key == activeKey) activeMoved = true
        }
        if (activeMoved) measureVersion++
    }
}

/** 取控件在窗口坐标系中的矩形（含祖先图层的平移与缩放）。 */
internal fun LayoutCoordinates.windowRect(): IntRect? {
    if (!isAttached) return null
    val b = boundsInWindow()
    return IntRect(
        left = b.left.toInt(),
        top = b.top.toInt(),
        right = b.right.toInt(),
        bottom = b.bottom.toInt()
    )
}
