package com.mimotts.ui.home

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Style
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SmallTopAppBar
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimotts.core.AnnouncementClient
import com.mimotts.MiMoTTSApplication
import com.mimotts.core.ConfigManager
import com.mimotts.core.VoiceCloneManager
import com.mimotts.data.VoiceItem
import com.mimotts.data.VoiceCategory
import com.mimotts.data.VoiceClone
import com.mimotts.data.presetVoices
import com.mimotts.text.HomeText
import com.mimotts.ui.announcement.AnnouncementBottomSheet
import com.mimotts.ui.copyToClipboard
import com.mimotts.ui.designsystem.AppCard
import com.mimotts.ui.designsystem.FormCard
import com.mimotts.ui.designsystem.IconBadge
import com.mimotts.ui.designsystem.PrimaryButton
import com.mimotts.ui.designsystem.tapWhileScrolling
import com.mimotts.ui.onboarding.GuideAnchor
import com.mimotts.ui.onboarding.GuideDemo
import com.mimotts.core.OnboardingPage
import com.mimotts.ui.onboarding.HOME_GUIDE_STEPS
import com.mimotts.ui.onboarding.guideAnchor
import com.mimotts.ui.onboarding.rememberPageGuide
import com.mimotts.ui.voice.VoiceCloneDeleteDialog
import com.mimotts.ui.voice.VoiceCloneDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// 音色卡片参数
internal val VoicePageSize = 130.dp

/**
 * 引导演示的一次「左右滑」请求：让音色轮播左右各探一下，然后回位。
 *
 * 只演手势、不换页——「挑音色」这一步要讲的只有「左右滑」这一件事，
 * 翻到下一张、切分类各自是别的步骤（用户实机反馈过「一个步骤展示的动作太多」）。
 *
 * [id] 只用于区分「这是新的一次请求」——同一步重复演示（重看、上一步再下一步）
 * 时请求内容不变，靠内容判断会让第二次不触发（值没变，Compose 认为状态没变）。
 */
data class GuidePeekRequest(val id: Long = System.nanoTime())

/**
 * 引导演示的一次纵向滑动请求：让克隆音色卡上下各滑一下再收回。
 *
 * [direction] 为负 = 只上滑（露出「松手编辑」），为正 = 只下滑（露出「松手删除」），
 * 0 = 两个方向各演一次——「上下滑」是同一件手势，各演一次才讲得全。
 * 上下滑是界面里唯一没有任何提示的手势，只能靠引导演示出来。
 *
 * 只对**非内置**克隆音色有效（预置音色 / 内置样本没有这个手势）。
 */
data class GuideVerticalSwipeRequest(
    val voiceId: String,
    val direction: Float,
    val id: Long = System.nanoTime()
)

// ---- 引导演示节奏（HomeScreen.kt 私有）----
// 这几个数字都是实机反馈调出来的，别再凭感觉放大：
// - 位移必须**小**。早前拿「翻页阈值 × 2.2」去演横滑，卡片直接飞出屏幕，
//   用户反馈「动作幅度太大了」。演示要说明的是「这块能左右滑」，
//   让邻卡探出一点就够，不需要真的翻走。
// - 一步只演一个动作。早前「挑音色」那一步又横滑又切分类，
//   用户反馈「一个步骤展示的动作太多」——现在左右滑就是左右滑，
//   切分类、上下滑各自是独立的步骤。
// - 演示要**慢放**。用户看完还是反馈「感觉还是看不清」，因为切标签本质上是
//   一次二值状态跳变：0.3 秒的渐变读起来仍然是「一闪」。演示必须放到「一眼
//   看得出这是一段过程」的量级，而正常点击必须保持跟手——所以这两个时长是分开的。
/** 演示横滑时中央卡左右各探出的距离：够看见邻卡，又不飞出卡槽 */
private val DEMO_PEEK = 32.dp

/** 演示横滑单程时长（ms）：比真手势慢，让人看清是「滑」不是「跳」 */
private const val DEMO_PEEK_MS = 420

/**
 * 演示切分类前的等待（ms）：先让视线落到标签上，再看着它慢慢变色。
 *
 * 用户实机反馈「切『预置 / 克隆』标签太快了，用户可能根本没看清就切过去了」——
 * 演示在步骤出现后 120ms 就触发，等于一进入就已经是克隆了。
 */
private const val DEMO_LEAD_IN_MS = 1200L

/**
 * 演示时标签变色的时长（ms）：慢放到「肉眼能跟着颜色走」。
 *
 * 0.3 秒的渐变仍会被读成「一闪」（用户第二次反馈「感觉还是看不清，你应该慢放」），
 * 所以演示用 1 秒——它足够慢，慢到不可能被当成瞬切。
 */
private const val DEMO_PILL_FADE_MS = 1000

/** 日常点击标签的变色时长（ms）：手感要跟手，不能学演示的慢放 */
private const val PILL_FADE_MS = 220

/** 演示纵滑推到位的时长（ms） */
private const val DEMO_LIFT_MS = 620

/** 演示里两个连续动作之间的停留（ms）：看清一个动作再看下一个 */
private const val DEMO_PAUSE_MS = 700L

/**
 * 切换到克隆音色分类时，智能选择目标音色。
 *
 * @return 目标克隆音色ID，如果返回 null 表示没有克隆音色，不应切换。
 */
fun resolveCloneVoiceTarget(
    cloneVoices: List<VoiceClone>,
    lastUsedCloneVoiceId: String
): String? {
    if (cloneVoices.isEmpty()) return null
    val index = cloneVoices.indexOfFirst { it.id == lastUsedCloneVoiceId }
    return if (index >= 0) cloneVoices[index].id else cloneVoices.first().id
}

fun resolvePresetVoiceTarget(
    lastUsedPresetVoiceId: String
): String {
    val index = presetVoices.indexOfFirst { it.id == lastUsedPresetVoiceId }
    return if (index >= 0) presetVoices[index].id else presetVoices.first().id
}

/**
 * 解析已保存音色在列表中的下标，未命中时回退到上次使用的同类音色。
 *
 * 回退值按分类隔离：预置音色只看 [lastUsedPresetVoiceId]，克隆音色只看
 * [lastUsedCloneVoiceId]，避免从克隆页切回预置页时被另一类的记忆值带偏。
 *
 * @return 应切换到的下标；null 表示保持当前下标不变（例如已删除的音色、列表为空）
 */
