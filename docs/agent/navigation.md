# 二级页导航与转场

> 由 `AGENTS.md` 拆分而来（渐进披露）。触发条件：改二级页进出、返回手势、底栏显隐、`SecondaryPageTransition.kt` 时，必读。

# 二级页推入/滑出转场 + 预测式返回（`MainActivity.kt` + `ui/designsystem/SecondaryPageTransition.kt`）

## 双层渲染模型（不是 Navigation 库，是手写双层）

主界面（3 个 tab）与二级页**同帧双层渲染**：后层永远按 `selectedTab` 渲染主界面，前层是 `currentSecondaryKey` 对应的二级页（`MainActivity.kt` 转场状态机块，`rememberSecondaryPageTransition()` 在 390 行附近）。

- 打开二级页 = 状态布尔置 true → `secondaryKey` 变非 null → `LaunchedEffect` 设 `currentSecondaryKey` 并 `animateOpen`；关闭 = `closeCurrent()` **先翻布尔**（底栏与主界面立即就位），滑出动画由 `LaunchedEffect(secondaryKey)` 的 null 分支统一播 `animateClosed`，完成后再清 `currentSecondaryKey`（`MainActivity.kt` `closeCurrent`）。堆叠页关闭（如 日志→设置）时 `secondaryKey` 仍非空，走瞬时切换而不是先飞回主界面再推入。
- **二级页按「栈」渲染，父页常驻**：整层机位停在 1f 时，前层按固定 z 序叠放 8 个 `SecondaryPageSlot`（从底到顶：4 设置、5 日志、7 背景音、8 关于、9 风格、10 系统TTS、6 备份、45 存储管理），每槽 `AnimatedVisibility(visible = 对应布尔) { Box(graphicsLayer()) { SaveableStateProvider(key) { 内容 } } }`。弹回（存储管理→设置）只是上层滑走、直接露出一直活着的父页——**父页绝不能销毁重建**：设置页首帧录制实测 76-79ms，重建必卡（真机回归过「三级页退出卡顿」）。内容级滑入/滑出只在叠层时播（`openSecondaryCount() >= 2` 才有 enter，`>= 1` 才有 exit），主界面→二级页的整层进出由外层负责。返回手势在叠层时不跟手（`openSecondaryCount() > 1` 时跳过 `beginGesture/updateGesture`），提交只 `closeCurrent()` 弹回父页——**绝不能在叠层时播整层 `animateClosed`**，否则会「先退回首页再推入父页」。
- **后层必须按 `selectedTab` 渲染，禁按 screenOrder**：二级页打开时 screenOrder 返回 45/6/10 等层级值，按它渲染后层会落进错误分支（`MainActivity.kt:486` 注释）。`SaveableStateProvider` 的 key 沿用旧 `screenOrder - 1` 的取值（恰等于 `selectedTab`），主界面滚动/输入状态不丢。
- 位姿全部由 `transitionPose(progress, isFront, containerWidthPx)` 一处计算（`SecondaryPageTransition.kt:101`）。当前视觉语言是**整幅页面推入**：前层从屏幕右侧整幅滑入（跟手时位移=手指行程）；后层被盖住时向左做 `PARALLAX_FRACTION = 0.22f` 的视差位移，并由后层内的黑色遮罩按 `behindDim(progress)`（`BEHIND_MAX_DIM = 0.20f`）压暗，露出时复位。遮罩用 `graphicsLayer { alpha = behindDim(...) }` 驱动（只重绘不重组）。**`graphicsLayer` 必须写在 `.background(Color.Black)` 之前**：修饰符从左到右由外到内，`background` 排在图层外侧时画不进图层、alpha 对它无效，遮罩会变成一块全不透明纯黑布盖住整个主界面（真机回归过：首页全黑、语义节点仍在）。**禁改回「原地缩小到 0.9 + 淡出」的系统式方案**（用户明确否决：「这也不对，算了不做这个了」），也禁改回「前层只走 45% 行程再飞出」（不跟手）。
- **底栏静态属于后层**：后层 = `Column { HorizontalPager(weight(1f)) ; if (!showBookPicker) MainBottomNavigation }`，前层卡片直接盖住底栏，转场期间零 padding 突变。**禁把底栏放回 Scaffold 的 `bottomBar` 槽**：`AnimatedVisibility` 退场期间 Scaffold 的 `paddingValues` 仍保留底栏全高、动画结束才瞬间归零，会让前层卡片底部先垫出一条黑带再突然长好（真机回归过）。`Scaffold { _ -> }` 的 paddingValues 直接忽略——窗口非 edge-to-edge，系统栏由窗口消化。章节选择页（`showBookPicker`）不在前层内且要占满整屏，仍沿用瞬时隐藏底栏。
- **动画页面内容必须各自包一层 `graphicsLayer()`**：pager 每一页、二级页每一层内容都外包 `Box(Modifier.fillMaxSize().graphicsLayer())`（`MainActivity.kt` 的 pager lambda 与 `AnimatedContent` 内各一处）。没有自己的 RenderNode 时，任何位移都会让父层每帧重录整个界面——真机实测单帧 75-135ms（组合+布局仅 0-2ms，其余全耗在 UI 线程录制显示列表），翻页/滑入必卡；加图层后同场景最差 21-30ms。**禁为「省一层」去掉，也禁在动画页里直接放裸内容**。

