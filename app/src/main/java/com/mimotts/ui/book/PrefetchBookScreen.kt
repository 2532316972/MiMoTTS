package com.mimotts.ui.book

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimotts.MiMoTTSApplication
import com.mimotts.core.LogManager
import com.mimotts.core.VoiceCloneManager
import com.mimotts.core.VoiceDisplayNameResolver
import com.mimotts.core.prefetch.LegadoWebClient
import com.mimotts.core.prefetch.PrefetchBookInfo
import com.mimotts.core.prefetch.PrefetchChapterStatus
import com.mimotts.core.prefetch.ShelfState
import com.mimotts.core.prefetch.PrefetchBookManager
import com.mimotts.core.prefetch.PrefetchChapterRef
import com.mimotts.core.prefetch.PrefetchEta
import com.mimotts.core.prefetch.PrefetchGroupNames
import com.mimotts.core.prefetch.PrefetchStorageEstimate
import com.mimotts.core.prefetch.PrefetchTask
import com.mimotts.core.prefetch.PrefetchTaskStatus
import com.mimotts.core.prefetch.LocalBook
import com.mimotts.core.prefetch.PrefetchTextProcessor
import com.mimotts.core.prefetch.PrefetchVoiceDefaults
import com.mimotts.core.prefetch.PrefetchAbortKind
import com.mimotts.data.VoiceClone
import com.mimotts.data.presetVoices
import com.mimotts.text.CommonText
import com.mimotts.text.PrefetchText
import com.mimotts.ui.copyToClipboard
import com.mimotts.ui.designsystem.AppCard
import com.mimotts.ui.designsystem.AppBadge
import com.mimotts.ui.designsystem.AppTextField
import com.mimotts.ui.designsystem.FormCard
import com.mimotts.ui.preview.theme.SuccessDark
import com.mimotts.ui.preview.theme.SuccessLight
import com.mimotts.ui.preview.theme.warningColor
import com.mimotts.ui.preview.theme.isDarkTheme
import com.mimotts.ui.designsystem.IconBadge
import com.mimotts.ui.designsystem.RollingNumber
import com.mimotts.ui.designsystem.StaggeredEntrance
import com.mimotts.ui.onboarding.BOOK_GUIDE_STEPS
import com.mimotts.ui.onboarding.GuideAnchor
import com.mimotts.ui.onboarding.GuideDemo
import com.mimotts.core.OnboardingPage
import com.mimotts.ui.onboarding.LocalGuideHost
import com.mimotts.ui.onboarding.guideAnchor
import com.mimotts.ui.onboarding.rememberPageGuide
import kotlin.math.PI
import kotlin.math.cos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 大批量确认弹窗里「先做前 N 章」的批大小。
 *
 * 整书（十几小时）和 10 章（几十分钟）的心理门槛完全不同：先跑一小批让用户
 * 亲自听一段、确认音色和音质没问题，比让他面对「数小时」直接取消要实用。
 */
private const val START_BATCH_SIZE = 10

/**
 * 摆上占位书之后、开始滚动演示之前等多久。
 *
 * 换数据与滚动若发生在同一帧，`animateScrollToItem` 读到的是旧的 item 数
 * （书架为空时是 0），滚不动。留一帧多一点让网格重新布局并量出高度。
 */
private const val GUIDE_PLACEHOLDER_SETTLE_MS = 120L

/**
 * 引导占位书的 url 前缀。阅读的书 url 都是 `http(s)://…`，这个前缀不会撞车。
 *
 * 带这个前缀的书**只存在于引导展示集合**：不进 manager、不落盘、不请求章节，
 * 章节列表由 [guidePlaceholderChapters] 现造。
 */
private const val GUIDE_PLACEHOLDER_URL_PREFIX = "guide://"

/** 引导占位书的章节数：够撑出一屏可滚动的列表，又不至于让演示滚太久。 */
private const val GUIDE_PLACEHOLDER_CHAPTER_COUNT = 24

/**
 * 引导占位书的假章节列表。
 *
 * 真去请求阅读只会失败（书不存在），而引导要演的正是「章节列表长什么样、怎么勾」——
 * 没有内容，这一页的四步引导全都对着空白讲。假章节只喂给 [ChapterPickerPage] 的
 * `chapters` 状态，不写盘、不进任何索引，用户点「开始预制」也会因为书不存在而失败，
 * 不会真的产出脏数据。
 */
private fun guidePlaceholderChapters(): List<LegadoWebClient.LegadoChapter> =
    (1..GUIDE_PLACEHOLDER_CHAPTER_COUNT).map { number ->
        LegadoWebClient.LegadoChapter(
            // index 与阅读侧一致：**0-based**。界面上的序号列是 index + 1，
            // 曾经这里传 1..N，列表就整体错位一位（第 1 章前面挂着序号 2）。
            index = number - 1,
            title = PrefetchText.guidePlaceholderChapterTitle(number),
            url = GUIDE_PLACEHOLDER_URL_PREFIX + "chapter/" + number,
        )
    }

/**
 * 打开章节页之后、开始讲里面控件之前等多久。
 *
 * 二级页要完成首帧布局、把锚点坐标注册进 [com.mimotts.ui.onboarding.GuideController]，
 * 下一步的挖孔才有地方可框。不等的话，下一步会因为「锚点还没登记」被直接跳过。
 *
 * 这个值要**盖过章节页的入场动画**（280ms 推入 + 淡入）：动画播到一半就开始挖孔，
 * 孔会跟着页面一起滑，气泡也在飞。等它落定再讲。
 */
private const val GUIDE_SUBPAGE_SETTLE_MS = 420L

// 重播「勾选章节」时先清空、停一拍再勾：停这一下是为了让「清空 → 勾上」
// 两个状态都落进眼里，否则连着两帧改完，用户只看到最后还是勾着的样子
private const val GUIDE_RESELECT_PAUSE_MS = 320L

/**
 * 引导里的「滚一下」：先归到顶部，再往下滚 [rows] 行。
 *
 * 两个坑：
 * 1. 直接取 firstVisibleItemIndex + rows 在只剩一两行时会被 coerceAtMost(total - 1)
 *    压回原处，等于什么都没滚（首启只有一本占位书时就是这样）。
 * 2. 内容不满一屏时列表压根没有可滚距离，animateScrollToItem 也是空转。
 * 所以先归零再滚，滚不动就老实不滚，别把动画演成假动作。
 */
private suspend fun scrollGuideList(state: LazyListState, rows: Int) {
    val total = state.layoutInfo.totalItemsCount
    if (total <= 0) return
    state.scrollToItem(0)
    val target = rows.coerceAtMost(total - 1).coerceAtLeast(0)
    if (target <= 0) return
    state.animateScrollToItem(target)
}

/** 同上，书架是网格（[LazyGridState]），滚的是行。 */
private suspend fun scrollGuideList(state: LazyGridState, rows: Int) {
    val total = state.layoutInfo.totalItemsCount
    if (total <= 0) return
    state.scrollToItem(0)
    val target = rows.coerceAtMost(total - 1).coerceAtLeast(0)
    if (target <= 0) return
    state.animateScrollToItem(target)
}

/**
 * 引导演示用的占位书：只进展示集合，不进 manager、不落盘、不请求封面。
 *
 * 首次使用时书架是空的，中段渲染的是空态面板——没有书就没法演示「点书进去选章节」，
 * 挖孔也只能框住一块空面板。临时摆一本，演示完由 [GuideDemoRunner.restore] 摘掉。
 *
 * `bookUrl` 用 `guide://` 前缀，与阅读的书 url（`http(s)://…`）不会撞车；
 * 万一被误当成真书去点，阅读客户端也只会在请求层报错，不会动到本地数据。
 */
private fun newGuidePlaceholderBook(): LegadoWebClient.LegadoBook =
    LegadoWebClient.LegadoBook(
        name = PrefetchText.guidePlaceholderBookName,
        author = PrefetchText.guidePlaceholderBookAuthor,
        bookUrl = GUIDE_PLACEHOLDER_URL_PREFIX + "placeholder",
        coverUrl = "",
        totalChapterNum = 120,
        durChapterIndex = 0,
        durChapterTitle = "",
    )

/**
 * 生成阅读 APP「预制模式」httpTTS 导入配置 JSON。
 *
 * 与实时模式（HomeScreen.generateImportConfig）的差异只在专用端点
 * /api/tts-prefetch（专用端点而非查询参数开关：阅读 App 可能丢失查询参数）。
 * **语速与实时引擎同源**：预制段落以原速落盘，播放时按 {{speakSpeed}} 本地
 * 变速（Sonic），因此语速调节在阅读内随时生效，无需重新预制。
 */
fun generatePrefetchImportConfig(): String {
    return """
        {
            "concurrentRate": "0",
            "contentType": "audio/mpeg",
            "header": "",
            "name": "MiMoTTS-预制",
            "url": "http://127.0.0.1:4000/api/tts-prefetch?text={{java.encodeURI(speakText)}}&speed={{speakSpeed}}"
        }
    """.trimIndent()
}

/** 连接类错误的用户视图：标题与可操作提示分开呈现（不再拼接整段红字）。 */
private data class ConnectionError(val title: String, val hint: String? = null)

/**
 * 将底层异常信息映射为用户可操作的提示。
 * 阅读与本项目同机（127.0.0.1:1122），失败绝大多数是「没开 Web 服务」。
 */
private fun friendlyConnectionError(raw: String?): ConnectionError? = when {
    raw == null -> null
    raw.contains("连接阅读 Web 服务失败") -> ConnectionError(
        title = PrefetchText.connectFailedTitle,
        hint = PrefetchText.connectFailedHint,
    )
    raw.contains("响应不是有效 JSON") || raw.startsWith("HTTP 4") || raw.startsWith("HTTP 5") ->
        ConnectionError(
            title = PrefetchText.responseErrorTitle,
            hint = PrefetchText.responseErrorHint,
        )
    else -> ConnectionError(title = raw)
}


/**
 * 预制书 tab 主页面：**固定仪表布局，一屏呈现全部内容**。
 *
 * 页头（标题 + 连接胶囊 + 刷新）→ 书架网格（一排三本，封面 + 底边「进度书脊」；
 * 书多时纵向滚动）→ 底部（任务条 ⇄ 导入卡**互斥**，页底永远只有一张卡）。
 * 任务四态（合成中/暂停/失败/完成）共用页底 [PrefetchTaskBar] 一条，位置不再漂移；
 * 连接状态由页头胶囊承载（点按查看指引，原裸灰字提示已并入）。未连接时中段替换为
 * 紧凑连接引导。音色在选书页指定；语速由阅读实时传入。
 *
 * [onPickerVisibilityChange]：章节选择页开/关时回调，MainActivity 据此隐藏底栏。
 */
