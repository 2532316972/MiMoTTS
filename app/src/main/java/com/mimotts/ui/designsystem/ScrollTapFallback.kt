package com.mimotts.ui.designsystem

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput

/**
 * 主界面 pager 当前是否正在滚动/落位。
 *
 * 由 `MainActivity` 在 pager 外层 `CompositionLocalProvider` 提供，默认恒 `false`
 * （组件预览、非 tab 环境）。供 [tapWhileScrolling] 做落位期间的点击兜底。
 * 传 lambda 而不是 Boolean：在指针协程里按需读快照，不触发重组。
 */
val LocalPagerScrolling = staticCompositionLocalOf<() -> Boolean> { { false } }

/**
 * 翻页/落位动画进行中也能点到的兜底点击。
 *
 * 背景：Compose 的 `Scrollable` 在 `isScrollInProgress` 为真时以
 * `startDragImmediately = true` 启动拖拽，并在 `PointerEventPass.Initial`
 * 阶段就 consume 掉 DOWN（foundation 1.5.4 `Scrollable.kt:282`、
 * `Draggable.kt:471-476`）。子级 `clickable`/`IconButton` 在 Main 阶段
 * `awaitFirstDown(requireUnconsumed = true)` 等不到未消费的 DOWN，
 * 于是落位动画期间的按钮点击全部失效——真机表现为「滑动时点设置按钮，
 * 只是把翻页停住」（用户报过）。该行为是标准机制、没有开关。
 *
 * 兜底方式：只在 [LocalPagerScrolling] 为真时，以「不要求 DOWN 未被消费」
 * 的方式自行判定点击——手指抬起且位移不超过 touch slop 就触发一次。
 * 滚动停止后本 modifier 直接让事件穿过，点击仍由按钮自己的 clickable
 * 处理，不会重复触发；按下后移动超过 slop 视为滑动，立即放弃（交给 pager）。
 *
 * 用在 pager 页内的顶栏图标按钮上（如 `HomeScreen` 的设置/日志/公告）。
 */
@Composable
fun Modifier.tapWhileScrolling(onClick: () -> Unit): Modifier {
    val isScrolling = LocalPagerScrolling.current
    return this.pointerInput(onClick) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            // 没在滚动：点击交给按钮自己的 clickable，避免双重触发
            if (!isScrolling()) return@awaitEachGesture
            val touchSlop = viewConfiguration.touchSlop
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id }
                    ?: return@awaitEachGesture
                if (!change.pressed) {
                    // 抬起：位移在 slop 内才算点击，否则是本次滑动的一部分
                    if ((change.position - down.position).getDistance() <= touchSlop) {
                        onClick()
                    }
                    return@awaitEachGesture
                }
                // 按住不放但滑出 slop：判定为滑动，不再当点击
                if ((change.position - down.position).getDistance() > touchSlop) {
                    return@awaitEachGesture
                }
            }
        }
    }
}
