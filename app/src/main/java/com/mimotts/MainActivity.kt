@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.mimotts

import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import com.mimotts.core.AnnouncementClient
import com.mimotts.core.CrashHandler
import com.mimotts.core.ConfigManager
import com.mimotts.core.LogManager
import com.mimotts.core.UpdateCheckResult
import com.mimotts.service.TtsForegroundService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.mimotts.ui.designsystem.LocalPagerScrolling
import com.mimotts.ui.designsystem.SecondaryPageEasing
import com.mimotts.ui.designsystem.SecondaryPageExitEasing
import com.mimotts.ui.designsystem.applyPose
import com.mimotts.ui.designsystem.behindDim
import com.mimotts.ui.designsystem.rememberSecondaryPageTransition
import com.mimotts.ui.designsystem.secondaryPageCloseSpec
import com.mimotts.ui.designsystem.secondaryPageOpenSpec
import com.mimotts.ui.designsystem.transitionPose
import kotlinx.coroutines.withContext
import com.mimotts.ui.announcement.UpdateDialog
import com.mimotts.ui.book.PrefetchBookContent
import com.mimotts.ui.crash.CrashDialog
import com.mimotts.ui.log.LogContent
import com.mimotts.ui.home.HomeContent
import com.mimotts.ui.preview.MainBottomNavigation
import com.mimotts.core.OnboardingPage
import com.mimotts.text.OnboardingText
import com.mimotts.ui.onboarding.GuideHost
import com.mimotts.ui.onboarding.GuideOverlay
import com.mimotts.ui.onboarding.REPLAY_WAIT_MS
import com.mimotts.ui.onboarding.ReplayRejection
import com.mimotts.ui.onboarding.WelcomeOnboardingScreen
import com.mimotts.ui.preview.theme.MiMoTTSTheme
import com.mimotts.ui.settings.AboutScreen
import com.mimotts.ui.settings.BackupRestoreScreen
import com.mimotts.ui.settings.BackgroundAudioSettingsScreen
import com.mimotts.ui.settings.SettingsScreen
import com.mimotts.ui.settings.StyleControlScreen
import com.mimotts.ui.settings.StorageManagementScreen
import com.mimotts.ui.synthesis.SynthesisContent

class MainActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_SHOW_SETTINGS = "extra_show_settings"
    }

    internal var pendingShowSettings = false
    private var announcementClient: AnnouncementClient? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        // 启动画面（Android 12+ SplashScreen）与 Compose 首帧之前的窗口背景都在
        // DataStore 读出来之前就画好了，只能靠静态主题决定深浅。这里用主题的同步镜像
        // 选「深/浅」两个静态启动主题——深色模式下启动遮罩才不会是白的。
        // 必须在 super.onCreate 之前调用，AppCompat 才能用上这份主题。
        val configManager = (application as MiMoTTSApplication).configManager
        val bootDark = configManager.themeDarkBootSnapshot() ?: isSystemNightMode()
        setTheme(if (bootDark) R.style.Theme_MiMoTTS_Dark else R.style.Theme_MiMoTTS)

        super.onCreate(savedInstanceState)

        // 调试模式联动已收口进 LogManager.init（监听 ConfigManager.debugMode）

        // 使用 Application 级别的单例公告客户端
        announcementClient = (application as MiMoTTSApplication).announcementClient

        val showSettingsFromIntent = intent.getBooleanExtra(EXTRA_SHOW_SETTINGS, false)

        // 崩溃/异常退出标记只在这里读一次：它们是 SharedPreferences 查询，
        // 直接写在组合里等于每次重组都查一遍（主题插值期间会重组几十次）。
        // 只在「全新创建」时读：旋屏重建不该再弹一次。
        // 异常退出结论走 consume（由 Application.onCreate 在置位之前快照），读过即清，
        // 否则进程内任何一次 Activity 重建都会把同一个结论再弹一遍。
        val hadCrash = savedInstanceState == null && CrashHandler.hasCrash()
        val hadUncleanExit = savedInstanceState == null && CrashHandler.consumePreviousSessionUnclean()

        setContent {
            // 主题跟随设置项，不再跟随系统深色模式；出厂浅色。
            // 读**热**快照（不是冷 Flow）：冷 Flow 的 collectAsState(initial = null)
            // 在每次重组/切页时都从 null 起步，等 DataStore 读回来才跳到真值——
            // 整页控件会集体闪一下。热流首帧即真值。
            val uiConfig by configManager.uiSnapshot.collectAsState()

            // 主题值还没从 DataStore 读出来时先不画界面（露出的是 windowBackground）：
            // 否则会先按浅色画一帧、读出来后整屏渐变成深色——切换过渡不该出现在冷启动。
            // 窗口背景色已由上面的 setTheme 选好静态主题，MiMoTTSTheme 的 SideEffect
            // 之后跟随配色（含过渡中的中间色）同步。
            // 这是**冷启动唯一**的等待点：读盘完成后 themeDark 恒为非 null，
            // 此后切 tab / 开二级页都是首帧即真值，不会再闪。
            val isDark = uiConfig.themeDark ?: return@setContent

            MiMoTTSTheme(darkTheme = isDark) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    MiMoTTSApp(
                        hasUncleanExit = hadUncleanExit,
                        hasCrashLog = hadCrash,
                        initialShowSettings = showSettingsFromIntent,
                        announcementClient = announcementClient
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_SHOW_SETTINGS, false)) {
            pendingShowSettings = true
        }
    }

    /**
     * 用户正常离开（返回键退出 / 切到别的 App）时清掉「上次异常退出」标记。
     *
     * 标记由 `CrashHandler.beginSession()` 在启动时置位，只有崩溃处理器会把它清零；
     * 界面层不在正常离开时清，下次启动就会把「正常退出」当成「异常退出」。
     *
     * 挂在 `onStop` 而不是 `onDestroy`：进程被杀时 `onStop` 已经走过（标记已清），
     * 而被系统回收的前台崩溃不会走 `onStop`，标记留着才能报出来。
     * 配置变更（横竖屏）不算离开。
     */
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) CrashHandler.clearRunning()
    }

    /**
     * 回到前台时重新置位「运行中」标记。
     *
     * 必须与 [onStop] 的清除成对出现：进程启动时 [CrashHandler.beginSession] 置过一次，
     * 但用户切出去（`onStop` 清除）再切回来并不会重新走 `onCreate`，标记就一直是 false，
     * 此后在前台被系统杀掉反而检测不到。`onStart` 补齐这一半。
     */
    override fun onStart() {
        super.onStart()
        CrashHandler.markRunning()
    }

    /**
     * 从最近任务划掉 / 返回键退出这条路径也要清标记。
     *
     * `onStop` 覆盖「切到别的 App」，但「在最近任务里划掉」不保证先走 `onStop`，
     * 只保证 `onDestroy(isFinishing = true)`。两处都清，误报才只剩「真的在前台被
     * 系统杀掉」这一种——那正是要提示的场景。
     */
    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) CrashHandler.clearRunning()
    }

    /**
     * 系统是否处于夜间模式——**只用于启动那一刻的兜底上色**，不参与任何界面配色。
     *
     * 主题镜像还没有值（首装、或从没有镜像的旧版本升级上来）时，系统启动画面用的是
     * `values-night` 资源（跟系统走），窗口底色也先跟它保持一致，衔接处才不会闪一块白；
     * 下一次冷启动镜像已被 [ConfigManager.syncThemeBootSnapshot] 回填，就完全按应用主题走。
     */
    private fun isSystemNightMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
}

/** 启动 TTS 前台服务 */
private fun startTtsForegroundService(context: android.content.Context) {
    val intent = Intent(context, TtsForegroundService::class.java).apply {
        action = TtsForegroundService.ACTION_START
    }
    ContextCompat.startForegroundService(context, intent)
}

