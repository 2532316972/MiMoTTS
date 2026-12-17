# 页面级新手引导

> 由 `AGENTS.md` 拆分而来（渐进披露 / progressive disclosure）。触发条件：改 ui/onboarding/ 或加/改引导步骤时，必读。
> 只读与当前任务相关的文档；不要一次全读。

# 页面级新手引导（`ui/onboarding/`，改动前必读）

除首次启动的欢迎引导（`WelcomeOnboardingScreen.kt`）外，各主页面另有一套**遮罩高亮分步引导**：半透明遮罩把目标控件「挖」出来高亮，气泡写清「这是什么 / 怎么用 / 为什么这样设计」，点「下一步」走完。文案覆盖**设计意图**而非按钮外观——看不到的（如「首页为什么没有语速开关」）才是新手卡住之处。

按职责分文件（曾经是一个 1110 行的 `GuideOverlay.kt`，改任何一处都要在 6 类职责间来回翻）：

| 文件 | 职责 |
|---|---|
| `GuideHost.kt` | 进程内一份的宿主（挂 MainActivity 顶层）：`GuideHost`（`controller` / 宿主 `scope` / 重播请求 `request` / 全局开关 `enabled`）、`LocalGuideHost`、开关常量 `ONBOARDING_GUIDE_ENABLED` |
| `GuideController.kt` | 步骤推进与锚点坐标：`start` / `next` / `previous` / `registerAnchor` / 待定步骤的认领与超时跳过 |
| `GuideStep.kt` | 一步的数据类：锚点、标题、正文、挖孔圆角与内距、演示、`subpage` |
| `GuideSteps.kt` | 步骤文案与锚点 key：`GuideAnchor` 常量对象 + **6** 份步骤列表（`FIRST_RUN` / `HOME` / `SYNTHESIS` / `BOOK` / `SETTINGS` / `LOG`，`HOME` 在 `FIRST_RUN` 后追加）。**文案口径见文末「引导文案标准」** |
| `GuideDemonstration.kt` | 演示层：`sealed class GuideDemo`（`demo` 字段）、`GuideDemoRunner`（快照只拍一次、换步打断、结束还原）。**只演纯 UI 状态的动作**（切分类/滑卡片/滚列表/打字）；开关、按钮这类会落盘或发请求的控件一律不真动。**动过的状态必须能还原**（走完 / 跳过 / 切页时还原） |
| `GuidePageSession.kt` | 页面侧时序判定（纯 Kotlin、可单测）：能不能开播、这一轮要不要重开、层级何时同步、何时还原 |
| `PageGuideEffect.kt` | 把上面的判定翻译成副作用：自动首播、重播认领、待定超时、层级同步、演示换步、回退/结束还原、页面离开收尾 |
| `RememberPageGuide.kt` | **页面接入的唯一入口**：一行声明「我是哪一页、怎么演示」，标记读写与全部接线都在里面 |
| `GuideOverlay.kt` | 视觉层：`GuideOverlay`（挖孔遮罩 + 气泡 + 返回键拦截）、`Modifier.guideAnchor`、气泡四档定位 |
| `GuideReplayCard.kt` | 设置页「新手引导」重看入口：分页面重放 + 一键恢复全部 |

页面身份统一是 `core/OnboardingPage.kt` 的 `OnboardingPage` 枚举（`WELCOME` / `HOME` / `SYNTHESIS` / `BOOK` / `SETTINGS` / `LOG`，自带 `label` 与 `replayable`）——**页面、落盘键、设置页重播清单同源，禁止再写裸字符串页面 key**。已引导标记读 `uiSnapshot.onboarding[page]`（`OnboardingState`，非 `Map`，取值恒为 `Boolean`），写入用 `setOnboardingShown(page)`。

接线两步：目标控件挂 `Modifier.guideAnchor(GuideAnchor.X)` → 页面调 `rememberPageGuide(page = OnboardingPage.X, steps = X_GUIDE_STEPS, snapshot = …, restore = …, play = …)`；MainActivity 顶层包 `GuideOverlay(host = guideHost)`。**页面不再自己读标记、不再自己写 `setOnboardingShown`、不再自己拼 `PageGuideEffect` 的接线**——五个页面曾经逐字重复这套样板，漂移的结果是日志页拿 `shown == true || !debugMode` 把「没开调试模式」冒充成「已经讲过」。