internal fun resolveSavedVoiceIndex(
    voices: List<VoiceItem>,
    savedVoiceId: String,
    category: VoiceCategory,
    lastUsedPresetVoiceId: String,
    lastUsedCloneVoiceId: String
): Int? {
    if (savedVoiceId.isBlank()) return null

    val savedIndex = voices.indexOfFirst { it.id == savedVoiceId }
    if (savedIndex >= 0) return savedIndex

    val fallbackId = if (category == VoiceCategory.PRESET) lastUsedPresetVoiceId else lastUsedCloneVoiceId
    if (fallbackId.isBlank()) return null
    return voices.indexOfFirst { it.id == fallbackId }.takeIf { it >= 0 }
}

/**
 * 生成阅读 APP httpTTS 导入配置 JSON。
 *
 * 注意：URL 中不包含 voice 参数，音色由 MiMoTTS 服务端根据
 * [ConfigManager.selectedVoice] 控制，避免导入后音色与 App 选择不一致。
 * concurrentRate 固定为 "0"（不限速）：该字段在阅读 App 中是时间窗限速而非并发数
 * （纯数字 = 每 N 毫秒 1 次），而其朗读下载循环本身串行、服务端另有串行化锁，
 * 任何限速值都只会在服务端合成延迟之上徒增等待。
 */
fun generateImportConfig(): String {
    return """
        {
            "concurrentRate": "0",
            "contentType": "audio/mpeg",
            "header": "",
            "name": "MiMoTTS",
            "url": "http://127.0.0.1:4000/api/tts?text={{java.encodeURI(speakText)}}&speed={{speakSpeed}}"
        }
    """.trimIndent()
}

