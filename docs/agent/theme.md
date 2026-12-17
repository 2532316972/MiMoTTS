# 深浅主题

> 由 `AGENTS.md` 拆分而来（渐进披露 / progressive disclosure）。触发条件：改主题、配色、状态栏/启动画面、设置页顶栏时，必读。
> 只读与当前任务相关的文档；不要一次全读。

# 深浅主题（`ui/preview/theme/` + 设置页顶栏，改动前必读）

主题只有浅/深两态，**不跟随系统、不启用 dynamicColor**：`ConfigManager.themeDark`（DataStore key `theme_dark`，默认浅色）由设置页右上角太阳/月亮按钮切换（`setThemeDark`），`MainActivity` 用 `MiMoTTSTheme(darkTheme = isDark)` 包住整棵树。

## 切换是「整屏颜色插值」，不是两套主题交叉淡化

`MiMoTTSTheme`（`ui/preview/theme/Theme.kt`）用 `animateFloatAsState(tween(ThemeTransitionMillis = 320, FastOutSlowInEasing))` 得 0→1 进度，`lerpColorScheme(light, dark, fraction)` 把 **29 个 ColorScheme 颜色逐项 `lerp`**，每帧自洽；首次组合 `animateFloatAsState` 取目标值。**不要**用整棵树 `Crossfade` / `key(theme)`（会丢当前 tab、`showSettings`、滚动位置）。

配套接线（缺一处就闪）：
- **窗口背景**：`values/themes.xml` 的 `android:windowBackground=@color/background_light`；`Theme.kt` 的 `SideEffect` 同帧写 `window.decorView.setBackgroundColor(colorScheme.background)`。**不要**在 `MainActivity` 里另加 `LaunchedEffect(themeDark)` 直接跳终值。
- **启动遮罩 / 系统启动画面**：Android 12+ 启动画面由 system_server 按 manifest 静态主题（`Theme.MiMoTTS`）绘制，读 `windowSplashScreenBackground`，**运行时 `setTheme` 改不了它**——所以 `values/themes.xml` 给浅色版、`values-night/themes.xml` 给深色版（两处必须写全，night 资源整份替换）。首帧前那层按应用主题：镜像到 SharedPreferences（`core/ThemeBootSnapshot.kt`），`MainActivity.onCreate` 在 `super.onCreate` **之前**读镜像 `setTheme(Theme.MiMoTTS.Dark / Theme.MiMoTTS)`，`MiMoTTSApplication` 冷启动回填一次镜像。**不要把 `windowBackground` 留空**（默认白）；也别指望 `windowDisablePreview` 绕过，Android 12+ 无法禁用系统启动画面。
- **状态栏 / 导航栏**：`Theme.kt` 的 `SideEffect` 写 `window.statusBarColor = colorScheme.background` 与 `window.navigationBarColor = colorScheme.background`，前景 `isAppearanceLightStatusBars`/`isAppearanceLightNavigationBars` 都取 `quantized < 0.5f`（中途才翻，**不要**用布尔主题值）。应用不是 edge-to-edge，底部三键/手势条那块底色由系统画，漏了导航栏就会在深色页面下留一条浅色带。静态主题同步给：`values/themes.xml` 的 `Theme.MiMoTTS`（`background_light`）与 `Theme.MiMoTTS.Dark`（`background_dark`）、`values-night/themes.xml`（`background_dark`）各写 `android:navigationBarColor`。
- **启动门控**：`MainActivity` 在 DataStore 还没读出主题时 `val isDark = themeDark ?: return@setContent`，先露出 `windowBackground`。
- **顶栏容器色**：material3 **1.1.2** 的 `TopAppBar` 容器色做成 `animateColorAsState(spring(StiffnessMediumLow))`（material3 源码 `AppBar.kt:1049-1052`，本地 `m3jar/` 有对应反编译 class（不入库）），内容色瞬时切换，会再叠一条慢 0.2s 曲线。**随主题换色的顶栏必须自绘背景**：`Modifier.background(containerColor)` 画底 + `containerColor/scrolledContainerColor = Color.Transparent`，并显式给 `titleContentColor`/`navigationIconContentColor`/`actionIconContentColor`。只有设置页这么做。
- **底栏 / 弹窗这类「抬升的界面」不要吃蓝色叠加**：M3 的 `surfaceTint` **默认等于 `primary`**，靠 `tonalElevation` 抬升的表面按 `alpha = (4.5·ln(elevation+1)+2)/100` 把品牌色叠到 `surface` 上：底栏 `#343741` 与页面 `#1A191A`、顶栏 `#312F31` 对不上（`NavigationBar` 默认 `containerColor=surface` + `3dp` 高度）。① 把 `surfaceTint` 设成中性灰（`Color.kt` 的 `SurfaceTintLight/SurfaceTintDark`），抬升只变亮不偏色，`AlertDialog`/`ModalBottomSheet` 一并受益；② `MainBottomNavigation` 显式 `containerColor = MaterialTheme.colorScheme.surface` + `tonalElevation = 0.dp`，让底栏与顶栏同色（深色 `#312F31`、浅色纯白）。**别把 `surfaceTint` 改回 `primary`**，也别指望默认值能用。
- **判「当前是否深色」只看应用状态，不要用 `isSystemInDarkTheme()`**：系统深色与本应用深色可不一致，会把「按主题取色」的分支判反。统一用 `ui/preview/theme/Theme.kt` 的 `@Composable fun isDarkTheme() = MaterialTheme.colorScheme.background.luminance() < 0.5f`（跟过渡动画跨过中点，与状态栏前景翻色同一条曲线）。`ui/book/PrefetchBookScreen.kt` 的三处 `isSystemInDarkTheme()` 遗留（任务卡状态点、控制卡 `tonalElevation`、章节行已预制徽标）已换掉。
- **原生 View 不会继承 Compose 配色，塞进 `AndroidView` 必须手动上色**：全项目唯一的 `AndroidView` 是公告详情 Markdown 正文（`ui/announcement/MarkdownText.kt`，Markwon 渲染进裸 `TextView`）。`TextView` 不设 `setTextColor` 就退回 XML 主题 `Theme.AppCompat.Light.NoActionBar` 的 `textColorPrimary`，深色下正文 `#1A1A1A` 压在 `#373537` 上不可读。写法：`update` 里按 `MaterialTheme.colorScheme` 逐帧写 `setTextColor(onSurface.toArgb())` + `setLinkTextColor(primary.toArgb())`，320ms 过渡里正文颜色跟着插值；Markdown 解析用 `remember` 的缓存槽按文本变化触发，**不要每帧 `setMarkdown`**（过渡期间会重组约 20 次）。以后嵌原生 View（播放器、WebView、自定义 Text 控件）配色自己接过来。
- 其它 M3 组件颜色过渡（`NavigationBarItem` 图标/文字 `tween(100ms)`、`TextField` 容器/边框 `tween(150ms)`、`Switch` 拇指/轨道、Checkbox/RadioButton）量级 75–150ms，不必处理。