**落盘时机是「开播即落」，不是「走完才落」**（`GuideController.start(page, steps, onLaunched)` 的 `onLaunched` 在引导真正展示第一步时回调，自动播与设置页重播共用同一条链）：中途被欢迎页盖住、按返回退出、切页竞态收尾时回调链路轮不到执行——走完才落盘的旧语义在这些中断下永远漏标记，表现为「每次进页都从头重播整套引导」（用户实测报障过）。`onShown` 因此实际语义是「播过就算」，不回滚、走完不追加。引导进行中 `GuideOverlay` 内的 `BackHandler` 拦下返回键（关引导而非退出 Activity）——主界面没有其它 BackHandler，不拦则进程直接退，onDispose 的延迟收尾协程也随之丢失。

必须遵守的约束：

- **功能显隐开关跟随构建类型**：`ui/onboarding/GuideHost.kt` 文件头 `ONBOARDING_GUIDE_ENABLED = BuildConfig.DEBUG`：debug 包放出 2 个入口（各页面遮罩级分步引导、设置页重看入口），release 包隐藏这 2 个。**首次启动欢迎页（`WelcomeOnboardingScreen`）不受本开关控制**——它已成熟，debug / release 均在首次启动展示，`MainActivity` 按 `onboarding[OnboardingPage.WELCOME]` 门控（与构建类型无关）。受开关控制的 2 个入口收口：页面级统一收口在 `rememberPageGuide` / `PageGuideEffect` 开头 return，**不在各页面逐个门控**；设置页 `GuideReplayCard` 与其上方 Spacer 同门控。隐藏入口不影响落盘：`onboarding` 标记照常读写，日后放开无状态残留。`FeatureFlagsTest` 锁定开关与 `BuildConfig.DEBUG` 同源
- **锚点必须在页面的每个状态下都存在**：引导只认「当前组合里注册过的锚点」，某一步的锚点若只挂在「有数据/已连接」的分支上，首启时就永远注册不上，那一步会被静默跳过——用户看到的是步数从 2/4 直接跳到 4/4，像是引导坏了。预制书架的首启场景就是如此：没连阅读时中段渲染的是空态面板、书架网格根本不组合，`BOOK_SHELF` 那步被跳过。修法是把同一个 key 同时挂到空态分支上（两分支互斥，同一时刻只注册一个）。新增锚点时先问：**这个控件在页面为空 / 未连接 / 加载中时还在吗？**
- **锚点未登记的步骤自动跳过**：`next()` 只停在有坐标的锚点上，release 隐藏的调试卡片不留下空遮罩——「听书背景音」一步用 `EXPERIMENTAL_SETTINGS_ENABLED` 条件拼进列表，与卡片显隐同源（仅 debug 包有这张卡）；「调试模式」步骤两种包都可见、不进该条件。`GuideControllerTest` 锁定：实验性锚点跟随 `BuildConfig.DEBUG`、调试模式锚点两包恒在（同源断言与 `FeatureFlagsTest` 一致）。「系统 TTS」步骤与其锚点 `SETTINGS_SYSTEM_TTS` 已于 2026-11 随该页删除。
- **坐标存窗口坐标（`boundsInWindow`），绘制时换算到遮罩本地**：挂最外层也不错位。
- **开播必须等场景停稳，坐标必须跟着动画重算**（2026-11 用户报障「页面还没划过去就开始播放引导，导致都没框对位置」）：开播用的是固定延迟（自动 250ms / 重播 150ms），跟转场时长毫无关系——从设置页点重播去预制书时，pager 翻页 220ms + 设置页滑出 280ms 都还在跑，引导就已经 `start()` 了。那一刻 `boundsInWindow()` 拿到的是**半路坐标**（后层带 22% 屏宽视差左移），而位移动画走的是祖先图层的 `graphicsLayer`，**图层平移不会触发 `onGloballyPositioned`**，错坐标就永久留在 `anchors` 里：遮罩停在终点、孔和气泡停在半路。两层都要修：① `GuideHost.sceneSettled`（`busySources` 来源集合，转场与翻页各占一个 key，空 = 停稳；单布尔会被后结束的抢先置回 false），`PageGuideEffect` 在两条开播 effect 的 delay 之后 `awaitSceneSettled()`（`maxFrames` 上限必须有，动画卡死时宁可位置略偏也不能永远不开播），MainActivity 用 `snapshotFlow { transition.progress.isRunning }` / `{ pagerState.isScrollInProgress }` 上报；② `GuideController.attachAnchor` 额外存住 `LayoutCoordinates` 源，`refreshAnchors()` 可随时按当前帧重算，`GuideOverlay` 用 `snapshotFlow { host.sceneSettled }` 驱动——动起来就每帧 `withFrameNanos` + `refreshAnchors()`（孔贴着控件一起滑），停稳后收尾对齐一次即退出，静置期间零空转；锚点所在节点 dispose 时 `attachAnchor(key, null)` 注销坐标源，否则重算会一直拿到已失效的位置。
- **开播资格只认「落位页」，离屏页一律不许开播**（2026-11 用户报障「怎么首次进入，先播放的是合成页的内容？这不是在实时页面吗」+「我明明第一次使用，但是划到对应页面怎么不弹出新手引导」）：pager 用 `beyondBoundsPageCount = 1` 预组合相邻页，**离屏页的 `PageGuideEffect` 与台前页一模一样地活着**、一样有 250ms 延迟——谁先跑到谁就 `start()`。首启默认停在实时页（`selectedTab = 1`），合成页（index 0）常常先跑到，于是遮罩里播的是合成页第 1 步；而抢播那一轮已经「开播即落盘」，用户真划过去时 `shown` 已是 true，自动首播条件不成立，**表现为「第一次用却不弹引导」**。两条报障是同一根因的两面。收口方式（**五个页面接入点不改**）：`GuideHost` 存台前页 —— `pagerPage`（MainActivity 用 `snapshotFlow { pagerState.isScrollInProgress to pagerState.currentPage }` 在停稳时上报）与 `secondaryPage`/`secondaryCovers`（二级页盖住主界面时优先）分开存、读时合并成 `settledPage`；判定收进 `GuidePageSession.shouldAutoStart(shown, enabled, pageEnabled, settledPage)`（`settledPage` 必须等于本页，null 也算「没就绪」）。重播同一条规则：落位页变过来才开播（见下一条「重播必须有结论」）。**中途划走要立刻收尾**：pager 预组合页划走**不会 dispose**，页面侧 `DisposableEffect` 收不到，遮罩会跟着新页面继续讲上一页的内容——用 `GuidePageSession.shouldFinishOnLeave(settledPage, controller.page)` 判，命中就 `finish()`（顺带把演示改过的状态还原）。写入函数命名别用 `setPagerPage`：Kotlin 属性 `pagerPage` 的 JVM setter 与它签名相同，编译报 `Platform declaration clash`，改用 `markPagerPage` / `markSecondaryPage`。
- **`GuideOverlay` 必须挂在最外层**：遮罩要盖住底栏；放在页面内会被裁剪。
- **欢迎引导页显示期间全局关闭**（`GuideHost.enabled = false`），否则两套引导叠在一起。
- **重播要有结论，不许静默消费**（2026-11 用户反复报障「回播时因为不在对应页面或状态，无法正确按照预期播放引导」，症状是**点了重播 chip 什么都没发生、也没有任何提示**）：旧实现是「`delay(150)` → `awaitSceneSettled()` → `awaitSettledPage(3s)` → **无条件** `consume`」，于是四种失败长得一模一样——① 页面此刻不可讲（日志页 `pageEnabled = debugMode`，`ConfigManager.DEBUG_MODE` 默认 false）② 落位页迟迟不来（关设置页 280ms + 翻页 220ms，慢机更久）③ 等超时（`maxFrames` 静默返回）④ 开播瞬间一个锚点都没登记（`start()` 里 `advanceSkippingUnregistered` 直接 `finish()`）。现在收口成三条：
  - **逐帧裁决**：`GuideHost.replayVerdict(page, pageEnabled, waitedMs)` 每帧返回 `NotMine`（不是本页，一字不动）/ `Wait`（条件没齐，请求必须留着）/ `Claim`（开播）/ `Expired`（超过 `REPLAY_WAIT_MS = 8000L`）/ `Unavailable(reason)`（等下去也不会变，立刻收场）。`PageGuideEffect` 的重播 effect 用 `withFrameNanos` 累计 `waitedMs` 跑这个循环，**只有终局才 `consumeIfSettled`**——`Wait` / `NotMine` 消费请求就是又回到「请求被静默吃掉」的老路。
  - **失败必须说出来**：`GuideHost.replayNotice: ReplayNotice?`（哪一页、为什么，一次性事件）由 MainActivity 的 `snapshotFlow { guideHost.replayNotice }` 取走并 Toast（仓库无 SnackbarHost，Toast 是常规做法），随后立刻 `clearReplayNotice()`，免得用户下次进设置页被过时提示再打扰。三种原因各有文案（`OnboardingText.replayPageDisabled(label)` / `replayNavigationTimeout` / `replayNoAnchor`）。
  - **宿主级兜底**：页面侧的裁决只覆盖「目标页已经组合出来」的情况。目标页压根没进组合（被别的二级页挡住 / 渲染失败）时没有任何人认领请求，界面上依然一片安静。MainActivity 另有一条 `LaunchedEffect(guideHost, guideHost.request)` 计时 `REPLAY_WAIT_MS`，仍无人认领就按 `NAVIGATION_TIMEOUT` 收场。
  - **重播要能打断正在播的那一轮**：`host.preemptForReplay()` 在 `Claim` 分支里先 `finish()`。不这么做时 `GuidePageSession.beginStart` 会因为「已经有别的页面在播」返回 false（设置页那轮还没收尾、或同一页连点两次重播），请求被消费、什么都不播——又是一次静默失败。被 `beginStart` 挡住时**请求必须留着**，下一帧再试。
  - 回归测试在 `app/src/test/java/com/mimotts/ui/onboarding/GuideReplayVerdictTest.kt`（10 例），钉的是裁决契约与「只有三种终局才消费」；`GuideControllerTest.日志页引导步骤不依赖调试模式才能定义` 改为**扫 `LogScreen.kt` 源码**断言 `pageEnabled = debugMode`，不再断言某句文案（文案会被改，断言文案等于给自己发假绿证书）。
  - 设置页经 `onGuideReplayNavigate` 回调让 MainActivity 切 tab / 打开二级页，`GuideHost.request` 由目标页面进入组合后自行认领。