/**
 * 实时页面内容（不含 Scaffold 和底栏）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeContent(
    onSettingsClick: () -> Unit = {},
    onLogClick: () -> Unit = {},
    onNeedSetApiKey: () -> Unit = {},
    announcementClient: AnnouncementClient? = null
) {
    val context = LocalContext.current
    val app = remember { context.applicationContext as MiMoTTSApplication }
    val configManager = remember { app.configManager }
    val voiceCloneManager = remember { VoiceCloneManager.getInstance(context) }
    val scope = rememberCoroutineScope()
    // 音色配置持久化使用独立作用域，避免切 tab 或退出时协程被取消导致写入丢失
    val persistScope = remember { CoroutineScope(SupervisorJob() + Dispatchers.IO) }
    // 界面配置走**热**快照（ConfigManager.uiSnapshot）：StateFlow 首帧即真值，
    // 切 tab 回实时页时不需要任何「默认值帧」，控件不会集体跳一下。
    // 之前用冷 Flow + collectAsState(initial = 默认值) 时首帧必然是默认值
    // （分类=预置、下标=0），真值到达后 pill 文字、音色卡、「已选择」集体跳变。
    val uiConfig by configManager.uiSnapshot.collectAsState()
    val savedVoice = uiConfig.selectedVoice
    val apiKey = uiConfig.apiKey
    val debugMode = uiConfig.debugMode
    val lastUsedCloneVoice = uiConfig.lastUsedCloneVoice
    val lastUsedPresetVoice = uiConfig.lastUsedPresetVoice
    val styleInstruction = uiConfig.styleInstruction
    val styleTag = uiConfig.styleTag

    var showAnnouncement = remember { mutableStateOf(false) }

    // 引导演示的状态快照：演示前记下分类与音色下标，引导结束时原样写回。
    var guideSnapCategory by remember { mutableStateOf(VoiceCategory.PRESET) }
    var guideSnapIndex by remember { mutableStateOf(0) }
    // 滑块动画权也要还原：演示为了让「切换看得见」会把它置 true，
    // 留着的话引导结束后 DataStore 恢复分类时滑块会弹一次（正是当初要避免的观感）
    var guideSnapCategoryTouched by remember { mutableStateOf(false) }
    // 引导演示的「左右滑」请求：发一次请求，轮播自己左右各探一下再回位
    val guidePeek = remember { mutableStateOf<GuidePeekRequest?>(null) }
    // 演示进行中：分类标签用慢放过渡（演示要慢到看得清，日常点击要跟手）
    var guideDemoOn by remember { mutableStateOf(false) }

    // 克隆音色管理（原克隆音色库页面已移除，入口收敛到首页：添加卡 + 长按卡片浮出操作钮）
    var showAddDialog by remember { mutableStateOf(false) }
    var cloneToEdit by remember { mutableStateOf<VoiceClone?>(null) }
    var cloneToDelete by remember { mutableStateOf<VoiceClone?>(null) }

    // 音色卡纵向滑动进行中：驱动选择区周边内容虚化（状态在 HomeContent，卡内手势置位）
    val voiceSwipeActive = remember { mutableStateOf(false) }

    // 分类真值来自热快照：首帧就是上次保存的分类（不再是「预置」默认值等异步改写），
    // 所以进页面时 pill 文字与下方音色卡从一开始就是对的，不会闪。
    val savedCategory = uiConfig.selectedVoiceCategory
    val selectedCategory = remember { mutableStateOf(savedCategory) }
    LaunchedEffect(savedCategory) { selectedCategory.value = savedCategory }
    // 用户是否亲手点过分类标签。进页面时 DataStore 会异步把分类恢复成上次保存的值，
    // 那是一次「真实的分类变化」——不挡住的话滑块每次进页面都会从预置弹到已存分类，
    // 看起来像在播切换动画（真机实测踩过）。只有用户点过（或引导演示切过）才允许动画。
    var categoryTouched by remember { mutableStateOf(false) }

    // 公告弹窗
    if (showAnnouncement.value) {
        AnnouncementBottomSheet(
            announcementClient = announcementClient,
            onDismiss = { showAnnouncement.value = false }
        )
    }

    // 克隆音色列表从 VoiceCloneManager 动态获取
    val cloneVoices by voiceCloneManager.clones.collectAsState()
    val voices = if (selectedCategory.value == VoiceCategory.PRESET) {
        presetVoices
    } else {
        cloneVoices.map { clone ->
            VoiceItem(
                id = clone.id,
                displayName = clone.name,
                subtitle = if (clone.builtIn) HomeText.subtitleBuiltIn else HomeText.subtitleClone,
                avatarText = clone.name.first().toString(),
                avatarColor = MaterialTheme.colorScheme.primary,
                category = VoiceCategory.CLONE
            )
        }
    }

    // 当前选中下标不依赖异步的 savedVoice 初始化，避免 DataStore 返回前被固定为 0
    val currentVoiceIndex = rememberSaveable { mutableStateOf(0) }

    // 音色列表变化时防止下标越界（例如克隆音色被删除）
    LaunchedEffect(voices.size) {
        currentVoiceIndex.value = currentVoiceIndex.value.coerceIn(
            0,
            (voices.size - 1).coerceAtLeast(0)
        )
    }

    // 已保存音色由 DataStore 异步加载，加载完成后校正选中下标（只在首次加载时跑一次）。
    // 不能监听 selectedCategory：切 tab 时 onCategoryChange 已同步设好下标并落盘
    // setSelectedVoice，但 savedVoice 是 collectAsState 异步流，重组时还是**旧分类的
    // 音色 id**——此时在新分类列表里解析必然落空、走 lastUsed 回退，把刚设好的下标
    // 拉回去，表现为「切 tab 后音色没立刻换」（真机反馈）。分类恢复已由
    // onCategoryChange 全权负责，这里只兜 DataStore 晚到这一次。
    var savedVoiceLoaded by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(savedVoice) {
        if (savedVoiceLoaded) return@LaunchedEffect
        savedVoiceLoaded = true
        val resolvedIndex = resolveSavedVoiceIndex(
            voices = voices,
            savedVoiceId = savedVoice,
            category = selectedCategory.value,
            lastUsedPresetVoiceId = lastUsedPresetVoice,
            lastUsedCloneVoiceId = lastUsedCloneVoice
        )
        if (resolvedIndex != null && resolvedIndex != currentVoiceIndex.value) {
            currentVoiceIndex.value = resolvedIndex
        }
    }

    val selectedVoice = voices.getOrElse(currentVoiceIndex.value) { voices.firstOrNull() ?: presetVoices.first() }

    // 引导演示用的一次纵向滑动请求：让克隆音色卡上下滑一下再收回。
    // 与 guideSlide 同理，只发请求、由 VoiceCard 自己播（与真手势共用 swipeOffset）
    val guideVerticalSwipe = remember { mutableStateOf<GuideVerticalSwipeRequest?>(null) }

    // 引导演示：让分类 pill 和音色卡真的动一下。
    // 切分类刻意**不走 onCategoryChange**（那里会落盘 setSelectedVoiceCategory/setSelectedVoice/
    // setLastUsed*Voice），演示只是让人看懂，不能替用户改掉已保存的音色。
    // 注意 restore 只写回状态，不动页面数据：克隆音色列表是异步加载的，
    // 演示切到「克隆音色」时若列表还是空的，还原后首页会显示空列表——
    // 那是数据问题，不是引导该管的事。
    rememberPageGuide(
        page = OnboardingPage.HOME,
        steps = HOME_GUIDE_STEPS,
        snapshot = {
            guideSnapCategory = selectedCategory.value
            guideSnapIndex = currentVoiceIndex.value
            guideSnapCategoryTouched = categoryTouched
        },
        restore = {
            selectedCategory.value = guideSnapCategory
            currentVoiceIndex.value = guideSnapIndex
            // 滑块动画权也还回去：演示为了看得见切换才打开它
            categoryTouched = guideSnapCategoryTouched
            // 还原时同时退出慢放：慢放只服务演示，不能留给日常操作
            guideDemoOn = false
            // 撤销没演完的演示请求：换步 / 回退时让卡片立刻回位，
            // 而不是把上一步的滑动演到下一步里（动画的 finally 会归零）
            guidePeek.value = null
            guideVerticalSwipe.value = null
        },
        play = { demo ->
            // 演示期间分类标签走慢放（见 DEMO_PILL_FADE_MS 的注释）
            guideDemoOn = true
            when (demo) {
                is GuideDemo.SelectTab -> {
                    val target = if (demo.target == "克隆音色") {
                        VoiceCategory.CLONE
                    } else {
                        VoiceCategory.PRESET
                    }
                    // 滑块动画的开关（见 VoiceSelectionSection 的 indicatorSpec 门控）：
                    // 只有「用户点过 / 演示切过」才播弹簧，否则是 snap 瞬移。
                    // 演示必须自己打开它，不然标签是「啪」地跳过去的，看不出被切了
                    categoryTouched = true
                    // **已经停在目标分类时不能什么都不做**：那等于这一步零动作，
                    // 用户看到的是「一进来就是这样」，根本没看见「它被切了」这个动作
                    // （2026-11 用户报障：回播时因为已经选中克隆音色，这一步演示不出来）。
                    // 先把分类摆到相反的一侧当起点，再切过去——多一次铺垫，换一次看得见的切换。
                    if (selectedCategory.value == target) {
                        selectedCategory.value = if (target == VoiceCategory.CLONE) {
                            VoiceCategory.PRESET
                        } else {
                            VoiceCategory.CLONE
                        }
                        currentVoiceIndex.value = 0
                    }
                    // 先让视线落到标签上再切：进这一步就立刻切，用户只会看到「一进来就是克隆」
                    delay(DEMO_LEAD_IN_MS)
                    selectedCategory.value = target
                    // 切到克隆 / 预置时同步把卡片翻到该分类的第一张，否则上面标签切了、
                    // 下面还在原地，演示就成了「只动了半个控件」
                    currentVoiceIndex.value = 0
                }
                // 左右滑：只演「在卡片上左右滑」这一件手势（右一下、左一下），
                // 不换页、不切分类——别的动作各有各的步骤
                is GuideDemo.SwipeHorizontal -> {
                    guidePeek.value = GuidePeekRequest()
                }
                // 上下滑：上滑露「松手编辑」、下滑露「松手删除」，各演一次。
                // 这两个手势界面里没有任何文字提示，只能靠演示讲
                is GuideDemo.SwipeVertical -> {
                    // 前置状态：这张卡只在**克隆分类**下存在。分类还在预置时先切过去，
                    // 否则下面找到的「可滑卡」永远是 -1，这一步就静默零动作
                    // （点上一步回到这一步、restore 已把分类还原成预置时会踩到）。
                    if (selectedCategory.value != VoiceCategory.CLONE) {
                        categoryTouched = true
                        selectedCategory.value = VoiceCategory.CLONE
                        currentVoiceIndex.value = 0
                        // 等卡片真的换成克隆那一批再演，否则手势演在旧卡上
                        delay(DEMO_LEAD_IN_MS)
                    }
                    // 再把卡翻到一张**真能滑**的卡（非内置克隆音色）——这是铺垫，
                    // 不是要教的动作；一张都没有就不演，文案照讲
                    val target = cloneVoices.indexOfFirst { !it.builtIn }
                    if (target >= 0) {
                        currentVoiceIndex.value = target
                        guideVerticalSwipe.value = GuideVerticalSwipeRequest(
                            voiceId = cloneVoices[target].id,
                            // 0 = 上下各演一次：「上下滑」是同一件手势
                            direction = 0f,
                            id = System.nanoTime()
                        )
                    }
                }
                else -> Unit
            }
        },
        // 换步时立刻收掉还在播的手势演示：这两个请求各自驱动一个 LaunchedEffect，
        // 不清掉的话上一步的左右探 / 上下滑会一直演到下一步里
        onDemoCancel = {
            guidePeek.value = null
            guideVerticalSwipe.value = null
        }
    )

    Column(modifier = Modifier.fillMaxSize()) {
        HomeTopAppBar(
            onSettingsClick = onSettingsClick,
            onLogClick = onLogClick,
            onAnnouncementClick = { showAnnouncement.value = true },
            showLogButton = debugMode
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            item { Spacer(modifier = Modifier.height(4.dp)) }

            item {
                VoiceSelectionSection(
                    selectedCategory = selectedCategory.value,
                    onCategoryChange = { category ->
                        categoryTouched = true
                        selectedCategory.value = category
                        persistScope.launch { configManager.setSelectedVoiceCategory(category) }
                        if (category == VoiceCategory.CLONE) {
                            val targetId = resolveCloneVoiceTarget(cloneVoices, lastUsedCloneVoice)
                            if (targetId != null) {
                                val targetIndex = cloneVoices.indexOfFirst { it.id == targetId }.coerceAtLeast(0)
                                currentVoiceIndex.value = targetIndex
                                persistScope.launch { configManager.setSelectedVoice(targetId) }
                            }
                            // 无克隆音色：不切换，保持当前音色
                        } else {
                            val targetId = resolvePresetVoiceTarget(lastUsedPresetVoice)
                            val targetIndex = presetVoices.indexOfFirst { it.id == targetId }.coerceAtLeast(0)
                            currentVoiceIndex.value = targetIndex
                            persistScope.launch { configManager.setSelectedVoice(targetId) }
                        }
                    },
                    voices = voices,
                    currentVoiceIndex = currentVoiceIndex,
                    categoryTouched = categoryTouched,
                    onVoiceSelected = { voiceId ->
                        persistScope.launch {
                            configManager.setSelectedVoice(voiceId)
                            if (selectedCategory.value == VoiceCategory.CLONE) {
                                configManager.setLastUsedCloneVoice(voiceId)
                            } else {
                                configManager.setLastUsedPresetVoice(voiceId)
                            }
                        }
                    },
                    onAddClick = { showAddDialog = true },
                    swipeActive = voiceSwipeActive,
                    guidePeek = guidePeek,
                    slowFade = guideDemoOn,
                    guideVerticalSwipe = guideVerticalSwipe,
                    voiceCard = { item, selected, demoVertical ->
                        val pageClone = if (selectedCategory.value == VoiceCategory.CLONE) {
                            cloneVoices.firstOrNull { it.id == item.id }
                        } else {
                            null
                        }
                        VoiceCard(
                            voice = item,
                            isSelected = selected,
                            // 仅非内置克隆音色挂滑动手势：上滑编辑、下滑删除（二次确认）
                            onSwipeUp = if (pageClone != null && !pageClone.builtIn) {
                                { cloneToEdit = pageClone }
                            } else {
                                null
                            },
                            onSwipeDown = if (pageClone != null && !pageClone.builtIn) {
                                { cloneToDelete = pageClone }
                            } else {
                                null
                            },
                            swipeActive = voiceSwipeActive,
                            // 没有这个手势的卡（预置音色 / 内置样本）不演纵滑：
                            // 演了却弹不出动作层，等于骗人
                            demoVertical = demoVertical.takeIf { pageClone != null && !pageClone.builtIn }
                        )
                    }
                )
            }

            item {
                ImportActionBar(
                    selectedVoice = selectedVoice,
                    apiKey = apiKey,
                    onNeedSetApiKey = onNeedSetApiKey
                )
            }

            item { QuickImportSection() }

            item { Spacer(modifier = Modifier.height(12.dp)) }
        }
    }

    // 添加克隆音色弹窗
    if (showAddDialog) {
        VoiceCloneDialog(
            voiceCloneManager = voiceCloneManager,
            onDismiss = { showAddDialog = false }
        )
    }

    // 编辑克隆音色弹窗（复用添加表单：重命名/更换音频）
    cloneToEdit?.let { clone ->
        VoiceCloneDialog(
            voiceCloneManager = voiceCloneManager,
            initialClone = clone,
            onDismiss = { cloneToEdit = null }
        )
    }

    // 删除确认弹窗（连带清理风格配置）
    cloneToDelete?.let { clone ->
        VoiceCloneDeleteDialog(clone = clone, onDismiss = { cloneToDelete = null })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeTopAppBar(
    onSettingsClick: () -> Unit = {},
    onLogClick: () -> Unit = {},
    onAnnouncementClick: () -> Unit = {},
    showLogButton: Boolean = false
) {
    SmallTopAppBar(
        title = {
            Text(
                text = "MiMoTTS",
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold)
            )
        },
        actions = {
            if (showLogButton) {
                IconButton(
                    onClick = onLogClick,
                    modifier = Modifier
                        // 翻页落位动画期间 pager 会在 Initial 阶段吃掉 DOWN，
                        // IconButton 的 clickable 收不到点击；这里兜底一次
                        .tapWhileScrolling(onClick = onLogClick)
                ) {
                    Icon(
                        imageVector = Icons.Filled.BugReport,
                        contentDescription = HomeText.cdLog,
                        tint = MaterialTheme.colorScheme.onBackground
                    )
                }
            }
            IconButton(
                onClick = onAnnouncementClick,
                modifier = Modifier
                    .tapWhileScrolling(onClick = onAnnouncementClick)
            ) {
                Icon(
                    imageVector = Icons.Default.Notifications,
                    contentDescription = HomeText.cdAnnouncement,
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }
            IconButton(
                onClick = onSettingsClick,
                modifier = Modifier
                    .tapWhileScrolling(onClick = onSettingsClick)
            ) {
                Icon(
                    imageVector = Icons.Default.Settings,
                    contentDescription = HomeText.cdSettings,
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }
        },
        colors = TopAppBarDefaults.smallTopAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
            scrolledContainerColor = MaterialTheme.colorScheme.surface
        )
    )
}

@Composable
private fun VoiceSelectionSection(
    selectedCategory: VoiceCategory,
    onCategoryChange: (VoiceCategory) -> Unit,
    voices: List<VoiceItem>,
    currentVoiceIndex: androidx.compose.runtime.MutableState<Int>,
    /**
     * 分类是否被用户真实点击过：false 时滑块一律不播动画。
     * 进页面时 DataStore 异步改写分类（PRESET→保存值）会触发一次滑块位移，
     * 看起来就像「每次进页面播一次切换动画」——只有用户亲手点过才允许播。
     */
    categoryTouched: Boolean = true,
    onVoiceSelected: (String) -> Unit = {},
    onAddClick: () -> Unit = {},
    // 音色卡渲染槽：滑动手势的接线留在调用方（首页），本组件只管几何与手势；
    // swipeActive 由卡片手势置位，驱动周边内容虚化
    swipeActive: androidx.compose.runtime.MutableState<Boolean> = remember { androidx.compose.runtime.mutableStateOf(false) },
    voiceCard: @Composable (VoiceItem, Boolean, GuideVerticalSwipeRequest?) -> Unit = { voice, selected, _ ->
        VoiceCard(voice = voice, isSelected = selected)
    },
    /**
     * 引导演示的「左右滑」请求：非 null 时中央卡左右各探一下再回位。
     *
     * 只探一小段（[DEMO_PEEK]）、不改索引：演示要说明的是「这块能左右滑」，
     * 不是替用户翻到下一张。早前按「翻页阈值 × 2.2」去演，卡片直接飞出屏幕。
     */
    guidePeek: androidx.compose.runtime.MutableState<GuidePeekRequest?>? = null,
    /**
     * 引导演示的纵向滑动请求：让克隆音色卡上下滑一下再收回（露出「松手编辑 /
     * 松手删除」动作层）。界面里没有任何文字提示这个手势，只能靠演示讲。
     */
    guideVerticalSwipe: androidx.compose.runtime.MutableState<GuideVerticalSwipeRequest?>? = null,
    /**
     * 演示慢放开关：为 true 时分类标签用 [DEMO_PILL_FADE_MS] 变色。
     *
     * 只在引导演示期间为 true——演示要慢到「肉眼跟着颜色走」，日常点击要跟手，
     * 一个时长服务不了两种场景（用户实机反馈「应该慢放」）。
     */
    slowFade: Boolean = false,
    modifier: Modifier = Modifier
) {
    val pillFadeMs = if (slowFade) DEMO_PILL_FADE_MS else PILL_FADE_MS
    val offsetX = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val cardSize = VoicePageSize
    val sideGap = cardSize * 0.75f
    val density = LocalDensity.current
    val swipeThresholdPx = with(density) { 60.dp.toPx() }

    // 松手回位/翻页用弹簧动画：接近真实物理惯性（略带回弹）。
    // 提到这里是为了让引导演示的滑动也走同一条曲线——两套曲线会看起来像两个组件
    val settleSpring = spring<Float>(
        dampingRatio = Spring.DampingRatioMediumBouncy,
        stiffness = Spring.StiffnessMediumLow
    )
    // 一次完整滑动推出去的距离：与手势的最大位移一致（阈值 × 2）
    val slideTravel = swipeThresholdPx * 2f

    // 克隆音色 tab 末尾恒有一张「添加」卡（进入音色管理页）：它不属于音色列表，
    // 落在其上不触发选择——这就是「永远显示在最后一个」的实现
    val showAddCard = selectedCategory == VoiceCategory.CLONE
    val pageCount = voices.size + if (showAddCard) 1 else 0
    val isAddPage: (Int) -> Boolean = { showAddCard && it == voices.size }

    // 引导演示：让中央卡左右各探一下再回位，讲清「这里是左右滑的」。
    // 只探一小段、不换页，也不改 currentVoiceIndex——演示是说明手势，不是替用户挑音色。
    // key 用请求 id 而不是内容：同一请求内容不变，靠内容判断第二次不会触发。
    if (guidePeek != null) {
        LaunchedEffect(guidePeek.value?.id) {
            guidePeek.value ?: return@LaunchedEffect
            val peek = with(density) { DEMO_PEEK.toPx() }
            try {
                // 右一下：中央卡向右让开，左边的卡探出来
                offsetX.animateTo(peek, tween(durationMillis = DEMO_PEEK_MS))
                delay(DEMO_PAUSE_MS)
                offsetX.animateTo(0f, settleSpring)
                delay(DEMO_PAUSE_MS / 2)
                // 左一下：露出右边的卡
                offsetX.animateTo(-peek, tween(durationMillis = DEMO_PEEK_MS))
                delay(DEMO_PAUSE_MS)
                offsetX.animateTo(0f, settleSpring)
            } finally {
                // 演示被打断（换步 / 回退 / 离开页面）时卡片必须回到原位：
                // 停在半路的 offsetX 会让轮播看起来「卡住」，手指也接不上
                withContext(NonCancellable) { offsetX.snapTo(0f) }
            }
        }
    }

    // 引导演示：纵向滑动（上滑编辑 / 下滑删除）。与真手势共用同一个 Animatable
    // swipeOffset（在 VoiceCard 内），所以这里只能发请求、不能直接改——由卡片自己播。
    // 只把请求发给「当前中央那张」卡，且仅当它真的有这个手势（非内置克隆音色）；
    // 没有可滑的卡片时本步不演，文案照讲。
    val demoVertical = guideVerticalSwipe?.value

    // 整体白色卡片容器。
    // 引导锚点挂在**这一整块**上（HOME_VOICE_AREA）：「切换预置 / 克隆音色」和
    // 「左右滑动挑音色」是同一件事的两半——只框分类 pill，用户看到的是两个孤零零的
    // 标签，既不知道 pill 管着下面这片区域，也不知道下面这片区域怎么用。
    // 注意顺序：anchor 必须在 shadow/background 之前，否则拿到的是内层坐标。
    Box(
        modifier = modifier
            .fillMaxWidth()
            .guideAnchor(GuideAnchor.HOME_VOICE_AREA)
            .shadow(2.dp, RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp))
            .padding(vertical = 20.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Category tabs（纵向滑动进行中时淡化，聚焦被拖动的卡片）。
            // 外观沿用旧版 pill 尺寸，动效换成公告弹窗同款：蓝色滑块随选中项
            // 弹簧平移（MediumBouncy 回弹），pill 自身不再各自变色。
            // pill 是 wrap 内容宽度（两个不等宽），滑块宽/位移都按实测宽度算：
            // onSizeChanged 把每格宽度存进 tabWidths，滑块宽 = 选中格宽，
            // 位移 = 前面所有格宽之和。替换成 onGloballyPositioned 也一样，取的是布局后尺寸。
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.graphicsLayer(alpha = if (swipeActive.value) 0.25f else 1f)
            ) {
                val tabLabels = listOf(HomeText.voiceTabPreset, HomeText.voiceTabClone)
                val tabCategories = listOf(VoiceCategory.PRESET, VoiceCategory.CLONE)
                val selectedTabIndex = tabCategories.indexOf(selectedCategory).coerceAtLeast(0)
                // 实测每格宽度（px）。首帧为 0 时滑块也 0 宽——第一帧布局后立即回填，肉眼不可见
                val tabWidthsPx = remember { mutableStateOf(intArrayOf(0, 0)) }

                Box(modifier = Modifier.padding(4.dp)) {
                    // 滑块：画在文字下层。位移/宽度随选中项弹簧过渡，
                    // 时长沿用 pillFadeMs 的两档语义（日常跟手 / 演示慢放）。
                    // 关键：Row 必须是「决定容器尺寸的那个孩子」（普通排列），
                    // 滑块放在 matchParentSize 的层里画——反过来让滑块定尺寸时，
                    // 容器会缩成滑块那么大，把第二个 pill 挤出屏幕（真机实测踩过）。
                    val density = LocalDensity.current
                    fun indicatorDp(block: (IntArray) -> Int): Dp = with(density) {
                        val px = block(tabWidthsPx.value)
                        if (px <= 0) 0.dp else px.toDp()
                    }
                    val indicatorSpring = spring<Dp>(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = if (slowFade) Spring.StiffnessVeryLow else Spring.StiffnessLow
                    )
                    // 首帧（tabWidthsPx 还全是 0）或用户还没点过分类时不播动画：snap 直落。
                    // 进页面时 DataStore 异步改写分类（PRESET→保存值）会真实触发一次滑块
                    // 位移，肉眼看就是「每次进页面播一次切换动画」（真机实测踩过）；
                    // 用户点过之后（categoryTouched）切标签才走弹簧
                    val measured = tabWidthsPx.value.any { it > 0 }
                    val indicatorSpec: AnimationSpec<Dp> =
                        if (measured && categoryTouched) indicatorSpring else snap()
                    val indicatorWidth by animateDpAsState(
                        targetValue = indicatorDp { it.getOrElse(selectedTabIndex) { 0 } },
                        animationSpec = indicatorSpec,
                        label = "categoryIndicatorWidth"
                    )
                    val indicatorOffset by animateDpAsState(
                        targetValue = indicatorDp { widths ->
                            widths.take(selectedTabIndex).sum()
                        },
                        animationSpec = indicatorSpec,
                        label = "categoryIndicatorOffset"
                    )

                    // 滑块层必须先画（在 Row 之前）：组合顺序即绘制顺序，
                    // 放在 Row 后面会把选中项的文字整个盖住（真机实测踩过）。
                    // 宽度未量到时整个滑块层不组合：只 snap 不够——目标值从 0 跳到
                    // 实测值的那一帧弹簧照样启动，肉眼看就是「每次进页面播一次动画」；
                    // 不画的话量到宽度那一刻滑块直接出现在正确位置，无过渡。
                    if (measured) {
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .clip(RoundedCornerShape(12.dp))
                        ) {
                            Box(
                                modifier = Modifier
                                    .offset(x = indicatorOffset)
                                    .width(indicatorWidth)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.primary)
                            )
                        }
                    }

                    Row {
                        tabLabels.forEachIndexed { index, label ->
                            CategoryPill(
                                text = label,
                                isSelected = selectedCategory == tabCategories[index],
                                onClick = { onCategoryChange(tabCategories[index]) },
                                modifier = Modifier.onSizeChanged { size ->
                                    if (tabWidthsPx.value[index] != size.width) {
                                        tabWidthsPx.value = tabWidthsPx.value.copyOf().also { it[index] = size.width }
                                    }
                                }
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Voice cards
            if (voices.isEmpty() && !showAddCard) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = HomeText.emptyVoices,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp)
                        .zIndex(1f)
                        .pointerInput(pageCount) {
                            detectHorizontalDragGestures(
                                onDragEnd = {
                                    scope.launch {
                                        val current = offsetX.value
                                        val index = currentVoiceIndex.value
                                        var newIndex = index
                                        if (current < -swipeThresholdPx && index < pageCount - 1) {
                                            newIndex = index + 1
                                        } else if (current > swipeThresholdPx && index > 0) {
                                            newIndex = index - 1
                                        }
                                        if (newIndex != index) {
                                            currentVoiceIndex.value = newIndex
                                            // 「添加」卡不是音色：落在其上不改变当前选中
                                            if (!isAddPage(newIndex)) {
                                                onVoiceSelected(voices[newIndex].id)
                                            }
                                        }
                                        offsetX.animateTo(0f, settleSpring)
                                    }
                                },
                                onDragCancel = {
                                    scope.launch { offsetX.animateTo(0f, settleSpring) }
                                },
                                onHorizontalDrag = { _, dragAmount ->
                                    scope.launch {
                                        val newValue = (offsetX.value + dragAmount).coerceIn(-slideTravel, slideTravel)
                                        offsetX.snapTo(newValue)
                                    }
                                }
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    val currentIndex = currentVoiceIndex.value
                    val pageCard: @Composable (Int, Boolean) -> Unit = { page, selected ->
                        if (isAddPage(page)) {
                            Box(modifier = Modifier.graphicsLayer(alpha = if (swipeActive.value) 0.25f else 1f)) {
                                AddVoiceCard(
                                    onClick = onAddClick,
                                    modifier = Modifier.guideAnchor(GuideAnchor.HOME_ADD_VOICE)
                                )
                            }
                        } else {
                            // 被拖动的中央卡不淡化（selected），邻卡与添加卡在滑动进行中虚化
                            // voices 可能为空（克隆音色还没加载完）：此时中央卡不渲染，
                            // 但「添加」卡照常在——所以克隆分类下的演示永远有东西可看
                            Box(modifier = Modifier.graphicsLayer(alpha = if (swipeActive.value && !selected) 0.25f else 1f)) {
                                if (page in voices.indices) {
                                    // 引导演示只动「中央那张」：纵滑请求只发给当前选中音色
                                    voiceCard(
                                        voices[page],
                                        selected,
                                        demoVertical?.takeIf { selected && it.voiceId == voices[page].id }
                                    )
                                }
                            }
                        }
                    }

                    // Right card — 静止时在右侧
                    if (currentIndex < pageCount - 1) {
                        Box(
                            modifier = Modifier
                                .offset(x = sideGap)
                                .size(cardSize)
                                .graphicsLayer(scaleX = 0.85f, scaleY = 0.85f, alpha = 0.6f)
                                .zIndex(1f)
                        ) {
                            pageCard(currentIndex + 1, false)
                        }
                    }

                    // Left card
                    if (currentIndex > 0) {
                        Box(
                            modifier = Modifier
                                .offset(x = -sideGap)
                                .size(cardSize)
                                .graphicsLayer(scaleX = 0.85f, scaleY = 0.85f, alpha = 0.6f)
                                .zIndex(1f)
                        ) {
                            pageCard(currentIndex - 1, false)
                        }
                    }

                    // Center card
                    Box(
                        modifier = Modifier
                            .size(cardSize)
                            .graphicsLayer(translationX = offsetX.value)
                            .zIndex(2f)
                    ) {
                        pageCard(currentIndex, true)
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Bottom text（滑动进行中淡化，聚焦被拖动的卡片）
            Text(
                text = HomeText.swipeHint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.graphicsLayer(alpha = if (swipeActive.value) 0.25f else 1f)
            )
        }
    }
}

@Composable
private fun CategoryPill(
    text: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** 变色时长：日常跟手用 [PILL_FADE_MS]，引导演示慢放用 [DEMO_PILL_FADE_MS] */
    animationMillis: Int = PILL_FADE_MS
) {
    // 选中态带过渡的只剩文字颜色；底色由外层滑块负责（公告弹窗同款滑块平移动效）
    val contentColor by animateColorAsState(
        targetValue = if (isSelected) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(durationMillis = animationMillis)
    )
    TextButton(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.textButtonColors(contentColor = contentColor),
        modifier = modifier.semantics { selected = isSelected }
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium)
        )
    }
}

@Composable
private fun VoiceCard(
    voice: VoiceItem,
    isSelected: Boolean,
    modifier: Modifier = Modifier,
    /** 上滑（非内置克隆音色才有）：编辑音色 */
    onSwipeUp: (() -> Unit)? = null,
    /** 下滑：删除音色（调用方做二次确认） */
    onSwipeDown: (() -> Unit)? = null,
    /** 滑动进行中标志：驱动节组件的周边内容虚化 */
    swipeActive: androidx.compose.runtime.MutableState<Boolean>? = null,
    /**
     * 引导演示的纵滑请求：非 null 时按 [GuideVerticalSwipeRequest.direction] 推一下再收回
     * （负 = 上滑露「松手编辑」，正 = 下滑露「松手删除」）。只演动作，不真的触发
     * 编辑 / 删除——演示不能替用户改东西。
     */
    demoVertical: GuideVerticalSwipeRequest? = null
) {
    // 纵向滑动的「揭示」式交互：卡片小幅滑开（不飞出卡槽），底下按方向露出
    // 「松手编辑」（蓝）/「松手删除」（红）动作层；松手超阈值触发并弹回。
    val swipeOffset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val swipeUpColor = MaterialTheme.colorScheme.primary
    val swipeDownColor = MaterialTheme.colorScheme.error
    val density = LocalDensity.current
    val thresholdPx = with(density) { 40.dp.toPx() }
    val maxDragPx = with(density) { 48.dp.toPx() }
    val settleSpring = spring<Float>(
        dampingRatio = Spring.DampingRatioMediumBouncy,
        stiffness = Spring.StiffnessMediumLow
    )

    // 引导演示：纵滑。与真手势共用 swipeOffset，所以不能直接改动画值——
    // 这里只发一个「该演了」的信号，真正播放的是这个 LaunchedEffect。
    // 推到上限停一拍（露出「上滑编辑 / 下滑删除」），再收回；不触发编辑/删除
    if (demoVertical != null) {
        LaunchedEffect(demoVertical.id) {
            // direction = 0 → 上下各演一次：「上下滑」是同一件手势，两个方向都要看见
            val directions = if (demoVertical.direction == 0f) {
                listOf(-1f, 1f)
            } else {
                listOf(demoVertical.direction)
            }
            try {
                directions.forEach { direction ->
                    swipeOffset.animateTo(
                        targetValue = direction * maxDragPx,
                        animationSpec = tween(durationMillis = DEMO_LIFT_MS)
                    )
                    delay(DEMO_PAUSE_MS)
                    swipeOffset.animateTo(0f, settleSpring)
                }
            } finally {
                // 被打断时把卡片放回原位：停在半路的 swipeOffset 会让卡片
                // 一直悬着，背面「松手编辑 / 删除」跟着亮，手指再滑就乱了
                withContext(NonCancellable) { swipeOffset.snapTo(0f) }
            }
        }
    }

    Box(modifier = modifier) {
        // 背面动作层：随位移渐显，拖过阈值从「松手编辑/删除」变为「松开即触发」
        val reveal = (kotlin.math.abs(swipeOffset.value) / maxDragPx).coerceIn(0f, 1f)
        val armed = kotlin.math.abs(swipeOffset.value) >= thresholdPx
        if (reveal > 0.01f) {
            val actionColor = if (swipeOffset.value < 0f) swipeUpColor else swipeDownColor
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(alpha = reveal),
                shape = RoundedCornerShape(16.dp),
                color = actionColor
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    // 卡片往下滑露出动作层上边 → 内容顶对齐；往上滑露出下边 → 底对齐
                    verticalArrangement = if (swipeOffset.value < 0f) Arrangement.Bottom else Arrangement.Top
                ) {
                    Icon(
                        imageVector = if (swipeOffset.value < 0f) Icons.Default.Edit else Icons.Default.Delete,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (swipeOffset.value < 0f) {
                            if (armed) HomeText.swipeEditArmed else HomeText.swipeEditIdle
                        } else {
                            if (armed) HomeText.swipeDeleteArmed else HomeText.swipeDeleteIdle
                        },
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                }
            }
        }

        Surface(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(translationY = swipeOffset.value)
                .then(
                    // 纵向滑动手势（仅非内置克隆音色挂回调）。卡片限位在卡槽内小幅位移，
                    // 释放时 |dy| 超阈值且纵向占优（|dy| > |dx|）才触发，与横滑翻页互不抢手势
                    if (onSwipeUp != null || onSwipeDown != null) {
                        Modifier.pointerInput(voice.id, onSwipeUp, onSwipeDown) {
                            val animScope = scope
                            val threshold = thresholdPx
                            awaitEachGesture {
                                var totalDx = 0f
                                var totalDy = 0f
                                awaitFirstDown()
                                swipeActive?.value = true
                                while (true) {
                                    val event = awaitPointerEvent()
                                    // 按下的指针全部抬起 = 手势结束（changedToUp 是更高版本扩展，用 pressed 判定）
                                    if (event.changes.all { !it.pressed }) break
                                    val delta = event.changes.firstOrNull()?.positionChange() ?: Offset.Zero
                                    totalDx += delta.x
                                    totalDy += delta.y
                                    // 跟手位移（阻尼），横向占优时不给位移（归轮播翻页）
                                    val dy = if (kotlin.math.abs(totalDy) > kotlin.math.abs(totalDx)) {
                                        totalDy * 0.35f
                                    } else {
                                        0f
                                    }
                                    animScope.launch { swipeOffset.snapTo(dy.coerceIn(-maxDragPx, maxDragPx)) }
                                }
                                when {
                                    totalDy < -threshold && -totalDy > kotlin.math.abs(totalDx) -> {
                                        onSwipeUp?.invoke()
                                        animScope.launch { swipeOffset.animateTo(0f, settleSpring) }
                                    }
                                    totalDy > threshold && totalDy > kotlin.math.abs(totalDx) -> {
                                        onSwipeDown?.invoke()
                                        animScope.launch { swipeOffset.animateTo(0f, settleSpring) }
                                    }
                                    else -> animScope.launch { swipeOffset.animateTo(0f, settleSpring) }
                                }
                                swipeActive?.value = false
                            }
                        }
                    } else {
                        Modifier
                    }
                ),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = if (isSelected) 4.dp else 1.dp,
            border = when {
                armed && swipeOffset.value < 0f -> BorderStroke(2.dp, swipeUpColor)
                armed && swipeOffset.value > 0f -> BorderStroke(2.dp, swipeDownColor)
                isSelected -> BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
                else -> BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(12.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(voice.avatarColor),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = voice.avatarText,
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = voice.displayName,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = voice.subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

internal fun formatSelectedVoiceLabel(voice: VoiceItem): String = when {
    voice.category == VoiceCategory.CLONE -> "${voice.displayName} (${voice.id.take(14)}...)"
    else -> "${voice.displayName} (${voice.subtitle})"
}

/**
 * 「添加克隆音色」卡片：恒居克隆音色序列末尾（虚拟页，不属于音色列表），
 * 点击进入音色管理页。虚线边框 + 加号传达「此处可添加」。
 */
@Composable
private fun AddVoiceCard(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val cardColor = MaterialTheme.colorScheme.surface
    val borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
    Box(
        modifier = modifier
            // 撑满轮播给定的 cardSize 约束（与 VoiceCard 内部 fillMaxSize 同理），
            // 否则内容少会收缩成包内容尺寸，比其它音色卡矮一圈
            .fillMaxSize()
            // 底色与虚线边框一次性自绘：不用 Surface 分层，杜绝半透明叠加与裁剪歧义
            .drawBehind {
                drawRoundRect(
                    color = cardColor,
                    cornerRadius = CornerRadius(16.dp.toPx(), 16.dp.toPx())
                )
                drawRoundRect(
                    color = borderColor,
                    cornerRadius = CornerRadius(16.dp.toPx(), 16.dp.toPx()),
                    style = Stroke(
                        width = 1.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))
                    )
                )
            }
            // 涟漪裁剪成圆角（未裁剪时按压的矩形灰膜会铺满整卡）
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(12.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = HomeText.addCloneVoice,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = HomeText.addCloneVoice,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun ImportActionBar(
    selectedVoice: VoiceItem,
    apiKey: String,
    onNeedSetApiKey: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    FormCard(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = HomeText.selectedLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = formatSelectedVoiceLabel(selectedVoice),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            PrimaryButton(
                text = HomeText.importToReader,
                modifier = Modifier.guideAnchor(GuideAnchor.HOME_IMPORT),
                onClick = {
                    if (apiKey.isBlank()) {
                        Toast.makeText(context, HomeText.apiKeyMissing, Toast.LENGTH_LONG).show()
                        onNeedSetApiKey()
                        return@PrimaryButton
                    }

                    val config = generateImportConfig()
                    val encodedConfig = java.net.URLEncoder.encode(config, "UTF-8")
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        data = Uri.parse("legado://import/httpTTS?src=$encodedConfig")
                    }
                    try {
                        context.startActivity(intent)
                    } catch (e: Exception) {
                        Toast.makeText(context, HomeText.readerLaunchFailed, Toast.LENGTH_SHORT).show()
                    }
                }
            )
        }
    }
}

@Composable
private fun QuickImportSection(modifier: Modifier = Modifier) {
    val context = LocalContext.current

    Row(
        modifier = modifier
            .fillMaxWidth()
            .guideAnchor(GuideAnchor.HOME_QUICK),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        QuickImportButton(
            icon = Icons.Default.OpenInNew,
            label = HomeText.quickLaunchReader,
            modifier = Modifier.weight(1f),
            onClick = {
                try {
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        data = Uri.parse("legado://")
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    }
                    context.startActivity(intent)
                } catch (e: Exception) {
                    android.widget.Toast.makeText(context, HomeText.readerNotInstalled, android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        )
        QuickImportButton(
            icon = Icons.Default.Description,
            label = HomeText.quickCopyConfig,
            modifier = Modifier.weight(1f),
            onClick = {
                copyToClipboard(context, HomeText.copyConfigLabel, generateImportConfig(), HomeText.copyConfigDone)
            }
        )
    }
}

@Composable
private fun QuickImportButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit = {}
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.height(52.dp),
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = MaterialTheme.colorScheme.onBackground
        )
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Text(label)
    }
}




