package com.mimotts.ui.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.mimotts.text.OnboardingText
import kotlin.math.roundToInt

/**
 * 引导遮罩容器：包住页面内容，引导启动时绘制挖孔遮罩 + 说明气泡。
 *
 * 必须铺满可用区域（默认 [Modifier.fillMaxSize]），且应挂在尽可能靠外的层级（MainActivity），
 * 这样遮罩才能盖住底栏。
 */
@Composable
fun GuideOverlay(
    host: GuideHost,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val controller = host.controller
    Box(modifier = modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalGuideHost provides host) {
            content()
        }

        // 引导进行中按返回键 = 关闭引导，而不是退出应用。
        // 主界面没有其它 BackHandler，不拦的话系统返回会直接 finish Activity——
        // 进程连同「延迟收尾」协程一起死掉，用户看到的就是「没播完直接整个关掉」。
        // 关引导是明确意图：遮罩和气泡消失，页面留在原地。
        BackHandler(enabled = controller.shouldRender) {
            controller.finish()
        }

        val key = controller.activeKey
        // 渲染门槛：整页说明步骤没有锚点（activeKey 为 null），所以必须看整轮是否
        // 还在进行（controller.shouldRender），不能看 activeKey——
        // 否则每页第一步的整页说明连气泡都不渲染，自动推进也跟着停，
        // 表现为「点了重播只有页面跳转、看不到任何引导」。
        val active = controller.shouldRender
        val maskAlpha by animateFloatAsState(
            targetValue = if (active) 1f else 0f,
            animationSpec = tween(durationMillis = 180),
            label = "guideMaskAlpha"
        )
        // 遮罩自身在窗口中的位置：把锚点的窗口坐标换算成遮罩本地坐标
        var ownPosition by remember { mutableStateOf(IntOffset.Zero) }

        // 页面在动的时候每帧重算锚点：位移动画走的是祖先图层的 graphicsLayer，
        // 平移不会触发 onGloballyPositioned，只靠登记那一刻的坐标会永久停在半路
        // （用户报障「页面还没划过去就开始播放引导，都没框对位置」）。
        // 用 snapshotFlow 盯「场景是否在动」，停稳期间一帧都不空转。
        LaunchedEffect(active, controller.page) {
            if (!active) return@LaunchedEffect
            snapshotFlow { host.sceneSettled }.collect { settled ->
                if (settled) return@collect
                // 动起来了：跟着动画每帧重算，孔贴着控件一起滑
                while (!host.sceneSettled) {
                    withFrameNanos { }
                    controller.refreshAnchors()
                }
                // 落定那一帧的坐标才是最终位置，收尾再对齐一次
                controller.refreshAnchors()
            }
        }

        if (maskAlpha > 0.01f && active) {
            // 读取 measureVersion 参与计算，锚点位移时重算挖孔
            val version = controller.measureVersion
            val step = remember(controller.page, controller.stepIndex, version) {
                controller.currentStep()
            }
            // 整页说明（key 为 null）没有锚点矩形，挖孔为空、气泡居中
            val windowRect = remember(controller.page, controller.stepIndex, version) {
                key?.let { controller.anchorRect(it) }
            }
            if (step != null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .onGloballyPositioned { ownPosition = it.positionInWindow().toIntOffset() }
                ) {
                    GuideMask(
                        rect = windowRect?.let { it.translate(-ownPosition) },
                        step = step,
                        alpha = maskAlpha,
                        onOutsideTap = { controller.next() }
                    )
                }
                // 演示由真实控件自己完成（页面执行），高亮只是指「说的是这里」
                GuideBubble(
                    controller = controller,
                    rect = windowRect,
                    step = step,
                    stepIndex = controller.stepIndex,
                    stepTotal = controller.stepTotal
                )
            }
        }
    }
}