- **页面 dispose 时延迟 50ms 再收尾**：重播首页顺序是「设置页 dispose → 首页 start」，同步 `finish()` 会把紧接着启动的那轮一起干掉。`PageGuideEffect` 里自动播（delay 250ms）与重播（逐帧裁决）两条 effect 都可能先到，`startPending` 防双开——先 start 的赢，后到的只 consume（重播侧被挡时请求留着，见下条「重播要有结论」）。
- **长列表页的锚点靠 `bringIntoViewRequester` 滚进视野**（设置页是 `verticalScroll` 的 Column），不要手工算滚动偏移。
- **换步先停演示、回退先还原、打断必归零**：演示 Job 挂在页面 scope 上，`LaunchedEffect(activeKey, demoRunId)` 重启不会取消它。`PageGuideEffect` 在该 effect 开头先调 `onDemoCancel()` 再 `demonstrate(GuideDemo.None)`（None 只取消、不拍快照），页面据此清掉「请求式动画」（首页 `guidePeek` / `guideVerticalSwipe`）。页面里由请求驱动的动画必须 `try/finally + withContext(NonCancellable) { anim.snapTo(0f) }` 归零——停在半路的 `offsetX` / `swipeOffset` 会让控件「卡住」、手指接不上（用户报障「进入下一步时控件还在自己走完 / 点上一步后无法正常动作」）。`stepIndex` 变小（点「上一步」）时先 `onRestore()` 再重演；前进则保留累积状态（第 2 步切了分类，第 3 步才有克隆卡可上下滑）。
- **文案与高亮有硬口径，见文末「引导文案标准」**：改任何一步之前先读首页（`HOME_GUIDE_STEPS`）那 8 步——那是 2026-11 用户人工校订过的基准，其余页面照它对齐。
- 气泡用 `Popup` 而非 Box 偏移，避免被页面内的裁剪 / 圆角容器裁掉；优先贴在孔下方，装不下翻到上方。**孔间距与屏幕边距必须按密度换算**（`BUBBLE_HOLE_GAP` / `BUBBLE_SCREEN_MARGIN` 经 `LocalDensity.roundToPx()` 传入 `GuideBubblePositionProvider`）——写成固定像素在 3 倍屏上会缩成 4dp，气泡贴着孔、边缘顶屏。
- **孔比屏幕还高时，气泡放进孔内贴底，不要硬塞到孔外**：整块书架网格、整页列表这类大锚点，孔上下都装不下气泡；旧逻辑翻到孔上方后，气泡正好压在页头的标题与连接状态上（真机反馈「这个是不是挡住了」）。`GuideBubblePositionProvider` 现在的优先级是：孔下方 → 孔上方 → **孔内贴底**（仅当 `孔高 ≥ 气泡高 + 2×间距`）→ 居中兜底。放进孔内遮的是已经露出来的内容，孔外一个都不挡。
- **欢迎页的「从备份文件导入」必须能吞下 ZIP**：备份有两种包——纯设置/音色是 JSON，勾了「预制书」的是 ZIP（内含音频，几百 MB）。入口先读 2 字节做 `isZipPayload` 头嗅探（与设置页「备份与恢复」共用同一判定），JSON 走 `backupManager.parse(text)`，ZIP 走 `prefetchBackup.restore(stream, commit=false)` 预览 → 确认弹窗 → 重开流 `commit=true` 落盘 → `backupManager.apply` → `reloadAfterRestore()`。**禁止把整个文件当 UTF-8 读再交给 JSON 解析器**：ZIP 二进制这样解码必是乱码，用户看到的是「备份文件不是有效的 JSON」，包其实没坏（2026-11 用户实测报障）。同理不许 `readBytes()` 整包读进内存——大包 OOM
- **欢迎页定时器必须等 `uiConfig.ready`**：MainActivity 的欢迎页 LaunchedEffect 以 `LaunchedEffect(welcomeShown, uiConfig.ready)` 门控——DataStore 没加载完时默认快照把 welcome 当 false，固定 300ms 计时会让老用户也被盖欢迎页、连页面引导一起被盖（「没播完被关掉」的用户报障同源于此）。
---

