package com.mimotts.ui.settings

import android.content.ComponentName
import android.content.Intent
import android.media.MediaPlayer
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.mimotts.MiMoTTSApplication
import com.mimotts.audio.BackgroundAudioProvider
import com.mimotts.audio.BackgroundAudioProvider.ImportResult
import com.mimotts.audio.MediaSessionWatchService
import com.mimotts.audio.PlayMode
import com.mimotts.core.LogManager
import com.mimotts.text.CommonText
import com.mimotts.text.SettingsText
import com.mimotts.ui.designsystem.SectionLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private const val TAG = "BgAudioSettings"

/** 应用选择器条目：显示名 + 包名。 */
private data class AppEntry(val label: String, val packageName: String)

/** 通知使用权是否已授予（媒体会话闸门依赖它读取阅读 App 的真实播放状态）。 */
private fun isNotificationListenerGranted(context: android.content.Context): Boolean {
    return try {
        NotificationManagerCompat.getEnabledListenerPackages(context)
            .contains(context.packageName)
    } catch (e: Exception) {
        LogManager.w(TAG, "query notification listener: ${e.message}")
        false
    }
}

/**
 * 打开「通知使用权」设置页。
 *
 * Android 11+ 用详情页 Intent 直达本应用条目，省掉用户在列表里找一次；
 * 该系统页不支持直达（部分定制 ROM 抛 ActivityNotFoundException）时退回整个列表页。
 */
private fun openNotificationAccessSettings(context: android.content.Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).apply {
            putExtra(
                Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                ComponentName(context, MediaSessionWatchService::class.java).flattenToString()
            )
        }
        try {
            context.startActivity(detail)
            return
        } catch (e: Exception) {
            LogManager.w(TAG, "直达通知使用权详情页失败：${e.message}")
        }
    }
    context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
}

/** 粗略识别阅读/听书类应用，用于在来源列表里置顶。 */
private fun isReadingLike(app: AppEntry): Boolean {
    val label = app.label.lowercase()
    val pkg = app.packageName.lowercase()
    return label.contains("阅读") || label.contains("听书") || label.contains("朗读") ||
        label.contains("有声") || label.contains("小说") ||
        pkg.contains("legado") || pkg.contains("reader") || pkg.contains("read.") ||
        pkg.contains(".read") || pkg.contains("novel") || pkg.contains("listen")
}

/** 列出带桌面入口的应用，阅读类置顶，其余按名称排序。 */
private fun loadLauncherApps(context: android.content.Context): List<AppEntry> {
    return try {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        pm.queryIntentActivities(intent, 0)
            .mapNotNull { resolve ->
                resolve.activityInfo?.let { info -> info.packageName to resolve.loadLabel(pm).toString() }
            }
            .distinctBy { it.first }
            .filter { it.first != context.packageName }
            .map { (pkg, label) -> AppEntry(label, pkg) }
            .sortedWith(
                compareByDescending<AppEntry> { isReadingLike(it) }
                    .thenBy { it.label.lowercase() }
            )
    } catch (e: Exception) {
        LogManager.w(TAG, "load launcher apps failed: ${e.message}")
        emptyList()
    }
}

/** 拦截曲目列表内部的剩余滚动，避免滚动到边界后带动外层。 */
private val noOverscrollConnection = object : NestedScrollConnection {
    override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource
    ): Offset = available
}

/** 格式化文件大小为易读字符串；KB/MB 两档统一保留一位小数，负数显示为占位符。 */
fun formatFileSize(bytes: Long): String {
    return when {
        bytes < 0 -> "—"
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
        else -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
    }
}

/** 格式化时间戳为 yyyy-MM-dd。 */
fun formatDate(timestamp: Long): String {
    val sdf = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault())
    return sdf.format(java.util.Date(timestamp))
}

/** 播放模式轮转：顺序 → 随机 → 列表循环 → 顺序。 */
internal fun nextPlayMode(current: PlayMode): PlayMode = when (current) {
    PlayMode.SEQUENCE -> PlayMode.SHUFFLE
    PlayMode.SHUFFLE -> PlayMode.LOOP
    PlayMode.LOOP -> PlayMode.SEQUENCE
}

private fun playModeLabel(mode: PlayMode): String = when (mode) {
    PlayMode.SEQUENCE -> SettingsText.playModeSequence
    PlayMode.SHUFFLE -> SettingsText.playModeShuffle
    PlayMode.LOOP -> SettingsText.playModeLoop
}

