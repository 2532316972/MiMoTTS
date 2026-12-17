package com.mimotts.ui.preview.theme

import android.app.Activity
import android.os.Build
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/**
 * 深浅主题切换的过渡时长（毫秒）。
 *
 * 320ms 是这一段的标准值：足够看出「渐变」而不至于让用户等；再长会让点击反馈显得迟钝。
 */
internal const val ThemeTransitionMillis = 320

/**
 * 当前是否处于深色主题（按 [MaterialTheme] 的底色亮度推导，过渡动画中途也能一路跟上）。
 *
 * **不要用 `isSystemInDarkTheme()`**：本应用的主题不跟随系统——「系统深色、应用浅色」
 * 完全可能同时成立，用系统值会把这些「按主题取色」的分支判反（如深色下取到浅色系的
 * 成功绿、在浅底上写白字看不清）。
 */
@Composable
fun isDarkTheme(): Boolean = MaterialTheme.colorScheme.background.luminance() < 0.5f

/**
 * 「成功」语义色（勾选态、最新版本提示等）。
 *
 * 语义色不在 [ColorScheme] 里，因此不会随整屏插值渐变，只能按当前深浅各取一档：
 * 深色主题下用 [SuccessDark]（提亮过的绿），否则 4.5:1 的深绿压在 #1A191A 上会糊成一团。
 */
@Composable
fun successColor(): Color = if (isDarkTheme()) SuccessDark else SuccessLight

/**
 * 「警告」语义色（部分完成、断连、历史上下文关闭等）。深色下用 [WarningDark]，
 * 原因同上：浅色档的橙在深底上对比不足。
 */
@Composable
fun warningColor(): Color = if (isDarkTheme()) WarningDark else WarningLight

private val DarkColorScheme = darkColorScheme(
    primary = PrimaryDark,
    onPrimary = OnPrimaryDark,
    primaryContainer = PrimaryContainerDark,
    onPrimaryContainer = OnPrimaryContainerDark,
    secondary = SecondaryDark,
    onSecondary = OnSecondaryDark,
    secondaryContainer = SecondaryContainerDark,
    onSecondaryContainer = OnSecondaryContainerDark,
    tertiary = TertiaryDark,
    onTertiary = OnTertiaryDark,
    tertiaryContainer = TertiaryContainerDark,
    onTertiaryContainer = OnTertiaryContainerDark,
    background = BackgroundDark,
    onBackground = OnBackgroundDark,
    surface = SurfaceDark,
    onSurface = OnSurfaceDark,
    surfaceVariant = SurfaceVariantDark,
    onSurfaceVariant = OnSurfaceVariantDark,
    surfaceTint = SurfaceTintDark,
    outline = OutlineDark,
    outlineVariant = OutlineVariantDark,
    error = ErrorDark,
    onError = OnErrorDark
)

private val LightColorScheme = lightColorScheme(
    primary = PrimaryLight,
    onPrimary = OnPrimaryLight,
    primaryContainer = PrimaryContainerLight,
    onPrimaryContainer = OnPrimaryContainerLight,
    secondary = SecondaryLight,
    onSecondary = OnSecondaryLight,
    secondaryContainer = SecondaryContainerLight,
    onSecondaryContainer = OnSecondaryContainerLight,
    tertiary = TertiaryLight,
    onTertiary = OnTertiaryLight,
    tertiaryContainer = TertiaryContainerLight,
    onTertiaryContainer = OnTertiaryContainerLight,
    background = BackgroundLight,
    onBackground = OnBackgroundLight,
    surface = SurfaceLight,
    onSurface = OnSurfaceLight,
    surfaceVariant = SurfaceVariantLight,
    onSurfaceVariant = OnSurfaceVariantLight,
    surfaceTint = SurfaceTintLight,
    outline = OutlineLight,
    outlineVariant = OutlineVariantLight,
    error = ErrorLight,
    onError = OnErrorLight
)

/**
 * 在浅/深两套配色之间按 [fraction]（0 = 全浅色，1 = 全深色）逐通道插值。
 *
 * 主题切换的过渡动画就是靠它实现的：整棵树**同时**拿到中间色，因此每一帧都是一套
 * 自洽的配色。反面做法是「一部分颜色瞬时切、另一部分交给组件自己的 animateColorAsState」，
 * 那正是当初设置页顶栏闪一下、以及半灰顶栏配新色文字的原因（见 AGENTS.md「深浅主题」）。
 */