# 引导文案标准（2026-11 首页人工校订版）

> 基准是 `HOME_GUIDE_STEPS` 那 8 步（`FIRST_RUN` 3 步流程 + 首页 7 步），由用户逐句改定；其余页面照它对齐。
> 写任何一步之前先读那 8 步原文，再回答一个终极问题：**新手读完这句，会不会点错、漏做一步、或者白等？**

## 1. 每页的结构

**步骤顺序 = 卡片在页面上的排列顺序**（从上往下讲）。用户的眼睛跟着滚动走，跳着讲等于让他来回找。改页面卡片顺序时必须同步改引导。**页面上每一张卡都要有一步**——漏卡比讲错更糟，用户会以为那个功能不存在（设置页曾漏了「段落历史上下文」「合成结果缓存」「关于」三张）。

`GuideControllerTest.设置页引导顺序与卡片顺序一致` 锁住这条，**期望值是从 `SettingsScreen.kt` 源码里扫 `guideAnchor(GuideAnchor.SETTINGS_*)` 的出现顺序得来的，不是手抄的列表**。2026-11 用户报障「设置页面步骤顺序是乱的」：页面把「听书背景音」挪进一排开关卡（结果缓存之后），引导还留在「备份与恢复」后面，而当时的测试把引导自己的顺序手抄成 expected，页面怎么改都绿——讲到第 6 步突然跳过这一卡、到最后才折回来。**手抄期望值等于给自己发一张假绿证书**，同类断言一律扫源码。