/**
 * 把控件登记为引导锚点。必须在 [GuideOverlay] 子树内使用；不在子树内时退化为无操作，
 * 不影响正常布局。
 *
 * @param key 锚点 key，与 [GuideStep.anchorKey] 对应。
 *   高亮到它时会自动触发 bringIntoView，长列表页（如设置页）的锚点也能滚进视野。
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun Modifier.guideAnchor(key: String): Modifier = composed {
    val controller = LocalGuideHost.current?.controller ?: return@composed Modifier
    val bringRequester = remember { BringIntoViewRequester() }

    // 高亮到本锚点时把它滚进视野：长列表页（如设置页）的锚点可能落在屏幕外。
    // 用 BringIntoViewRequester 而非手工算偏移——滚动容器自己知道该怎么滚，
    // 软键盘、Lazy 列表的懒加载都交给框架处理
    LaunchedEffect(controller.activeKey) {
        if (controller.activeKey != key) return@LaunchedEffect
        bringRequester.bringIntoView()
    }

    // 离开组合时注销：留着已 dispose 的坐标源，转场期间的重算会一直拿不到新位置，
    // 孔就停在这块控件上一次出现的地方
    DisposableEffect(controller, key) {
        onDispose { controller.attachAnchor(key, null) }
    }

    Modifier
        .bringIntoViewRequester(bringRequester)
        .onGloballyPositioned { coords ->
            controller.attachAnchor(key, coords)
        }
}

/**
 * 全屏遮罩：even-odd 路径挖孔；点孔外任意处推进到下一步。
 *
 * 刻意**不画选框、不做呼吸 / 扩张动画**——演示由真实控件自己完成，
 * 再在控件外面套一层会动的边框，等于把注意力从「控件在动」抢到「框在动」，
 * 也和页面本身的视觉语言打架。只留两件事：
 * 1. **变暗**：把没被讲到的区域压下去，当前控件自然浮出来；
 * 2. **孔位平滑移动**：换步骤时孔滑过去而不是瞬移，眼睛才跟得上讲到哪了。
 *
 * 整页说明步骤（anchorKey 为 null）没有孔可挖，此时只压暗、气泡居中——
 * 「讲整页」和「讲某个控件」是两种不同的注意力引导，别给说明步骤硬挖一个孔。
 *
 * 翻页节奏：点孔外 = 下一步（和「下一步」按钮同一个动作）。
 * 这一步**不自动**发生——旧实现会按字数估算停留后自己翻页，
 * 结果是用户永远在读半句话。
 */
@Composable
private fun GuideMask(
    rect: IntRect?,
    step: GuideStep,
    alpha: Float,
    onOutsideTap: () -> Unit
) {
    val density = LocalDensity.current
    val cornerPx = with(density) { step.holeCorner.toPx() }
    val paddingPx = with(density) { step.holePadding.toPx() }
    val scrim = MaterialTheme.colorScheme.scrim

    val target = rect?.let {
        Rect(
            left = it.left - paddingPx,
            top = it.top - paddingPx,
            right = it.right + paddingPx,
            bottom = it.bottom + paddingPx
        )
    }

    // 孔位平滑移动：同一屏内的换步让它滑过去，眼睛才跟得上讲到哪了。
    // **但跨层级换步不能滑**：从书架跳到二级页的章节列表时，旧孔在新页面上没有任何
    // 对应物，滑过去只会拖出一条扫过半屏的暗带（真机反馈「高亮多标了一部分」）。
    // 判据：新旧孔不相交，或面积差超过 4 倍 → 视为「跳转」，当场归位。
    val lastRect = remember { arrayOfNulls<Rect>(1) }
    val previous = lastRect[0]
    val isJump = previous != null && target != null && run {
        val prevArea = previous.width * previous.height
        val nextArea = target.width * target.height
        val farApart = !previous.overlaps(target)
        val bigAreaChange = prevArea > 0f && nextArea > 0f &&
            (nextArea / prevArea > 4f || prevArea / nextArea > 4f)
        farApart || bigAreaChange
    }
    if (target != null) lastRect[0] = target

    val anim = animateRectAsState(targetValue = target, snap = isJump)
    val (holeLeft, holeTop, holeRight, holeBottom) = anim
    val animatedRect: Rect? = if (rect == null) null else Rect(holeLeft, holeTop, holeRight, holeBottom)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = alpha }
            .pointerInput(rect, onOutsideTap) {
                detectTapGestures { offset ->
                    if (rect?.containsOffset(offset.x, offset.y) != true) onOutsideTap()
                }
            }
            .drawWithCache {
                val hole = animatedRect
                val path = Path().apply {
                    fillType = PathFillType.EvenOdd
                    addRect(Rect(0f, 0f, size.width, size.height))
                    if (hole != null) {
                        addRoundRect(
                            RoundRect(
                                hole,
                                CornerRadius(cornerPx, cornerPx)
                            )
                        )
                    }
                }
                onDrawBehind {
                    drawPath(path, scrim.copy(alpha = 0.72f))
                }
            }
    )
}