/**
 * 听书背景音设置页。
 *
 * 开关与播放状态都交给设置页的入口卡，本页只做一件事：管理背景音曲目；
 * 跟随项（来源 / 通知使用权 / 播放顺序）与音量收进底部悬浮条，曲目列表从它下方滑过。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackgroundAudioSettingsScreen(
    onBackClick: () -> Unit = {}
) {
    val context = LocalContext.current
    val app = remember { context.applicationContext as MiMoTTSApplication }
    val configManager = remember { app.configManager }
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    // 热快照：首帧即真值，进背景音页时开关/音量不会先按默认值画一帧再跳
    val uiConfig by configManager.uiSnapshot.collectAsState()
    val enabled = uiConfig.backgroundAudioEnabled
    val playlist = uiConfig.backgroundAudioPlaylist
    val playMode = PlayMode.fromName(uiConfig.backgroundAudioPlayMode)
    val ttsSource = uiConfig.backgroundAudioTtsSource
    val volume = uiConfig.backgroundAudioVolume

    // 背景音组件用应用级单例：试听/导入/删除与播放引擎共享同一 provider 缓存，
    // 删除已缓存曲目时能即时失效，避免播放器继续播放已删除的文件
    val bgProvider = remember { app.backgroundAudioProvider }

    var volumeInput by remember(volume) { mutableStateOf(volume) }
    var importing by remember { mutableStateOf(false) }
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var playingSource by remember { mutableStateOf<String?>(null) }
    var fileList by remember {
        mutableStateOf<List<BackgroundAudioProvider.CustomAudioFile>>(emptyList())
    }
    var showSourcePicker by remember { mutableStateOf(false) }
    var sourceAppList by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var sourceQuery by remember { mutableStateOf("") }

    // 通知使用权：在系统设置授权后返回本页要立即刷新，用 ON_RESUME 重新查询
    var notificationAccessGranted by remember {
        mutableStateOf(isNotificationListenerGranted(context))
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationAccessGranted = isNotificationListenerGranted(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val ttsSourceLabel = remember(ttsSource) {
        if (ttsSource.isBlank()) {
            SettingsText.sourceNotSelected
        } else {
            try {
                val ai = context.packageManager.getApplicationInfo(ttsSource, 0)
                context.packageManager.getApplicationLabel(ai).toString()
            } catch (e: Exception) {
                ttsSource
            }
        }
    }

    fun refreshFiles() {
        fileList = bgProvider.listCustomFiles(context)
    }

    fun showSnack(message: String) {
        scope.launch { snackbarHostState.showSnackbar(message) }
    }

    fun stopPreview() {
        mediaPlayer?.let { mp ->
            try {
                if (mp.isPlaying) mp.stop()
            } catch (e: Exception) {
                LogManager.w(TAG, "stop preview: ${e.message}")
            }
            mp.release()
        }
        mediaPlayer = null
        playingSource = null
    }

    fun playCustom(fileName: String, sourceKey: String) {
        stopPreview()
        val file = bgProvider.getCustomFile(context, fileName)
        if (file == null) {
            showSnack(SettingsText.snackFileMissing)
            return
        }
        try {
            val mp = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                prepare()
                setOnCompletionListener {
                    it.release()
                    mediaPlayer = null
                    playingSource = null
                }
                start()
            }
            mediaPlayer = mp
            playingSource = sourceKey
            LogManager.i(TAG, "Preview custom: $fileName")
        } catch (e: Exception) {
            val reason = e.message ?: CommonText.unknownError
            LogManager.e(TAG, "Preview custom failed: ${e.message}", e)
            showSnack(SettingsText.previewFailed(reason))
        }
    }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            importing = true
            scope.launch {
                val result = bgProvider.importCustomFile(context, uri)
                importing = false
                when (result) {
                    is ImportResult.Success -> {
                        refreshFiles()
                        val fileName = result.fileName
                        if (!playlist.contains(fileName)) {
                            configManager.setBackgroundAudioPlaylist(playlist + fileName)
                        }
                        showSnack(SettingsText.trackImported(fileName))
                    }
                    ImportResult.UnsupportedFormat -> showSnack(SettingsText.snackUnsupportedFormat)
                    ImportResult.FileTooLarge -> showSnack(SettingsText.snackFileTooLarge)
                    ImportResult.Failed -> showSnack(SettingsText.snackImportFailed)
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        refreshFiles()
    }

    LaunchedEffect(showSourcePicker) {
        if (showSourcePicker && sourceAppList.isEmpty()) {
            sourceAppList = withContext(Dispatchers.IO) { loadLauncherApps(context) }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            mediaPlayer?.release()
            mediaPlayer = null
        }
    }

    val cs = MaterialTheme.colorScheme

    Scaffold(
        topBar = {
            // 与「风格控制 / 关于」同一套 M3 TopAppBar：标题 + 返回箭头，
            // 容器色走默认的 surface，顶栏比页面背景略亮一层，形成正常的分层
            TopAppBar(
                title = { Text(SettingsText.bgAudioTitle) },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(
                            imageVector = Icons.Default.ArrowBack,
                            contentDescription = CommonText.back
                        )
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            Column(Modifier.fillMaxSize()) {
                TracksHeader(
                    // 只统计磁盘上真实存在的文件：配置里残留的已删文件名不该计入「已选」
                    selectedCount = fileList.count { playlist.contains(it.name) },
                    totalCount = fileList.size,
                    importing = importing,
                    enabled = enabled,
                    onImportClick = { launcher.launch("audio/*") }
                )

                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .nestedScroll(noOverscrollConnection),
                    // 底部留出悬浮条高度：最后一条曲目能滚到悬浮条上方，不被遮住
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 2.dp,
                        bottom = 152.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (fileList.isEmpty()) {
                        item {
                            EmptyTracks(
                                Modifier
                                    .fillParentMaxHeight(0.6f)
                                    .fillMaxWidth()
                            )
                        }
                    } else {
                        itemsIndexed(fileList) { index, file ->
                            val sourceKey = "custom:${file.name}"
                            TrackRow(
                                index = index,
                                file = file,
                                selected = playlist.contains(file.name),
                                playing = playingSource == sourceKey,
                                onToggle = {
                                    val newList = if (playlist.contains(file.name)) {
                                        playlist - file.name
                                    } else {
                                        playlist + file.name
                                    }
                                    scope.launch { configManager.setBackgroundAudioPlaylist(newList) }
                                },
                                onPreview = {
                                    if (playingSource == sourceKey) stopPreview()
                                    else playCustom(file.name, sourceKey)
                                },
                                onDelete = {
                                    scope.launch {
                                        if (playingSource == sourceKey) stopPreview()
                                        bgProvider.deleteCustomFile(context, file.name)
                                        if (playlist.contains(file.name)) {
                                            configManager.setBackgroundAudioPlaylist(playlist - file.name)
                                        }
                                        refreshFiles()
                                        showSnack(SettingsText.trackDeleted(file.name))
                                    }
                                }
                            )
                        }
                    }

                    item {
                        Text(
                            text = SettingsText.autoPlayHint,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = cs.onSurfaceVariant.copy(alpha = 0.75f),
                            modifier = Modifier.padding(start = 2.dp, end = 2.dp, top = 10.dp)
                        )
                    }
                }
            }

            FloatingControlBar(
                sourceLabel = ttsSourceLabel,
                notificationGranted = notificationAccessGranted,
                playMode = playMode,
                volume = volumeInput,
                enabled = enabled,
                onSourceClick = {
                    sourceQuery = ""
                    showSourcePicker = true
                },
                onNotificationClick = { openNotificationAccessSettings(context) },
                onPlayModeClick = {
                    scope.launch {
                        configManager.setBackgroundAudioPlayMode(nextPlayMode(playMode).name)
                    }
                },
                onVolumeChange = { volumeInput = it },
                onVolumeChangeFinished = {
                    scope.launch { configManager.setBackgroundAudioVolume(volumeInput) }
                },
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }
    }

    if (showSourcePicker) {
        SourcePickerDialog(
            apps = sourceAppList,
            query = sourceQuery,
            currentPackage = ttsSource,
            currentLabel = ttsSourceLabel,
            onQueryChange = { sourceQuery = it },
            onPick = { appEntry ->
                showSourcePicker = false
                scope.launch { configManager.setBackgroundAudioTtsSource(appEntry.packageName) }
            },
            onClear = {
                showSourcePicker = false
                scope.launch { configManager.setBackgroundAudioTtsSource("") }
            },
            onDismiss = { showSourcePicker = false }
        )
    }
}

/**
 * 底部悬浮控制条：三格跟随项 + 音量，常驻在曲目列表之上。
 *
 * 曲目列表是这一页唯一的内容，跟随项与音量只是偶发操作；收进悬浮条后
 * 首屏不再被配置块挤占。20dp 圆角 + 投影让它浮在页面背景上，不像通栏分区。
 */