| 顺序 | 类型 | 锚点 | 写什么 |
|---|---|---|---|
| 1 | 整页说明 | `null` | 这页在做什么 + 能拿它干什么 |
| 2 | 首次总流程（仅首页） | `null` | ① 填 Key ② 挑音色 ③ 导入阅读 |
| 3..n | 控件步骤 | 有 | 一块功能单元一件事 |

首页 8 步，其他页 1 步整页说明 + 3~11 步控件。**整页说明每页只有一步**，同一个意思讲两遍就是浪费一次点击。

## 2. 标题：写功能，不写位置

| 好 | 坏（用户改掉的原文） |
|---|---|
| 进行实时请求合成 | 这里是首页 |
| 一键导入引擎 | 一键导入，只做一次 |
| 附加功能 | 语速在阅读里调 |
| 合成并试听 | 这只是试听 |

≤12 字，动词短语或名词短语，回答「这块能干什么」而不是「你站在哪」。

## 3. 正文：先机制，后用途

整页说明给两行——第一行「它在干什么」，第二行「你能拿它做什么」：

> 向MIMO实时请求合成文本
> 此页面可用于切换音色、导入阅读引擎

控件步骤一到两句，说清「点它会发生什么」。口语化，可以不加句号。

## 4. 必须写清真实生效条件

新手卡的从来不是按钮叫什么，而是「我改完了，什么时候生效」。首页那句就是范例：

> 选中后需**拖动阅读语速条**后生效，不用重新导入引擎

原稿写的是「选中即生效」——错的。这类条件只能从实际链路读出来（阅读的朗读事件 → 请求体 → 服务端），**不许凭印象写**，写完回代码里核一遍。

## 5. 高亮：只标「要动手的那个东西」

标粗 = 请用户伸手。所以只标这些：

| 类型 | 首页实例 |
|---|---|
| 去哪一页 | 设置页 |
| 按哪个按钮 | 保存、一键导入到阅读 APP |
| 在别的应用里选哪个值 | MiMoTTS |
| 点哪几个标签 | 预置音色 / 克隆音色、三个合成模式名 |
| 做什么手势 | 左右滑、上滑编辑、下滑删除、拖动阅读语速条 |
| 只有图标没有文字的入口 | 下载图标 |

**一律不标**：整页说明的正文、内部术语（音频长度 / 音色固化 / 实时变速）、否定式安慰（不影响 / 默认就够用）、整句（超过 5 字按句算）。