@Composable
fun PrefetchBookContent(
    onPickerVisibilityChange: (Boolean) -> Unit = {},
    /** 任务因 API Key 缺失/无效中止时跳转设置页（与其它 tab 的 onNeedSetApiKey 同模式） */
    onNeedSetApiKey: () -> Unit = {},
) {
    val context = LocalContext.current
    val app = remember { context.applicationContext as MiMoTTSApplication }
    val manager = remember { app.prefetchBookManager }
    val scope = rememberCoroutineScope()

    val task by manager.task.collectAsState()
    val books by manager.bookshelf.collectAsState()
    val shelfState by manager.shelfState.collectAsState()
    val covers by manager.covers.collectAsState()
    val completedCounts by manager.completedCounts.collectAsState()
    // 本地已预制内容（离线书架的数据源）：未连接阅读时也要能看书与章节
    val localLibrary by manager.localLibrary.collectAsState()
    // 剩余耗时估算（按已采集的实测速度外推；启动初期为默认估值）
    val etaMillis by manager.etaMillis.collectAsState()

    // 界面侧唯一配置读法（热快照）：页面引导已读标记、书架分组名共用。
    val uiConfig by app.configManager.uiSnapshot.collectAsState()

    var connecting by remember { mutableStateOf(false) }
    // 连接状态详情弹窗（胶囊点按入口）：承载原「裸灰字」失联提示的信息
    var showConnectionInfo by remember { mutableStateOf(false) }
    var pickerBook by remember { mutableStateOf<LegadoWebClient.LegadoBook?>(null) }
    LaunchedEffect(pickerBook) { onPickerVisibilityChange(pickerBook != null) }

    // 零配置：进入页面自动连接本机阅读 Web 服务
    LaunchedEffect(Unit) {
        connecting = true
        manager.refreshBookshelf()
        connecting = false
    }

    // 封面按需下载（store 磁盘缓存优先）；书架变化时补拉缺封面
    LaunchedEffect(books) {
        books.forEach { book ->
            manager.requestCover(
                bookId = PrefetchTextProcessor.safeDirName(book.bookUrl),
                coverUrl = book.coverUrl,
            )
        }
    }

    // 收条已看过集合：点 ✕ 后本会话不再显示（重启后 finished 任务仍会以任务条可收起；完成态不出现）
    var dismissedReceiptIds by rememberSaveable { mutableStateOf(setOf<String>()) }

    // 任务态派生（互斥）：合成中 → 页底任务条；暂停/完结 → 同一条任务条（看过后让位导入球）
    val runningTask = task?.takeIf { it.status == PrefetchTaskStatus.PROCESSING || it.status == PrefetchTaskStatus.PENDING }
    val pausedTask = task?.takeIf { it.status == PrefetchTaskStatus.PAUSED }
    // **完成态（COMPLETED）刻意不出页底任务条**：成果已经写在书封面「已预制 N 章」上，
    // 页底再重复一句「《X》N 章已变有声书」既没有可做的事（只剩一个 ✕），又白占页底槽位
    // ——上一版就是这样把「一键导入」顶掉了。这里只留「没跑完、需要用户动作」的完结态：
    // 部分完成/失败都还能「继续」，那才是要留在页底的东西。
    val actionableTask = task?.takeIf {
        it.status == PrefetchTaskStatus.PARTIAL || it.status == PrefetchTaskStatus.FAILED
    }
    // 封面悬浮条只回答「这本书在不在干活、干到哪一章」——不提供任何操作入口
    val coverTask = runningTask ?: pausedTask

    // 连接状态：必须用 [ShelfState]，不能用「有没有错误」来推断。
    // 进程刚起时还没试过连接（错误态是空的），而书架快照可能已从磁盘恢复了几十本——
    // 那时若按「无错误 = 已连接」算，整本书架（含没预制过的）会先渲染出来，
    // 等真实连接结果到达后又收缩成「只有盘上真有预制音频的书」，
    // 用户看到的就是「未预制的书封面一闪而过」（真机实测踩过）。
    // 首帧（还没试过连接）按离线口径走：只显示盘上确有预制内容的书。
    val connected = shelfState == ShelfState.CONNECTED && books.isNotEmpty()

    /**
     * 「继续」的统一入口：**离线时先判断剩余章节能否只靠磁盘断点续跑**。
     *
     * 没拦住时的表现（真机出现过）：离线点继续 → 任务跑起来 → 每一章都去联网取正文 →
     * 全部失败 → 任务收敛成「部分完成」，用户既不知道为什么，也看不出该去修什么。
     *
     * 拦住的判据与生成循环的断点复用规则同源（[PrefetchBookManager.canResumeOffline]），
     * 所以这里放行的章节，循环里一定不会去联网；反之有一章要联网，就明确告诉用户
     * 「去开阅读的 Web 服务」，而不是让它跑起来再失败。
     *
     * 在线时直接放行，不多一次扫盘。
     */
    val resumeTaskGuarded: () -> Unit = {
        // resumeTask 返回 false = 这次没有真的启动（正在跑 / 已完成 / 上一轮循环还在收尾）。
        // 必须给一句反馈：静默失败在真机上就是「点了没反应」，用户只会反复点。
        val tryResume: () -> Unit = {
            if (!manager.resumeTask()) {
                Toast.makeText(context, PrefetchText.taskFinishing, Toast.LENGTH_SHORT).show()
            }
        }
        if (connected) {
            tryResume()
        } else {
            scope.launch {
                // 扫盘是 IO，放 Default 线程池，不占主线程
                val offlineCapable = withContext(Dispatchers.Default) { manager.canResumeOffline() }
                if (offlineCapable) {
                    tryResume()
                } else {
                    Toast.makeText(
                        context,
                        PrefetchText.offlineResumeNeedConnection,
                        Toast.LENGTH_LONG,
                    ).show()
                    showConnectionInfo = true
                }
            }
        }
    }

    // 页面级新手引导：首次进入自动播放，也可从设置页「重新查看引导」重播。
    // 演示两件事：书架为空时先摆一本**占位书**（让「点书进去选章节」有东西可指），
    // 然后让网格滚一段，证明「这里还能往下翻」。滚动位置与占位书都在引导结束时还原。
    //
    // 占位书为什么必须先摆：首次使用（没连阅读 / 本地无预制）时书架是空的，
    // 中段渲染的是空态面板，网格根本不组合——没有书，既没法演示「点书进去」，
    // 挖孔也只能框住一块空面板。放一本只存在于展示集合里的假书，演示完立刻摘掉，
    // 既不落盘也不进 manager，用户不会在书架里看见它。
    val guideSnapScroll = remember { intArrayOf(0) }
    val shelfScrollState = rememberLazyGridState()
    // 章节页的滚动 / 勾选状态放在这里：引导演示要滚列表、要演勾选，
    // 而 guideRunner 够不到 ChapterPickerPage 的内部状态（见该组参数的注释）
    val pickerListState = rememberLazyListState()
    var pickerSelectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var pickerRangeAnchor by remember { mutableStateOf<Int?>(null) }
    // 章节页当前目录的 id 列表（按显示顺序）：引导演示按它勾前几章
    var pickerChapterIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var guidePlaceholderBook by remember { mutableStateOf<LegadoWebClient.LegadoBook?>(null) }

    // 书架展示集合：口径见 resolveDisplayBooks——
    // 在线 = 书架 ∪ 本地预制书；未连接 = 只留盘上真有预制内容的书
    val displayBooks = remember(books, localLibrary, connected) {
        resolveDisplayBooks(books, localLibrary, connected)
    }

    // 书架为空时，引导演示会临时摆一本占位书（见 guideRunner 的 play）。
    // 它只并进**展示集合**，不进 manager、不落盘、不算「本地有预制内容」——
    // 所以下面的 groupFilters / cached 判据仍以真实 displayBooks 为准，
    // 只有「画出来什么」用 shelfBooks。
    val shelfBooks = remember(displayBooks, guidePlaceholderBook) {
        if (displayBooks.isEmpty() && guidePlaceholderBook != null) {
            listOf(guidePlaceholderBook!!)
        } else {
            displayBooks
        }
    }

    rememberPageGuide(
        page = OnboardingPage.BOOK,
        steps = BOOK_GUIDE_STEPS,
        snapshot = { guideSnapScroll[0] = shelfScrollState.firstVisibleItemIndex },
        restore = {
            // 滚动位置还原：直接跳回原处，不要动画（引导都结束了，没必要再演一遍）。
            // 书架与章节列表都还原——两边都可能被演示滚过。
            // **占位书不在这里清**：restore 在「点上一步」时也会被调用，清掉之后
            // 目标步若没有演示，就再没人把它建回来——真机反馈「回看上一步，示例书籍又没了」。
            // 它的生命周期改由下面的 LaunchedEffect 按「引导是否还在进行」统一管。
            // 演示勾过的章节还原：勾选是「引导借界面演示一下」，不能真的替用户选好
            pickerSelectedIds = emptySet()
            pickerRangeAnchor = null
            scope.launch {
                shelfScrollState.scrollToItem(guideSnapScroll[0])
                pickerListState.scrollToItem(0)
            }
        },
        play = { demo ->
            when (demo) {
                is GuideDemo.ScrollList -> {
                    // 按「当前在哪一层」分流滚谁：
                    // - 章节页开着 → 滚章节列表（pickerListState）
                    // - 否则 → 滚书架网格（shelfScrollState）
                    // 曾经一律滚书架，而章节页那一步书架被盖着，演示等于没演（真机反馈）。
                    // 两个 state 都提到外层，正是为了让这里够得到。
                    val rows = demo.rows
                    scope.launch {
                        delay(GUIDE_PLACEHOLDER_SETTLE_MS)
                        if (pickerBook != null) {
                            scrollGuideList(pickerListState, rows)
                        } else {
                            // 书架只有一本书（首启摆的占位书、或用户就一本书）时，
                            // 内容不满一屏，网格**根本滚不动**——这一步就成了静默零动作。
                            // 交给 scrollGuideList 按真实可滚距离判断，滚不动就不滚
                            // （文案没承诺滚动，不能为了「有动作」把内容滚出边界空转）。
                            scrollGuideList(shelfScrollState, rows)
                        }
                    }
                }
                is GuideDemo.SelectChapters -> {
                    // 勾前 N 章：序号徽标从「空心描边」变「主色实心」，用户一眼看出
                    // 这些行是可勾的。文案说「点一行勾一章」时，光靠文字没有说服力。
                    // 用章节 id 集合真写进 selectedIds——它和用户手点的效果完全一致，
                    // 引导结束由 restore 还原。
                    scope.launch {
                        delay(GUIDE_PLACEHOLDER_SETTLE_MS)
                        // 章节还没加载出来（刚打开章节页）就等它一会儿。
                        // 注意这里原来写的是 repeat(10) { if (有) return@repeat; delay }——
                        // return@repeat 只是跳过这一轮、**不会跳出循环**，等于每次都白等 1 秒，
                        // 而且目录刚好在第 3 轮就绪时仍会多等 700ms（演示滞后于文案）。
                        // 改成真能提前退出的轮询。
                        var waited = 0
                        while (pickerChapterIds.isEmpty() && waited < 1000) {
                            delay(100)
                            waited += 100
                        }
                        // 一章都没读到就别演「勾选」：勾空集合等于零动作，
                        // 用户只会看到这一步什么都没发生（文案照讲）
                        if (pickerChapterIds.isNotEmpty()) {
                            // **先清空再勾**：重播同一步时（restore 不会被调用）
                            // 这几章早就勾着了，直接赋同一个集合是零动作——
                            // 用户点了重播却什么都没看见，正是「回播演示失败」的一种。
                            // 清空 → 停一拍 → 勾上，才是一次看得见的勾选。
                            if (pickerSelectedIds.isNotEmpty()) {
                                pickerSelectedIds = emptySet()
                                delay(GUIDE_RESELECT_PAUSE_MS)
                            }
                            pickerSelectedIds = pickerChapterIds.take(demo.count).toSet()
                        }
                    }
                }
                else -> Unit
            }
        },
        // 目标步在哪一层就切到哪一层：章节页四步要开着、书架那几步要退回。
        // 前进 / 回退 / 重播都走这条，不再依赖演示的副作用（那样回退时会关错）。
        onSubpageChange = { wantSubpage ->
            if (wantSubpage) {
                if (pickerBook == null) {
                    val target = displayBooks.firstOrNull()
                    if (target != null) {
                        pickerBook = target
                    } else {
                        if (guidePlaceholderBook == null) {
                            guidePlaceholderBook = newGuidePlaceholderBook()
                        }
                        pickerBook = guidePlaceholderBook
                    }
                }
            } else {
                pickerBook = null
            }
        }
    )
    // ---- 引导期间的临时状态，按「引导是否进行中」统一进出，与走到第几步无关 ----
    //
    // 这里踩过三次同一个坑：把「界面该有什么」写成某一步演示的副作用。
    // 演示只在**进入那一步**时触发一次，可状态却要一直存在到引导结束——
    // 于是「点下一步」（目标步没演示 → 没人补建）和「点上一步」（restore 先清掉）都会坏。
    // 正确做法：状态跟着「引导在不在进行」走，演示只负责它真正该演的动作（滚动、打字）。
    val guideHost = LocalGuideHost.current
    val guideActive = guideHost?.controller?.isActive == true
    LaunchedEffect(guideActive, displayBooks) {
        if (!guideActive) {
            // 引导结束 / 跳过 / 切页：占位书必须消失，它只服务这一轮
            guidePlaceholderBook = null
        } else if (displayBooks.isEmpty()) {
            // 书架空着（首启 / 没连阅读）：摆一本占位书，让书架网格有东西可框、可指。
            // 反复摆是幂等的——已有就不重建，避免每步都造一个新对象触发重组。
            if (guidePlaceholderBook == null) guidePlaceholderBook = newGuidePlaceholderBook()
        } else {
            // 书架在引导途中加载出来了：占位书退场，别让用户把它当成真书
            guidePlaceholderBook = null
        }
    }
    // 引导结束 / 中断时把二级页也收掉：层级平时由 onSubpageChange 管，但引导被跳过、
    // 切页、按返回打断时不会再有「目标步」来驱动它，得在这里兜底，
    // 否则用户会被留在一本示例书的章节页里。
    LaunchedEffect(guideActive) {
        if (!guideActive) pickerBook = null
    }

    // 阅读侧只给得出分组编号（位掩码），分组名是本机命名的，见 PrefetchGroupNames
    val groupNames = uiConfig.prefetchGroupNames

    // 分类筛选项：只在在线态出现——离线态的书是「盘上已有的」，分类已无意义
    val groupFilters = remember(displayBooks, groupNames, connected) {
        if (connected) buildShelfGroupFilters(displayBooks, groupNames) else emptyList()
    }
    // 选中的分类（记住用户上一次的选择，切 tab 回来还在）
    var selectedFilterIndex by rememberSaveable { mutableStateOf(0) }
    // 分类集合会随书架变化（某分类的书被删光 → chip 消失），记住的下标可能越界，收敛到合法区间
    val effectiveFilterIndex = selectedFilterIndex.coerceIn(0, (groupFilters.size - 1).coerceAtLeast(0))
    // 书架搜索关键词
    var searchKeyword by rememberSaveable { mutableStateOf("") }
    // 正在重命名的分组位下标（null = 弹窗关闭）
    var renameGroupIndex by remember { mutableStateOf<Int?>(null) }

    // 筛选结果：分类过滤 → 关键词搜索，两步都是纯函数
    val visibleBooks = remember(shelfBooks, groupFilters, effectiveFilterIndex, searchKeyword) {
        val filter = groupFilters.getOrNull(effectiveFilterIndex)?.takeIf { !it.all }
        searchBooks(filterBooksByGroup(shelfBooks, filter), searchKeyword)
    }

    // 页底槽位：任务条优先（进行中 / 暂停 / 没跑完），没有需要照看的任务时才让位给右下角导入球。
    // 两态共用同一块页面空间——页底永远只有一件东西：任务在跑时用户要的是进度与暂停，不是导入入口。
    val bottomTask = runningTask
        ?: pausedTask?.takeIf { it.taskId !in dismissedReceiptIds }
        ?: actionableTask?.takeIf { it.taskId !in dismissedReceiptIds }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp)
    ) {
        // ---- 页头：标题 + 连接状态 + 刷新 ----
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = PrefetchText.pageTitle,
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.5).sp
                    ),
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = PrefetchText.pageSubtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            ConnectionPill(
                connected = connected,
                cached = !connected && displayBooks.isNotEmpty(),
                connecting = connecting,
                onClick = if (!connected) {
                    { showConnectionInfo = true }
                } else {
                    null
                },
                modifier = Modifier.guideAnchor(GuideAnchor.BOOK_CONNECTION),
            )
            IconButton(onClick = {
                scope.launch {
                    connecting = true
                    manager.refreshBookshelf()
                    connecting = false
                }
            }, enabled = !connecting) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = CommonText.reconnect,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // ---- 中段：书架网格 + 右下角导入球（同一槽位，互斥） ----
        // 任务状态不在顶部出卡：统一收进页底任务条（位置不漂移）
        Box(modifier = Modifier.weight(1f)) {
            if (shelfBooks.isEmpty()) {
                // 既没连上阅读、本地也没有任何预制内容：面板独占中段全部剩余高度
                // （底部不再有弹性 Spacer 平分空间，否则卡片只拿到一半高、被圆角裁剪）
                // 空态也挂 BOOK_SHELF 锚点：首次使用（没连阅读 / 本地无预制）时书架网格
                // 根本不组合，只挂空态的话这一步「点书进去选章节」没有锚点、会被自动跳过
                // （用户实测报障）。两个分支互斥、同一时刻只会注册一个，不会互相覆盖。
                // 连上后网格接管同一个 key，挖孔会从空态面板移到书架上。
                NotConnectedPanel(
                    modifier = Modifier
                        .fillMaxSize()
                        .guideAnchor(GuideAnchor.BOOK_SHELF),
                    connecting = connecting,
                )
            } else {
                // 失联信息并入页头连接胶囊（点按弹出指引），不再放裸灰字横幅
                Column(modifier = Modifier.fillMaxSize()) {
                    // 搜索 + 分类筛选：书架一多（几十本）就找不到书，这两样是「找书」的全部入口。
                    // 分类来自阅读的 Book.group 位掩码（分组名拿不到，由本机命名，见 PrefetchGroupNames）
                    // 顶部不放任何数量读数：本数写在「全部」chip 上、筛选结果看网格本身，
                    // 单独一行「书架 N 本 · 筛出 M 本」用户反馈纯属占地方（两次反馈后已彻底删除）
                    ShelfFilterRow(
                        keyword = searchKeyword,
                        onKeywordChange = { searchKeyword = it },
                        filters = groupFilters,
                        selectedIndex = effectiveFilterIndex,
                        onSelect = { selectedFilterIndex = it },
                        onRenameGroup = { bitIndex ->
                            renameGroupIndex = bitIndex
                        },
                        // 锚点挂在 padding **之后**（同下面网格那条）：放前面会把上方 16dp
                        // 留白也算进孔里，孔会压到页头连接胶囊下沿。
                        modifier = Modifier
                            .padding(top = 16.dp)
                            .guideAnchor(GuideAnchor.BOOK_FILTER),
                    )

                    // 书架网格：一排三本的书架样式；封面底边为「进度书脊」，书多时纵向滚动。
                    // 底边留出导入球的落点，否则最后一排封面会被球压住（球只在无任务时存在）
                    // 筛掉全部书时不能只留一片空白：搜索无结果和分类为空要说清是哪一种，
                    // 否则用户会以为书架坏了（顶部又没有数量读数可以对照）
                    if (visibleBooks.isEmpty()) {
                        EmptyFilterHint(
                            keyword = searchKeyword,
                            hasGroupFilter = groupFilters.getOrNull(effectiveFilterIndex)
                                ?.takeIf { !it.all } != null,
                            onClearKeyword = { searchKeyword = "" },
                            onClearFilter = { selectedFilterIndex = 0 },
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .padding(top = 12.dp),
                        )
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(3),
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .padding(top = 12.dp)
                                // 锚点挂在 padding **之后**：onGloballyPositioned 报的是
                                // 该修饰符所在节点的坐标，放前面会把上方 12dp 留白也算进孔里，
                                // 孔的上边界就会压到搜索框下沿（真机反馈「高亮多标了一部分」）。
                                .guideAnchor(GuideAnchor.BOOK_SHELF),
                            state = shelfScrollState,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                            contentPadding = PaddingValues(
                                bottom = if (bottomTask == null) 76.dp else 4.dp
                            ),
                        ) {
                            itemsIndexed(visibleBooks, key = { _, book -> book.bookUrl }) { index, book ->
                                val bookId = PrefetchTextProcessor.safeDirName(book.bookUrl)
                                // 该书的任务态快照（进行中任务匹配到这本书才有）
                                val bookTaskInfo = coverTask?.takeIf { it.book.bookId == bookId }?.let { t ->
                                    BookTaskInfo(
                                        status = t.status,
                                        current = t.progress.current,
                                        total = t.progress.total,
                                        currentChapterTitle = t.chapters.firstOrNull { c ->
                                            c.status == PrefetchChapterStatus.PROCESSING
                                        }?.chapterTitle ?: PrefetchText.chapterIndex(t.progress.current),
                                    )
                                }
                                // 「已预制 n 章」的口径随场景切换：
                                // - 在线 = 当前生效音色下能命中的章数（服务于断点续传 / 查表命中）
                                // - 离线 = 盘上实际有完整音频的章数（回答「我有什么」，音色另行标注）
                                val localInfo = localLibrary[bookId]
                                val prefetchedChapters = if (connected) {
                                    completedCounts[bookId] ?: 0
                                } else {
                                    localInfo?.chapters?.count { it.completed } ?: 0
                                }
                                // 第一本挂「点它进章节页」的引导锚点：讲「怎么进去」时框住它，
                                // 用户才看得出入口在哪（否则引导直接把页面切走，人不知道刚才点了什么）
                                val coverModifier = if (index == 0) {
                                    Modifier.fillMaxWidth().guideAnchor(GuideAnchor.BOOK_FIRST_COVER)
                                } else {
                                    Modifier.fillMaxWidth()
                                }
                                StaggeredEntrance(index = index, modifier = coverModifier) {
                                    BookSpine(
                                        book = book,
                                        // 按 bookId 取：离线派生书 coverUrl 恒为空，按 URL 取永远拿不到
                                        coverBytes = covers[bookId],
                                        completed = prefetchedChapters,
                                        taskInfo = bookTaskInfo,
                                        onClick = { pickerBook = book },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (bottomTask == null) {
                ImportBall(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(bottom = 16.dp)
                        .guideAnchor(GuideAnchor.BOOK_IMPORT),
                )
            }
        }

        // ---- 底部：任务条（进行中 / 暂停 / 没跑完；完成态不出条） ----
        if (bottomTask != null) {
            PrefetchTaskBar(
                task = bottomTask,
                etaMillis = etaMillis,
                onPause = { manager.pauseTask() },
                onResume = resumeTaskGuarded,
                onDismiss = { dismissedReceiptIds = dismissedReceiptIds + bottomTask.taskId },
                onGoSettings = onNeedSetApiKey,
                modifier = Modifier.guideAnchor(GuideAnchor.BOOK_IMPORT),
                onNeedConnection = { showConnectionInfo = true },
                // 任务条与导入卡互斥，共用同一锚点 key：引导的第三步无论此刻显示哪张卡都能命中
                online = connected,
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
    }

    // 章节页入场/退场：从右侧推入 + 淡入，退场反向。
    // 直接 pickerBook?.let { } 是瞬时的——用户点书、或引导自动进书时，整页「啪」地
    // 换掉，观感很硬（真机反馈「跳转太生硬」）。这里用 AnimatedVisibility 让页面滑进来，
    // 与二级页推入的方向一致；内部内容靠 chapterPickerTarget 锁定，
    // 退场动画播完才真正丢掉这本书，避免中途变空。
    var chapterPickerTarget by remember { mutableStateOf<LegadoWebClient.LegadoBook?>(null) }
    LaunchedEffect(pickerBook) {
        if (pickerBook != null) chapterPickerTarget = pickerBook
    }
    AnimatedVisibility(
        visible = pickerBook != null,
        enter = slideInHorizontally(
            initialOffsetX = { it },
            animationSpec = tween(280, easing = FastOutSlowInEasing),
        ) + fadeIn(animationSpec = tween(180)),
        exit = slideOutHorizontally(
            targetOffsetX = { it },
            animationSpec = tween(220, easing = FastOutSlowInEasing),
        ) + fadeOut(animationSpec = tween(140)),
    ) {
        chapterPickerTarget?.let { book ->
            ChapterPickerPage(
                book = book,
                manager = manager,
                onClose = { pickerBook = null },
                listState = pickerListState,
                selectedIds = pickerSelectedIds,
                onSelectedIdsChange = { pickerSelectedIds = it },
                rangeAnchor = pickerRangeAnchor,
                onRangeAnchorChange = { pickerRangeAnchor = it },
                onChapterIdsChange = { pickerChapterIds = it },
                // 只读态的原因行要说清「为什么不能继续」，与开始预制同一口径
                // 只读判据 = 连接状态本身：失联时书架快照仍在，网格里的书多半两边都有，
                // 旧判据「书架快照里没有这本书」会把它们误判成在线书去 fetchChapters，
                // 对着已关掉的 Web 服务白等一轮，还弹「获取章节失败」。
                offline = !connected,
            )
        }
    }

    // 连接状态详情（胶囊点按）：解释当前为什么是本地视图 + 给出可操作指引
    if (showConnectionInfo) {
        AlertDialog(
            onDismissRequest = { showConnectionInfo = false },
            title = { Text(if (connected) PrefetchText.dialogTitleNotConnected else PrefetchText.dialogTitleLocalContent) },
            text = {
                Text(
                    if (connected) {
                        PrefetchText.connectDialogHintOnline
                    } else {
                        PrefetchText.connectDialogHintLocal
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showConnectionInfo = false
                    scope.launch {
                        connecting = true
                        manager.refreshBookshelf()
                        connecting = false
                    }
                }) { Text(CommonText.reconnect) }
            },
            dismissButton = {
                TextButton(onClick = { showConnectionInfo = false }) { Text(CommonText.close) }
            }
        )
    }

    // 分类重命名：只有真分组（有位下标）能改名，「全部」「未分类」不触发
    renameGroupIndex?.let { bit ->
        RenameGroupDialog(
            bitIndex = bit,
            currentNames = groupNames,
            onDismiss = { renameGroupIndex = null },
            onConfirm = { name ->
                renameGroupIndex = null
                scope.launch { app.configManager.setPrefetchGroupName(bit, name) }
            },
        )
    }
}

/**
 * 连接状态胶囊：小圆点 + 文案（页头右上角读数）；本地态 = 失联但有已预制内容可看。
 * [onClick] 非空时可点按弹出连接指引（失联/本地态的入口）。
 */
@Composable
private fun ConnectionPill(
    connected: Boolean,
    cached: Boolean,
    connecting: Boolean,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val dotColor = when {
        connected -> MaterialTheme.colorScheme.primary
        connecting -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
        cached -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.error
    }
    val textColor = when {
        connected -> MaterialTheme.colorScheme.primary
        connecting -> MaterialTheme.colorScheme.onSurfaceVariant
        cached -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.error
    }
    Surface(
        shape = CircleShape,
        color = when {
            connected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)
            cached -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.1f)
            connecting -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.08f)
            else -> MaterialTheme.colorScheme.error.copy(alpha = 0.1f)
        },
        modifier = modifier.then(
            if (onClick != null) {
                Modifier.clip(CircleShape).clickable(onClick = onClick)
            } else {
                Modifier
            }
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = when {
                    connecting -> PrefetchText.statusConnecting
                    connected -> PrefetchText.statusConnected
                    cached -> PrefetchText.statusLocal
                    else -> PrefetchText.statusDisconnected
                },
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = textColor
            )
        }
    }
}
/**
 * 页底任务条：合成中/暂停/部分/失败共用一条（借音乐 App mini player 的形态），
 * 与右下角 [ImportBall] 互斥——页底永远只有一件东西，任务态不再在页面顶部漂移。
 * **完成态（COMPLETED）压根不会走到这里**：完成即写 receipt，由 [PrefetchBookContent]
 * 决定是否让位给导入卡。
 *
 * - 主行：书名 + 章节进度
 * - 底边 2dp 进度线：与封面「进度书脊」同一套视觉语言
 * - 动作：进行中 → 暂停；暂停 → 继续；部分/失败 → 重试
 * - [PrefetchTask.abortReason] 非空时副行改显原因（可换行），动作给「去处理」直接跳转；
 *   没有这行时用户只看得到「继续」，点了还是失败，以为按钮坏了。
 *   出口按 [PrefetchTask.abortKind] 分：配置类（Key）跳设置页，连接类（阅读未连接）
 *   弹连接指引。
 * - [online] = 阅读 Web 服务在线；离线时给「继续」补说明，不改变点击行为。
 */
@Composable
private fun PrefetchTaskBar(
    task: PrefetchTask,
    /** 剩余耗时估算（null = 还没采到样本，界面不显示这一节） */
    etaMillis: Long? = null,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onDismiss: () -> Unit,
    onGoSettings: () -> Unit,
    /** 中止原因是「阅读未连接」时的出口：弹连接指引（而非设置页） */
    onNeedConnection: () -> Unit,
    /** 阅读 Web 服务是否在线（离线时给「继续」补说明，不改变点击行为） */
    online: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val status = task.status
    val running = status == PrefetchTaskStatus.PROCESSING || status == PrefetchTaskStatus.PENDING
    val total = task.progress.total
    val current = task.progress.current
    val fraction = if (total > 0) (current.toFloat() / total).coerceIn(0f, 1f) else 0f
    val abortReason = task.abortReason?.takeIf { it.isNotBlank() && !running }

    // 状态点：合成中缓慢呼吸（机器在跑），其余静止
    val transition = rememberInfiniteTransition(label = "taskBarDot")
    val pulse by transition.animateFloat(
        initialValue = 0.5f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1000), RepeatMode.Reverse),
        label = "taskBarDotPulse",
    )
    val dotColor = when {
        abortReason != null -> MaterialTheme.colorScheme.error
        status == PrefetchTaskStatus.FAILED -> MaterialTheme.colorScheme.error
        // 跑着但阅读已断开：缺正文的章会停，状态点先转警告色，别等停下来才给信号
        running && !online -> warningColor()
        status == PrefetchTaskStatus.PARTIAL -> warningColor()
        status == PrefetchTaskStatus.PAUSED -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.primary
    }

    // 主行拆成「书名 + 计数」两段：current 变化时只有数字滚动，书名不重排
    val counterStyle = 13.sp to FontWeight.SemiBold
    val counterColor = MaterialTheme.colorScheme.onBackground
    // PARTIAL/FAILED 时的失败原因摘要（null = 没有可引用的章级原因，退回通用文案）
    val failureNote = if (status == PrefetchTaskStatus.PARTIAL || status == PrefetchTaskStatus.FAILED) {
        unfinishedChapterFailureNote(task)
    } else {
        null
    }
    val subLine = when {
        // 致命问题：原因优先于一切状态文案（用户可读、可行动）
        abortReason != null -> abortReason
        running -> {
            val processing = task.chapters
                .firstOrNull { it.status == PrefetchChapterStatus.PROCESSING }
            val chapterTitle = processing?.chapterTitle ?: PrefetchText.chapterIndex(current)
            val eta = PrefetchEta.formatDuration(etaMillis)
            val base = when {
                // 补跑中：章内补跑把「N 段失败、第几轮」写在章节状态 error 里，
                // 让「这章怎么停着不动」有解释，而不是看起来像卡死
                processing?.error != null -> PrefetchText.retryingWithError(chapterTitle, processing.error.orEmpty())
                eta != null -> PrefetchText.synthesizingWithEta(chapterTitle, eta)
                else -> PrefetchText.synthesizing(chapterTitle)
            }
            // 阅读已断开：正文已取到的章（含用正文缓存兜底的章）都能继续跑，
            // 只有缺正文的章才会停——别说成「跑完这章就停」（缓存兜底后不再成立，真机反馈）。
            if (!online) PrefetchText.disconnectedSuffix(base) else base
        }
        status == PrefetchTaskStatus.PAUSED ->
            // 离线暂停：说清「现在点继续也跑不了」，与章节页离线说明同一口径
            if (!online) PrefetchText.pausedOffline else PrefetchText.paused
        status == PrefetchTaskStatus.PARTIAL ->
            failureNote?.let { PrefetchText.partialWithNote(it) }
                ?: if (!online) PrefetchText.partialOffline else PrefetchText.partial
        status == PrefetchTaskStatus.FAILED ->
            failureNote?.let { PrefetchText.failedWithNote(it) }
                ?: if (!online) PrefetchText.failedOffline else PrefetchText.failed
        else -> null
    }

    AppCard(modifier = modifier.fillMaxWidth()) {
        Column {
            Row(
                modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(dotColor.copy(alpha = if (running) pulse else 1f))
                )
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "《${task.book.bookName}》· ",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        RollingNumber(
                            number = current,
                            fontSize = counterStyle.first,
                            fontWeight = counterStyle.second,
                            color = counterColor,
                        )
                        Text(
                            text = PrefetchText.chapterTotal(total),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                    if (subLine != null) {
                        Text(
                            text = subLine,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            maxLines = if (abortReason != null || running || failureNote != null) 2 else 1,
                            color = when {
                                abortReason != null -> MaterialTheme.colorScheme.error
                                running && !online -> warningColor()
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (abortReason != null) {
                    // 内部错误（写盘失败等）没有可去的出口，只显示原因 + 关闭
                    if (task.abortKind != PrefetchAbortKind.INTERNAL) {
                        TextButton(
                            onClick = if (task.abortKind == PrefetchAbortKind.CONNECTION) onNeedConnection else onGoSettings,
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier.height(30.dp),
                        ) {
                            Text(
                                text = if (task.abortKind == PrefetchAbortKind.CONNECTION) PrefetchText.goConnect else PrefetchText.goSettings,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    TaskBarDismissButton(onDismiss)
                } else {
                    when (status) {
                        PrefetchTaskStatus.PENDING, PrefetchTaskStatus.PROCESSING -> {
                            IconButton(onClick = onPause, modifier = Modifier.size(36.dp)) {
                                Icon(
                                    imageVector = Icons.Default.Pause,
                                    contentDescription = PrefetchText.cdPausePrefetch,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        PrefetchTaskStatus.PAUSED -> {
                            IconButton(onClick = onResume, modifier = Modifier.size(36.dp)) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = PrefetchText.cdResumePrefetch,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            TaskBarDismissButton(onDismiss)
                        }
                        PrefetchTaskStatus.PARTIAL, PrefetchTaskStatus.FAILED -> {
                            TextButton(
                                onClick = onResume,
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                modifier = Modifier.height(30.dp),
                            ) { Text(CommonText.retry, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                            TaskBarDismissButton(onDismiss)
                        }
                        // 完成态不在本函数渲染（COMPLETED 由页面让位给导入卡）
                        else -> Unit
                    }
                }
            }

            // 底边进度线：与封面「进度书脊」同一套视觉语言

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .clip(RoundedCornerShape(bottomStart = 14.dp, bottomEnd = 14.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            ) {
                if (fraction > 0f) {
                    Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                            .height(2.dp)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                }
            }
        }
    }
}

/** 任务条右上角的关闭按钮：只清任务记录，不删已生成音频 */
@Composable
private fun TaskBarDismissButton(onDismiss: () -> Unit) {
    IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
        Icon(
            imageVector = Icons.Default.Close,
            contentDescription = PrefetchText.cdClearTask,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
        )
    }
}

/**
 * 右下角「一键导入」悬浮球：把预制模式引擎配置送进阅读 APP。
 *
 * 点按 = 唤起阅读完成导入；长按 = 复制配置 JSON（唤起失败时的手动兜底，也是旧「底部
 * 导入卡」「复制配置」按钮的替代——球只有 56dp 装不下两个按钮，主路径常驻点按、
 * 次路径放长按 + Toast 反馈）。
 *
 * 与页底任务条互斥：同一槽位，页底永远只有一件东西——任务在跑时球让位（此刻用户要的
 * 是进度与暂停）；没有需要照看的任务时球常驻——上一版把导入卡与「任务完成回执」挤
 * 同一个槽位，回执条在场时导入入口直接消失，于是页面看起来「没有一键导入」。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ImportBall(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Surface(
        modifier = modifier
            .size(56.dp)
            .clip(CircleShape)
            .combinedClickable(
                onClick = {
                    try {
                        val encoded = Uri.encode(generatePrefetchImportConfig(), "UTF-8")
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse("legado://import/httpTTS?src=$encoded"))
                        )
                    } catch (e: Exception) {
                        LogManager.w("PrefetchBook", "唤起阅读失败: ${e.message}")
                        Toast.makeText(context, PrefetchText.cannotOpenLegado, Toast.LENGTH_SHORT).show()
                    }
                },
                onLongClick = {
                    copyToClipboard(context, PrefetchText.importConfigClipLabel, generatePrefetchImportConfig(), PrefetchText.importConfigCopied)
                },
            )
            .semantics { contentDescription = PrefetchText.cdImportConfig },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primary,
        shadowElevation = 8.dp,
    ) {
        Box(contentAlignment = Alignment.Center) {
            // 只留图形，不带文字：球只有 56dp，塞一行 9sp 小字既难认又显脏；
            // 语义由图标（书）+ contentDescription 表达，点按/长按的差别靠 Toast 反馈。
            Icon(
                imageVector = Icons.Default.MenuBook,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

/** 任务态快照：传给书架网格单元，驱动底部悬浮条与「进度书脊」加粗。 */
private data class BookTaskInfo(
    val status: PrefetchTaskStatus,
    val current: Int,
    val total: Int,
    val currentChapterTitle: String,
)

/**
 * 书架网格单元：封面（3:4，撑满网格列宽）+ 底边「进度书脊」（与该书预制完成度
 * 成比例的色条）+ 书名与预制数。
 *
 * 封面正中不放任何可点控件；底部悬浮条 = 「正在合成 · {章节标题}」（仅任务书）。
 * 点按进二级页，暂停/继续一律在二级页的任务卡里。
 */
@Composable
private fun BookSpine(
    book: LegadoWebClient.LegadoBook,
    coverBytes: ByteArray?,
    completed: Int,
    /** 该书进行中的任务（无任务 = null）：驱动底部悬浮条与书脊加粗 */
    taskInfo: BookTaskInfo?,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(3f / 4f)
                .clip(RoundedCornerShape(10.dp))
        ) {
            val bitmap = remember(coverBytes) {
                coverBytes?.takeIf { it.isNotEmpty() }
                    ?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
            }
            if (bitmap != null) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = PrefetchText.bookCover(book.name),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                // 无封面占位：primary 淡底 + 描边，保证在浅色背景上可见（否则删除钮像悬空）
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.06f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.MenuBook,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                    )
                }
            }
            // 进度书脊：底边（任务书 6dp 加粗，无任务书 4dp），宽度 = 已完成章节 / 总章节
            val fraction = if (book.totalChapterNum > 0) {
                (completed.toFloat() / book.totalChapterNum).coerceIn(0f, 1f)
            } else if (completed > 0) 1f else 0f
            val spineHeight = if (taskInfo != null) 6.dp else 4.dp
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(spineHeight)
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                    .align(Alignment.BottomCenter)
            )
            if (fraction > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .height(spineHeight)
                        .background(MaterialTheme.colorScheme.primary)
                        .align(Alignment.BottomCenter)
                )
            }
            // 底部悬浮条（仅任务书）：深色半透明条展示「正在合成 · {章节标题}」——
            // 活性信息（章节标题每几分钟更替，比百分比更能证明机器在跑）
            taskInfo?.let { info ->
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = if (taskInfo.status == PrefetchTaskStatus.PROCESSING) spineHeight else 0.dp)
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 6.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = if (info.status == PrefetchTaskStatus.PAUSED) PrefetchText.pausedAt(info.currentChapterTitle) else info.currentChapterTitle,
                        fontSize = 9.sp,
                        lineHeight = 11.sp,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            // 封面上不放任何可点控件：暂停/继续一律进二级页的任务卡。
            // 曾做成封面正中 48dp 大圆钮，但它遮在封面主体上（封面是书架最该看清的东西），
            // 既难点（低于 48dp 的触控目标），又让每本书都顶一个按钮；暂停本身不是高频操作，
            // 为此长期牺牲封面不值。
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = book.name,
            fontSize = 12.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        // 只在有进度时显示（未预制不占位，避免每本书挂一句无信息量的灰字）
        if (completed > 0) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = PrefetchText.statsPrefix,
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.primary
                )
                RollingNumber(
                    number = completed,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Normal,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = PrefetchText.statsChapterSuffix,
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

/**
 * 未连接面板：占据书架位置，卡片高度随内容自适应并在剩余空间垂直居中。
 *
 * 标志性图形「书 → 声波」点题整本书变成有声书；连接进行中声波律动。
 * 三步指引 + 页头刷新即为全部引导，失败详情在日志里（页面保持简洁）。
 */
@Composable
private fun NotConnectedPanel(
    modifier: Modifier = Modifier,
    connecting: Boolean,
) {
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        FormCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                BookWaveMark(connecting = connecting)
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = PrefetchText.connectPanelTitle,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = PrefetchText.connectPanelSubtitle,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(20.dp))
                StepTimeline(
                    steps = listOf(
                        PrefetchText.connectStep1,
                        PrefetchText.connectStep2,
                        PrefetchText.connectStep3,
                    )
                )
            }
        }
    }
}

/**
 * 标志性图形：翻开的书，声波从书页升起（书 → 有声书）。
 * [connecting] 时声波条从左到右律动，把「连接中」编码进图形本身；深浅色主题随语义色适配。
 */
@Composable
private fun BookWaveMark(connecting: Boolean, modifier: Modifier = Modifier) {
    val primary = MaterialTheme.colorScheme.primary
    val page = MaterialTheme.colorScheme.primaryContainer
    val transition = rememberInfiniteTransition(label = "bookWave")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 1100, easing = LinearEasing)),
        label = "wavePhase",
    )
    // 声波条静止高度（dp）：中缝上方居中对称的一段波形
    val baseHeights = listOf(10, 19, 28, 16, 8)
    Canvas(
        modifier = modifier
            .size(width = 128.dp, height = 104.dp)
            .semantics { contentDescription = PrefetchText.cdBookWave }
    ) {
        // 书：左右两页绕各自外下角微倾（外端上翘），中间立一根书脊条
        rotate(degrees = 7f, pivot = Offset(45.dp.toPx(), 88.dp.toPx())) {
            drawRoundRect(
                color = page,
                topLeft = Offset(30.dp.toPx(), 64.dp.toPx()),
                size = Size(30.dp.toPx(), 24.dp.toPx()),
                cornerRadius = CornerRadius(5.dp.toPx()),
            )
        }
        rotate(degrees = -7f, pivot = Offset(83.dp.toPx(), 88.dp.toPx())) {
            drawRoundRect(
                color = page,
                topLeft = Offset(68.dp.toPx(), 64.dp.toPx()),
                size = Size(30.dp.toPx(), 24.dp.toPx()),
                cornerRadius = CornerRadius(5.dp.toPx()),
            )
        }
        drawRoundRect(
            color = primary.copy(alpha = 0.35f),
            topLeft = Offset(62.dp.toPx(), 58.dp.toPx()),
            size = Size(4.dp.toPx(), 30.dp.toPx()),
            cornerRadius = CornerRadius(2.dp.toPx()),
        )
        // 声波条：底边对齐 y=52（书脊顶上方 6dp），相对书缝中心（x=64）对称
        val barWidth = 6.dp.toPx()
        val barGap = 6.dp.toPx()
        val totalWidth = barWidth * baseHeights.size + barGap * (baseHeights.size - 1)
        var x = 64.dp.toPx() - totalWidth / 2f
        baseHeights.forEachIndexed { index, base ->
            val factor = if (connecting) {
                val t = (phase + index * 0.16f) % 1f
                0.45f + 0.55f * (0.5f - 0.5f * cos(t * 2f * PI.toFloat()))
            } else {
                1f
            }
            val heightPx = (base * factor).dp.toPx().coerceAtLeast(2.dp.toPx())
            drawRoundRect(
                color = primary,
                topLeft = Offset(x, 52.dp.toPx() - heightPx),
                size = Size(barWidth, heightPx),
                cornerRadius = CornerRadius(barWidth / 2f),
            )
            x += barWidth + barGap
        }
    }
}