## 主界面 tab 切换（`HorizontalPager`）

- 后层 `Column` 里是 `HorizontalPager(state = rememberPagerState(initialPage = selectedTab, pageCount = { 3 }), beyondBoundsPageCount = 1, userScrollEnabled = !anySecondaryPage)`，每页仍用 `saveableStateHolder.SaveableStateProvider(key = page)` 保留滚动/输入状态。
- 双向同步（`MainActivity.kt` 后层）：`snapshotFlow { pagerState.isScrollInProgress to pagerState.currentPage }`，**只在 `!isScrollInProgress` 时**把当前页写回 `selectedTab`；`LaunchedEffect(selectedTab)` → `pagerState.animateScrollToPage(selectedTab, animationSpec = tween(220, FastOutSlowInEasing))`（底栏点击、引导跳转）。两处都先判相等，避免「同步→动画→再同步」回环。
- **落位动画必须用定长 tween，禁用 Pager 默认弹簧**：`flingBehavior = PagerDefaults.flingBehavior(state = pagerState, snapAnimationSpec = tween(220, LinearOutSlowInEasing))`（起手保留手指速度，不要 `FastOutSlowIn` 零初速起步），`animateScrollToPage` 显式传 `tween(220, FastOutSlowInEasing)`。原因是 `Scrollable` 在 `isScrollInProgress` 为真时以 `startDragImmediately = true` 启动拖拽（foundation 1.5.4 `Scrollable.kt:282`、`shouldScrollImmediately()` 在 `:508`），而它**在 `PointerEventPass.Initial` 就 consume 掉 DOWN**（`Draggable.kt:471-476`）——子级按钮的 `clickable` 在 Main 阶段 `awaitFirstDown(requireUnconsumed = true)` 拿不到未消费的 DOWN，于是**松手后的整个落位动画期间，页面上的按钮点击全部失效**（真机表现为「滑动时点设置键，结果只是把翻页停住」，用户报过）。这个吞点击是 Compose 标准行为、没有开关。默认 `spring(StiffnessMediumLow)` 看似 450ms，实际要爬到 0.01px 才结束（≈600ms `isScrollInProgress` 恒为真），可见位移 300ms 就走完——换 220ms 定长 tween 只砍「看不见的尾巴」。禁改回默认弹簧、也禁把时长加到 300ms 以上。
- **落位期间的点击兜底 = `Modifier.tapWhileScrolling`**（`ui/designsystem/ScrollTapFallback.kt`）：MainActivity 用 `CompositionLocalProvider(LocalPagerScrolling provides { pagerState.isScrollInProgress })` 包住 pager（传 lambda：指针协程里按需读快照，不触发重组），页内顶栏图标按钮（如 `HomeScreen` HomeTopAppBar 的设置/日志/公告）加 `.tapWhileScrolling(onClick = 同一回调)`——DOWN 不要求未消费，抬起且位移 ≤ touch slop 就算点击。**没在滚动时它直接放行**（交给按钮自己的 clickable，不会双触发）；按下后滑出 slop 即放弃（是滑动）。要给其他 pager 页内按钮解决「落位期间点不动」时，用它，不要各自手搓 pointerInput。
- **拖动中途绝不能写 `selectedTab`**：它在 `MiMoTTSApp` 顶层被底栏/引导/配置快照读取，手指还在动时回写会触发整棵树重组，真机表现为明显卡顿（已实测回归）。`beyondBoundsPageCount = 1`（foundation 1.5 的命名，1.6 才叫 `beyondViewportPageCount`）让相邻页在手指划动前就组合好，避免首次组合目标页掉帧。
- **禁恢复旧的 `detectHorizontalDragGestures` + 120.dp 阈值手搓横滑**：攒位移过阈值才跳页，不跟手。`HorizontalPager` 属 `ExperimentalFoundationApi`，文件头已 `@file:OptIn(...)`。