判定标准：**不标它，用户会不会点错或漏做一步。** 锚点挖孔只解决「在屏幕什么位置」，不替代「这一步要动手做什么」——没有独立锚点的图标入口照样标。

## 6. 高亮词必须是界面上的原文

- 合成模式 chip 原文是「预置音色 / 文字设计 / 音色克隆」，首页分类 pill 原文是「预置音色 / 克隆音色」。写简称（「预置」「克隆」）用户就在屏幕上找不到。
- **只有图标的按钮不能按名字标**：日志页顶栏那个复制按钮文字只存在于 `contentDescription`，正文要写「顶栏那个复制图标」，不能写「点『复制全部日志』」。
- 改文案时逐句对照 `ui/` 里的实际标签与交互，别照记忆写。

## 7. 二级页的讲法：先打开，再逐块讲

一级页上点进二级页才出现的控件（预制书的章节选择页），按「拆步」处理，不要挤在一句文案里带过：

| 步 | 锚点 | 讲什么 |
|---|---|---|
| 1 | `null` | 整页说明：书籍提前合成要什么前提 |
| 2 | `BOOK_CONNECTION` | 连接阅读取书架 |
| 3 | `BOOK_FILTER` | 找书条：搜索书名或作者、点分类切换、长按改名 |
| 4 | `BOOK_SHELF` | 书架上的书、封面下角的已预制章数 |
| 5 | `BOOK_FIRST_COVER` | 点这本书的封面进去 |
| 6 | `BOOK_IMPORT` | 一级页右下角导入球（**同层级讲完再进二级页**） |
| 7 | `BOOK_PICKER_LIST` | 点行勾选、长按标记起点 |
| 8 | `BOOK_PICKER_BATCH` | 整本 / 清空 / 跳到某章 |
| 9 | `BOOK_PICKER_VOICE` | 音色烧进音频，换了要重做 |
| 10 | `BOOK_PICKER_START` | 开始预制：选好章节和音色后点这里开工 |

**顺序一律按控件在屏幕上的上下位置排，不按「逻辑重要性」排**：找书条在书架网格上方（搜索框 → 网格），所以先讲找书条；章节列表占屏幕上半、底部控制卡是**悬浮压住列表下沿**的，所以先讲列表、再讲卡里的「整本/清空」和音色。2026-11 这两处都反着讲过，用户报障「顺序是乱的」。这条由 `GuideControllerTest.预制书引导顺序与控件上下顺序一致` 扫源码锁住（与设置页那条同源，期望值不许手抄）。

**每一步都必须有控件可指，页面挂了锚点就得有步骤消费它**：`BOOK_PICKER_START`（章节页「开始预制」按钮）从引导引擎上线起就挂在按钮上，但 `BOOK_GUIDE_STEPS` 一直只有 9 步、讲完「选预制音色」就结束，用户不知道最后要按哪个键开工；而本文档的步序表却写着 10 步，两边长期不一致。2026-11 加扫源码顺序测试时被它抓出来（期望顺序比引导多一个 key），已补第 10 步。**新挂锚点必须同步加步骤，或干脆别挂**。

**找书条（`BOOK_FILTER`）刻意不给演示**：搜索会真的把网格筛空，而演示只在**进入那一步**触发一次、前进时不还原（`GuideDemoRunner` 的 dirty 语义），后面「点封面进章节页」要框的那本书就被藏起来了。分类同理——切到某个分类，可见书目就变了。**会遮住后续步骤目标控件的演示一律不做**，宁可这一步只挖孔。

**锚点要挂在「任何状态下都在」的那层**：`BOOK_FILTER` 挂的是搜索框 + 分类行的**整行 Column**，不挂分类行本身——离线态分类恒为空、分类行根本不组合，单独挂它会被自动跳过（`BOOK_SHELF` 空态/有书两分支各挂一次是同一个道理）。

机制上有三处专门为它改过，改动前必读：

