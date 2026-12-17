package com.mimotts.ui.preview.theme

import androidx.compose.ui.graphics.Color

// ===== Light theme — 引导页风格（亮蓝 + 白色卡片 + 浅灰背景） =====
val PrimaryLight = Color(0xFF2D7AF0)
val OnPrimaryLight = Color(0xFFFFFFFF)
val PrimaryContainerLight = Color(0xFFDCE9FD)
val OnPrimaryContainerLight = Color(0xFF0B3D91)

val SecondaryLight = Color(0xFF4A90D9)
val OnSecondaryLight = Color(0xFFFFFFFF)
val SecondaryContainerLight = Color(0xFFE0EDFB)
val OnSecondaryContainerLight = Color(0xFF174E89)

val TertiaryLight = Color(0xFF38BDF8)
val OnTertiaryLight = Color(0xFFFFFFFF)
val TertiaryContainerLight = Color(0xFFE0F2FE)
val OnTertiaryContainerLight = Color(0xFF0C4A6E)

val BackgroundLight = Color(0xFFF2F3F5)
val OnBackgroundLight = Color(0xFF111827)
val SurfaceLight = Color(0xFFFFFFFF)
val OnSurfaceLight = Color(0xFF111827)
val SurfaceVariantLight = Color(0xFFF3F4F6)
val OnSurfaceVariantLight = Color(0xFF6B7280)
val OutlineLight = Color(0xFFD1D5DB)
val OutlineVariantLight = Color(0xFFE5E7EB)

val ErrorLight = Color(0xFFDC2626)
val OnErrorLight = Color(0xFFFFFFFF)
val SuccessLight = Color(0xFF22C55E)
val WarningLight = Color(0xFFD97706)

// 高度叠加色（M3 的 surfaceTint）：默认取 primary，会给「抬升的界面」（底栏、弹窗、底部弹层）
// 叠一层品牌蓝。本应用的调色板是中性灰阶 + 蓝色仅作强调，蓝叠加在近黑底上会变成一块发蓝的灰，
// 因此这里改成中性灰——抬升只变亮、不偏色。
val SurfaceTintLight = Color(0xFF6B7280)
val SurfaceTintDark = Color(0xFFADA9AB)

// ===== Dark theme — MT 管理器风格（近黑底 + 中性深灰卡片 + 沉稳蓝强调） =====
// 对齐参考：页面/顶栏近黑（#161516 一线），列表与卡片用中性深灰 #312F31，
// 强调色取 MT 标志性蓝（#2F4FA1）的提亮版，文字用近白高对比。

val PrimaryDark = Color(0xFF5B8DEF)
val OnPrimaryDark = Color(0xFFFFFFFF)
val PrimaryContainerDark = Color(0xFF2C4A8A)
val OnPrimaryContainerDark = Color(0xFFD8E4FB)

val SecondaryDark = Color(0xFF9AA7B5)
val OnSecondaryDark = Color(0xFF1F2429)
val SecondaryContainerDark = Color(0xFF3A4249)
val OnSecondaryContainerDark = Color(0xFFD5DDE5)

val TertiaryDark = Color(0xFF7FC4E0)
val OnTertiaryDark = Color(0xFF0E3A4A)
val TertiaryContainerDark = Color(0xFF2A4A57)
val OnTertiaryContainerDark = Color(0xFFD3ECF6)

val BackgroundDark = Color(0xFF1A191A)
val OnBackgroundDark = Color(0xFFEDEBEB)
val SurfaceDark = Color(0xFF312F31)
val OnSurfaceDark = Color(0xFFEDEBEB)
val SurfaceVariantDark = Color(0xFF3E3C3E)
val OnSurfaceVariantDark = Color(0xFFADA9AB)
val OutlineDark = Color(0xFF565457)
val OutlineVariantDark = Color(0xFF413F41)

val ErrorDark = Color(0xFFE8695B)
val OnErrorDark = Color(0xFF3E0F0A)
val SuccessDark = Color(0xFF5FC98D)
val WarningDark = Color(0xFFE3A93F)

// 语义色（浅色主题下使用，UI 中少量直接引用）
val Success = Color(0xFF22C55E)
val Error = Color(0xFFDC2626)
val Warning = Color(0xFFD97706)