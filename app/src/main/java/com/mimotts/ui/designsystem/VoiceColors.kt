package com.mimotts.ui.designsystem

import androidx.compose.ui.graphics.Color

/**
 * 克隆音色无现成身份色：按 id 生成确定性 HSL 色相（同 id 恒同色）。
 *
 * 预制音色弹窗（PrefetchVoicePicker）与预制书音色选择共用，
 * 改这里等于换一套克隆配色。
 */
internal fun cloneVoiceColor(id: String): Color {
    val hue = (id.fold(0) { acc, c -> acc * 31 + c.code } and 0x7FFFFFFF) % 360
    return Color.hsl(hue.toFloat(), 0.42f, 0.58f)
}