## 语义色（成功 / 警告）：不在 ColorScheme 里，必须按深浅各取一档

`successColor()` / `warningColor()`（`ui/preview/theme/Theme.kt`，紧跟在 `isDarkTheme()` 之后）内部就是 `if (isDarkTheme()) SuccessDark else SuccessLight` 这样的二选一：语义色没有进 `ColorScheme`，不会跟着整屏插值渐变，所以只能按当前深浅取一档。

**不要直接引用 `Color.kt` 末尾那几个不带后缀的 `Success` / `Warning` / `Error`**——它们只是浅色档的硬编码，深色下压在 `#1A191A` 上对比度不足。已换的点：`ui/settings/AboutScreen.kt`（检查更新结果）、`ui/settings/SettingsScreen.kt`（段落历史上下文卡）、`ui/onboarding/WelcomeOnboardingScreen.kt`（权限授予态 6 处）、`ui/book/PrefetchBookScreen.kt`（任务卡状态点与副行）。新增语义色（比如「信息」蓝）照这个模式加一对 helper，别再散落硬编码。

## 主题按钮的图标与切换动效

图标是 `Icons.Default.DarkMode` / `LightMode`，语义「**点下去会变成什么**」：浅色显示月亮，深色显示太阳；`contentDescription` 变成「切换到深色/浅色主题」。`AnimatedContent` 做**接力**换图标（旧图标 80ms 缩到 0，新图标延迟 60ms 从 0.35 长出来，共 220ms）——**不要改回交叉淡化**（同时在场叠成「月牙套日轮」重影）。

现有两处入口，实现要保持一套节奏：
- 设置页顶栏 `ui/settings/SettingsScreen.kt` 的 `IconButton`（`actions` 区，`themeDark != null` 才显示）。
- 引导页右上角 `ui/onboarding/WelcomeOnboardingScreen.kt`：44dp 圆角 `Surface`（`RoundedCornerShape(12.dp)`、`surface` 底、`shadowElevation = 2.dp`、`indication = null` 自绘点击），位置 `align(Alignment.TopEnd)` + `padding(top = 16.dp, end = 12.dp)` + `zIndex(100f)`，图标 20dp、`onSurfaceVariant` 着色。引导页是第一次接触，主题要在这里就能改，不必走完流程进设置页。

两处都走 `configManager.setThemeDark(!dark)`（先写 `themeBootSnapshot` 同步镜像再写 DataStore）。

## 验证套路（本机实测有效）

把 `animator_duration_scale` 放大到 10 倍，用 `adb shell input tap` 点主题按钮并连续 `screencap`，逐帧比较**顶栏空白区平均色、整帧亮度中位数、状态栏平均色**的进度（0=全浅、1=全深）：三者同帧同步且单调收敛才算对；只有一块在动就是还有独立动画。脚本在 `scripts/theme-probe/`，仅诊断用：

- `scripts/theme-probe/theme_flash_probe.py <输出目录> [缩放]`：置缩放 → 冷启动到设置页 → 按 `content-desc` 前缀（「切换…」）定位按钮 → 连拍打印逐帧色与进度表，结束复位缩放为 1。
- `scripts/theme-probe/analyze_diff.py <目录>`：按横向条带定位慢半拍的一块。
- `scripts/theme-probe/make_icon_strip.py <帧目录> [输出]`、`scripts/theme-probe/make_theme_showcase.py <帧目录> [输出]`：出图标放大条和整屏对比图。