@Composable
private fun FloatingControlBar(
    sourceLabel: String,
    notificationGranted: Boolean,
    playMode: PlayMode,
    volume: Float,
    enabled: Boolean,
    onSourceClick: () -> Unit,
    onNotificationClick: () -> Unit,
    onPlayModeClick: () -> Unit,
    onVolumeChange: (Float) -> Unit,
    onVolumeChangeFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        shape = RoundedCornerShape(20.dp),
        color = cs.surface,
        shadowElevation = 8.dp
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BarCell(
                    label = SettingsText.labelSource,
                    value = sourceLabel,
                    modifier = Modifier.weight(1.4f),
                    onClick = onSourceClick
                )
                BarCell(
                    label = SettingsText.labelNotificationAccess,
                    value = if (notificationGranted) SettingsText.valueGranted else SettingsText.valueNotGranted,
                    modifier = Modifier.weight(1f),
                    warn = !notificationGranted,
                    onClick = onNotificationClick
                )
                BarCell(
                    label = SettingsText.labelPlayOrder,
                    value = playModeLabel(playMode),
                    modifier = Modifier.weight(1f),
                    onClick = onPlayModeClick
                )
            }
            Spacer(Modifier.height(8.dp))
            VolumeRow(
                volume = volume,
                enabled = enabled,
                onChange = onVolumeChange,
                onChangeFinished = onVolumeChangeFinished
            )
        }
    }
}

