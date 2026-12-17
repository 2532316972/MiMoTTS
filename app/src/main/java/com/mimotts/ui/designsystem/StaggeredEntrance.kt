package com.mimotts.ui.designsystem

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** 只让首屏能看到的条目参与交错入场，往下滚动出来的条目直接显示（避免滚动时反复「冒出来」）。 */
private const val MAX_STAGGERED_ITEMS = 12

/** 相邻条目的启动间隔：再大就拖沓，再小就看不出「依次」。 */
private const val STAGGER_STEP_MILLIS = 32L

private const val STAGGER_DURATION_MILLIS = 260

/**
 * 列表条目的交错入场：按 [index] 依次延迟，淡入 + 上移。
 *
 * 只在条目首次进入组合时播一次（页面在栈里常驻，切回不会重播）。
 * 条目自己包一层 `graphicsLayer`，动画只改图层属性，不触发父层重录。
 */
@Composable
fun StaggeredEntrance(
    index: Int,
    modifier: Modifier = Modifier,
    offsetY: Dp = 14.dp,
    content: @Composable () -> Unit
) {
    if (index >= MAX_STAGGERED_ITEMS) {
        Box(modifier) { content() }
        return
    }
    val progress = rememberStaggeredAppear(index)
    Box(
        modifier = modifier.graphicsLayer {
            alpha = progress.value
            translationY = (1f - progress.value) * offsetY.toPx()
        }
    ) {
        content()
    }
}

/**
 * 交错入场的进度（0f→1f）。给已经有 Modifier 的条目用：
 * `Modifier.graphicsLayer { alpha = appear.value }`，省掉一层包裹 Box。
 */
@Composable
fun rememberStaggeredAppear(index: Int): Animatable<Float, AnimationVector1D> {
    val skip = index >= MAX_STAGGERED_ITEMS
    // 初始值必须直接是终态或 0f：先渲染一帧 1f 再 snapTo(0f) 会闪一下
    val progress = remember { Animatable(if (skip) 1f else 0f) }
    if (skip) return progress
    LaunchedEffect(Unit) {
        delay(index * STAGGER_STEP_MILLIS)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(STAGGER_DURATION_MILLIS, easing = FastOutSlowInEasing)
        )
    }
    return progress
}