- **凡是「整个引导期间都该存在」的状态，生命周期绑 `controller.isActive`，不许挂靠某一步的演示**：演示只在**进入那一步**时触发一次，可状态要一直存在到引导结束——于是「点下一步」（目标步没演示 → 没人补建）和「点上一步」（`restore` 先清掉）都会坏。这个坑踩了三次：二级页层级（`OPEN_SUBPAGE`）、占位书（第 3 步演示创建 + restore 销毁）、气泡定位。正确写法见 `PrefetchBookContent` 的 `LaunchedEffect(guideActive, displayBooks)`：引导开始且书架为空 → 摆占位书；书架加载出来 → 占位书退场；引导结束 → 清掉。演示只管「滚动 / 切分类 / 打字」这类瞬时动作。`GuideControllerTest.演示类型只描述当步动作` 锁住这条：演示类型集合里不允许出现隐含跨步状态的成员。
- **层级同步必须独立成 effect，且 key 里带 `pendingIndex`**：层级同步原来写在演示 effect 里、只以 `(activeKey, demoRunId)` 为 key。而「待定」时 `showCurrent()` 没执行，两个值都不变 → 演示 effect 不重跑 → 二级页永远不打开 → 那一页的锚点永远登记不上 → 超时把整页步骤全跳过。用户看到的就是「从第 4 步直接跳到第 9 步」。现在拆成独立 effect、key 加 `pendingIndex`，靠 `currentStep()`（待定时已指向目标步）立刻切层级。**超时值 `GUIDE_PENDING_TIMEOUT_MS` 必须盖过二级页入场动画 + 首帧布局**，太短会在慢机上抢跑。
- **层级是声明式的，不是演示的副作用**：`GuideStep.subpage = true` 表示「这一步在二级页里」。换步时 `PageGuideEffect` 按**目标步**调 `onSubpageChange(subpage)`，前进 / 回退 / 重播走同一条路。曾经把「打开二级页」写成 `GuideDemoKind.OPEN_SUBPAGE` 的演示副作用（该枚举已随 `GuideDemo` 收成 sealed class 一并删除），结果点「上一步」时 `onRestore` 把页面关掉、而目标步正需要它开着——表现为「回退后那一步框不住控件」（真机反馈）。**页面层级永远不要交给演示去管。**
- **无锚点步骤也会跑演示**：`PageGuideEffect` 的演示 effect 曾经以 `activeKey == null` 直接 return。现在只判断「这一轮是不是本页的」。
- **锚点稍后才出现的步骤要挂起，不能当场跳过**：`next()` 遇到未登记的锚点会置 `pendingIndex` 等待，`registerAnchor` 一到位就 `resolvePending()` 接上；`PageGuideEffect` 起 `GUIDE_PENDING_TIMEOUT_MS`（2000ms）超时兜底，超时仍没有才 `skipPending()` 按老规矩跳过。**`start()` 例外**——开播时页面已布局过一轮，没有就是真没有，用 `advanceSkippingUnregistered()` 同步跳过，否则整轮会停在空白遮罩上。

四件必须配套的事：

1. **入口要挖孔**：「点封面进章节页」那一步框住**第一本书封面**（`BOOK_FIRST_COVER`），否则页面被自动切走、用户不知道刚才点了什么（真机反馈「不知道是怎么进来的」）。
2. **二级页要有入场动画**：直接 `pickerBook?.let { }` 是瞬时的，整页「啪」地换掉很硬。用 `AnimatedVisibility` 从右侧推入（280ms），退场反向；等动画播完再挖孔（`GUIDE_SUBPAGE_READY_MS = 420`），否则孔会跟着页面一起滑。
3. **占位数据要现造，且必须与真实数据同构**：引导用的占位书在阅读里不存在，`fetchChapters` 只会失败。`bookUrl` 带 `guide://` 前缀的书直接喂 `guidePlaceholderChapters()`（24 章假数据），列表才有内容可勾、可滚。它只进展示集合，不进 manager、不落盘。**注意 `LegadoChapter.index` 是 0-based**（界面序号列显示 `index + 1`）：造 1..N 会让列表整体错位一位（第 1 章前面挂序号 2）。
4. **演示必须演出文案承诺的效果**：这一步讲「点一行勾一章」，演示就得真把几行勾上（`SELECT_CHAPTERS`），让序号徽标从空心描边变主色实心；只滚动一遍，用户看到的仍是一排没反应的行（真机反馈「不见它勾选，这些列表不见得像是能勾选的样子」）。同理，任何「文案说能 X」的步骤，都要问：**演示里有 X 发生的视觉证据吗？**
5. **滚动演示要按层级分流**：`SCROLL_LIST` 曾经一律滚 `shelfScrollState`，而章节页那一步书架被二级页盖着，用户看不见——演示等于没演。现在章节页的 `listState` 提到 `PrefetchBookContent` 里（`pickerListState`），演示按「章节页开没开」决定滚哪一个。**凡是演示要操作的状态，都必须由演示方够得着**；藏在子组件内部的局部 state 一律提升。

收口：引导被跳过 / 切页 / 按返回打断时不会再有「目标步」来驱动层级，`PrefetchBookContent` 里用 `LaunchedEffect(guideHost.controller.isActive)` 兜底关掉二级页。

## 8. 演示：一步一个动作，且必须真的看得见