/** 三步操作时间线：编号圆点 + 竖向连接线（步骤存在真实先后顺序）。 */
@Composable
private fun StepTimeline(steps: List<String>) {
    Column(modifier = Modifier.fillMaxWidth()) {
        steps.forEachIndexed { index, step ->
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "${index + 1}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    if (index < steps.lastIndex) {
                        Box(
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(width = 2.dp, height = 14.dp)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.2f))
                        )
                    }
                }
                Text(
                    text = step,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(top = 3.dp)
                )
            }
        }
    }
}

/**
 * 音色分组分段控件 / 音色行 / 空态在 [PrefetchVoicePicker.kt]（同包，内部可见）。
 *
 * 单独成文件的原因：这段是全应用「音色」语言的展示面（身份色头像 + 主色环 + 实心勾，
 * 同预制书章节选择页的 VoiceCastTile），与预制书 2000 行的任务列表/骨架无关，
 * 混在本文件里会被淹没。
 */

/**
 * 页头右侧的预制进度环：已预制章数 / 总章数 + 百分比。
 *
 * 这块位置原本是死空间——页头的封面 + 书名 + 统计行只占约 60% 宽，右边常年空白。
 * 进度环填的是「这本书还要等多久」这个用户真正会问的问题：1865 章的书，
 * 看一眼就知道是 0.4% 还是 90%，比统计行里那句「· 已预制 N」好扫得多。
 * 纯展示，不引入新交互（章节数来自书架元数据，章节未加载完时不显示）。
 */