private fun lerpColorScheme(light: ColorScheme, dark: ColorScheme, fraction: Float): ColorScheme =
    ColorScheme(
        primary = lerp(light.primary, dark.primary, fraction),
        onPrimary = lerp(light.onPrimary, dark.onPrimary, fraction),
        primaryContainer = lerp(light.primaryContainer, dark.primaryContainer, fraction),
        onPrimaryContainer = lerp(light.onPrimaryContainer, dark.onPrimaryContainer, fraction),
        inversePrimary = lerp(light.inversePrimary, dark.inversePrimary, fraction),
        secondary = lerp(light.secondary, dark.secondary, fraction),
        onSecondary = lerp(light.onSecondary, dark.onSecondary, fraction),
        secondaryContainer = lerp(light.secondaryContainer, dark.secondaryContainer, fraction),
        onSecondaryContainer = lerp(light.onSecondaryContainer, dark.onSecondaryContainer, fraction),
        tertiary = lerp(light.tertiary, dark.tertiary, fraction),
        onTertiary = lerp(light.onTertiary, dark.onTertiary, fraction),
        tertiaryContainer = lerp(light.tertiaryContainer, dark.tertiaryContainer, fraction),
        onTertiaryContainer = lerp(light.onTertiaryContainer, dark.onTertiaryContainer, fraction),
        background = lerp(light.background, dark.background, fraction),
        onBackground = lerp(light.onBackground, dark.onBackground, fraction),
        surface = lerp(light.surface, dark.surface, fraction),
        onSurface = lerp(light.onSurface, dark.onSurface, fraction),
        surfaceVariant = lerp(light.surfaceVariant, dark.surfaceVariant, fraction),
        onSurfaceVariant = lerp(light.onSurfaceVariant, dark.onSurfaceVariant, fraction),
        surfaceTint = lerp(light.surfaceTint, dark.surfaceTint, fraction),
        inverseSurface = lerp(light.inverseSurface, dark.inverseSurface, fraction),
        inverseOnSurface = lerp(light.inverseOnSurface, dark.inverseOnSurface, fraction),
        error = lerp(light.error, dark.error, fraction),
        onError = lerp(light.onError, dark.onError, fraction),
        errorContainer = lerp(light.errorContainer, dark.errorContainer, fraction),
        onErrorContainer = lerp(light.onErrorContainer, dark.onErrorContainer, fraction),
        outline = lerp(light.outline, dark.outline, fraction),
        outlineVariant = lerp(light.outlineVariant, dark.outlineVariant, fraction),
        scrim = lerp(light.scrim, dark.scrim, fraction)
    )

@Composable
fun MiMoTTSTheme(
    /**
     * 深色主题开关，出厂默认浅色。
     *
     * 曾默认 `isSystemInDarkTheme()`（跟随系统），已移除：主题只由应用内设置页
     * 右上角的切换按钮决定，系统深色模式不再影响本应用。
     */
    darkTheme: Boolean = false,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val dynamic = dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val lightScheme = if (dynamic) dynamicLightColorScheme(context) else LightColorScheme
    val darkScheme = if (dynamic) dynamicDarkColorScheme(context) else DarkColorScheme

    // 0 = 浅色，1 = 深色，中间值即过渡中的一帧。
    // 首次组合时 animateFloatAsState 直接取目标值，不会从浅色渐变过去——因此冷启动
    // 不会因为「DataStore 读出来是深色」而播一遍过渡。
    val fraction by animateFloatAsState(
        targetValue = if (darkTheme) 1f else 0f,
        animationSpec = tween(durationMillis = ThemeTransitionMillis, easing = FastOutSlowInEasing),
        label = "theme-transition"
    )
    // 颜色按 1/16 档量化：320ms 渐变被拆成 ≤17 个离散色档（每档约 20ms，亮度差 <3%，
    // 渐变中肉眼不可辨）。连续插值时每帧都是新 ColorScheme → 所有图层缓存失效 →
    // 全屏重录（真机实测单帧录制 11-19ms，必掉帧）；量化后档位间 ColorScheme 对象
    // 不变，Compose 直接跳过整树重组与重录，窗口色 setter 也因值相同而被系统自带
    // 的去重挡掉。
    val quantized = (fraction * 16f).toInt() / 16f
    val colorScheme = remember(quantized) { lerpColorScheme(lightScheme, darkScheme, quantized) }
    // 上一帧落过的档位：用来判断这次是否跨越了 0.5f 中点（浅深翻色点）
    var lastQuantized by remember { mutableStateOf(quantized) }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            // 状态栏与窗口背景是 Compose 之外由系统画的，必须跟着同一条插值走：
            // 只让 Compose 内容渐变、它们硬切，切换时就会看到「内容还在旧色、状态栏已换好」。
            // 两者分工不同：
            // - statusBarColor 逐档跟插值（每档一次、值相同被系统去重）：状态栏露在内容外，
            //   硬切或限频都会被逐帧肉眼看穿（慢放实测状态栏全程不动、过半瞬翻）；
            // - decorView 背景只在过渡两端设：应用不是 edge-to-edge，内容盖满整个窗口，
            //   中间档设了也看不见，而这个 setter 会整窗失效重绘（代价最高）。
            window.statusBarColor = colorScheme.background.toArgb()
            if (quantized == 0f || quantized == 1f) {
                window.decorView.setBackgroundColor(colorScheme.background.toArgb())
            }
            // 导航栏同理：应用不是 edge-to-edge，底部三键/手势条那块底色是系统画的，
            // 不跟着走就会在深色页面下留一条浅色（或反之），反馈里最扎眼的一处。
            window.navigationBarColor = colorScheme.background.toArgb()
            // 状态栏/导航栏图标只有黑/白两种，颜色过渡到中途再翻色（不然一按就是白图标压浅色底）
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = quantized < 0.5f
                isAppearanceLightNavigationBars = quantized < 0.5f
            }
            lastQuantized = quantized
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