/** 气泡与高亮孔之间的间距：够近才看得出「说的是它」，够远才不显得挤。 */
private val BUBBLE_HOLE_GAP = 12.dp

/** 气泡与屏幕边缘的最小留白（居中时同样生效）。 */
private val BUBBLE_SCREEN_MARGIN = 16.dp

/**
 * 演示面板：说明文案 + 导航栏，优先贴在孔的下方，下方装不下翻到上方。
 * 用 Popup 而非 Box 偏移，避免被页面内的裁剪 / 圆角容器裁掉。
 *
 * 布局两段：
 * 1. 顶部：标题 + 正文（当前这一步讲什么；整页说明的正文可能到七八十字，
 *    所以面板按内容高度走，不锁死高度）；
 * 2. 底部：导航栏（分段点、上一步、下一步、跳过）。
 *
 * 视觉刻意压小：一屏可能连播十几步，面板只承担「当前这一步」，
 * 标题大、不放关闭按钮（「跳过」收尾已够）。正文支持 `**词**` 轻标记
 * （每步 1~2 个，见 [renderGuideBody]），14sp / 行高 22sp 比普通辅助文字大一档——
 * 读引导的人往往同时要看孔里的控件。
 * 内边距与投影都往「松」里调：18dp 圆角、18/16dp 内边距、6dp 投影，
 * 让面板像一张浮起的纸，而不是一块贴死的色块。
 */
@Composable
private fun GuideBubble(
    controller: GuideController,
    rect: IntRect?,
    step: GuideStep,
    stepIndex: Int,
    stepTotal: Int
) {
    val density = LocalDensity.current
    val bubbleGapPx = with(density) { BUBBLE_HOLE_GAP.roundToPx() }
    val screenMarginPx = with(density) { BUBBLE_SCREEN_MARGIN.roundToPx() }
    val positionProvider = remember(rect, bubbleGapPx, screenMarginPx) {
        GuideBubblePositionProvider(
            rect = rect,
            gapPx = bubbleGapPx,
            marginPx = screenMarginPx
        )
    }

    // 固定气泡宽度：正文长短不一，Popup 按内容自适应会让面板在步骤间忽宽忽窄，
    // 加上位置对齐孔中心，看起来就是整个气泡在「抖」。定宽后只有位置在动。
    // 320dp 是单手握持下的安全上限——再宽会顶到屏幕窄边（横竖屏都是）。
    // 整页说明没有「别盖住孔」的顾虑，336dp 稍宽一点让长文更舒展。
    val bubbleWidth = if (step.anchorKey == null) 336.dp else 320.dp

    // 换步骤时面板轻微上浮淡入：位置上已经有 Popup 的移动，再加一点纵向位移
    // 让「内容换了」被眼睛接住；否则文字突然变成另一句会很突兀。
    // 入场用无回弹的慢弹簧：引导面板是「请你看这里」，弹一下反而抢注意力。
    // anchorKey 为 null（整页说明步骤）时用空串兜底，remember 才不会崩
    val bubbleKey = step.anchorKey ?: ""
    var appeared by remember(bubbleKey) { mutableFloatStateOf(0f) }
    val enterY by animateFloatAsState(
        targetValue = appeared,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "guideBubbleEnterY"
    )
    LaunchedEffect(bubbleKey) { appeared = 1f }

    Popup(
        popupPositionProvider = positionProvider,
        properties = PopupProperties(focusable = false, dismissOnBackPress = false)
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 6.dp,
            modifier = Modifier
                .width(bubbleWidth)
                .graphicsLayer {
                    translationY = (1f - enterY) * 24.dp.toPx()
                    alpha = enterY
                }
        ) {
            Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
                Text(
                    text = step.title,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = renderGuideBody(
                        body = step.body,
                        highlight = MaterialTheme.colorScheme.primary
                    ),
                    fontSize = 14.sp,
                    lineHeight = 22.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(16.dp))
                GuideNavBar(
                    controller = controller,
                    stepIndex = stepIndex,
                    stepTotal = stepTotal
                )
            }
        }
    }
}