@Composable
private fun PrefetchProgressRing(
    completed: Int,
    total: Int,
    modifier: Modifier = Modifier,
) {
    if (total <= 0) return
    val fraction = (completed.toFloat() / total).coerceIn(0f, 1f)
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val ringColor = MaterialTheme.colorScheme.primary
    val label = PrefetchText.progressRingLabel(completed, total, (fraction * 100).toInt())
    Box(
        modifier = modifier
            .size(52.dp)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stroke = 5.dp.toPx()
            val inset = stroke / 2f
            val arcSize = androidx.compose.ui.geometry.Size(
                size.width - stroke,
                size.height - stroke,
            )
            drawArc(
                color = trackColor,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
            if (fraction > 0f) {
                drawArc(
                    color = ringColor,
                    startAngle = -90f,
                    sweepAngle = 360f * fraction,
                    useCenter = false,
                    topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "${(fraction * 100).toInt()}%",
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = "$completed/$total",
                fontSize = 9.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

/**
 * 章节选择二级页（预制书 tab 内的全屏覆盖页，视觉同 VoiceManagerContent 等二级页）。
 *
 * 音色在此页指定（默认「冰糖」，用户改后记住），语速由阅读实时传入，此页只负责选章节与音色。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChapterPickerPage(
    book: LegadoWebClient.LegadoBook,
    manager: com.mimotts.core.prefetch.PrefetchBookManager,
    onClose: () -> Unit,
    /** 阅读 Web 服务不在线：只展示本地已预制章节，禁用预制新章节 */
    offline: Boolean = false,
    /**
     * 章节列表的滚动状态，由调用方持有。
     *
     * 提到外层是为了让**引导演示能滚它**：`PrefetchBookContent` 的 guideRunner 拿不到
     * 本页内部的局部状态，之前 SCROLL_LIST 演示一直滚的是一级页的书架网格——而书架
     * 此刻被章节页盖着，用户看不见，等于没演（真机反馈「这一步没有动效」）。
     */
    listState: LazyListState = rememberLazyListState(),
    /**
     * 勾选集合与成段起点，同样由调用方持有——理由同上：引导演示要演「勾选」，
     * 而这两个都是本页局部状态，guideRunner 够不到。
     */
    selectedIds: Set<String> = emptySet(),
    onSelectedIdsChange: (Set<String>) -> Unit = {},
    rangeAnchor: Int? = null,
    onRangeAnchorChange: (Int?) -> Unit = {},
    /** 目录加载完成后把章节 id（按列表顺序）报给调用方：引导演示要按顺序勾前几章。 */
    onChapterIdsChange: (List<String>) -> Unit = {},
) {
    val context = LocalContext.current
    val app = remember { context.applicationContext as MiMoTTSApplication }
    val configManager = remember { app.configManager }
    val voiceCloneManager = remember { VoiceCloneManager.getInstance(context) }
    val scope = rememberCoroutineScope()

    BackHandler { onClose() }

    val bookId = remember(book.bookUrl) { PrefetchTextProcessor.safeDirName(book.bookUrl) }
    val dataVersion by manager.dataVersion.collectAsState()
    // 已完整预制章节集合：异步加载（扫盘在 IO 线程），预制内容变化后刷新
    var completedIds by remember(book.bookUrl) { mutableStateOf(emptySet<String>()) }
    // 有正文缓存的章节集合：离线时这类章也能预制（web 连不上回退正文缓存），计入可勾选集
    var contentCachedIds by remember(book.bookUrl) { mutableStateOf(emptySet<String>()) }
    // 逐章音色：用于给旧音色章打标（该章实际是谁的声音）
    var chapterVoices by remember(book.bookUrl) { mutableStateOf(emptyMap<String, String>()) }
    // 预制书所在卷的剩余空间：异步扫，读取失败为 null（只影响容量提示，不影响开始）
    var availableStorageBytes by remember(book.bookUrl) { mutableStateOf<Long?>(null) }
    LaunchedEffect(book.bookUrl, dataVersion) {
        completedIds = manager.completedChapterIds(bookId)
        contentCachedIds = manager.cachedContentChapterIds(bookId)
        chapterVoices = manager.completedChapterVoices(bookId)
        availableStorageBytes = manager.availableStorageBytes()
    }
    // 本地预制索引（离线书架数据源）：离线时按它展示章节，不请求阅读 Web 服务
    val localLibrary by manager.localLibrary.collectAsState()
    val localBook = localLibrary[bookId]
    // 这本书的预制任务（合成中/暂停/中止）。一级书架有任务条，这里只需要它的章节集合：
    // 二级页的「开始预制」按钮把任务卡的活一并干了——勾选 == 任务章节即续传，
    // 增删勾选即更新任务，不必再单独放一张会随进度反复重组的卡片
    val bookTask by manager.task.collectAsState()
    // 本书未完成的任务（同一时刻全局只有一个活动任务）
    val activeBookTask = remember(bookTask) {
        bookTask?.takeIf { it.book.bookId == bookId && !it.status.isFinished }
    }
    val taskChapterIds = remember(activeBookTask) {
        activeBookTask?.chapters?.map { it.chapterId }?.toSet() ?: emptySet()
    }
    // 任务内每章的状态：用来区分「任务里还排着、这次被取消勾选」（标 −）
    // 与「任务里已经做完、这次没勾」（**不标**——已经做完的章没什么可取消的，
    // 标个减号等于说「要把它删掉」，真机反馈「已经处理完成的为什么也有减号」）。
    val taskChapterStatus: Map<String, PrefetchChapterStatus> = remember(activeBookTask) {
        activeBookTask?.chapters?.associate { it.chapterId to it.status } ?: emptyMap()
    }
    // 正在合成的那一章：它的进度用**段数**表达（`12/50`），这跟半成品章的
    // 「已预制段数/总段数」是同一套写法（[partialPrefetchLabel]），不用另造格式。
    // 这里取任务里的实时计数，而不是本地预制索引的——索引只在预制完成时落盘，
    // 正在合成的那一章的索引里还没有段级进度，只能看任务状态。
    val processingChapter = remember(activeBookTask) {
        activeBookTask?.chapters?.firstOrNull { it.status == PrefetchChapterStatus.PROCESSING }
    }
    val processingChapterId = processingChapter?.chapterId
    // 正在合成那一章的进度：段数形式（`12/50`），与半成品章的徽标同一套写法。
    // 段数取自**任务状态**（实时），不是本地预制索引——索引只在预制完成时落盘，
    // 正在合成的那一章索引里还没有段级进度。
    val processingLabel = remember(processingChapter) {
        val c = processingChapter ?: return@remember null
        if (c.totalSegments > 0) "${c.completedSegments}/${c.totalSegments}" else PrefetchText.synthesizingShort
    }
    // 离线章节列表：本地预制索引 → LegadoChapter（id 即目录哈希，url 原样带回）
    val localChapters = remember(localBook) {
        localBook?.chapters?.map { local ->
            LegadoWebClient.LegadoChapter(
                index = local.chapterIndex ?: 0,
                title = local.chapterTitle,
                url = local.chapterId,
            )
        }
    }
    // 离线时的「已预制」打点：不看生效音色，只看盘上有没有完整音频
    val localCompletedIds = remember(localBook) {
        localBook?.chapters?.filter { it.completed }?.map { it.chapterId }?.toSet() ?: emptySet()
    }
    // 逐章「实际出现过哪些音色」：同一本书可能混音色（换音色后保留旧音频、只补没做过的段），
    // 只报建章时那一个音色就是在骗人
    val localVoiceIdsByChapter: Map<String, List<String>> = remember(localBook) {
        localBook?.chapters?.associate { it.chapterId to it.voiceIds } ?: emptyMap()
    }
    // 半成品章节（盘上有一段以上、但不齐）：徽标位改报「已预制段数/总段数」。
    // 没有它的话，暂停在最后一段的章节和「从没预制过」的章节长得一模一样。
    val localPartialLabels: Map<String, String> = remember(localBook) {
        localBook?.chapters
            ?.mapNotNull { chapter ->
                partialPrefetchLabel(chapter.completedSegments, chapter.totalSegments)
                    ?.let { chapter.chapterId to it }
            }
            ?.toMap()
            ?: emptyMap()
    }

    // 段级进度的两个来源：本地索引是历史，活动任务是最新；同章以后者覆盖前者。
    val partialSegments: Map<String, Pair<Int, Int>> = remember(localBook, activeBookTask) {
        val progress = LinkedHashMap<String, Pair<Int, Int>>()
        localBook?.chapters?.forEach { chapter ->
            if (chapter.totalSegments > 0) {
                progress[chapter.chapterId] = chapter.completedSegments to chapter.totalSegments
            }
        }
        activeBookTask?.chapters?.forEach { chapter ->
            if (chapter.totalSegments > 0) {
                progress[chapter.chapterId] = chapter.completedSegments to chapter.totalSegments
            }
        }
        progress
    }

    // 预制前存储预估：只算本次真正会新合成的章（已完整预制跳过，半成品按剩余段比例）
    val pendingStorageUnits = remember(selectedIds, completedIds, localCompletedIds, partialSegments) {
        pendingStorageChapterUnits(selectedIds, completedIds, localCompletedIds, partialSegments)
    }
    val estimatedStorageBytes = remember(pendingStorageUnits) {
        PrefetchStorageEstimate.estimateBytes(pendingStorageUnits)
    }
    val storageHint: String? = remember(
        selectedIds.isEmpty(),
        pendingStorageUnits,
        estimatedStorageBytes,
        availableStorageBytes,
    ) {
        when {
            selectedIds.isEmpty() -> null
            pendingStorageUnits <= 0.0 -> PrefetchText.storageNoExtra
            else -> {
                val freeBytes = availableStorageBytes
                when {
                    freeBytes == null || freeBytes <= 0 -> PrefetchText.storageEstimateOnly(estimatedStorageBytes)
                    estimatedStorageBytes > freeBytes -> PrefetchText.storageInsufficient(estimatedStorageBytes, freeBytes)
                    else -> PrefetchText.storageSummary(estimatedStorageBytes, freeBytes)
                }
            }
        }
    }
    val storageWarning = remember(
        selectedIds.isEmpty(),
        pendingStorageUnits,
        estimatedStorageBytes,
        availableStorageBytes,
    ) {
        val freeBytes = availableStorageBytes
        selectedIds.isNotEmpty() && pendingStorageUnits > 0.0 &&
            freeBytes != null && estimatedStorageBytes > freeBytes
    }

    var chapters by remember { mutableStateOf<List<LegadoWebClient.LegadoChapter>?>(null) }
    var chaptersError by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    // 「重新拉取目录」的触发键：章节接口失败时 [PrefetchBookManager.fetchChapters] 会退回上次的
    // 书架快照，快照里可能只有预制过的那几章。用户看到的是一个短目录，需要能手动再要一次。
    var chaptersReloadKey by remember { mutableIntStateOf(0) }

    LaunchedEffect(book.bookUrl, offline, localChapters, chaptersReloadKey) {
        // 引导占位书（guide://）：阅读里根本没有这本书，去 fetchChapters 只会白等一轮、
        // 然后落进「获取章节失败」错误态——而引导要演示的恰恰是「章节列表长什么样」。
        // 这里直接塞一批假章节：列表有内容、可勾选、可滚动，演示才成立。
        if (book.bookUrl.startsWith(GUIDE_PLACEHOLDER_URL_PREFIX)) {
            chapters = guidePlaceholderChapters()
            chaptersError = null
            loading = false
            return@LaunchedEffect
        }
        if (offline) {
            // 离线：**先看书架快照里的完整目录**（cache/shelf.json，上次在线时顺手存下的），
            // 让用户看得到「这本书一共多少章、还剩哪些没做」；从没在线拉过目录的书才退回
            // 本地预制索引里那几章。注意这里不请求阅读 Web 服务（必然失败，白等一轮）。
            // 快照同样可能带重复 url（坏数据落盘），赋值前统一去重。
            chapters = (manager.cachedChapters(bookId) ?: localChapters)
                ?.let { dedupeChaptersByUrl(it) }
            loading = false
            return@LaunchedEffect
        }
        // 重试前先清掉上一次的错误，否则「重新拉取目录」成功后错误态仍挂在页面上
        chaptersError = null
        // 先用本地快照立刻渲染（stale-while-revalidate），不要干等网络：阅读侧
        // getChapterList 发现目录为空会自动 refreshToc，而 refreshToc 对在线书源
        // 是 runBlocking 且书源请求无超时——书源慢/坏时响应长时间不回，本端要等满
        // callTimeout（90s）才返回，用户看到的就是「一直转圈拿不到章节」。
        // 这本书只要在线拉过一次目录（预制书必然拉过），快照就在盘上，先渲染它；
        // 后台刷新拿到新目录后再无缝替换，快照也没有才真的转圈等结果。
        if (chapters == null) {
            (manager.cachedChapters(bookId) ?: localChapters)
                ?.let { dedupeChaptersByUrl(it) }
                ?.let {
                    chapters = it
                    loading = false
                }
        }
        loading = chapters == null
        manager.fetchChapters(book)
            .onSuccess {
                chapters = it
                loading = false
            }
            .onFailure {
                // 快照已经先渲染过了：后台刷新失败不打断浏览（目录不全时
                // chaptersIncomplete 提示条自然会出现），毫无目录时才落错误态
                if (chapters == null) chaptersError = it.message ?: PrefetchText.chaptersLoadFailed
                loading = false
            }
    }

    // 目录变化时把章节 id 报给外层：引导的「勾选章节」演示要按列表顺序勾前几章，
    // 而 chapters 是本页局部状态（理由同 listState / selectedIds）。
    LaunchedEffect(chapters) {
        onChapterIdsChange(
            chapters.orEmpty().map { PrefetchTextProcessor.safeDirName(it.url) }
        )
    }

    // **自动勾上任务章**：这本书有未完结任务时，进来就替用户勾上任务的章节集合，
    // 于是「开始预制 · N 章」按下去就是接着干（startTask 复用原任务、跳过已完成章）。
    // 用户只要主动增删勾选，集合就不再与任务相等，按钮文案随之变「更新任务」。
    // key 含 taskChapterIds：任务被取消后集合变空，会把已勾的章还原给用户
    // （而不是永久留着任务残留的勾选）
    LaunchedEffect(book.bookUrl, taskChapterIds, offline) {
        // 离线不自动勾选：任务章节多半还没预制（盘上没音频），勾上了也删不掉、更预制不了，
        // 只会让它们以「选中」样式出现，和「没音频的行置灰」自相矛盾
        if (taskChapterIds.isNotEmpty() && !offline) {
            onSelectedIdsChange(taskChapterIds)
        }
    }

    // 预制音色：音色会烧进音频，更改后需重新预制。设置项为空时按 [PrefetchVoiceDefaults]
    // 的默认音色展示与合成（不写盘，用户点选后才固化）——与 effectiveVoice 同源。
    val uiConfig by configManager.uiSnapshot.collectAsState()
    val savedVoice = uiConfig.prefetchVoice
    val clones by voiceCloneManager.clones.collectAsState()
    var showVoiceDialog by remember { mutableStateOf(false) }
    val effectiveVoice = resolvePrefetchVoice(savedVoice)
    val effectiveVoiceName = remember(effectiveVoice, clones) {
        VoiceDisplayNameResolver.resolve(effectiveVoice) { voiceCloneManager.getClone(it) }
    }
    /** 音色 id → 展示名（旧音色章标注用；克隆已删时落到 id 本身，不显示空白） */
    val voiceNameOf: (String) -> String = { id ->
        VoiceDisplayNameResolver.resolve(id) { voiceCloneManager.getClone(it) }
    }
    var showStartConfirm by remember { mutableStateOf(false) }
    // 旧音色章节的处置（用户换音色时选定）：false = 保留旧音频、只补新章；true = 旧章节重做
    var regenerateAll by remember(book.bookUrl) { mutableStateOf(false) }
    var showRegenerateDialog by remember { mutableStateOf(false) }
    // 旧音色章：盘上有完整音频，但该章固化的音色与当前生效音色不同
    var staleVoiceNames by remember { mutableStateOf("") }
    val staleVoiceIds = remember(selectedIds, completedIds, chapterVoices, effectiveVoice) {
        selectedStaleVoiceIds(selectedIds, completedIds, chapterVoices, effectiveVoice)
    }
    // 盘上真有音频的章节集合：批量删除的有效范围（不分音色）。口径见 [chaptersWithAudioIds]。
    val chaptersWithAudio = remember(completedIds, localCompletedIds, localPartialLabels) {
        chaptersWithAudioIds(completedIds, localCompletedIds, localPartialLabels.keys)
    }
    // 待删除集合 = 勾选 ∩ 盘上真有音频；计数与按钮启用都看它（离线/在线同一套）
    val deleteTargetIds = remember(selectedIds, chaptersWithAudio) {
        prefetchDeleteTargets(selectedIds, chaptersWithAudio)
    }
    // 离线可勾选集 = 有音频 ∪ 有正文缓存：后者离线也能预制（web 连不上时章节处理回退
    // 正文缓存，manager 的离线续跑判定早已把它们算作可跑），勾上即可离线合成。
    // 在线态全部章都可勾选，不走这个集合。
    val offlineSelectable = remember(chaptersWithAudio, contentCachedIds) {
        chaptersWithAudio + contentCachedIds
    }
    var showBulkDeleteConfirm by remember { mutableStateOf(false) }
    val friendlyChaptersError = friendlyConnectionError(chaptersError)
    // 目录是否比整本短：在线态章节接口失败时 fetchChapters 会退回上次的书架快照，
    // 快照里可能只有预制过的那几章。此时「整本」chip 只能选到这几章，用户会以为
    // 「前面的章不能预制」——必须明说目录不全，并给一个重新拉取的入口。
    // 目录为空也算不全：阅读侧 refreshToc 书源失败会清空目录（delByBook→insert 非事务），
    // 这种书「一点就闪退/永远拿不到目录」，同样需要提示与重试入口。
    val chaptersIncomplete = !offline && chapters != null &&
        book.totalChapterNum > 0 && chapters.orEmpty().size < book.totalChapterNum

    var showJumpDialog by remember { mutableStateOf(false) }
    // 悬浮控制卡实测高度（px）→ 列表底部预留量。不预留的话，浮在上面的卡片会把
    // 最后几章永久遮住、滚不上来（overlay 布局的必然代价，靠 onSizeChanged 首帧回填）。
    val density = LocalDensity.current
    var controlCardHeightPx by remember { mutableIntStateOf(0) }
    val listBottomReserve = with(density) { controlCardHeightPx.toDp() + 8.dp }
    // 两点成段：长按标记起点，再点终点即选中区间（并入现有选择）；再点起点本身取消
    // （由外层持有并传入，见 ChapterPickerPage 的参数说明）

    // 封面缓存（页头展示用）：store 磁盘缓存优先，随书架请求补拉
    val covers by manager.covers.collectAsState()

    // 勾选来源（按优先级）：任务章节自动勾选 > chips「续 10/续 30/整本」> 点章节行 >
    // 长按成段。上面那个 effect 已负责第一项，这里不再自动装填阅读进度——
    // 曾按进度自动装填 10 章，但它读的 completedIds 来自另一个 effect 的异步扫盘，
    // 两个 effect 并发启动、装填 effect 的 key 又不含 completedIds：扫盘没抢过章节
    // 请求时读到空集，`filter { !in completedIds }` 全部放行，勾出来的就是含已预制
    // 章的头 10 章，且 completedIds 迟到也不会重算。已预制章混入选择本身无害
    // （startTask 断点续传会跳过），坏在「看着选好了，点开始却几乎不干活」。
    // 于是不自动装进度，空着手让用户自己选。

    val allChapters = chapters.orEmpty()

    // 章节列表变短（掉线切到本地索引、重新拉取拿到更少的章）时，成段起点可能已经越界：
    // 下一次点击会拿它去 subList 而抛 IndexOutOfBoundsException。这里直接取消标记
    LaunchedEffect(allChapters.size) {
        val anchor = rangeAnchor
        if (anchor != null && anchor >= allChapters.size) onRangeAnchorChange(null)
    }

    /**
     * 启动任务：以当前选中章节创建（或合并续传）批量预制任务；音色取「预制音色」设置。
     *
     * [limit] 只取「按章节顺序的前 N 章」（大批量弹窗的「先做前 10 章」），null = 全部选中章。
     * 已完成的章节由 [PrefetchBookManager.startTask] 的断点续传跳过，这里不额外过滤。
     */
    val startAction: (Int?) -> Unit = { limit ->
        val refs = chapters.orEmpty()
            .filter { PrefetchTextProcessor.safeDirName(it.url) in selectedIds }
            .map { PrefetchChapterRef(PrefetchTextProcessor.safeDirName(it.url), it.title, it.index) }
            .let { refs -> if (limit != null) refs.take(limit) else refs }
        scope.launch {
            val result = manager.startTask(
                book = PrefetchBookInfo(bookId = bookId, bookName = book.name, bookUrl = book.bookUrl),
                chapters = refs,
                // 旧音色章节的处置由用户在换音色时的选择决定（默认保留）
                regenerateAll = regenerateAll,
            )
            result
                .onSuccess {
                    Toast.makeText(context, PrefetchText.prefetchStarted(book.name), Toast.LENGTH_SHORT).show()
                    onClose()
                }
                .onFailure {
                    Toast.makeText(context, it.message ?: PrefetchText.startFailed, Toast.LENGTH_SHORT).show()
                }
        }
    }

    /**
     * 点「开始预制」的处理顺序：
     * 1. 盘上有旧音色章 → 先问「保留还是重做」（音色烧进音频，这是唯一需要用户拍板的地方）；
     * 2. 大批量（>20 章）→ 再确认一次额度/时长代价。
     * 两步都走完才真正 [startAction]，否则用户会在毫不知情的情况下把旧音频删光。
     */
    val requestStart = {
        when {
            staleVoiceIds.isNotEmpty() -> {
                // 弹窗点名旧章实际用过的音色（与章徽标同源）；旧实现误写当前音色名，
                // 真机出现过「弹窗说苏打、实际旧章是 cs/茉莉」
                staleVoiceNames = summarizeVoiceNames(
                    staleVoiceIds.mapNotNull { chapterVoices[it]?.takeIf(String::isNotBlank) }.distinct(),
                    voiceNameOf,
                )
                showRegenerateDialog = true
            }
            selectedIds.size > 20 -> showStartConfirm = true
            else -> startAction(null)
        }
    }

    /**
     * 离线批量删除：逐章删掉勾选里「盘上真有音频」的章节。
     *
     * 逐章走 [PrefetchBookManager.deleteChapterAudio] 而不是新增一个批量接口：单章删除已经
     * 带「任务处理中拒绝」保护、查表索引清理与完成计数失效通知，复用它可以少一条容易漏保护的路径。
     */
    val deleteSelectedAction: () -> Unit = {
        val targets = deleteTargetIds
        showBulkDeleteConfirm = false
        if (targets.isNotEmpty()) {
            scope.launch {
                var deleted = 0
                var refused = false
                targets.forEach { id ->
                    if (manager.deleteChapterAudio(bookId, id)) deleted++ else refused = true
                }
                // 删掉的章不该继续留在勾选里（盘上已经没有它们了）
                onSelectedIdsChange(selectedIds - targets)
                Toast.makeText(
                    context,
                    if (refused) PrefetchText.deleteBlockedByTask else PrefetchText.deletedChapters(deleted),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                // 书名与统计在页头（含封面），顶栏只留返回
                title = {},
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(imageVector = Icons.Default.ArrowBack, contentDescription = CommonText.back)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.background,
                ),
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            // 页头：封面 + 书名 + 统计——这本书才是页面的主体
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    // 与列表卡同为 12dp：本页主体内容统一比悬浮卡宽 4dp/侧，
                    // 让悬浮卡的左右轮廓不与列表连成一条直线
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 封面（页头展示）：按 bookId 取，与书架同一口径
                val coverBytes = covers[bookId]
                val coverBitmap = remember(coverBytes) {
                    coverBytes?.takeIf { it.isNotEmpty() }?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                }
                Box(
                    modifier = Modifier
                        .size(width = 44.dp, height = 58.dp)
                        .clip(RoundedCornerShape(6.dp))
                ) {
                    if (coverBitmap != null) {
                        Image(
                            bitmap = coverBitmap.asImageBitmap(),
                            contentDescription = PrefetchText.bookCover(book.name),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Box(
                            modifier = Modifier
                        .fillMaxSize()
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Default.MenuBook,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
                // 页头只回答两个问题：这是哪本书（封面+书名）、预制到哪了（进度环）。
                // 书名与统计挤在 8dp 高的行里硬塞 3 行文字也是挤的根源
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = book.name,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                // 页头右侧：预制进度环
                // 分母必须是**整本书的章数**，不能是「当前列表里的章数」：
                // 离线时 `chapters` 只有本地已预制的那几章（这本书就只有 1 章），
                // 用它当分母会把「1 / 1865」算成「1 / 1 = 100%」——真机上看着像整本都做完了。
                // 总章数来自书架元数据（在线拉取 / 离线读 cache/shelf.json 快照），
                // 只有元数据缺失（totalChapterNum == 0）时才退回列表长度。
                PrefetchProgressRing(
                    completed = completedIds.size,
                    total = if (book.totalChapterNum > 0) book.totalChapterNum else (chapters?.size ?: 0),
                )
            }
            Spacer(modifier = Modifier.height(10.dp))

            // 离线说明（在线时这里不占位）：离线不能预制，留着预制入口只会误导
            if (offline) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.CloudOff,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = if (offline) {
                            PrefetchText.pickerHintOffline
                        } else {
                            PrefetchText.pickerHintOnline
                        },
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            // 目录不全（在线态却只拿到快照里那几章）：直接说清楚，否则用户会以为
            // 「前面的章不能预制」。这里必须给「重新拉取」，不然页面得退出去再进才有救。
            if (chaptersIncomplete) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = if (chapters.orEmpty().isEmpty()) {
                            PrefetchText.emptyToc
                        } else {
                            PrefetchText.partialToc(chapters.orEmpty().size, book.totalChapterNum)
                        },
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = { chaptersReloadKey++ },
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Text(text = PrefetchText.reloadToc, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            // 列表与控制卡改为 Z 轴重叠（Box overlay）：列表铺满剩余高度，控制卡浮在其上。
            // 章节会从卡片底下穿过（滚动时能看到半行被卡片边缘切断）——这才是「悬浮」的视觉证据。
            // 旧实现是 Column 顺序堆叠 + offset(-8dp)：列表下沿恰好止于卡片上沿，
            // 遮挡比仅 7% 且压住的全是空白，真机上一眼看不出悬浮（已实测确认）。
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                // 列表卡：章节多选装在白卡容器里，加载/错误态同样在卡内居中呈现
                AppCard(
                    modifier = Modifier
                        .fillMaxSize()
                        // 左右比悬浮卡各多露 8dp（列表更宽）：同宽时两卡轮廓连成一条直线，
                        // 大脑只看到「一张卡」；错开才有上下两层的台阶感
                        .padding(horizontal = 12.dp)
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        when {
                            loading -> CircularProgressIndicator()
                            chaptersError != null -> Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(horizontal = 20.dp),
                            ) {
                                IconBadge(icon = Icons.Default.CloudOff, size = 72, iconSize = 36)
                                Spacer(modifier = Modifier.height(16.dp))
                                Text(
                                    text = friendlyChaptersError?.title ?: PrefetchText.chaptersLoadFailed,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                                if (friendlyChaptersError?.hint != null) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(
                                        text = friendlyChaptersError.hint,
                                        fontSize = 12.sp,
                                        lineHeight = 18.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                            else -> LazyColumn(
                                state = listState,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .guideAnchor(GuideAnchor.BOOK_PICKER_LIST),
                                // 底部预留：最后几章会被浮在滑动进行中虚化
                                contentPadding = PaddingValues(
                                    start = 4.dp,
                                    end = 4.dp,
                                    top = 6.dp,
                                    bottom = 6.dp + listBottomReserve,
                                ),
                            ) {
                                // key 兜底带 index：两条数据入口都过了 dedupeChaptersByUrl，
                                // 这里再防一次——坏数据若从别的路径漏进来，重复 key 会让
                                // Compose 直接崩溃（「key was already used」）。
                                itemsIndexed(chapters.orEmpty(), key = { position, item -> "${item.url}#$position" }) { position, chapter ->
                                    val chapterId = PrefetchTextProcessor.safeDirName(chapter.url)
                                    if (position > 0) {
                                        // 行间发丝分隔线：落在其上不改变当前选中
                                        Box(
                                            modifier = Modifier
                                                .padding(start = 78.dp, end = 14.dp)
                                                .fillMaxWidth()
                                                .height(1.dp)
                                                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                                        )
                                    }
                                    ChapterRow(
                                        index = chapter.index,
                                        title = chapter.title,
                                        selected = chapterId in selectedIds,
                                        anchored = position == rangeAnchor,
                                        // 已预制徽标：离线/在线同一口径——只看盘上有没有完整音频
                                        completed = chapterId in completedIds || chapterId in localCompletedIds,
                                        // 该章盘上实际出现过的音色全部标出来：同一本书可能混音色
                                        // （换音色后保留旧音频、只补没做过的段），只报建章那一个
                                        // 音色就是在骗人——真机被反馈过「明明多个音色只显示一个」
                                        voiceLabel = (
                                            localVoiceIdsByChapter[chapterId]
                                                ?: listOfNotNull(chapterVoices[chapterId]?.takeIf { it.isNotBlank() })
                                            )
                                            .takeIf { it.isNotEmpty() }
                                            ?.let { summarizeVoiceNames(it, voiceNameOf) },
                                        // 盘上有一段以上但不齐：徽标改报进度，免得看起来像没预制过
                                        partialLabel = localPartialLabels[chapterId],
                                        // 正在合成的那一章：徽标位报**段数**（`12/50`），
                                        // 与半成品章的写法一致；其余章的徽标仍报音色。
                                        processingLabel = if (chapterId == processingChapterId) {
                                            processingLabel
                                        } else {
                                            null
                                        },
                                        // 行尾任务图标：与**任务原有章节集合**的差集。
                                        // 在任务里且仍被勾选 = 排队等待；被勾上但任务里没有 = 本次新增；
                                        // 在任务里但被取消勾选 = 本次取消。
                                        taskMark = when {
                                            // 离线不做任务管理：离线根本不能预制新章，
                                            // 「新增 / 取消预制」这些标记没有对应的操作
                                            // （真机反馈「离线这边不需要支持管理预制任务」）。
                                            offline -> null
                                            // 没有进行中的任务就没有「更新」这回事：
                                            // 此时勾选只是选范围，不该满屏都标成「新增」
                                            taskChapterIds.isEmpty() -> null
                                            // 正在合成的那一章不标任何图标：它的状态由行尾的
                                            // 段数徽标（`12/50`）说，再加个图标是重复表达。
                                            chapterId == processingChapterId -> null
                                            // 任务里这一章**已经做完**：什么都不标。
                                            // 标 − 等于说「这次更新要把它删掉」，可它已经做完了、
                                            // 取消勾选并不等于删除音频（删除是另一套「勾选 + 删除按钮」）；
                                            // 标时钟也错——它不排在队列里，它已经跑完了。
                                            taskChapterStatus[chapterId] in setOf(
                                                PrefetchChapterStatus.COMPLETED,
                                                PrefetchChapterStatus.PARTIAL,
                                            ) -> null
                                            chapterId in taskChapterIds && chapterId in selectedIds ->
                                                TaskMark.WAITING
                                            chapterId in taskChapterIds -> TaskMark.REMOVED
                                            chapterId in selectedIds -> TaskMark.ADDED
                                            else -> null
                                        },
                                        // 离线时列表是整本目录：盘上没音频也没正文缓存的章
                                        // 既不能预制（正文只能从阅读 Web 服务或缓存取）也不能删，
                                        // 只作目录条目置灰展示（在线时全部可选）
                                        selectable = !offline || chapterId in offlineSelectable,
                                        onToggle = {
                                            val anchor = rangeAnchor
                                            if (anchor != null && anchor != position) {
                                                // 两点成段：区间并入现有选择（已有装填不覆盖，清空可重置）
                                                val from = minOf(anchor, position)
                                                val to = maxOf(anchor, position)
                                                // 列表可能在长按之后变短（掉线切本地索引、重新拉取章节），
                                                // 越界的 subList 会直接抛 IndexOutOfBoundsException 崩掉页面
                                                if (from in allChapters.indices && to in allChapters.indices) {
                                                    onSelectedIdsChange(
                                                        selectedIds + allChapters.subList(from, to + 1)
                                                            .map { PrefetchTextProcessor.safeDirName(it.url) }.toSet()
                                                    )
                                                }
                                                onRangeAnchorChange(null)
                                            } else {
                                                onSelectedIdsChange(
                                                    if (chapterId in selectedIds) {
                                                        selectedIds - chapterId
                                                    } else {
                                                        selectedIds + chapterId
                                                    }
                                                )
                                                onRangeAnchorChange(null)
                                            }
                                        },
                                        onAnchor = {
                                            onRangeAnchorChange(if (rangeAnchor == position) null else position)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                // 悬浮控制卡：浮在列表之上（Z 轴重叠），章节从卡片底下穿过——
                // 这才是「悬浮」的视觉证据。旧实现是 offset(-8dp) 去压住列表底边，
                // 那种重叠只有 8dp 且压住的全是空白，真机上构不成任何可感知的分层
                // （已实测确认）。
                // **离线态同样出这张卡**：连不上阅读时也能删已有的音频、全选已有章节
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        // 卡底 14dp
                        .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 14.dp)
                        // 实测卡片高度回填给列表底部留白，否则末章会被卡片永久遮住
                        .onSizeChanged {
                            controlCardHeightPx = it.height
                        }
                        .shadow(
                            elevation = 8.dp,
                            shape = RoundedCornerShape(20.dp),
                            clip = false,
                        ),
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    // 深色模式再抬一层底色：投影在深色背景上几乎看不见，只靠阴影会「消失」
                    tonalElevation = if (isDarkTheme()) 2.dp else 0.dp,
                ) {
                    Column {
                        // 第一层：批量装填与定位。离线只留「全选已有」——只勾盘上有音频的章
                        // （预制完成/半成品，用户口径「预制中和预制完成的」）；有正文缓存的章
                        // 要离线合成时自己点选，不混进全选（2026-11-15 用户拍板）。
                        // 在线态只留「整本」：「续 10 / 续 30」这类**分批续传**功能已下线
                        // （真机反馈「续章节的功能感觉可以删了」）——它们按阅读进度装填未预制章，
                        // 但用户真正要的是「把剩下的都做了」或「点章节自己挑」，分批续传反而
                        // 让「点开始却几乎不干活」的老毛病更难察觉（装填的是含已预制章的头 N 章）。
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 10.dp, end = 6.dp, top = 8.dp)
                                .guideAnchor(GuideAnchor.BOOK_PICKER_BATCH),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (offline) {
                                HeroChip(
                                    text = PrefetchText.selectExisting,
                                    enabled = chaptersWithAudio.isNotEmpty(),
                                ) { onSelectedIdsChange(chaptersWithAudio) }
                            } else {
                                HeroChip(text = PrefetchText.wholeBook, enabled = chapters != null) {
                                    onSelectedIdsChange(
                                        allChapters.map { PrefetchTextProcessor.safeDirName(it.url) }.toSet()
                                    )
                                }
                            }
                            // 「清空」常驻：只在有勾选时才出现的话，控件会随勾选状态出现/消失，
                            // 位置跟着跳，用户想「清掉重来」时反而找不到它（真机反馈）。
                            // 无勾选时置灰而不是隐藏——位置稳定，点了没反应也一眼可见是为什么。
                            HeroChip(
                                text = CommonText.clear,
                                enabled = selectedIds.isNotEmpty(),
                            ) { onSelectedIdsChange(emptySet()) }
                            // 「已选 N 章」报的是**勾选数**，不是「可删除数」。
                            // 旧实现用 deleteTargetIds.size（勾选 ∩ 盘上真有音频的章）：点「整本」
                            // 勾了 1865 章却显示「已选 1 章」（只有 1 章预制过）——用户看到的是
                            // 一个跟自己的操作完全对不上的数字（真机反馈「章节数量显示有点问题，
                            // 全选也只算预制过的章节」）。
                            // 可删除的章数由删除确认弹窗按 deleteTargetIds 报，两处各说各的，
                            // 那里才是「真的会删掉几章」。
                            if (selectedIds.isNotEmpty()) {
                                Text(
                                    text = PrefetchText.selectedCount(selectedIds.size),
                                    fontSize = 14.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                            Spacer(modifier = Modifier.weight(1f))
                            TextButton(
                                onClick = { showJumpDialog = true },
                                enabled = chapters != null,
                                contentPadding = PaddingValues(horizontal = 10.dp),
                            ) { Text(PrefetchText.jumpToChapter, fontSize = 13.sp, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                        // 预制前存储提示：只在有勾选时出现，不挤压第一层计数与第二层按钮。
                        // 预计值随勾选/进度实时重算；剩余空间读不到时只显示预计大小，不误报。
                        if (selectedIds.isNotEmpty() && storageHint != null) {
                            Text(
                                text = storageHint,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                color = if (storageWarning) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 12.dp, top = 2.dp),
                            )
                        }
                        // 层间发丝线：与列表卡内的行分隔线同一画法（起于圆点列之后）
                        Box(
                            modifier = Modifier
                                .padding(start = 78.dp, end = 14.dp, top = 2.dp)
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                        )
                        // 第二层：操作区。左侧是音色选择器（在线/离线都显示：离线预制同样烧音色，
                        // 选音色只读本地配置不需网络），右侧是删除 + 主操作。
                        // 音色曾**独占一整行**（真机反馈「单独给它放那太占地方」）：那一行只有
                        // 一个「麦克风 + 音色名 ⌄」，却把控制卡下方整行占满，删掉后信息更集中。
                        // 现在音色并入操作行左侧（weight 填满剩余空间，文字过长省略），
                        // 「已选 N 章」在它右侧、按钮左侧——选了几章仍一眼可见。
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            // 音色选择器在线/离线都显示（离线预制同样烧音色；选音色只读本地配置不需网络）
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { showVoiceDialog = true }
                                    .padding(vertical = 6.dp)
                                    .guideAnchor(GuideAnchor.BOOK_PICKER_VOICE),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Mic,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = effectiveVoiceName,
                                    // 14sp：与这一层的计数文字、按钮文字同一档（13sp 时这行明显更小，看着不成套）
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    imageVector = Icons.Default.ExpandMore,
                                    contentDescription = PrefetchText.selectPrefetchVoice,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            // 「已选 N 章」不占这一层：左边是音色名、右边是「删除 / 开始预制」，
                            // 挤进来会把音色名压成「御…」（真机反馈）。数量也不能丢——真机反馈过
                            // 「勾了 10 章却不显示已选 N 章」，用户没法确认勾选生效，
                            // 所以它挪到上一层（批量装填那行）的空白处。
                            if (offline) {
                                // 离线也能预制：有正文缓存的章（offlineSelectable）在 web 连不上时
                                // 会回退缓存合成，勾选后走与在线同一个 requestStart（含换音色、
                                // 超过 20 章确认弹窗）。没有音频也没有缓存的章勾不了，不会空转
                                Button(
                                    onClick = { requestStart() },
                                    enabled = selectedIds.isNotEmpty(),
                                    // 与在线态「开始预制」同尺寸：42dp 高、20dp 内边距、14sp 字
                                    modifier = Modifier
                                        .height(42.dp)
                                        .guideAnchor(GuideAnchor.BOOK_PICKER_START),
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 20.dp),
                                    elevation = ButtonDefaults.buttonElevation(
                                        defaultElevation = 0.dp,
                                        pressedElevation = 0.dp
                                    ),
                                ) {
                                    Text(
                                        text = if (taskChapterIds.isEmpty() || selectedIds == taskChapterIds) {
                                            PrefetchText.startPrefetch
                                        } else {
                                            PrefetchText.updateTask
                                        },
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                    )
                                }
                                // 不放垃圾桶图标和「勾选要删除的章节」这类说明：
                                // 红色按钮本身就说明它是干什么的，再配图标加文案纯属重复（真机反馈过）。
                                // 数量也不写在按钮上（真机反馈「数量显示在按键上不好看」），
                                // 改到左侧一行小字，按钮文案恒定是「删除」。
                                Button(
                                    onClick = { showBulkDeleteConfirm = true },
                                    enabled = deleteTargetIds.isNotEmpty(),
                                    modifier = Modifier.height(42.dp),
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 20.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.error,
                                        contentColor = MaterialTheme.colorScheme.onError,
                                    ),
                                    elevation = ButtonDefaults.buttonElevation(
                                        defaultElevation = 0.dp,
                                        pressedElevation = 0.dp
                                    ),
                                ) {
                                    Text(
                                        text = CommonText.delete,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                    )
                                }
                            } else {
                                // 删除入口与离线态同一套标准：**带文案的按钮，不用裸图标**。
                                // 旧实现是 18dp 红色垃圾桶图标、紧贴「音色 ⌄」右侧，读起来像
                                // 「删除这个音色」（真机反馈「点击右侧音色也可以删除，重复功能」同源问题）；
                                // 红色只作内容色强调、不做实心填充，免得跟右侧主操作「开始预制」抢视线
                                TextButton(
                                    onClick = { showBulkDeleteConfirm = true },
                                    enabled = deleteTargetIds.isNotEmpty(),
                                    modifier = Modifier.height(42.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp),
                                ) {
                                    Text(
                                        text = CommonText.delete,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        color = if (deleteTargetIds.isNotEmpty()) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                                        },
                                    )
                                }
                                Button(
                                    onClick = { requestStart() },
                                    enabled = selectedIds.isNotEmpty(),
                                    // 与离线态那个「删除」按钮同尺寸：42dp 高、20dp 内边距、14sp 字
                                    // 与离线态共用同一锚点 key：两分支互斥，同一时刻只注册一个
                                    modifier = Modifier
                                        .height(42.dp)
                                        .guideAnchor(GuideAnchor.BOOK_PICKER_START),
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 20.dp),
                                    elevation = ButtonDefaults.buttonElevation(
                                        defaultElevation = 0.dp,
                                        pressedElevation = 0.dp
                                    ),
                                ) {
                                    Text(
                                        // 数量不写进按钮（真机反馈「数量显示在按键上不好看」）：
                                        // 选了几章看左侧「已选 N 章」，这里只回答「点了会发生什么」。
                                        // taskChapterIds 为空 = 这本书还没有未完成任务，一律「开始预制」；
                                        // 有任务且勾选与任务章节一致 = 续传，也是「开始预制」；否则才是「更新任务」
                                        text = if (taskChapterIds.isEmpty() || selectedIds == taskChapterIds) {
                                            PrefetchText.startPrefetch
                                        } else {
                                            PrefetchText.updateTask
                                        },
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                        // 成段起点提示单独占一行：放进第二层 Row 会挤掉提示文字和删除按钮。
                        // 取消起点的入口在章节行的「起点 ×」标签上，这里不再放第二个按钮
                        val anchorIndex = rangeAnchor
                        if (anchorIndex != null) {
                            Text(
                                // 不再写「起点：第 N 章」——那一章的行上已有「起点」标签，
                                // 这里只留动作提示，免得同一件事在屏幕上下说两遍
                                text = PrefetchText.rangeHint,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 12.dp, bottom = 8.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f))
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                            )
                        }
                    }
                }
            }
        }

    }
    if (showVoiceDialog) {
        // 弹窗内的分组 tab（预置 / 克隆）默认落在当前生效音色那一组，
        // 免得用户进来先看到「选了个克隆音色，列表却停在预置」
        var groupTab by remember { mutableStateOf(voiceGroupTabOf(effectiveVoice, clones)) }
        val options = remember(groupTab, clones) { buildVoiceOptions(groupTab, clones) }
        // 预置音色的头像字/身份色来自音色目录，先按 id 索引好（共 9 项，进组合前算一次）
        val presetById = remember { presetVoices.associateBy { it.id } }
        AlertDialog(
            onDismissRequest = { showVoiceDialog = false },
            // 视觉同其余弹窗：extraLarge 圆角 + surface 底（VoiceCloneDialogs / UpdateDialog）
            shape = MaterialTheme.shapes.extraLarge,
            containerColor = MaterialTheme.colorScheme.surface,
            title = {
                Text(
                    text = PrefetchText.selectPrefetchVoice,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                Column {
                    // 「烧进音频」是全弹窗最该先知道的代价：淡底条比一行灰字更不容易被跳过
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    ) {
                        Text(
                            text = PrefetchText.voiceBurnNotice,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    VoiceGroupSegmented(selected = groupTab, onSelect = { groupTab = it })
                    Spacer(modifier = Modifier.height(6.dp))
                    // 列表区固定高度：两组音色数量差很大（预置 8 项 / 克隆常为 0~2 项），
                    // 按内容自适应会让弹窗在切换分组时上下抽动，所以用定高 + 内部滚动兜住。
                    Box(modifier = Modifier.height(300.dp)) {
                        if (options.isEmpty()) {
                            VoiceGroupEmpty(
                                tab = groupTab,
                                modifier = Modifier.align(Alignment.Center),
                            )
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                // 行距靠选中底色的圆角自己分区，不留缝（留缝列表会显得碎）
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                items(options, key = { it.id }) { option ->
                                    VoicePickerRow(
                                        option = option,
                                        preset = presetById[option.id],
                                        selected = option.id == effectiveVoice,
                                        onClick = {
                                            // 关窗 + 落盘：选中即生效，不再给一个「确定」按钮——
                                            // 单选列表点一下就该结束，多一步确认纯属多余
                                            showVoiceDialog = false
                                            app.writeScope.launch {
                                                configManager.setPrefetchVoice(option.id)
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showVoiceDialog = false }) { Text(CommonText.cancel) }
            }
        )
    }

    // 换音色后续跑：盘上有旧音色章时先问怎么处置（用户的进度不该被默默删掉）
    if (showRegenerateDialog) {
        // 弹窗一眼能扫完：主行报旧音色 + 完成度，副行给一句结果；
        // 全章已完成（selPending == 0）时「保留」点下去就是空跑，直接置灰
        val selDone = selectedIds.count { it in completedIds }
        val selPending = selectedIds.size - selDone
        AlertDialog(
            onDismissRequest = { showRegenerateDialog = false },
            title = { Text(PrefetchText.staleVoiceTitle) },
            text = {
                Column {
                    Text(PrefetchText.staleVoiceSummary(staleVoiceIds.size, staleVoiceNames))
                    Spacer(modifier = Modifier.height(4.dp))
                    if (selPending > 0) {
                        Text(
                            PrefetchText.stalePending(selPending),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Text(
                            PrefetchText.staleDoneNote,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    regenerateAll = true
                    showRegenerateDialog = false
                    if (selectedIds.size > 20) showStartConfirm = true else startAction(null)
                }) { Text(PrefetchText.regenerate) }
            },
            dismissButton = {
                TextButton(
                    enabled = selPending > 0,
                    onClick = {
                        regenerateAll = false
                        showRegenerateDialog = false
                        if (selectedIds.size > 20) showStartConfirm = true else startAction(null)
                    }
                ) { Text(PrefetchText.keepOldVoice) }
            }
        )
    }

    if (showStartConfirm) {
        val selectedCount = selectedIds.size
        // 预估只在真正开跑前有意义：此时还没有实测样本，用默认速度保守外推
        val estimateAll = PrefetchEta.formatDuration(
            PrefetchEta.estimateMillis(selectedCount, PrefetchEta.DEFAULT_SECONDS_PER_CHAR)
        )
        val estimateBatch = PrefetchEta.formatDuration(
            PrefetchEta.estimateMillis(START_BATCH_SIZE, PrefetchEta.DEFAULT_SECONDS_PER_CHAR)
        )
        AlertDialog(
            onDismissRequest = { showStartConfirm = false },
            title = { Text(PrefetchText.startConfirmTitle) },
            text = {
                Column {
                    Text(
                        PrefetchText.startConfirmMessage(selectedCount, estimateAll, START_BATCH_SIZE, estimateBatch)
                    )
                    if (storageHint != null) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = storageHint,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            color = if (storageWarning) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                        if (pendingStorageUnits > 0.0) {
                            Text(
                                text = PrefetchText.storageEstimateNote,
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showStartConfirm = false
                    startAction(null)
                }) { Text(PrefetchText.startAll) }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    // 先跑一小批：让用户亲耳确认音色与音质，再决定要不要整本
                    TextButton(onClick = {
                        showStartConfirm = false
                        startAction(START_BATCH_SIZE)
                    }) { Text(PrefetchText.startFirstBatch(START_BATCH_SIZE)) }
                    TextButton(onClick = { showStartConfirm = false }) { Text(CommonText.cancel) }
                }
            }
        )
    }

    if (showJumpDialog) {
        // 千章书的直接定位：按章号跳转；阅读进度作为快捷填充
        var jumpInput by remember { mutableStateOf("") }
        val totalChapters = chapters?.size ?: 0
        AlertDialog(
            onDismissRequest = { showJumpDialog = false },
            title = { Text(PrefetchText.jumpDialogTitle) },
            text = {
                Column {
                    AppTextField(
                        value = jumpInput,
                        onValueChange = { jumpInput = it.filter(Char::isDigit).take(5) },
                        label = PrefetchText.jumpFieldLabel(totalChapters),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    if (book.durChapterIndex > 0) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = PrefetchText.readingProgress(book.durChapterIndex + 1),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { jumpInput = (book.durChapterIndex + 1).toString() }
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = jumpInput.toIntOrNull()?.coerceIn(1, totalChapters)
                    if (target != null) {
                        showJumpDialog = false
                        scope.launch { listState.scrollToItem(target - 1) }
                    }
                }) { Text(PrefetchText.jump) }
            },
            dismissButton = {
                TextButton(onClick = { showJumpDialog = false }) { Text(CommonText.cancel) }
            }
        )
    }

    // 批量删除确认（离线/在线共用）
    if (showBulkDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showBulkDeleteConfirm = false },
            title = { Text(PrefetchText.deleteDialogTitle) },
            text = {
                Text(
                    if (offline) {
                        PrefetchText.deleteMessageOffline(book.name, deleteTargetIds.size)
                    } else {
                        PrefetchText.deleteMessage(book.name, deleteTargetIds.size)
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = { deleteSelectedAction() }) {
                    Text(CommonText.delete, color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBulkDeleteConfirm = false }) { Text(CommonText.cancel) }
            }
        )
    }

}

/**
 * 章节行（playlist 式）：序号徽标 + 标题 + 状态。
 *
 * 点击 = 单章勾选/取消；**长按 = 标记为成段起点**（再点另一章即选中两点区间，
 * 由调用方处理）。选中态由序号徽标实心 + 行底色承载；[anchored] 为成段起点，
 * 徽标以主色描边区分；既没勾选也没预制的章，序号徽标是一圈**淡描边空心框**（没有框时数字
 * 直接浮在行里，看不出列宽也看不出它是个可点的徽标）。已预制徽标 = **纯状态标签**（显示该章盘上实际固化的音色），
 * 不可点击——删除统一走「勾选 + 底部删除按钮」，同一动作不再给两套手势。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChapterRow(
    index: Int,
    title: String,
    selected: Boolean,
    anchored: Boolean,
    completed: Boolean,
    /** 非空 = 该章音频固化的音色与当前生效音色不同（旧音色章，徽标显示它实际的声音） */
    voiceLabel: String? = null,
    /**
     * 非空 = 该章盘上有音频但不齐（例如 `49/50`），未完成时徽标改报进度。
     *
     * 判据是「盘上音频齐全」，磁盘被清理或预制中途暂停都会留下差几段的章节；没有这一项，
     * 这类章节会和「从没预制过」长得完全一样。
     */
    partialLabel: String? = null,
    /**
     * 非空 = 这一章**正在合成**，值是段数进度（`12/50`）。
     *
     * 与 [partialLabel] 同一套写法（都是「已合成段数/总段数」），不用另造格式：
     * 正在合成的那一章，段级进度只存在于**任务状态**里（本地预制索引只在章落盘时写），
     * 所以这一项由调用方从任务读出来传进来。
     */
    processingLabel: String? = null,
    /**
     * 该行在**当前任务**里的角色（行尾图标位用）：
     *
     * - null：既不在任务里，也不在本次勾选里 —— 不画图标
     * - [TaskMark.WAITING]：这一章在任务里、但还没轮到（等待中）——画时钟
     * - [TaskMark.ADDED]：这一章在任务里、且是用户**新勾上**的（相对任务原有章节集合为新增）——画 ＋
     * - [TaskMark.REMOVED]：这一章在任务里、但用户**取消了勾选**（任务会把它摘掉）——画 −
     *
     * 「新增 / 取消」是相对**任务原有集合**的差集，不是相对盘上有没有音频：
     * 用户在更新任务时多勾一章 = 这次更新要新增；取消勾掉一章 = 这次更新要摘掉。
     * 这三态都必须能一眼分开，否则用户改完勾选不知道自己的改动会被怎么处理。
     */
    taskMark: TaskMark? = null,
    /**
     * 该行能不能被勾选。
     *
     * 离线时章节列表按书架快照展示**整本目录**，其中既没音频也没正文缓存的章
     * 既不能预制（正文只能从阅读 Web 服务或已缓存正文取）也不能删除——勾它毫无意义。
     * 这类行置灰、不响应点击与长按，只作为目录条目存在（用户仍能看到「后面还有多少章没做」）。
     * 有正文缓存的章离线可勾选可预制（web 连不上回退缓存），见 offlineSelectable。
     */
    selectable: Boolean = true,
    onToggle: () -> Unit,
    onAnchor: () -> Unit,
) {
    // 已预制 = 序号徽标绿色实心（语义色，深浅主题各取对应值；浅底白字/深底深绿字保证对比）
    val darkTheme = isDarkTheme()
    val completedBg = if (darkTheme) SuccessDark else SuccessLight
    val completedFg = if (darkTheme) Color(0xFF052E16) else Color.White
    // 「已预制 + 被勾选」= **青色**，不是把绿色覆盖成主色：
    // 绿色只回答「盘上有没有音频」，主色只回答「这次要不要做」——两件事同时成立时
    // 必须两个信号都在，用主色盖掉绿色等于把「已做过」这个事实抹掉（真机反馈「不能覆盖」）。
    // 选青色是因为它正好是绿+蓝的加色结果：「两者兼有」这个含义不用另教一遍
    // （真机反馈「绿色+蓝色等于青色，那就用青色」）。取配色表的 tertiary 色族，
    // 浅色深色各自成对（onTertiary 是配好的前景色，不用自己挑）。
    val bothBg = MaterialTheme.colorScheme.tertiary
    val bothFg = MaterialTheme.colorScheme.onTertiary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(
                when {
                    selected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
                    anchored -> MaterialTheme.colorScheme.primary.copy(alpha = 0.04f)
                    else -> Color.Transparent
                }
            )
            // 不可勾选的行（离线时的「纯目录章」）连长按一起关掉：combinedClickable 的
            // enabled 只影响涟漪与语义，长按仍会触发；索性整体不挂手势
            .then(
                if (selectable) {
                    Modifier.combinedClickable(onClick = onToggle, onLongClick = onAnchor)
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 序号徽标：定宽 30dp 保证各行列对齐，四位数章节号也放得下；
        // 选中 = 主色实心，成段起点 = 主色描边空心，已预制 = 绿色实心，其余 = 淡描边空心。
        // 描边与底色必须用同一个 shape（badgeShape），否则圆角对不上会露出毛边。
        // 这里不用 clip：clip 会把描边宽度裁掉一半（1dp 只剩 0.5dp，淡描边基本看不见）
        val badgeShape = RoundedCornerShape(7.dp)
        Box(
            modifier = Modifier
                .width(30.dp)
                .background(
                    shape = badgeShape,
                    color = when {
                        // 已预制 + 已勾选 = 第三种颜色（琥珀）：绿色与主色**并存**，
                        // 不能用主色把绿色盖掉——绿色说的是「盘上已有音频」，
                        // 主色说的是「这次任务要做」，两个信号必须同时可见。
                        completed && selected -> bothBg
                        selected -> MaterialTheme.colorScheme.primary
                        anchored -> Color.Transparent
                        completed -> completedBg
                        else -> Color.Transparent
                    },
                )
                .then(
                    when {
                        // 起点环：这一章同时被勾选时底是主色实心，环必须换反色才看得见——
                        // 「起点在哪」是区间选择唯一的锚，任何状态下都不能被选中样式盖掉
                        anchored -> Modifier.border(
                            width = 2.dp,
                            color = if (selected) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            shape = badgeShape,
                        )
                        // 实心底（已勾选 / 已预制）本身就是形状，再加描边只是脏边
                        selected || completed -> Modifier
                        // 空心序号也画一圈淡描边：没有框时数字直接浮在行里，
                        // 既看不出这一列的对齐宽度，也看不出它是个有形状的徽标
                        // （真机反馈「没有框还是挺难看」）
                        else -> Modifier.border(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.32f),
                            shape = badgeShape,
                        )
                    }
                )
                .padding(vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "${index + 1}",
                fontSize = 10.sp,
                fontWeight = if (selected || completed) FontWeight.Bold else FontWeight.Medium,
                color = when {
                    completed && selected -> bothFg
                    selected -> MaterialTheme.colorScheme.onPrimary
                    anchored -> MaterialTheme.colorScheme.primary
                    completed -> completedFg
                    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                },
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = title,
            fontSize = 14.sp,
            lineHeight = 18.sp,
            // 不可勾选的目录章压暗：它只是一行「这本书还有这一章」，点了不会有任何反应，
            // 用正常前景色会让人以为漏点了
            color = if (selectable) {
                MaterialTheme.colorScheme.onBackground
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (anchored) {
            // 文字标签兜底：只靠序号描边的话，选中态（主色实心）几乎看不出起点在哪。
            // 标签自带 ×，点它就地取消起点——底部不再另给一个「取消标记」按钮，
            // 免得和「清空」挤在一起变成两个长得一样的取消入口。
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable(onClick = onAnchor)
                    .semantics { contentDescription = PrefetchText.cdClearRangeStart },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 5.dp, end = 3.dp, top = 2.dp, bottom = 2.dp),
                ) {
                    Text(
                        text = PrefetchText.rangeStart,
                        fontSize = 10.sp,
                        lineHeight = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(start = 1.dp)
                            .size(11.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.width(6.dp))
        }
        // 行尾徽标 = 纯状态标签：完整章显示该章盘上实际固化的音色（未记录音色时写「已预制」），
        // 半成品章显示「已预制段数/总段数」，正在合成的章也显示段数进度。
        // 删除统一走「勾选 + 底部删除按钮」——这里再挂一个删除入口等于同一个动作两套
        // 手势，而且它长得像标签，用户根本猜不到能点（真机被反馈过「重复功能」）。
        val badgeText = when {
            processingLabel != null -> processingLabel
            completed -> voiceLabel ?: PrefetchText.badgePrefetched
            else -> partialLabel
        }
        if (badgeText != null) {
            val badgeDescription = when {
                processingLabel != null -> PrefetchText.cdChapterProcessing(processingLabel)
                completed -> PrefetchText.chapterVoicePrefix + (voiceLabel ?: PrefetchText.voiceNotRecorded)
                else -> PrefetchText.chapterSegmentsPrefix + partialLabel.orEmpty()
            }
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.semantics {
                    contentDescription = badgeDescription
                },
            ) {
                Text(
                    text = badgeText,
                    fontSize = 10.sp,
                    lineHeight = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .widthIn(max = 104.dp)
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                )
            }
        }
        // 行尾任务图标：回答「这一章在本次任务里会怎样」。
        // 位置在音色徽标**右侧**（用户红框指的那块空白）——徽标答「盘上是什么」，
        // 图标答「这次任务做什么」，两件事分开说，不混在一枚胶囊里。
        if (taskMark != null) {
            val (iconVector, tint, markDescription) = when (taskMark) {
                TaskMark.WAITING -> Triple(
                    Icons.Default.Schedule,
                    MaterialTheme.colorScheme.onSurfaceVariant,
                    PrefetchText.markQueued,
                )
                TaskMark.ADDED -> Triple(
                    Icons.Default.Add,
                    MaterialTheme.colorScheme.primary,
                    PrefetchText.markAdded,
                )
                TaskMark.REMOVED -> Triple(
                    Icons.Default.Remove,
                    MaterialTheme.colorScheme.error,
                    PrefetchText.markRemoved,
                )
            }
            Icon(
                imageVector = iconVector,
                contentDescription = markDescription,
                tint = tint,
                modifier = Modifier
                    .padding(start = 4.dp)
                    .size(16.dp)
                    .semantics { contentDescription = markDescription },
            )
        }
        Spacer(modifier = Modifier.width(4.dp))
    }
}

/**
 * 章节在**当前预制任务**里的角色（章节行尾图标）。
 *
 * 三态对应用户更新任务时的三种改动，各自的图标必须一眼分得开：
 * - [WAITING]：任务里排着、还没轮到 → 时钟
 * - [ADDED]：用户新勾上的、任务原本没有 → ＋
 * - [REMOVED]：用户取消勾选的、任务原本有 → −
 *
 * 判据是**与任务原有章节集合的差集**，不是「盘上有没有音频」：
 * 盘上已有音频的章被勾上时既不是新增也不是取消（它只是被重新纳入了范围）。
 */
private enum class TaskMark { WAITING, ADDED, REMOVED }

/** 装填预设小按钮（主色淡底胶囊） */
@Composable
private fun HeroChip(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.primary.copy(alpha = if (enabled) 0.08f else 0.04f),
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.primary.copy(alpha = if (enabled) 1f else 0.5f),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

/**
 * 筛选后一本书都没有时的说明块。
 *
 * 顶部不再有任何数量读数（「书架 N 本 · 筛出 M 本」那行按用户反馈删了），所以筛空的网格
 * 会是一片纯空白——用户没法分辨「搜索词打错」「这个分类确实没书」还是「书架加载坏了」。
 * 这里必须点名是哪一种，并给一键清除入口（否则要自己想起来去点 ×）。
 */
@Composable
private fun EmptyFilterHint(
    keyword: String,
    hasGroupFilter: Boolean,
    onClearKeyword: () -> Unit,
    onClearFilter: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val trimmed = keyword.trim()
    val title = when {
        trimmed.isNotEmpty() -> PrefetchText.emptyNoMatch(trimmed)
        hasGroupFilter -> PrefetchText.emptyNoBooksInGroup
        else -> PrefetchText.emptyShelf
    }
    val hint = when {
        trimmed.isNotEmpty() && hasGroupFilter -> PrefetchText.emptyHintBoth
        trimmed.isNotEmpty() -> PrefetchText.emptyHintKeyword
        hasGroupFilter -> PrefetchText.emptyHintGroup
        else -> PrefetchText.emptyHintShelf
    }
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = if (trimmed.isNotEmpty()) Icons.Default.Search else Icons.Default.MenuBook,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            modifier = Modifier.size(36.dp),
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = title,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = hint,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
        val canClear = trimmed.isNotEmpty() || hasGroupFilter
        if (canClear) {
            Spacer(modifier = Modifier.height(8.dp))
            TextButton(onClick = {
                if (trimmed.isNotEmpty()) onClearKeyword()
                if (hasGroupFilter) onClearFilter()
            }) {
                Text(PrefetchText.clearFilter, fontSize = 13.sp)
            }
        }
    }
}

/**
 * 书架顶部「找书」条：搜索框 + 分类筛选 chips。
 *
 * 两样都是**本地过滤**，不请求阅读——书架快照已经在手（[displayBooks]），筛选纯函数即可。
 * 分类名不是阅读给的：阅读的 Web 服务只暴露 `Book.group` 位掩码，分组名躺在它的本地
 * 数据库里没有任何接口可读（实测 20 个候选路径全是静态资源兜底）。所以这里把位下标
 * 交给用户命名一次（**长按 chip**，唯一入口），名字存在本机 DataStore 长期生效，
 * 详见 [PrefetchGroupNames]。
 *
 * chips 只有在线态才有内容（离线态的书是「盘上已有」，分类已无意义），调用方传空列表即可。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShelfFilterRow(
    keyword: String,
    onKeywordChange: (String) -> Unit,
    filters: List<ShelfGroupFilter>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onRenameGroup: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        // 搜索条刻意做得很薄：它只是书架的辅助工具，不该抢走网格的高度
        // （带 label 的 OutlinedTextField 光输入框就 56dp，下面再接一行 chips 太占地方）
        ShelfSearchBar(
            keyword = keyword,
            onKeywordChange = onKeywordChange,
        )

        if (filters.isNotEmpty()) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(filters.size) { index ->
                    val filter = filters[index]
                    ShelfFilterChip(
                        label = filter.label,
                        // chip 上不显示任何数量：分类 chip 的标签本身就是数字（「分类 1」），
                        // 后面再跟一个数量会变成「分类 1 1」；「全部」那个数量也被用户否掉
                        // （「不好看」）。每类各有几本，点进去看网格就知道了。
                        selected = index == selectedIndex,
                        onClick = { onSelect(index) },
                        // 长按 = 改名（唯一入口，行尾不再放「重命名」按钮，重复入口只会让人犹豫）
                        // 只有真分组能改名：「全部」「未分类」没有对应的位下标
                        onLongClick = filter.bitIndex?.let { bit -> { onRenameGroup(bit) } },
                    )
                }
            }
        }
    }
}

/**
 * 书架搜索条：单行、40dp 高、圆角胶囊，与下面的 chips 行视觉同族。
 *
 * 用 [BasicTextField] 而不是 [AppTextField]：后者是带 label 的表单输入框（56dp + 浮动标签 +
 * 焦点态边框），放进书架顶部会把首屏网格压掉一大块。这里只需要一个「看起来像搜索框」的细条。
 * 关键词非空时右侧给 ×（清空即回到完整书架）。
 */
@Composable
private fun ShelfSearchBar(
    keyword: String,
    onKeywordChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(20.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(40.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Default.Search,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (keyword.isEmpty()) {
                Text(
                    text = PrefetchText.searchPlaceholder,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = keyword,
                onValueChange = onKeywordChange,
                singleLine = true,
                textStyle = TextStyle(
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (keyword.isNotEmpty()) {
            IconButton(
                onClick = { onKeywordChange("") },
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = PrefetchText.cdClearSearch,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/** 分类筛选 chip：选中 = 主色实底，未选中 = 主色淡底；chip 上不显示任何数量。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShelfFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
) {
    val container = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
    }
    val content = if (selected) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.primary
    }
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = container,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .widthIn(max = 96.dp)
                .padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

/**
 * 分类重命名弹窗。
 *
 * 分组名只在本机保存（阅读没有读分组名的接口），所以文案要说清「只影响这台手机」，
 * 免得用户以为改完阅读 APP 里也会跟着变。留空 = 删除自定义名字，退回「分类 N」。
 */
@Composable
private fun RenameGroupDialog(
    bitIndex: Int,
    currentNames: Map<Int, String>,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val defaultLabel = PrefetchGroupNames.defaultLabel(bitIndex)
    var text by remember(bitIndex) {
        mutableStateOf(currentNames[bitIndex].orEmpty())
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(PrefetchText.renameGroupTitle) },
        text = {
            Column {
                AppTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = PrefetchText.groupNameLabel,
                    placeholder = defaultLabel,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = PrefetchText.renameGroupHint(defaultLabel),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text) }) { Text(CommonText.save) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(CommonText.cancel) }
        },
    )
}
