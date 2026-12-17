package com.mimotts.ui.designsystem

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.GraphicsLayerScope
import kotlin.math.roundToInt

/**
 * 二级页推入/滑出转场与预测式返回跟手动画的共享进度状态机。
 *
 * 进度语义：0f = 主界面完全在前；1f = 二级页完全盖住后层。
 * 前后两层共用同一个 [progress]，各自用 [transitionPose] 派生位姿，手势拖动时严格同步。
 *
 * 视觉语言是「整幅页面推入」：二级页从右侧滑入并压住主界面，主界面同时向左做
 * 30% 的视差位移并轻微压暗；预测式返回与手指 1:1 跟手，越过提交阈值后页面
 * 向右滑出、主界面复位。
 */
class SecondaryPageTransition {

    val progress = Animatable(0f)

    /** 返回手势开始：从前层完全盖住的状态起步（若上一个关闭动画还在收尾则立即接住）。 */
    suspend fun beginGesture() {
        progress.snapTo(1f)
    }

    /** 手势进度回传（backProgress 0f..1f，1f 即提交阈值）：与手指 1:1 跟手。 */
    suspend fun updateGesture(backProgress: Float) {
        progress.snapTo(1f - backProgress.coerceIn(0f, 1f))
    }

    /** 手势取消：前层弹回完全盖住状态。 */
    suspend fun endGestureToCancel() {
        progress.animateTo(
            1f,
            spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
        )
    }

    /** 瞬时置为完全打开（二级页叠二级页时沿用旧的瞬时切换行为）。 */
    suspend fun settleOpen() {
        progress.snapTo(1f)
    }

    /** 瞬时置为完全关闭（引导重放导航等需要立即让位的场景）。 */
    suspend fun snapClosed() {
        progress.snapTo(0f)
    }

    /** 推入：0f → 1f。 */
    suspend fun animateOpen(spec: AnimationSpec<Float>) {
        progress.animateTo(1f, spec)
    }

    /** 滑出：当前进度 → 0f，结束后由调用方翻页面布尔值并清理前层 key。 */
    suspend fun animateClosed(spec: AnimationSpec<Float>) {
        progress.animateTo(0f, spec)
    }
}

@Composable
fun rememberSecondaryPageTransition(): SecondaryPageTransition =
    remember { SecondaryPageTransition() }

/** 转场期间一层的绘制位姿（全部按层进度换算）。 */
data class TransitionPose(
    val translationX: Float,
    val translationY: Float,
    val scaleX: Float,
    val scaleY: Float,
    val alpha: Float,
    val dimAlpha: Float,
    val cornerRadiusPx: Float,
    val shadowElevationPx: Float,
)

/** 后层视差位移占屏宽的比例（前层完全盖住时）。 */
private const val PARALLAX_FRACTION = 0.22f

/** 后层被盖住时的最大压暗强度。 */
private const val BEHIND_MAX_DIM = 0.20f

/** 后层当前应压暗的强度（0f..BEHIND_MAX_DIM），供遮罩层直接读取。 */
fun behindDim(progress: Float): Float = BEHIND_MAX_DIM * progress.coerceIn(0f, 1f)

/**
 * 按层进度换算一层的位姿。
 *
 * 前层（二级页）：完全在前时全屏；退出时整幅向右滑出（跟手时位移即手指行程）。
 * 后层（主界面/下级页）：被盖住时向左做视差位移并压暗，露出时复位。
 *
 * @param progress 0f = 后层完全在前；1f = 前层完全在前
 */
fun transitionPose(
    progress: Float,
    isFront: Boolean,
    containerWidthPx: Float,
): TransitionPose {
    val p = progress.coerceIn(0f, 1f)
    return if (isFront) {
        TransitionPose(
            translationX = containerWidthPx * (1f - p),
            translationY = 0f,
            scaleX = 1f,
            scaleY = 1f,
            alpha = 1f,
            dimAlpha = 0f,
            cornerRadiusPx = 0f,
            // 整屏图层不投阴影：大图层的实时阴影在低端机上会明显掉帧
            shadowElevationPx = 0f,
        )
    } else {
        TransitionPose(
            translationX = -containerWidthPx * PARALLAX_FRACTION * p,
            translationY = 0f,
            scaleX = 1f,
            scaleY = 1f,
            alpha = 1f,
            dimAlpha = BEHIND_MAX_DIM * p,
            cornerRadiusPx = 0f,
            shadowElevationPx = 0f,
        )
    }
}

/** 把 [TransitionPose] 应用到 [GraphicsLayerScope]（配合 `Modifier.graphicsLayer`）。 */
fun GraphicsLayerScope.applyPose(pose: TransitionPose) {
    translationX = pose.translationX
    translationY = pose.translationY
    scaleX = pose.scaleX
    scaleY = pose.scaleY
    alpha = pose.alpha
    shadowElevation = pose.shadowElevationPx
    shape = RoundedCornerShape(pose.cornerRadiusPx.roundToInt())
    clip = pose.cornerRadiusPx > 0.5f
}

/** 推入曲线：Material 3 标准曲线（零初速起步，避免「瞬间满速」的顿挫感）。 */
val SecondaryPageEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

/** 滑出曲线：Material 3 标准加速（起步稳、离场快）。 */
internal val SecondaryPageExitEasing = CubicBezierEasing(0.4f, 0f, 1f, 1f)

fun secondaryPageOpenSpec(durationMillis: Int = 340): AnimationSpec<Float> =
    tween(durationMillis = durationMillis, easing = SecondaryPageEasing)

fun secondaryPageCloseSpec(durationMillis: Int = 280): AnimationSpec<Float> =
    tween(durationMillis = durationMillis, easing = SecondaryPageExitEasing)