- 只演**纯 UI 状态**（切分类 / 滑卡片 / 滚列表 / 打字）；开关、按钮、会发请求的一律不真动。
- 一步只演一个动作（首页左右滑那步不许夹带切分类）。
- **演示必须改变被挖孔那块的内容**，否则等于没演。合成页踩过：上一步把模式切成「文字设计」，音色区变成描述输入框，这一步却还在演「轮播滚动」——没有轮播可滚，动效静默失效。
- **演示依赖的前置状态，演示自己必须先摆好**（2026-11 用户报障后立的规矩）。演示最容易死在一个前提上：它要演的那个动作，在**当前状态下本来就做不了、或者做了也看不出来**。四种形态：
  - **已经停在目标状态**：首页「两个音色来源」那步演「切到克隆分类」，用户回播时本来就停在克隆分类，`if (selectedCategory.value != target)` 直接把整段动作跳过 → 零动作。修法是**先把分类摆到相反的一侧当起点**（`HomeScreen` 的 `SelectTab` 分支），再切过去；滑块动画还得 `categoryTouched = true` 才不是 snap 瞬移（`HomeScreen.kt` 的 `indicatorSpec` 门控）。
  - **前置分类不对**：首页「卡还能上下滑」只在**克隆分类**下才有可滑的卡，分类停在预置时 `indexOfFirst { !it.builtIn }` 恒为 -1 → 静默不演。修法是演之前先切分类并等一拍（`delay(DEMO_LEAD_IN_MS)`），否则手势演在旧卡上。
  - **列表根本滚不动**：预制书「书架上的书」要滚 160 行，首启只有一本占位书，`coerceAtMost(total - 1)` 把它压回 0 → 空转。修法是按**真实可滚距离**判断（`PrefetchBookScreen.scrollGuideList`：先归零，滚不动就不滚），别为了「有动作」把内容滚出边界。
  - **会覆盖用户已经填好的内容**：合成页 / 设置页的打字演示原来无条件 `guideTypeInto`，用户填了半句会被冲掉；设置页更糟——把真实 API Key 临时显示成 `sk-xxxx`。修法是 `isBlank()` 才演。
  - 共性判据：写完「这一步演什么」，紧接着写一句「**它在什么状态下演不出来**」，然后让演示自己把那个状态摆正，或者老实不演、文案照讲。
- **先问「这个演示值不值得改用户状态」**：上面的坑最终是靠**删掉那个切模式的演示**解决的——挖孔已经圈出三个 chip，「这块能切换」不需要演；演示只挪滑块，讲的也不是「三种模式各是什么」。演示要么让用户看懂一件文案没讲清的事，要么就别做；为了「显得有动效」而动，只会连带弄坏后面几步。
- 动过的状态必须能还原（走完 / 跳过 / 切页）。

## 9. 禁区

| 禁区 | 例子 |
|---|---|
| 元叙述 | 「界面上没写，这里各演一遍」「控件正在演示」 |
| 自我贬低 | 「这里只用来试听」「真正听书不在这里」「本服务只管发声」 |
| 复读界面 | 「这里是设置」（标题栏就写着设置） |
| 解释性从句 | 「按音频长度耗时」→ 用户只关心要等多久 |

## 10. 硬指标（测试锁死）

| 约束 | 值 | 由谁锁 |
|---|---|---|
| 标题 | ≤12 字 | `GuideControllerTest.步骤文案非空且锚点互不相同` |
| 控件步正文 | ≤56 字 | 同上（2026-11 从 40 放宽：合成页「三种合成模式」要一屏讲清三个并列项，40 字只能写成电报体） |
| 整页说明正文 | ≤90 字 | 同上 + `引导步进不自动翻页，等待用户确认` |
| 字数口径 | 剔除 `**` 与换行后再数 | 同上（两处必须一致） |
| 每页首步 | `anchorKey = null` | `每个页面都以一步整页说明开头` |
| 同页锚点 | 唯一（首页 `HOME_VOICE_AREA` 允许重复 ≤3 次） | `步骤文案非空且锚点互不相同` |
| 演示前置状态 | 四处 play 分支各带铺垫（摆起点 / 先切分类 / 滚不动就不滚 / 判空才打字） | `GuideDemoPreconditionTest`（源码扫描，宽断言） |

## 11. 改完自检 5 问

1. 标题是在说「这块能干什么」，还是「你站在哪」？
2. 有没有一句「不做就不会生效」的条件被漏掉？（比如要在另一个 App 里再动一下）
3. 每个标粗词，用户是不是真的要伸手去点 / 滑 / 找？
4. 标粗的词在屏幕上打得出来吗？（只有图标的，要改写成位置描述）
5. 这一步的演示，会不会因为上一步改过状态而看不见？