## 转场状态机 `SecondaryPageTransition`

`progress = Animatable(0f)`：**0f = 主界面在前（前层整幅在屏外右侧），1f = 二级页完全盖住**。`updateGesture(backProgress)` 直接 `snapTo(1f - backProgress)`——**与手指 1:1 跟手**，不压缩行程；松手越过提交阈值后 `animateClosed` 从当前进度飞到 0f（整幅滑出），取消则 `endGestureToCancel` 弹回 1f。跟手段与收尾段共用同一套位姿函数，视觉连贯。

- API：`beginGesture()`(snapTo 1f) / `updateGesture(backProgress)`(1:1 跟手) / `endGestureToCancel()`(spring 无回弹) / `settleOpen()` / `snapClosed()` / `animateOpen(secondaryPageOpenSpec())` / `animateClosed(secondaryPageCloseSpec())`。
- 时长/曲线：推入 340ms `CubicBezierEasing(0.2, 0, 0, 1)`（M3 标准，零初速起步），滑出 280ms `CubicBezierEasing(0.4, 0, 1, 1)`（M3 标准加速）。**禁用强调型减速 `(0.05, 0.7, 0.1, 1)` 做推入**：起步瞬间就是满速，真机看着「猛地窜出去」，用户反馈不丝滑。
- 调参只改 `SecondaryPageTransition.kt`（PARALLAX_FRACTION:85、BEHIND_MAX_DIM:88、SecondaryPageEasing:146、`secondaryPageOpenSpec`/`secondaryPageCloseSpec`:151-155）；MainActivity 不写动画参数。

## 中央 PredictiveBackHandler（全应用唯一的二级页返回入口）

`MainActivity.kt:611`：`PredictiveBackHandler(enabled = !guideHost.controller.shouldRender)`——**引导激活时必须让位**（GuideOverlay 自己的 BackHandler 先组合、优先级更高，enabled 是双保险）。Flow 正常结束（系统判定越过提交阈值）= 提交 → **先在处理器里 `animateClosed(secondaryPageCloseSpec())` 从当前跟手进度播完飞出，再 `closeCurrent()` 翻布尔**（若先翻布尔、再等 `LaunchedEffect` 起动画，松手瞬间停 1-2 帧，手感发涩）；`CancellationException`（松手在阈值前）= 取消 → **必须 `withContext(NonCancellable)` 包住 `endGestureToCancel()` 弹回动画**（协程已取消，裸写跑不完），再重抛。

- **新二级页禁止自带 BackHandler**，返回统一走 `onBackClick = closeCurrent`（MainActivity 传入）。页面级 BackHandler 已全部移除（8 处），违例回潮会出现双返回入口 + 无转场闪退感。StyleControl 的草稿落盘靠其 `DisposableEffect(currentVoiceId)` onDispose，不依赖 BackHandler。
- 仓库仅存 2 处合理 BackHandler：`GuideOverlay.kt:340`（引导自管）、`PrefetchBookScreen.kt:1375`（章节选择页不在中央前层内，自管）。

## Manifest

`AndroidManifest.xml:18` `android:enableOnBackInvokedCallback="true"` 已开——返回事件走 OnBackPressedDispatcher 预测式分发路径。改动返回相关代码后必须真机回归：返回键、侧滑边缘、引导期间返回、深浅色下转场遮罩观感。国产 ROM（HyperOS 等）系统级预测动画支持参差，跟手动画完全由本应用自绘，不依赖 ROM。