/** 悬浮条里的一格跟随项：浅色圆角块，整块可点。 */
@Composable
private fun BarCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    warn: Boolean = false,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(11.dp))
            .background(
                if (warn) cs.error.copy(alpha = 0.11f) else cs.surfaceVariant.copy(alpha = 0.42f)
            )
            .clickable(onClick = onClick)
            .padding(start = 10.dp, end = 6.dp, top = 7.dp, bottom = 7.dp)
    ) {
        Text(
            text = label,
            fontSize = 10.sp,
            color = cs.onSurfaceVariant,
            maxLines = 1
        )
        Spacer(Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = value,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (warn) cs.error else cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                modifier = Modifier.size(13.dp),
                tint = cs.onSurfaceVariant.copy(alpha = 0.5f)
            )
        }
    }
}

/** 悬浮条里的音量行：拖动只改本地值，松手才落盘。 */
@Composable
private fun VolumeRow(
    volume: Float,
    enabled: Boolean,
    onChange: (Float) -> Unit,
    onChangeFinished: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(11.dp))
            .background(cs.surfaceVariant.copy(alpha = 0.42f))
            .padding(start = 10.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = SettingsText.labelVolume,
            fontSize = 10.sp,
            color = cs.onSurfaceVariant,
            modifier = Modifier.width(24.dp)
        )
        Slider(
            value = volume,
            onValueChange = onChange,
            onValueChangeFinished = onChangeFinished,
            enabled = enabled,
            modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(
                thumbColor = cs.primary,
                activeTrackColor = cs.primary,
                inactiveTrackColor = cs.outlineVariant.copy(alpha = 0.5f)
            )
        )
        Text(
            text = "${(volume * 100).roundToInt()}%",
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = if (enabled) cs.primary else cs.onSurfaceVariant,
            textAlign = TextAlign.End,
            modifier = Modifier.width(34.dp)
        )
    }
}