/**
 * 渲染正文的 `**关键词**` 轻标记：标记段加粗 + [highlight] 色。
 *
 * 文案侧（GuideSteps.kt）每步至多标 1~2 个词——高亮满屏等于没有高亮。
 * 解析故意不处理嵌套/转义：引导文案是本仓库自己写的，`**` 只成对出现；
 * 未配对的 `**` 原样显示，不吞字。颜色由调用方传入而非内部读 MaterialTheme，
 * 保持纯函数可单测。
 */
internal fun renderGuideBody(body: String, highlight: Color): AnnotatedString {
    if (!body.contains("**")) return AnnotatedString(body)
    return buildAnnotatedString {
        var index = 0
        while (index < body.length) {
            val start = body.indexOf("**", index)
            if (start < 0) {
                append(body.substring(index))
                break
            }
            val end = body.indexOf("**", start + 2)
            if (end < 0) {
                // 未配对：当普通文本，不吞标记
                append(body.substring(index))
                break
            }
            append(body.substring(index, start))
            withStyle(
                SpanStyle(
                    fontWeight = FontWeight.SemiBold,
                    color = highlight
                )
            ) { append(body.substring(start + 2, end)) }
            index = end + 2
        }
    }
}

/**
 * 说明面板底栏：文案 + 导航栏（上一步 / 下一步 / 跳过）。
 *
 * 底栏只留「上一步 / 下一步 / 跳过」三件事与步骤计数：
 * 引导的节奏本来就该由用户决定——自动播放曾把每一步都变成「刚看清就被推走」，
 * 播放 / 暂停、重播也全都是在给一个不存在的问题（进度条）做 UI。
 */
@Composable
private fun GuideNavBar(
    controller: GuideController,
    stepIndex: Int,
    stepTotal: Int
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        // 分段点：走完的是 primary，当前的是放大版实心 primary，没到的是 outline。
        // 当前点放大 + 颜色都走动画——硬跳变会让连续点「下一步」时底部一闪一闪
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            repeat(stepTotal) { i ->
                val isCurrent = i == stepIndex - 1
                val isPassed = i < stepIndex - 1
                val dotSize by animateDpAsState(
                    targetValue = if (isCurrent) 8.dp else 6.dp,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    ),
                    label = "guideDotSize$i"
                )
                val dotColor by animateColorAsState(
                    targetValue = when {
                        isCurrent -> scheme.primary
                        isPassed -> scheme.primary.copy(alpha = 0.55f)
                        else -> scheme.outlineVariant
                    },
                    label = "guideDotColor$i"
                )
                Box(
                    modifier = Modifier
                        .padding(end = 6.dp)
                        .size(dotSize)
                        .clip(CircleShape)
                        .background(dotColor)
                )
            }
        }
        IconButton(
            onClick = { controller.previous() },
            enabled = stepIndex > 1,
            modifier = Modifier.size(40.dp)
        ) {
            Icon(
                imageVector = Icons.Default.SkipPrevious,
                contentDescription = OnboardingText.back,
                tint = if (stepIndex > 1) scheme.onSurface else scheme.outlineVariant,
                modifier = Modifier.size(22.dp)
            )
        }
        IconButton(
            onClick = { controller.next() },
            modifier = Modifier.size(40.dp)
        ) {
            Icon(
                imageVector = Icons.Default.SkipNext,
                contentDescription = OnboardingText.next,
                tint = scheme.primary,
                modifier = Modifier.size(22.dp)
            )
        }
        Text(
            text = if (stepTotal > 1) "$stepIndex / $stepTotal" else "",
            fontSize = 12.sp,
            color = scheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp)
        )
        TextButton(
            onClick = { controller.finish() },
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
            modifier = Modifier.height(32.dp)
        ) {
            Text(OnboardingText.guideSkip, fontSize = 13.sp, color = scheme.onSurfaceVariant)
        }
    }
}