@Composable
fun MiMoTTSApp(
    hasUncleanExit: Boolean = false,
    hasCrashLog: Boolean = false,
    initialShowSettings: Boolean = false,
    announcementClient: AnnouncementClient? = null
) {
    var showSettings by remember { mutableStateOf(initialShowSettings) }
    var showLog by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    var showBackgroundAudio by remember { mutableStateOf(false) }
    var showStyleControl by remember { mutableStateOf(false) }
    var showStorage by remember { mutableStateOf(false) }
    var showBackupRestore by remember { mutableStateOf(false) }
    // 两个标记都由调用方在组合外读好传进来：这里直接查 SharedPreferences 的话，
    // 主题插值那 320ms 里几十次重组会各查一遍。
    // 用 rememberSaveable：旋屏重建后标记已经不再读取（见 MainActivity.onCreate），
    // 状态必须跟着保存下来，否则弹窗会莫名其妙消失。
    var showCrashDialog by rememberSaveable { mutableStateOf(hasUncleanExit || hasCrashLog) }
    // 预制书 tab 的章节选择页打开时隐藏底栏（由 PrefetchBookContent 回调）
    var showBookPicker by remember { mutableStateOf(false) }
    var selectedTab by remember { mutableIntStateOf(1) }
    // 手势切 tab 时选择页随页面销毁而关闭，但其回调不再触发，这里显式复位底栏可见性
    LaunchedEffect(selectedTab) { showBookPicker = false }
    var updateResult by remember { mutableStateOf<UpdateCheckResult?>(null) }
    var dismissedVersion by remember { mutableStateOf<String?>(null) }

    val activity = LocalContext.current as? MainActivity
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val configManager = remember { (context.applicationContext as MiMoTTSApplication).configManager }
    val scope = rememberCoroutineScope()

    // 应用首次启动欢迎引导
    val uiConfig by configManager.uiSnapshot.collectAsState()
    val welcomeShown = uiConfig.onboarding[OnboardingPage.WELCOME]
    var showWelcomeOnboarding by remember { mutableStateOf(false) }

    // 页面级新手引导宿主：挂在最外层，遮罩才能盖住底栏
    // 欢迎引导页显示期间关闭，避免两套引导叠在一起
    val guideHost = remember { GuideHost() }
    // 放行条件是声明式的，不能用「showWelcomeOnboarding 变化时翻转」：
    // 首次启动用户 ready 一到，首页引导 250ms 后就自动开播，而欢迎页定时器
    // 是 300ms——翻转式开关拦不住已经开播的那轮，欢迎页盖顶、气泡叠上来。
    // ready（DataStore 没读完不判 welcome）&& welcomeShown（首次用户走完欢迎页
    // 才翻真）&& 欢迎页不在显示中——三者同时成立才允许页面引导开播。
    val guideEnabled = uiConfig.ready && welcomeShown && !showWelcomeOnboarding
    LaunchedEffect(guideEnabled) { guideHost.enabled = guideEnabled }

    // 重播被拒时给一句明确的话。
    //
    // 重播以前是「点了没反应」：请求被静默消费，遮罩不出现，用户不知道发生了什么
    // （日志页没开调试模式时尤其明显——页面切过去了，什么都不播）。
    // 现在页面判定讲不了会写 replayNotice，这里取走并提示，然后立刻清空，
    // 免得用户下次进设置页又被一句过时的话打扰。
    LaunchedEffect(guideHost) {
        snapshotFlow { guideHost.replayNotice }.collect { notice ->
            if (notice == null) return@collect
            val message = when (notice.reason) {
                ReplayRejection.PAGE_DISABLED -> OnboardingText.replayPageDisabled(notice.page.label)
                ReplayRejection.NAVIGATION_TIMEOUT -> OnboardingText.replayNavigationTimeout
                ReplayRejection.NO_ANCHOR -> OnboardingText.replayNoAnchor
            }
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            guideHost.clearReplayNotice()
        }
    }

    // 重播请求的寿命由宿主负责，不交给「碰巧被组合出来的页面」。
    //
    // 页面侧的逐帧裁决只能覆盖「目标页已经组合出来」的情况。若目标页压根没进入组合
    // （导航被别的二级页挡住、页面渲染失败），就没有任何人认领这个请求——它既不会开播，
    // 也不会被消费，界面上还是一片安静，正是用户报的那个症状。
    // 这里补一道宿主级兜底：超时仍无人认领，就当作导航失败明确收场。
    LaunchedEffect(guideHost, guideHost.request) {
        val pending = guideHost.request ?: return@LaunchedEffect
        delay(REPLAY_WAIT_MS)
        if (guideHost.request == pending) {
            guideHost.consume(pending)
            guideHost.rejectReplay(pending, ReplayRejection.NAVIGATION_TIMEOUT)
        }
    }
    LaunchedEffect(welcomeShown, uiConfig.ready) {
        // 首次启动欢迎引导不受构建类型控制：已成熟，debug / release 都展示。
        // 必须等 DataStore 读出来（ready）才开始计时：否则冷启动首帧默认快照把
        // welcome 当成 false，300ms 后老用户也被盖一层欢迎页——盖住的还有
        // 自动开播的页面引导，用户看到的就是「没播完被关掉」。
        if (uiConfig.ready) {
            if (!welcomeShown) {
                delay(300)
                showWelcomeOnboarding = true
            } else {
                // 非首次启动：直接启动前台服务；首次用户走完欢迎页后
                // welcomeShown 落盘翻真，本 effect 随之重启也走这条
                startTtsForegroundService(context)
            }
        }
    }

    // 检查更新：引导完成后才开始监听，避免更新弹窗在引导页前弹出
    DisposableEffect(lifecycleOwner, announcementClient, showWelcomeOnboarding) {
        val client = announcementClient
        // 引导页显示中不检查更新
        if (showWelcomeOnboarding) {
            onDispose { }
        } else {
            val updateJob = client?.let {
                lifecycleOwner.lifecycleScope.launch {
                    it.lastResult.collect { result ->
                        if (result?.hasNewVersion == true && result.version != dismissedVersion) {
                            updateResult = result
                            // 当前版本已是最新版时的「本次更新内容」只弹一次，记录后不再重复
                            if (result.showChangesOnly) it.markChangelogShown(result.version)
                        }
                    }
                }
            }

            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    if (activity?.pendingShowSettings == true) {
                        showSettings = true
                        activity.pendingShowSettings = false
                    }
                }
                if (event == Lifecycle.Event.ON_CREATE) {
                    // 应用启动时触发一次检查，结果会通过 lastResult 回调给 UI
                    client?.let {
                        lifecycleOwner.lifecycleScope.launch {
                            try {
                                val currentVersion = context.packageManager
                                    .getPackageInfo(context.packageName, 0)
                                    .versionName ?: "1.0.0"
                                val fingerprint = it.generateDeviceFingerprint()
                                it.checkForceUpdate(currentVersion, fingerprint)
                            } catch (e: Exception) {
                                LogManager.e("Announcement", "检查更新失败", e)
                            }
                        }
                    }
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                updateJob?.cancel()
            }
        }
    }

    // 显示更新对话框
    updateResult?.let { result ->
        UpdateDialog(
            updateResult = result,
            onUpdateClick = { url ->
                if (url != null) {
                    // 打开下载链接
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    context.startActivity(intent)
                }
                dismissedVersion = updateResult?.version
                updateResult = null
            },
            onDismiss = {
                dismissedVersion = updateResult?.version
                updateResult = null
            }
        )
    }

    if (showCrashDialog) {
        CrashDialog(onDismiss = { showCrashDialog = false })
    }

    // 保存各 tab 的 rememberSaveable 状态，切换 tab 后恢复
    val saveableStateHolder = rememberSaveableStateHolder()

    // 任一二级页（设置 / 日志 / 关于 / 背景音 / 风格控制 / 存储 / 备份恢复 /
    // 章节选择）打开时的共同状态：底栏要隐藏，横向滑动也不能再切底层 tab
    val anySecondaryPage = showSettings || showLog || showAbout ||
        showBackgroundAudio || showStyleControl || showStorage || showBackupRestore || showBookPicker

    // ---------- 二级页推入/滑出转场 + 预测式返回跟手动画 ----------
    // 只有「主界面 ↔ 二级页」这一层边界走卡片转场；二级页叠二级页（如 设置→日志）
    // 沿用旧的瞬时切换。前层内容由 currentSecondaryKey 锁定，滑出动画播完才翻
    // 布尔值，页面不会在动画中途消失。
    // 章节选择页（showBookPicker）的边界在预制书 tab 内部：主界面与其同层，渲染
    // 归 PrefetchBookContent 自管，这里只参与 anySecondaryPage（底栏隐藏等）。
    val transition = rememberSecondaryPageTransition()
    val secondaryKey: Int? = when {
        showStorage -> 45
        showBackupRestore -> 6
        showStyleControl -> 9
        showAbout -> 8
        showBackgroundAudio -> 7
        showLog -> 5
        showSettings -> 4
        else -> null
    }
    var currentSecondaryKey by remember { mutableStateOf<Int?>(null) }
    // 当前叠了几层二级页：>1 说明底下还有父页（如 设置→存储管理），返回只弹回父页
    fun openSecondaryCount(): Int = listOf(
        showSettings, showLog, showBackupRestore, showBackgroundAudio,
        showAbout, showStyleControl, showStorage,
    ).count { it }
    // 转场动画进行期间告诉引导宿主「场景还在动」，让它别在这时候开播：
    // 半路登记到的锚点坐标会永久留在缓存里（graphicsLayer 平移不触发 onGloballyPositioned）
    LaunchedEffect(transition, guideHost) {
        snapshotFlow { transition.progress.isRunning }
            .collect { guideHost.setBusy("secondary", it) }
    }
    // 台前的二级页也告诉引导宿主：它盖在主界面上面，底下那些页此刻都不算「落位」。
    // 只有设置页与日志页有引导；其余二级页（风格控制等）没有，写 null 就是「谁都别播」。
    LaunchedEffect(currentSecondaryKey, guideHost) {
        val page = when (currentSecondaryKey) {
            4 -> OnboardingPage.SETTINGS
            5 -> OnboardingPage.LOG
            else -> null
        }
        guideHost.markSecondaryPage(page, covers = currentSecondaryKey != null)
    }
    LaunchedEffect(secondaryKey) {
        when {
            // 新二级页打开：推入动画（若正有关闭动画在收尾，animateTo 会自然接续）
            secondaryKey != null -> {
                currentSecondaryKey = secondaryKey
                // 先让新页面完成首帧组合/布局（此刻它还在屏外），再启动位移动画：
                // 否则二级页首次组合的开销会挤进动画头几帧，起步明显顿一下
                withFrameNanos { }
                transition.animateOpen(secondaryPageOpenSpec())
            }
            // 全部关闭：滑出动画播完再清前层内容
            currentSecondaryKey != null -> {
                transition.animateClosed(secondaryPageCloseSpec())
                currentSecondaryKey = null
            }
        }
    }
    // 关闭动作统一收口：先翻布尔值（底栏/主界面立即就位），滑出动画由上面的
    // LaunchedEffect 统一播。closePage 写对应布尔；
    // StyleControlScreen 的草稿落盘由它自己的 DisposableEffect(currentVoiceId)
    // onDispose 完成，这里不需要补 flush。
    fun closePage(key: Int) {
        when (key) {
            4 -> showSettings = false
            5 -> showLog = false
            6 -> showBackupRestore = false
            7 -> showBackgroundAudio = false
            8 -> showAbout = false
            9 -> showStyleControl = false
            45 -> showStorage = false
        }
    }
    // 关闭时先翻布尔：底栏与主界面立即就位，滑出动画统一交给下面的
    // LaunchedEffect(secondaryKey) 播。这样堆叠页关闭（如 日志→设置）时
    // secondaryKey 仍非空，走的是「瞬时切换」而不是先飞回主界面再推入。
    val closeCurrent: () -> Unit = closeCurrentImpl@{
        val key = currentSecondaryKey ?: return@closeCurrentImpl
        closePage(key)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        GuideOverlay(host = guideHost) {
            // 底栏不再放 Scaffold 的 bottomBar 槽位：改由「后层」（主界面）自己持有，
            // 二级页卡片直接盖在它上面。否则 AnimatedVisibility 退场期间 Scaffold 的
            // paddingValues 仍按底栏全高保留、动画结束才瞬间归零，前层卡片就会先垫出
            // 一条黑带再突然长好（真机已复现）。窗口非 edge-to-edge，paddingValues
            // 恒为 0（系统栏由窗口消化），这里直接忽略。
            Scaffold { _ ->
                // 主界面三个 tab 的横滑跟手翻页由后层 HorizontalPager 负责，这里不再
                // 手搓位移阈值判定；二级页打开时 pager 的 userScrollEnabled 会关掉。
                Box(modifier = Modifier.fillMaxSize()) {
                // 页面层级序号：越大表示层级越深，用于决定滑动方向
                // ---------- 后层：主界面（始终组合，转场露出时可见） ----------
                // 固定按 selectedTab 渲染，与二级页状态无关——转场期间二级页布尔已置
                // true，若按 screenOrder 渲染底层会落进错误的分支。SaveableStateProvider
                // 的 key 沿用旧 screenOrder-1 的取值（1/2/3-1 == selectedTab），主界面
                // 状态不因这次改造丢失。
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            // 后层：被二级页盖住时向左做 22% 视差位移并压暗，露出时复位
                            val pose = transitionPose(
                                progress = transition.progress.value,
                                isFront = false,
                                containerWidthPx = size.width,
                            )
                            applyPose(pose)
                        }
                ) {
                    // 主界面内容与底栏同属后层：底栏不参与 Scaffold 的布局 padding，
                    // 前层卡片盖上来时整层一起被遮住，转场期间没有任何 padding 突变。
                    // 章节选择页（showBookPicker）不在前层里且要占满整屏，沿用旧的
                    // 瞬时隐藏底栏行为。
                    Column(modifier = Modifier.fillMaxSize()) {
                        // 三个主页面放进 HorizontalPager：手指横滑跟手翻页（松手按速度/距离
                        // 决定翻页或回弹），落定后把 pager 当前页同步回 selectedTab；
                        // 底栏点击、引导跳转改 selectedTab 时则让 pager 平滑滚过去。
                        val pagerState = rememberPagerState(
                            initialPage = selectedTab,
                            pageCount = { 3 }
                        )
                        LaunchedEffect(selectedTab) {
                            if (pagerState.currentPage != selectedTab) {
                                // 落位动画越久，「手指按下被翻页吃掉」的死窗口越久
                                // （见 HorizontalPager 处 flingBehavior 的注释），所以这里
                                // 不用 PagerState 默认的 StiffnessMediumLow 弹簧（≈450ms），
                                // 改成 220ms 定长缓动
                                pagerState.animateScrollToPage(
                                    selectedTab,
                                    animationSpec = tween(
                                        durationMillis = 220,
                                        easing = FastOutSlowInEasing
                                    )
                                )
                            }
                        }
                        // tab 翻页也是位移动画：翻页途中开播同样会登记到半路坐标
                        LaunchedEffect(pagerState, guideHost) {
                            snapshotFlow { pagerState.isScrollInProgress }
                                .collect { guideHost.setBusy("pager", it) }
                        }
                        // 告诉引导宿主「台前是哪个主页面」：离屏页被 pager 预组合着，
                        // 它的引导 effect 同样活着、同样有 250ms 延迟，不收口就会抢先开播
                        // （真机：停在实时页，播的却是合成页第 1 步）。
                        // 只在**停稳后**才写：翻页途中不认任何一页（用户拍板用落位页口径），
                        // 而拖一下又弹回原页时页面不变，那一轮引导不受影响。
                        LaunchedEffect(pagerState, guideHost) {
                            snapshotFlow { pagerState.isScrollInProgress to pagerState.currentPage }
                                .collect { (scrolling, page) ->
                                    if (!scrolling) guideHost.markPagerPage(page.toOnboardingPage())
                                }
                        }
                        LaunchedEffect(pagerState) {
                            // 只在滚动完全停下后才回写 selectedTab：拖动中途就写会让整棵
                            // 界面（底栏/引导/配置快照）在手指还在动时重组，真机表现为卡顿
                            snapshotFlow { pagerState.isScrollInProgress to pagerState.currentPage }
                                .collect { (scrolling, page) ->
                                    if (!scrolling && selectedTab != page) selectedTab = page
                                }
                        }
                        // 落位动画期间的点击兜底：pager 会在 Initial 阶段吃掉 DOWN，
                        // IconButton 的 clickable 收不到（见下方 flingBehavior 注释）。
                        // 页内顶栏按钮通过 Modifier.tapWhileScrolling 消费这个 Local
                        // 做自行判定的兜底点击。传 lambda：指针协程里按需读快照，不触发重组。
                        CompositionLocalProvider(
                            LocalPagerScrolling provides { pagerState.isScrollInProgress }
                        ) {
                        HorizontalPager(
                            state = pagerState,
                            modifier = Modifier.weight(1f),
                            // 相邻页提前组合好，避免手指一划才首次组合目标页（重页面会掉帧）
                            beyondBoundsPageCount = 1,
                            userScrollEnabled = !anySecondaryPage,
                            // 翻页落位（松手后滑到整页）用 220ms 定长缓动，不用默认
                            // StiffnessMediumLow 弹簧。原因：Scrollable 在 isScrollInProgress
                            // 为真时以 startDragImmediately=true 启动拖拽
                            // （foundation 1.5.4 Scrollable.kt:282 / :508），而它是在
                            // PointerEventPass.Initial 就 consume 掉 DOWN
                            // （Draggable.kt:471-476）——子级按钮的 clickable 在 Main 阶段
                            // awaitFirstDown(requireUnconsumed = true) 拿不到未消费的 DOWN，
                            // 于是落位动画期间的点击全部失效、表现为「点一下只是把翻页停住」。
                            // 这个吞点击是 Compose 标准行为、关不掉，只能缩短动画来缩死窗口。
                            // 弹簧看似 450ms，实际要爬到 0.01px 才算结束（≈600ms 一直是
                            // isScrollInProgress），而定长 tween 到点即结束。
                            // 缓动取 LinearOutSlowIn：起手保留手指速度（弹簧也带初速），
                            // 全程只减速，接得上前一帧；FastOutSlowIn 零初速起步会「顿一下」。
                            flingBehavior = PagerDefaults.flingBehavior(
                                state = pagerState,
                                snapAnimationSpec = tween(
                                    durationMillis = 220,
                                    easing = LinearOutSlowInEasing
                                )
                            ),
                        ) { page ->
                            // 每页单独一层 RenderNode：翻页只改图层位置，不重录整页内容
                            // （整页没有图层时，pager 每移动一像素父层都要重录全部页面，
                            // 真机实测单帧 75-90ms，翻页必卡）
                            Box(modifier = Modifier.fillMaxSize().graphicsLayer()) {
                            saveableStateHolder.SaveableStateProvider(key = page) {
                                when (page) {
                                    0 -> SynthesisContent(
                                        onNeedSetApiKey = { showSettings = true }
                                    )
                                    1 -> HomeContent(
                                        onSettingsClick = { showSettings = true },
                                        onLogClick = { showLog = true },
                                        onNeedSetApiKey = { showSettings = true },
                                        announcementClient = announcementClient
                                    )
                                    else -> PrefetchBookContent(
                                        onPickerVisibilityChange = { showBookPicker = it },
                                        // 任务因 API Key 缺失/无效中止时，任务条「去设置」直达设置页
                                        onNeedSetApiKey = { showSettings = true },
                                    )
                                }
                            }
                            }
                        }
                        }
                        if (!showBookPicker) {
                            MainBottomNavigation(
                                selectedIndex = selectedTab,
                                onItemSelected = { selectedTab = it }
                            )
                        }
                    }
                    // 压暗遮罩：叠在后层内容之上、前层之下，强度随转场进度变化。
                    // 用 graphicsLayer 的 alpha 驱动，只重绘不重组，避免每帧重组整棵树。
                    // 注意 graphicsLayer 必须在 background 之前：修饰符从左到右由外到内，
                    // background 排在图层外侧时画不进图层，alpha 对它无效（会变成整屏纯黑）。
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .graphicsLayer { alpha = behindDim(transition.progress.value) }
                            .background(Color.Black)
                    )
                }

                // ---------- 前层：二级页卡片（转场期间与主界面同帧渲染） ----------
                val frontKey = currentSecondaryKey
                if (frontKey != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                // 前层：整幅从右侧滑入/滑出，跟手时位移等于手指行程
                                val pose = transitionPose(
                                    progress = transition.progress.value,
                                    isFront = true,
                                    containerWidthPx = size.width,
                                )
                                applyPose(pose)
                            }
                            .background(MaterialTheme.colorScheme.background)
                            .pointerInput(Unit) {
                                // 转场期间前层挡住主界面的横滑切 tab
                            }
                    ) {
                        // 二级页按「栈」渲染：所有已打开的页面都保持组合，父页垫在下面。
                        // 弹回（存储管理→设置）时只是上层滑走、直接露出父页——父页不会
                        // 被销毁重建（设置页首帧录制实测 76ms，重建必卡）。
                        // 层级固定按 secondaryKey 的优先级：设置在最底、存储管理在最上。
                        val secondaryContent: @Composable (Int) -> Unit = { key ->
                        when (key) {
                            45 -> StorageManagementScreen(
                                onBackClick = closeCurrent
                            )
                            6 -> BackupRestoreScreen(
                                onBackClick = closeCurrent
                            )
                            9 -> StyleControlScreen(
                                onBackClick = closeCurrent
                            )
                            8 -> AboutScreen(
                                onBackClick = closeCurrent,
                                announcementClient = announcementClient
                            )
                            7 -> BackgroundAudioSettingsScreen(
                                onBackClick = closeCurrent
                            )
                            5 -> LogContent(
                                onBackClick = closeCurrent
                            )
                            4 -> SettingsScreen(
                                onBackClick = closeCurrent,
                                onLogClick = { showLog = true },
                                onAboutClick = { showAbout = true },
                                onBackgroundAudioClick = { showBackgroundAudio = true },
                                onStyleControlClick = { showStyleControl = true },
                                onStorageClick = { showStorage = true },
                                onBackupRestoreClick = { showBackupRestore = true },
                                // 「新手引导」卡重放：先把目标页面切到前台，它进入组合后自己认领请求
                                // （目标页不在组合中时请求无处可播）
                                onGuideReplayNavigate = { page ->
                                    when (page) {
                                        // 就在本页，保持设置页不动直接播
                                        OnboardingPage.SETTINGS -> Unit
                                        OnboardingPage.SYNTHESIS -> { showSettings = false; selectedTab = 0 }
                                        OnboardingPage.HOME -> { showSettings = false; selectedTab = 1 }
                                        OnboardingPage.BOOK -> { showSettings = false; selectedTab = 2 }
                                        OnboardingPage.LOG -> { showSettings = false; showLog = true }
                                        // 欢迎引导不在重播清单里（OnboardingPage.replayable）
                                        OnboardingPage.WELCOME -> Unit
                                    }
                                }
                            )
                        }
                        }
                        // 叠层页（下面还有父页）才播内容级滑入/滑出；主界面→二级页的
                        // 整层进出由外层负责，这里不重复动
                        val contentEnter = if (openSecondaryCount() >= 2) {
                            slideInHorizontally(tween(300, easing = SecondaryPageEasing)) { it }
                        } else {
                            EnterTransition.None
                        }
                        val contentExit = if (openSecondaryCount() >= 1) {
                            slideOutHorizontally(tween(260, easing = SecondaryPageExitEasing)) { it }
                        } else {
                            ExitTransition.None
                        }
                        SecondaryPageSlot(4, showSettings, saveableStateHolder, contentEnter, contentExit) { secondaryContent(4) }
                        SecondaryPageSlot(5, showLog, saveableStateHolder, contentEnter, contentExit) { secondaryContent(5) }
                        SecondaryPageSlot(7, showBackgroundAudio, saveableStateHolder, contentEnter, contentExit) { secondaryContent(7) }
                        SecondaryPageSlot(8, showAbout, saveableStateHolder, contentEnter, contentExit) { secondaryContent(8) }
                        SecondaryPageSlot(9, showStyleControl, saveableStateHolder, contentEnter, contentExit) { secondaryContent(9) }
                        SecondaryPageSlot(6, showBackupRestore, saveableStateHolder, contentEnter, contentExit) { secondaryContent(6) }
                        SecondaryPageSlot(45, showStorage, saveableStateHolder, contentEnter, contentExit) { secondaryContent(45) }
                    }
                }

                // ---------- 中央预测式返回手势处理 ----------
                // 让位规则：欢迎引导 > 页面引导（GuideOverlay 自带 BackHandler 优先级
                // 更高，因为组合顺序更早）> 二级页（跟手转场）> 不拦（系统退出）。
                // 手势进度由 PredictiveBackHandler 的 Flow 给出，直接驱动转场状态机；
                // 正常结束=越过提交阈值，飞出收尾；取消（CancelledException）=弹回，
                // 弹回动画要在 NonCancellable 里跑，否则协程已取消动画根本不执行。
                if (frontKey != null && !showWelcomeOnboarding) {
                    PredictiveBackHandler(enabled = !guideHost.controller.shouldRender) { progress ->
                        // 二级页叠二级页（设置→存储管理）：底下还有父页，返回只弹回父页。
                        // 这种情况不跟手、也不播整层飞出，交给前层内容的弹回转场，
                        // 否则会「先退回首页、再把设置推入」，动画完全错位。
                        val stacked = openSecondaryCount() > 1
                        try {
                            if (!stacked) transition.beginGesture()
                            // collect 正常结束（Flow 完成）= 手势越过提交阈值。
                            // 顶层页先从当前跟手进度播完飞出，再翻页面布尔值；若先翻布尔、
                            // 再等 LaunchedEffect 起动画，松手瞬间会停 1-2 帧，手感发涩。
                            progress.collect { event ->
                                if (!stacked) transition.updateGesture(event.progress)
                            }
                            if (!stacked) transition.animateClosed(secondaryPageCloseSpec())
                            closeCurrent()
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            // 手势取消：弹回
                            if (!stacked) {
                                withContext(kotlinx.coroutines.NonCancellable) {
                                    transition.endGestureToCancel()
                                }
                            }
                            throw e
                        }
                    }
                }
                }
            }

            // 应用首次启动欢迎引导页（最顶层）
            if (showWelcomeOnboarding) {
                WelcomeOnboardingScreen(
                    configManager = configManager,
                    onFinished = {
                        showWelcomeOnboarding = false
                        scope.launch { configManager.setOnboardingShown(OnboardingPage.WELCOME) }
                    }
                )
            }
        }
    }
}