@Composable
private fun TracksHeader(
    selectedCount: Int,
    totalCount: Int,
    importing: Boolean,
    enabled: Boolean,
    onImportClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .padding(start = 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SectionLabel(SettingsText.sectionTracks)
        Spacer(Modifier.width(6.dp))
        Text(
            text = "$selectedCount/$totalCount",
            fontSize = 11.sp,
            color = cs.onSurfaceVariant.copy(alpha = 0.7f)
        )
        Spacer(Modifier.weight(1f))
        if (importing) {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                strokeWidth = 2.dp,
                color = cs.primary
            )
            Spacer(Modifier.width(8.dp))
        }
        TextButton(
            onClick = onImportClick,
            enabled = enabled && !importing,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = null,
                modifier = Modifier.size(15.dp)
            )
            Spacer(Modifier.width(3.dp))
            Text(SettingsText.trackImport, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun TrackRow(
    index: Int,
    file: BackgroundAudioProvider.CustomAudioFile,
    selected: Boolean,
    playing: Boolean,
    onToggle: () -> Unit,
    onPreview: () -> Unit,
    onDelete: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) cs.primary.copy(alpha = 0.06f) else cs.surface,
        shadowElevation = 1.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .clickable(onClick = onToggle)
                .padding(start = 12.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
        Box(
            Modifier
                .width(2.dp)
                .height(18.dp)
                .background(
                    color = if (selected) cs.primary else Color.Transparent,
                    shape = RoundedCornerShape(1.dp)
                )
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = "%02d".format(index + 1),
            fontSize = 11.sp,
            color = cs.onSurfaceVariant.copy(alpha = 0.6f),
            modifier = Modifier.width(20.dp)
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = file.name,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                color = if (selected) cs.onSurface else cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val meta = formatFileSize(file.sizeBytes) + " · " + formatDate(file.lastModified)
            Text(
                text = meta,
                fontSize = 11.sp,
                color = cs.onSurfaceVariant.copy(alpha = 0.7f),
                maxLines = 1
            )
        }
        IconButton(onClick = onPreview, modifier = Modifier.size(34.dp)) {
            // 试听/停止图标切换：缩小淡出 + 放大淡入
            AnimatedContent(
                targetState = playing,
                transitionSpec = {
                    (scaleIn(tween(160), initialScale = 0.6f) + fadeIn(tween(160))) togetherWith
                        (scaleOut(tween(120), targetScale = 0.6f) + fadeOut(tween(120)))
                },
                label = "previewIcon",
            ) { isPlayingNow ->
                Icon(
                    imageVector = if (isPlayingNow) Icons.Default.Stop else Icons.Default.PlayArrow,
                    contentDescription = if (isPlayingNow) SettingsText.cdStopPreview else SettingsText.cdPreview,
                    modifier = Modifier.size(18.dp),
                    tint = cs.primary
                )
            }
        }
        IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
            Icon(
                imageVector = Icons.Default.Delete,
                contentDescription = CommonText.delete,
                modifier = Modifier.size(17.dp),
                tint = cs.error.copy(alpha = 0.75f)
            )
        }
            SelectDot(selected)
            Spacer(Modifier.width(8.dp))
        }
    }
}

@Composable
private fun SelectDot(selected: Boolean) {
    val cs = MaterialTheme.colorScheme
    Canvas(Modifier.size(18.dp)) {
        val radius = size.minDimension / 2f
        if (selected) {
            drawCircle(color = cs.primary, radius = radius)
            val check = Path().apply {
                moveTo(size.width * 0.28f, size.height * 0.52f)
                lineTo(size.width * 0.44f, size.height * 0.68f)
                lineTo(size.width * 0.74f, size.height * 0.34f)
            }
            drawPath(
                path = check,
                color = cs.onPrimary,
                style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round)
            )
        } else {
            drawCircle(
                color = cs.outline.copy(alpha = 0.55f),
                radius = radius - 0.75.dp.toPx(),
                style = Stroke(width = 1.4.dp.toPx())
            )
        }
    }
}

@Composable
private fun EmptyTracks(modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = SettingsText.emptyTracksTitle,
                fontSize = 14.sp,
                color = cs.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = SettingsText.emptyTracksHint,
                fontSize = 11.sp,
                color = cs.onSurfaceVariant.copy(alpha = 0.7f)
            )
        }
    }
}

@Composable
private fun SourcePickerDialog(
    apps: List<AppEntry>,
    query: String,
    currentPackage: String,
    currentLabel: String,
    onQueryChange: (String) -> Unit,
    onPick: (AppEntry) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val filtered = remember(apps, query) {
        if (query.isBlank()) apps
        else apps.filter {
            it.label.contains(query, true) || it.packageName.contains(query, true)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = SettingsText.pickerTitle,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = CommonText.close,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        },
        text = {
            Column {
                Text(
                    text = SettingsText.pickerHint,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = cs.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    placeholder = {
                        Text(SettingsText.pickerSearchPlaceholder, fontSize = 13.sp)
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                )
                if (currentPackage.isNotBlank()) {
                    TextButton(
                        onClick = onClear,
                        contentPadding = PaddingValues(horizontal = 0.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = SettingsText.pickerClearSelection(currentLabel),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = cs.error
                        )
                    }
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 300.dp)
                ) {
                    itemsIndexed(filtered) { _, app ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPick(app) }
                                .padding(vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = app.label,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = app.packageName,
                                    fontSize = 11.sp,
                                    color = cs.onSurfaceVariant.copy(alpha = 0.7f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (app.packageName == currentPackage) {
                                SelectDot(true)
                                Spacer(Modifier.width(4.dp))
                            }
                        }
                    }
                }
                if (filtered.isEmpty()) {
                    Text(
                        text = SettingsText.pickerNoMatch,
                        fontSize = 13.sp,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp)
                    )
                }
            }
        },
        confirmButton = {}
    )
}
