package com.mimotts.ui.log

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimotts.MiMoTTSApplication
import com.mimotts.core.ConfigManager
import com.mimotts.core.LogEntry
import com.mimotts.core.LogManager
import com.mimotts.service.LogFloatWindowService
import com.mimotts.ui.copyToClipboard
import com.mimotts.ui.onboarding.GuideAnchor
import com.mimotts.core.OnboardingPage
import com.mimotts.text.CommonText
import com.mimotts.text.LogText
import com.mimotts.ui.onboarding.LOG_GUIDE_STEPS
import com.mimotts.ui.onboarding.guideAnchor
import com.mimotts.ui.onboarding.rememberPageGuide
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun LogContent(onBackClick: () -> Unit = {}) {
    val context = LocalContext.current
    val configManager = remember { (context.applicationContext as MiMoTTSApplication).configManager }
    // 热快照：首帧即真值，进日志页时不会先按「未开调试模式」画一帧再跳
    val uiConfig by configManager.uiSnapshot.collectAsState()
    val debugMode = uiConfig.debugMode
    val logs by LogManager.logs.collectAsState()
    val listState = rememberLazyListState()

    // 页面级返回已收编到 MainActivity 中央预测式返回处理器（跟手转场）

    // 页面级新手引导：首次进入自动播放，也可从设置页「新手引导」重播。
    // 未开调试模式时页面是「请在设置中开启调试模式」的占位文案，顶栏三个按钮
    // 虽在却没什么可讲的——对着空页面高亮按钮只会更困惑，所以引导跟着
    // debugMode 走：打开调试模式后再来看这页，才值得讲。
    //
    // 这是「这次不讲」而不是「已经讲过」：以前拿 `shown == true || !debugMode`
    // 把两件事混成一个参数，结果没开调试模式也被记成已读。
    rememberPageGuide(
        page = OnboardingPage.LOG,
        steps = LOG_GUIDE_STEPS,
        pageEnabled = debugMode
    )

    // 选中状态
    var selectedLogs by remember { mutableStateOf(setOf<LogEntry>()) }
    val isSelectionMode = selectedLogs.isNotEmpty()

    // 加载系统错误日志（仅在调试模式下）：只取「尚未查看过」的条目，
    // logcat 缓冲里的历史崩溃只展示一次，避免每次进入页面都重复出现
    var systemLogs by remember { mutableStateOf(listOf<LogEntry>()) }
    var isLoadingSystemLogs by remember { mutableStateOf(false) }
    LaunchedEffect(debugMode) {
        if (debugMode) {
            isLoadingSystemLogs = true
            systemLogs = withContext(Dispatchers.IO) {
                LogManager.readUnseenSystemErrors(context.packageName)
            }
            isLoadingSystemLogs = false
        } else {
            systemLogs = emptyList()
        }
    }

    // 合并应用日志和系统日志，按统一规则过滤
    val debugLogs = remember(logs, systemLogs) {
        filterDebugLogs(logs + systemLogs)
    }

    // 等级筛选：null=全部；I 档含 W/E，W 档含 E（比 logcat 常规顺序宽松一档，
    // 方便只看「值得注意的」而不至于漏掉错误）。D/V 级在任何非全部档位都不显示。
    var levelFilter by remember { mutableStateOf<String?>(null) }
    val filteredLogs = remember(debugLogs, levelFilter) {
        if (levelFilter == null) debugLogs else debugLogs.filter { matchesLevelFilter(it.level, levelFilter) }
    }
    val filteredLogKeys = remember(filteredLogs) { buildLogItemKeys(filteredLogs) }

    // item key 唯一化：崩溃堆栈里常见完全相同的相邻行，直接拼 key 会在滚动时崩溃（见 buildLogItemKeys）

    // 检查是否在底部
    val isAtBottom by remember {
        derivedStateOf {
            val lastItem = listState.layoutInfo.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf false
            lastItem.index >= filteredLogs.lastIndex && lastItem.offset + lastItem.size <= listState.layoutInfo.viewportEndOffset
        }
    }

    // 记录是否已完成初始滚动
    var hasScrolledToBottom by remember { mutableStateOf(false) }

    // 新日志出现时，只在底部时自动滚动
    LaunchedEffect(filteredLogs.size) {
        if (filteredLogs.isNotEmpty() && isAtBottom) {
            listState.animateScrollToItem(filteredLogs.lastIndex)
        }
    }

    // 进入页面时自动滚动到最新日志（仅首次）
    LaunchedEffect(filteredLogs) {
        if (filteredLogs.isNotEmpty() && !hasScrolledToBottom) {
            listState.scrollToItem(filteredLogs.lastIndex)
            hasScrolledToBottom = true
        }
    }

    Column(modifier = Modifier
        .fillMaxSize()
        .background(MaterialTheme.colorScheme.background)
    ) {
        TopAppBar(
            title = {
                if (isSelectionMode) {
                    Text(LogText.selectedCount(selectedLogs.size))
                } else {
                    Text(LogText.pageTitle)
                }
            },
            navigationIcon = {
                if (isSelectionMode) {
                    IconButton(onClick = { selectedLogs = emptySet() }) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = LogText.cancelSelection
                        )
                    }
                } else {
                    IconButton(onClick = onBackClick) {
                        Icon(
                            imageVector = Icons.Default.ArrowBack,
                            contentDescription = CommonText.back
                        )
                    }
                }
            },
            actions = {
                if (isSelectionMode) {
                    IconButton(onClick = {
                        val text = selectedLogs.joinToString("\n") { entry ->
                            LogManager.formatEntry(entry)
                        }
                        copyToClipboard(context, LogText.clipboardLabel, text, LogText.copiedCount(selectedLogs.size))
                        selectedLogs = emptySet()
                    }) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = LogText.copySelected
                        )
                    }
                } else {
                    IconButton(
                        onClick = {
                            if (!Settings.canDrawOverlays(context)) {
                                val intent = Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                )
                                context.startActivity(intent)
                                Toast.makeText(context, LogText.overlayPermissionRequired, Toast.LENGTH_SHORT).show()
                            } else {
                                context.startService(Intent(context, LogFloatWindowService::class.java))
                                Toast.makeText(context, LogText.overlayOpened, Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.guideAnchor(GuideAnchor.LOG_FLOAT)
                    ) {
                        Icon(
                            imageVector = Icons.Default.OpenInNew,
                            contentDescription = LogText.overlayWindow
                        )
                    }
                    IconButton(
                        onClick = {
                            copyToClipboard(context, LogText.clipboardLabel, formatLogsForCopy(filteredLogs), LogText.copiedAll)
                        },
                        modifier = Modifier.guideAnchor(GuideAnchor.LOG_COPY)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = LogText.copyAll
                        )
                    }
                    IconButton(
                        onClick = { LogManager.clear() },
                        modifier = Modifier.guideAnchor(GuideAnchor.LOG_CLEAR)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = LogText.clearLogs
                        )
                    }
                }
            }
        )

        if (debugMode) {
            // 等级筛选行：全部 / I / W / E。E 档红色提示当前在看「只看错误」。
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = levelFilter == null,
                    onClick = { levelFilter = null },
                    label = { Text(LogText.filterAll) }
                )
                FilterChip(
                    selected = levelFilter == "I",
                    onClick = { levelFilter = if (levelFilter == "I") null else "I" },
                    label = { Text("I+") }
                )
                FilterChip(
                    selected = levelFilter == "W",
                    onClick = { levelFilter = if (levelFilter == "W") null else "W" },
                    label = { Text("W+") }
                )
                FilterChip(
                    selected = levelFilter == "E",
                    onClick = { levelFilter = if (levelFilter == "E") null else "E" },
                    label = {
                        Text(
                            "E",
                            color = if (levelFilter == "E") MaterialTheme.colorScheme.onErrorContainer
                            else MaterialTheme.colorScheme.error
                        )
                    }
                )
            }
        }

        if (!debugMode) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = LogText.debugModeRequired,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else if (filteredLogs.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (isLoadingSystemLogs) LogText.loadingSystemLogs else LogText.emptyLogs,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 8.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                itemsIndexed(filteredLogs, key = { index, _ -> filteredLogKeys[index] }) { _, log ->
                    val isSelected = log in selectedLogs
                    LogItem(
                        log = log,
                        isSelected = isSelected,
                        isSelectionMode = isSelectionMode,
                        onLongClick = {
                            selectedLogs = if (isSelected) {
                                selectedLogs - log
                            } else {
                                selectedLogs + log
                            }
                        },
                        onClick = {
                            if (isSelectionMode) {
                                selectedLogs = if (isSelected) {
                                    selectedLogs - log
                                } else {
                                    selectedLogs + log
                                }
                            }
                        },
                        modifier = Modifier.animateItemPlacement()
                    )
                    Divider(
                        modifier = Modifier.padding(horizontal = 8.dp),
                        color = MaterialTheme.colorScheme.outlineVariant,
                        thickness = 0.5.dp
                    )
                }
            }
            }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LogItem(
    log: LogEntry,
    isSelected: Boolean = false,
    isSelectionMode: Boolean = false,
    onLongClick: () -> Unit = {},
    onClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val levelColor = when (log.level) {
        "E" -> MaterialTheme.colorScheme.error
        "W" -> MaterialTheme.colorScheme.error.copy(alpha = 0.8f)
        "I" -> MaterialTheme.colorScheme.primary
        "D" -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.onSurface
    }

    val backgroundColor by animateColorAsState(
        targetValue = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
        else MaterialTheme.colorScheme.surface,
        label = "backgroundColor"
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(color = backgroundColor)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Checkbox with animation
        AnimatedVisibility(
            visible = isSelectionMode,
            enter = scaleIn() + fadeIn(),
            exit = scaleOut() + fadeOut()
        ) {
            Checkbox(
                checked = isSelected,
                onCheckedChange = { onClick() },
                colors = CheckboxDefaults.colors(
                    checkedColor = MaterialTheme.colorScheme.primary,
                    uncheckedColor = MaterialTheme.colorScheme.onSurfaceVariant
                ),
                modifier = Modifier.padding(end = 8.dp)
            )
        }

        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = log.timestamp,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = log.level,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    fontFamily = FontFamily.Monospace,
                    color = levelColor
                )
                Text(
                    text = log.tag,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                // 连续重复日志折叠后显示重复次数（首条时间戳不变，只在这里标注 ×N）
                if (log.repeatCount > 1) {
                    Text(
                        text = "×${log.repeatCount}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Text(
                text = log.message,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 5,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** 调试页 tag 白名单：覆盖两条合成路径 + 预制书 + 系统 TTS（见 [filterDebugLogs]）。 */
private val DEBUG_LOG_TAGS = listOf(
    "TtsServer",
    "MiMoApiClient",
    "MiMoTTS",
    "Synthesis",
    "PrefetchBook",
    "PrefetchServe",
    "SystemTts",
)

/**
 * 过滤出调试页面和悬浮窗需要显示的关键日志（UI 展示策略，自 core/LogManager 迁入）。
 * 按 [LogEntry.epochMillis] 排序，消除字符串时间戳混格式的排序错误。
 *
 * tag 白名单覆盖两条合成路径 + 预制书：TtsServer（HTTP 服务）、
 * MiMoApiClient（API 调用）、MiMoTTS（应用层）、Synthesis（应用内预览）、
 * PrefetchBook/PrefetchServe（预制任务与播放端点）、**SystemTts（系统 TTS 引擎）**。
 * 少了 SystemTts，用户开了调试模式也看不到系统 TTS 的请求/失败记录，
 * 复现问题复制日志时双方都无从判断引擎是否被调用过。
 */
internal fun filterDebugLogs(logs: List<LogEntry>): List<LogEntry> {
    return logs.sortedBy { it.epochMillis }.filter { entry ->
        entry.tag in DEBUG_LOG_TAGS ||
            entry.level == "E" ||
            entry.message.contains("Exception")
    }
}

/**
 * 为日志列表生成 LazyColumn 的 item key。
 *
 * 崩溃堆栈里常见完全相同的相邻行（如重复出现的堆栈帧：同时间戳、同内容），
 * 直接用「时间戳_tag_消息hash」拼 key 会违反 Compose 的 key 唯一性约束，
 * 在列表滚动测量时抛 IllegalArgumentException 导致应用崩溃。
 * 对重复内容追加出现序号：key 始终唯一，且对既有条目保持稳定
 * （在末尾追加新日志不会改变已有条目的 key）。
 */
internal fun buildLogItemKeys(logs: List<LogEntry>): List<String> {
    val usedCounts = HashMap<String, Int>()
    return logs.map { log ->
        val base = "${log.timestamp}_${log.tag}_${log.message.hashCode()}"
        val count = usedCounts.merge(base, 1) { current, _ -> current + 1 }
        if (count == 1) base else "${base}_$count"
    }
}

/**
 * 「复制全部日志」的文本来源：与列表展示完全一致（应用日志 + 系统错误，按展示顺序、统一行格式）。
 * 系统错误条目（崩溃堆栈）只存在于页面状态中，不在 LogManager 内存缓冲里，
 * 直接从 LogManager 取会复制出缺崩溃堆栈的不完整日志。
 */
internal fun formatLogsForCopy(logs: List<LogEntry>): String =
    logs.joinToString("\n") { LogManager.formatEntry(it) }

/**
 * 日志等级筛选判定：null（全部）恒真；I 档放行 I/W/E，W 档放行 W/E，
 * E 档只放行 E；其余等级（D/V…）任何非全部档位都不放行。
 * LogContent 的筛选 chip 与过滤列表共用，保证 UI 与判定一致。
 */
internal fun matchesLevelFilter(level: String, filter: String?): Boolean = when (filter) {
    null -> true
    "E" -> level == "E"
    "W" -> level in setOf("W", "E")
    "I" -> level in setOf("I", "W", "E")
    else -> false
}