/**
 * pager 页号 → 引导页身份（底栏顺序：合成 0 / 实时 1 / 预制书 2）。
 *
 * 与 pager item 分发（`0 -> SynthesisContent`、`1 -> HomeContent`、`else -> PrefetchBookContent`）
 * 必须同源；放这里而不是塞进 when 分支里，是因为引导宿主需要知道「此刻台前是哪一页」，
 * 而它拿不到 pager 的内部状态。
 */
private fun Int.toOnboardingPage(): OnboardingPage? = when (this) {
    0 -> OnboardingPage.SYNTHESIS
    1 -> OnboardingPage.HOME
    2 -> OnboardingPage.BOOK
    else -> null
}

/**
 * 二级页栈里的一层：已打开的页面保持组合，父页垫在下面。
 *
 * 弹回时只是上层滑走、直接露出父页，父页不必重新组合/录制显示列表
 * （设置页首帧录制实测 76ms，重建必卡）；整层进出由外层前层负责，
 * 这里只处理叠层之间的内容级滑入/滑出。
 */
@Composable
private fun SecondaryPageSlot(
    key: Int,
    visible: Boolean,
    stateHolder: SaveableStateHolder,
    enter: EnterTransition,
    exit: ExitTransition,
    content: @Composable () -> Unit,
) {
    AnimatedVisibility(visible = visible, enter = enter, exit = exit) {
        // 每页单独一层 RenderNode：滑动只改图层位置，不重录整页内容
        Box(Modifier.fillMaxSize().graphicsLayer()) {
            stateHolder.SaveableStateProvider(key) { content() }
        }
    }
}