/**
 * 气泡定位：贴在孔的下方；下方装不下则翻到孔的上方。
 *
 * [gapPx] / [marginPx] 由调用方按密度换算后传入：这两个数直接决定「气泡离高亮孔多远」
 * 与「贴屏幕边多远」，写成固定像素在 3 倍屏上会缩成 4dp，气泡几乎贴着孔、边缘顶到屏幕。
 */
private class GuideBubblePositionProvider(
    private val rect: IntRect?,
    private val gapPx: Int,
    private val marginPx: Int
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize
    ): IntOffset {
        val margin = marginPx
        if (rect == null) {
            return IntOffset(
                x = ((windowSize.width - popupContentSize.width) / 2).coerceAtLeast(margin),
                y = ((windowSize.height - popupContentSize.height) / 2).coerceAtLeast(margin)
            )
        }
        val maxX = (windowSize.width - popupContentSize.width - margin).coerceAtLeast(margin)
        val x = ((rect.left + rect.right - popupContentSize.width) / 2).coerceIn(margin, maxX)

        // 1) 优先贴孔下方（孔外），最符合「说的是下面这块」的直觉
        val below = rect.bottom + gapPx
        if (below + popupContentSize.height <= windowSize.height - margin) {
            return IntOffset(x, below)
        }
        // 2) 下方装不下 → 贴孔上方（孔外）
        val above = rect.top - gapPx - popupContentSize.height
        if (above >= margin) {
            return IntOffset(x, above)
        }
        // 3) 上下都装不下：孔比屏幕还高（如整块书架网格、整页列表）。
        //    此时若还硬塞到孔外，气泡只能压在页面顶部的内容上——真机反馈过
        //    「气泡挡住了上面的连接状态和标题」。改成**放进孔内**、贴孔底：
        //    被遮住的是孔内已经露出来的那部分内容，孔外的东西一个都不挡。
        if ((rect.bottom - rect.top) >= popupContentSize.height + gapPx * 2) {
            val insideY = (rect.bottom - gapPx - popupContentSize.height)
                .coerceIn(rect.top + gapPx, windowSize.height - margin - popupContentSize.height)
            return IntOffset(x, insideY)
        }
        // 4) 孔既装不下气泡、上下又都放不下（极端窄屏）：居中兜底，保证能读
        return IntOffset(
            x = x,
            y = ((windowSize.height - popupContentSize.height) / 2).coerceAtLeast(margin)
        )
    }
}


/** 浮点点位是否落在矩形内（IntRect 只提供 IntOffset 版本，这里自行比较）。 */
private fun IntRect.containsOffset(x: Float, y: Float): Boolean =
    x >= left && x <= right && y >= top && y <= bottom

/** Offset（像素坐标）转 IntOffset。 */
private fun Offset.toIntOffset(): IntOffset = IntOffset(x.roundToInt(), y.roundToInt())

/**
 * [androidx.compose.ui.geometry.Rect] 的版本动画。
 *
 * Compose 只内置 Offset / Size / IntRect 等少数几个，Rect 没有；挖孔换步骤时要从
 * 旧位置滑到新位置，没有它就只能瞬移——那是「看起来没动」的元凶。
 *
 * 四条边各自持有动画值（而不是整体平移 + 缩放）：不同边长走同一条曲线，
 * 不会出现「宽度已经到位、高度还在追」的错位感。
 *
 * target 为 null（无锚点步骤）时返回 Rect.Zero，由调用方判断后不画孔。
 */
@Composable
private fun animateRectAsState(
    targetValue: Rect?,
    animationSpec: AnimationSpec<Float> = spring(stiffness = Spring.StiffnessMediumLow),
    /** true = 直接归位，不做过渡（跨层级换步时用，避免拖出一条扫过屏幕的暗带）。 */
    snap: Boolean = false
): Array<Float> {
    val initial = targetValue ?: Rect.Zero
    val spec = if (snap) snap() else animationSpec
    val left by animateFloatAsState(initial.left, spec, label = "holeLeft")
    val top by animateFloatAsState(initial.top, spec, label = "holeTop")
    val right by animateFloatAsState(initial.right, spec, label = "holeRight")
    val bottom by animateFloatAsState(initial.bottom, spec, label = "holeBottom")
    return arrayOf(left, top, right, bottom)
}
