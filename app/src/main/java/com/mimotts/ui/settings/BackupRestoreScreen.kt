package com.mimotts.ui.settings

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimotts.MiMoTTSApplication
import com.mimotts.core.BackupData
import com.mimotts.core.BackupFormatException
import com.mimotts.core.BackupSizeEstimate
import com.mimotts.core.ImportResult
import com.mimotts.core.LogManager
import com.mimotts.core.prefetch.PrefetchBackup
import com.mimotts.core.prefetch.PrefetchBackup.PrefetchBackupFormatException
import com.mimotts.core.prefetch.PrefetchBackup.PrefetchOptions
import com.mimotts.core.prefetch.PrefetchBackup.RestoreResult
import com.mimotts.core.prefetch.PrefetchBookManager
import com.mimotts.core.prefetch.PrefetchTaskStatus
import com.mimotts.core.prefetch.PREFETCH_NEW_FEATURES_ENABLED
import com.mimotts.text.CommonText
import com.mimotts.text.SettingsText
import com.mimotts.ui.designsystem.AppCard
import com.mimotts.ui.designsystem.PrimaryButton
import com.mimotts.ui.designsystem.SectionLabel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 备份与恢复页（设置 → 备份与恢复）。
 *
 * 导出：勾选「应用设置」「音色库」→ SAF CreateDocument 保存为 JSON；
 * 勾选「预制书」→ 打包为 ZIP（内含上述 JSON + 已预制章节音频，流式写入不占内存）。
 * 导入：SAF GetContent 选择文件 → 按文件头嗅探 JSON / ZIP 分流解析 →
 * 展示摘要 → 确认后覆盖式恢复（预制书按章合并，已完整的章节跳过）。
 * 备份含 API Key（明文 JSON），页内提示用户妥善保管。
 *
 * 视觉上把「数据流出」与「数据流入」分成两条相反方向的通道（见 [DirectionBadge]），
 * 勾选项右侧给出体积预估——参考音频按 4/3 膨胀成 Base64，音色库是大头，
 * 用户勾之前就该知道文件会有多大。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupRestoreScreen(onBackClick: () -> Unit) {
    val context = LocalContext.current
    val app = remember { context.applicationContext as MiMoTTSApplication }
    val backupManager = remember { app.backupManager }
    val prefetchBackup = remember { app.prefetchBackup }
    // 恢复落盘后重建预制书内存态；仅勾选预制书时才触达（避免为备份页预启动整条编排器）
    val prefetchBookManager = remember { { app.prefetchBookManager } }
    val scope = rememberCoroutineScope()

    // 页面级返回已收编到 MainActivity 中央预测式返回处理器（跟手转场）

    // 导出勾选状态（设置/音色默认选，预制书默认不选——整本音频动辄几百 MB）
    var includeSettings by remember { mutableStateOf(true) }
    var includeVoices by remember { mutableStateOf(true) }
    var includePrefetch by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }

    // 导出/导入是两个相反方向的流程，不是两个并列区块：用 Tab 分流，
    // 一次只让用户面对一个流程，避免「导入像个附加品」
    var selectedChannel by remember { mutableStateOf(Channel.OUT) }

    // 体积预估：勾选变化即重算（IO 仅读文件长度，不复制音频）
    var estimate by remember { mutableStateOf(BackupSizeEstimate()) }
    // 预制书音频体积单独估算（不在 BackupSizeEstimate 里，避免动它的语义）
    var prefetchBytes by remember { mutableStateOf(0L) }
    LaunchedEffect(includeSettings, includeVoices) {
        estimate = backupManager.estimateSize(includeSettings, includeVoices)
    }
    // 开关留作紧急回退口（PREFETCH_NEW_FEATURES_ENABLED，已钉死 true）：
    // 关掉时不做预制书体积预估，导出按钮的可用性与体积合计只由设置/音色驱动
    LaunchedEffect(Unit) {
        prefetchBytes = if (PREFETCH_NEW_FEATURES_ENABLED) prefetchBackup.estimatePrefetchBytes() else 0L
    }
    val prefetchCheckedBytes = if (includePrefetch) prefetchBytes else 0L

    // 导入流程：选文件 → 解析 → 确认对话框 → 恢复 → 结果 Toast
    var pendingRestore by remember { mutableStateOf<BackupData?>(null) }
    // ZIP 两阶段：预览只解析不落盘，确认后凭 uri 重开流真正恢复
    var pendingPrefetchRestore by remember { mutableStateOf<RestoreResult?>(null) }
    var pendingPrefetchUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var importing by remember { mutableStateOf(false) }

    // 导出：SAF 创建文档；用户在系统面板取消（uri 为 null）直接返回
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        exporting = true
        scope.launch {
            try {
                val json = backupManager.serialize(
                    backupManager.collect(includeSettings, includeVoices)
                )
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                } ?: throw IllegalStateException(SettingsText.openExportTargetFailed)
                Toast.makeText(context, SettingsText.exported, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                LogManager.e("BackupRestore", "导出备份失败", e)
                Toast.makeText(context, SettingsText.exportFailed(e.message), Toast.LENGTH_LONG).show()
            } finally {
                exporting = false
            }
        }
    }

    // 导出（含预制书）：ZIP 打包设置/音色 JSON + 已预制章节音频，流式写盘不占内存
    val exportZipLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ZIP_MIME)) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        exporting = true
        scope.launch {
            try {
                val summary = context.contentResolver.openOutputStream(uri)?.use { out ->
                    prefetchBackup.export(
                        out,
                        PrefetchOptions(includeSettings, includeVoices, includePrefetch)
                    )
                } ?: throw IllegalStateException(SettingsText.openExportTargetFailed)
                // 带上目录条目数：只导出音频不进包时，用户看不到「目录漏了」的信号
                val meta = if (summary.bookMetaCount > 0) SettingsText.exportedWithBookMeta(summary.bookMetaCount) else ""
                Toast.makeText(context, SettingsText.exportedWithMeta(meta), Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                LogManager.e("BackupRestore", "导出备份失败", e)
                Toast.makeText(context, SettingsText.exportFailed(e.message), Toast.LENGTH_LONG).show()
            } finally {
                exporting = false
            }
        }
    }

    // 导入：SAF 选择文件并解析，成功后弹确认对话框
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                // 只读文件头嗅探格式；ZIP 不整包读入内存（几百 MB 会 OOM）
                val head = context.contentResolver.openInputStream(uri)?.use { stream ->
                    val buf = ByteArray(2)
                    var read = 0
                    while (read < 2) {
                        val n = stream.read(buf, read, 2 - read)
                        if (n < 0) break
                        read += n
                    }
                    buf.copyOf(read)
                } ?: ByteArray(0)
                if (isZipPayload(head)) {
                    // 两阶段第一阶段：预览（校验清单/计数/解析 JSON，不落盘）
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        pendingPrefetchRestore = prefetchBackup.restore(stream, commit = false)
                    } ?: throw IllegalStateException(SettingsText.readSelectedFileFailed)
                    pendingPrefetchUri = uri
                } else {
                    val text = context.contentResolver.openInputStream(uri)?.use {
                        it.readBytes().toString(Charsets.UTF_8)
                    } ?: throw IllegalStateException(SettingsText.readSelectedFileFailed)
                    pendingRestore = backupManager.parse(text)
                }
            } catch (e: BackupFormatException) {
                Toast.makeText(context, e.message, Toast.LENGTH_LONG).show()
            } catch (e: PrefetchBackupFormatException) {
                Toast.makeText(context, e.message, Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                LogManager.e("BackupRestore", "读取备份文件失败", e)
                Toast.makeText(context, SettingsText.readFailed(e.message), Toast.LENGTH_LONG).show()
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(SettingsText.backupTitle) },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(imageVector = Icons.Default.ArrowBack, contentDescription = CommonText.back)
                    }
                },
            )
        }
    ) { paddingValues ->
        // 内容单屏放得下：去掉垂直滚动，改由紧凑排版保证不溢出。
        // 若未来加回滚动，把 verticalScroll 加回来即可，其余不用动。
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 16.dp)
        ) {
            // 顶栏与分段 Tab 之间的呼吸间距：与设置页等二级页首块 16dp 保持一致，
            // 原来的 2dp 会让 Tab 轨道几乎贴住顶栏底边
            Spacer(modifier = Modifier.height(16.dp))

            // ---- 导出 / 导入分流：一次只面对一个流程 ----
            ChannelTabs(
                selected = selectedChannel,
                onSelect = { selectedChannel = it }
            )
            Spacer(modifier = Modifier.height(12.dp))

            when (selectedChannel) {
                Channel.OUT -> {
                    // ---- 导出备份：数据流出 ----
                    ChannelHeader(
                        direction = Direction.OUT,
                        title = SettingsText.exportTitle,
                        subtitle = SettingsText.exportSubtitle
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    // AppCard 不自带内边距（沿用调用方传 padding 的约定），这里统一给 16dp
                    AppCard(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                            BackupCheckRow(
                                icon = Icons.Default.Tune,
                                title = SettingsText.itemSettingsTitle,
                                description = SettingsText.itemSettingsDescription,
                                sizeLabel = formatApproxSize(estimate.settingsBytes),
                                checked = includeSettings,
                                onCheckedChange = { includeSettings = it }
                            )
                            BackupCheckRow(
                                icon = Icons.Default.GraphicEq,
                                title = SettingsText.itemVoicesTitle,
                                description = SettingsText.itemVoicesDescription,
                                sizeLabel = voiceSizeLabel(estimate),
                                checked = includeVoices,
                                onCheckedChange = { includeVoices = it }
                            )
                            // 开关留作紧急回退口（PREFETCH_NEW_FEATURES_ENABLED，已钉死 true）；
                            // 关掉时导出只含设置/音色 JSON，勾选态保持默认 false 不会被置位
                            if (PREFETCH_NEW_FEATURES_ENABLED) {
                                BackupCheckRow(
                                    icon = Icons.Default.MenuBook,
                                    title = SettingsText.itemPrefetchTitle,
                                    description = SettingsText.itemPrefetchDescription,
                                    sizeLabel = prefetchSizeLabel(prefetchBytes),
                                    checked = includePrefetch,
                                    onCheckedChange = { includePrefetch = it }
                                )
                            }

                            // 合计体积：勾选变化时立即重算，给用户「预估会变」的反馈
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = SettingsText.estimatedSizeLabel,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = formatApproxSize(
                                        estimate.total(includeSettings, includeVoices) + prefetchCheckedBytes
                                    ),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            PrimaryButton(
                                text = SettingsText.exportButton,
                                onClick = {
                                    if (!includeSettings && !includeVoices && !includePrefetch) {
                                        Toast.makeText(context, SettingsText.toastSelectAtLeastOne, Toast.LENGTH_SHORT).show()
                                        return@PrimaryButton
                                    }
                                    if (includePrefetch && prefetchRunning(prefetchBookManager())) {
                                        Toast.makeText(context, SettingsText.toastExportBlockedByTask, Toast.LENGTH_SHORT).show()
                                        return@PrimaryButton
                                    }
                                    if (includePrefetch) {
                                        exportZipLauncher.launch(backupFileName(zip = true))
                                    } else {
                                        exportLauncher.launch(backupFileName())
                                    }
                                },
                                enabled = !exporting && !importing && (!estimate.isEmpty || prefetchBytes > 0L),
                                loading = exporting,
                            )

                            // API Key 明文警示：导出前最后一道确认，紧贴动作按钮
                            Spacer(modifier = Modifier.height(8.dp))
                            KeyWarningLine()
                        }
                    }
                }

                Channel.IN -> {
                    // ---- 导入恢复：数据流入 ----
                    ChannelHeader(
                        direction = Direction.IN,
                        title = SettingsText.importTitle,
                        // 开关留作紧急回退口；关掉时文案不透露该能力（此时导入含预制书条目
                        // 的包，条目会被静默丢弃，设置/音色部分照常恢复）
                        subtitle = if (PREFETCH_NEW_FEATURES_ENABLED) {
                            SettingsText.importSubtitleFull
                        } else {
                            SettingsText.importSubtitleBasic
                        }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    ImportDropCard(onClick = { importLauncher.launch("*/*") })

                    // 覆盖警示：导入是不可逆操作，放在动作附近而不是藏在说明里
                    Spacer(modifier = Modifier.height(12.dp))
                    OverwriteWarningCard()
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            SectionLabel(SettingsText.sectionNotesTitle)
            Spacer(modifier = Modifier.height(6.dp))
            AppCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    // 开关留作紧急回退口：关掉时说明不透露预制书备份这一能力
                    BackupNoteLine(
                        if (PREFETCH_NEW_FEATURES_ENABLED) {
                            SettingsText.exportNoteFull
                        } else {
                            SettingsText.exportNoteBasic
                        }
                    )
                    BackupNoteLine(SettingsText.noteBuiltinVoices)
                    BackupNoteLine(SettingsText.noteVoiceSelection)
                }
            }
        }
    }

    // ---- 导入确认对话框（JSON：设置 + 音色）----
    pendingRestore?.let { data ->
        AlertDialog(
            onDismissRequest = { if (!importing) pendingRestore = null },
            title = { Text(SettingsText.restoreDialogTitle) },
            text = {
                Column {
                    RestoreSummaryView(sections = restoreSummarySections(data))
                    if (data.settings != null) {
                        Text(
                            text = SettingsText.overwriteWarningDialog,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        importing = true
                        scope.launch {
                            try {
                                val result = backupManager.apply(data)
                                Toast.makeText(
                                    context,
                                    restoreResultMessage(result),
                                    Toast.LENGTH_LONG
                                ).show()
                                pendingRestore = null
                            } catch (e: Exception) {
                                LogManager.e("BackupRestore", "恢复备份失败", e)
                                Toast.makeText(context, SettingsText.restoreFailed(e.message), Toast.LENGTH_LONG).show()
                            } finally {
                                importing = false
                            }
                        }
                    },
                    enabled = !importing,
                ) {
                    if (importing) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Text(SettingsText.restoreConfirm)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRestore = null }, enabled = !importing) { Text(CommonText.cancel) }
            }
        )
    }

    // ---- 导入确认对话框（ZIP：设置 + 音色 + 预制书章节音频，按章合并恢复）----
    pendingPrefetchRestore?.let { preview ->
        AlertDialog(
            onDismissRequest = { if (!importing) { pendingPrefetchRestore = null; pendingPrefetchUri = null } },
            title = { Text(SettingsText.restoreDialogTitle) },
            text = {
                Column {
                    RestoreSummaryView(sections = prefetchRestoreSummarySections(preview))
                    if (preview.chaptersImported > 0) {
                        PrefetchTextMismatchWarning(modifier = Modifier.padding(top = 10.dp))
                    }
                    if (preview.backupData?.settings != null) {
                        Text(
                            text = SettingsText.overwriteWarningDialog,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val zipUri = pendingPrefetchUri
                        if (zipUri == null) {
                            pendingPrefetchRestore = null
                            return@TextButton
                        }
                        if (prefetchRunning(prefetchBookManager())) {
                            Toast.makeText(context, SettingsText.toastRestoreBlockedByTask, Toast.LENGTH_SHORT).show()
                            return@TextButton
                        }
                        importing = true
                        scope.launch {
                            try {
                                // 先落盘预制书（commit=true 流式直写），再恢复 JSON 部分，
                                // 最后重建预制书内存态；上面已确认没有预制任务在运行
                                context.contentResolver.openInputStream(zipUri)?.use { stream ->
                                    prefetchBackup.restore(stream, commit = true)
                                } ?: throw IllegalStateException(SettingsText.rereadBackupFailed)
                                preview.backupData?.let { backupManager.apply(it) }
                                prefetchBookManager.invoke().reloadAfterRestore()
                                Toast.makeText(
                                    context,
                                    prefetchRestoreResultMessage(preview),
                                    Toast.LENGTH_LONG
                                ).show()
                                pendingPrefetchRestore = null
                                pendingPrefetchUri = null
                                // 恢复改变了盘上预制内容，用户可能停留在本页，体积行要跟着刷新
                                prefetchBytes =
                                    if (PREFETCH_NEW_FEATURES_ENABLED) prefetchBackup.estimatePrefetchBytes() else 0L
                            } catch (e: Exception) {
                                LogManager.e("BackupRestore", "恢复备份失败", e)
                                Toast.makeText(context, SettingsText.restoreFailed(e.message), Toast.LENGTH_LONG).show()
                            } finally {
                                importing = false
                            }
                        }
                    },
                    enabled = !importing,
                ) {
                    if (importing) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Text(SettingsText.restoreConfirm)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingPrefetchRestore = null; pendingPrefetchUri = null }, enabled = !importing) { Text(CommonText.cancel) }
            }
        )
    }
}

/** 数据流向：导出 = 流出本机，导入 = 流入本机 */
private enum class Direction(val icon: ImageVector, val verb: String) {
    OUT(Icons.Default.ArrowUpward, SettingsText.cdExportToFile),
    IN(Icons.Default.ArrowDownward, SettingsText.cdFileToDevice),
}

/** 备份的两个流程（不是两个并列区块，所以用 Tab 而不是上下堆叠） */
private enum class Channel(val label: String) {
    OUT(SettingsText.tabExport),
    IN(SettingsText.tabImport),
}

/**
 * 导出 / 导入分流 Tab。
 *
 * 视觉语言复用公告面板的 [AnnouncementBottomSheet] 分段控件：44dp 高、
 * surfaceVariant 60% 底、primary 滑块、spring 动画——同 App 内同一形态只出现一种。
 * 不复用那个私有 Composable（在 announcement 包），这里按相同参数重绘。
 */
@Composable
private fun ChannelTabs(
    selected: Channel,
    onSelect: (Channel) -> Unit,
) {
    BoxWithConstraints(
        modifier = Modifier.fillMaxWidth()
    ) {
        val tabWidth = maxWidth / Channel.entries.size

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
        ) {
            val index = Channel.entries.indexOf(selected)
            val indicatorOffset by animateDpAsState(
                targetValue = tabWidth * index,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessLow
                ),
                label = "indicator"
            )

            Box(
                modifier = Modifier
                    .offset(x = indicatorOffset)
                    .width(tabWidth)
                    .fillMaxHeight()
                    .padding(3.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primary)
            )

            Row(modifier = Modifier.fillMaxSize()) {
                Channel.entries.forEach { channel ->
                    val isSelected = channel == selected
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clickable(
                                indication = null,
                                interactionSource = remember { MutableInteractionSource() }
                            ) { onSelect(channel) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = channel.label,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = if (isSelected)
                                MaterialTheme.colorScheme.onPrimary
                            else
                                MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

/**
 * 导入覆盖警示卡。
 *
 * 导入是不可逆操作，警示必须紧贴动作（虚线落点卡下方），
 * 而不是只在确认对话框里出现一次——用户点「选择备份文件」之前就该知道后果。
 */
@Composable
private fun OverwriteWarningCard() {
    AppCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.WarningAmber,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error.copy(alpha = 0.8f),
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = SettingsText.overwriteWarningCard,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * 预制书恢复的正文口径提示（只在真要落入章节音频时出现）。
 *
 * 备份只带走音频，正文缓存不进包；恢复回来的 mp3 是按**备份时的正文**对齐的。
 * 书源此后改过章节 → 查表匹配不上 → 朗读自动回退实时合成：不会放错内容，
 * 但那批预制等于白做。这话必须在点「恢复」之前说，事后发现只会觉得恢复了假数据。
 */
@Composable
internal fun PrefetchTextMismatchWarning(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = Icons.Default.WarningAmber,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error.copy(alpha = 0.85f),
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = SettingsText.prefetchMismatchWarning,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * 恢复确认弹窗的分节正文：左侧小标题 + 右侧紧凑内容，说明行退成次级文字。
 *
 * 只用字号/字重/颜色做层级（11sp 标题、13sp 内容），不加图标与卡片：
 * 弹窗本身已经够高，再上视觉元素就把警告和「不可撤销」挤下去了。
 */
@Composable
internal fun RestoreSummaryView(
    sections: List<RestoreSummarySection>,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (sections.isEmpty()) {
            Text(
                text = SettingsText.noRestoreNeeded,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        sections.forEach { section ->
            Row(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = section.title,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .width(52.dp)
                        .padding(top = 2.dp)
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = section.content,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    section.notes.forEach { note ->
                        Text(
                            text = note,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

/**
 * 通道标题：图标徽章 + 标题 + 一句说明。
 *
 * 导入/导出是两个方向相反的通道，用上下箭头区分——这是本页唯一的结构性记号，
 * 比两张并列的白卡更能说明「这两件事在数据流上是对称的」。
 *
 * 单屏排版：标题与说明同一行排出，徽章压到 22dp，整块约 34dp 高。
 */
@Composable
private fun ChannelHeader(
    direction: Direction,
    title: String,
    subtitle: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            modifier = Modifier.size(22.dp),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = direction.icon,
                    contentDescription = direction.verb,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(13.dp)
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = title,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = subtitle,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
    }
}

/**
 * 勾选行：两行结构。
 *
 * 第一行 = 标题 + 体积标签 + 开关；第二行 = 说明。
 *
 * 体积标签**不能**和说明文字挤在同一行：说明文字一长就换行，第二行会撞到
 * 体积标签的位置（11sp 下 16 个汉字约 176dp，而描述列只剩 166dp）。
 * 拆成两行后说明独占整行，怎么换行都不会碰到任何东西。
 */
@Composable
private fun BackupCheckRow(
    icon: ImageVector,
    title: String,
    description: String,
    sizeLabel: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onCheckedChange(!checked) }
            .padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(19.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    fontSize = 14.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = sizeLabel,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    maxLines = 1,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = description,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        // 不加 size：Material3 的 Switch 按固有 52x32dp 绘制，强行给 36dp 会压扁轨道与滑块
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = MaterialTheme.colorScheme.primary,
            ),
        )
    }
}

/**
 * 导入落点：虚线卡片 + 中间按钮。
 *
 * 导入侧没有可勾选项（备份内容由文件决定），所以不沿用导出侧的实心卡片——
 * 虚线表示「这里是投递口」，点击后由系统文件选择器接管。
 *
 * 单屏排版：图标与文字同行（图标在左），整块压到约 52dp 高。
 */
@Composable
private fun ImportDropCard(onClick: () -> Unit) {
    val borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(14.dp)
            )
            .border(
                width = 1.5.dp,
                color = borderColor,
                shape = RoundedCornerShape(14.dp)
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 16.dp, vertical = 20.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = Icons.Default.FolderOpen,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = SettingsText.pickFileTitle,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = SettingsText.pickFileHint,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** API Key 明文警示：图标 + 一行说明，紧贴导出按钮 */
@Composable
private fun KeyWarningLine() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                color = MaterialTheme.colorScheme.error.copy(alpha = 0.07f),
                shape = RoundedCornerShape(8.dp)
            )
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Default.VpnKey,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error.copy(alpha = 0.8f),
            modifier = Modifier.size(14.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
                text = SettingsText.keyWarning,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** 说明行：小圆点 + 一行说明文字 */
@Composable
private fun BackupNoteLine(text: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(4.dp)
                .background(
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                    shape = CircleShape
                )
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = text,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** 音色库体积标签：无克隆音色时说「无」，否则给出合计与数量 */
private fun voiceSizeLabel(estimate: BackupSizeEstimate): String =
    if (estimate.voiceCount == 0) SettingsText.nothingBackup else formatApproxSize(estimate.voicesBytes)

/**
 * 近似体积文案：KB 起按一位小数，统一加「约」。
 *
 * 用「约」而不是精确值——体积来自估算（不含 JSON 骨架的精确序列化），
 * 精确反而会在用户拿文件管理器核对时变成谎言。
 */
internal fun formatApproxSize(bytes: Long): String {
    if (bytes <= 0) return "—"
    val kb = bytes / 1024.0
    return when {
        kb < 1.0 -> SettingsText.approxSizeUnder1K
        kb < 1024.0 -> SettingsText.approxSizeKb(kb)
        else -> SettingsText.approxSizeMb(kb / 1024.0)
    }
}

/** 导出文件名：MiMoTTS备份_yyyyMMdd_HHmmss.json */
internal fun backupFileName(now: Date = Date()): String {
    val fmt = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
    return "${SettingsText.backupFileNamePrefix}${fmt.format(now)}.json"
}

/**
 * 恢复确认弹窗的一节：小标题 + 一行主内容 + 按需出现的说明行。
 *
 * 弹窗原本把章节、目录、封面、任务、时间、版本、设置、音色平铺成一列，层级全一样；
 * 改成分节后每组一眼能扫完，说明（跳过、音色缺失）退成组内次级文字。
 */
internal data class RestoreSummarySection(
    val title: String,
    val content: String,
    val notes: List<String> = emptyList(),
)

/** 文件节：备份时间 + 来源版本（JSON 包与 ZIP 包共用） */
private fun backupFileSection(data: BackupData): RestoreSummarySection {
    val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
    val exportedAt = if (data.exportedAt > 0) fmt.format(Date(data.exportedAt)) else SettingsText.unknownTime
    val content = if (data.appVersion.isNotBlank()) "$exportedAt（v${data.appVersion}）" else exportedAt
    return RestoreSummarySection(SettingsText.sectionFileTitle, content)
}

/** 应用内容节：设置与音色库；两样都没有时不出这一节 */
private fun backupContentSection(data: BackupData): RestoreSummarySection? {
    val items = buildList {
        if (data.settings != null) add(SettingsText.itemSettingsTitle)
        data.voices?.let { add(SettingsText.clonedVoiceCount(it.size)) }
    }
    return if (items.isEmpty()) null else RestoreSummarySection(SettingsText.sectionContentTitle, items.joinToString("、"))
}

/** 导入确认对话框的分节摘要（JSON 备份：应用内容 + 文件） */
internal fun restoreSummarySections(data: BackupData): List<RestoreSummarySection> =
    listOfNotNull(backupContentSection(data), backupFileSection(data))

/** 恢复结果 Toast 文案 */
internal fun restoreResultMessage(result: ImportResult): String {
    if (result.voicesFailed > 0) {
        return SettingsText.restoreVoicesFailed(result.voicesFailed)
    }
    val parts = mutableListOf<String>()
    if (result.settingsApplied > 0) parts.add(SettingsText.appliedSettingsCount(result.settingsApplied))
    if (result.voicesImported > 0) parts.add(SettingsText.importedVoicesCount(result.voicesImported))
    val skipped = if (result.settingsSkipped > 0) SettingsText.skippedSettingsNote(result.settingsSkipped) else ""
    return if (parts.isEmpty()) SettingsText.noConfigChange + skipped else "${SettingsText.restoredPrefix} ${parts.joinToString("、")}$skipped"
}

/** 预制书体积标签：无可备份时说「无」；正文缓存不进备份包，注明口径避免与存储页（含正文缓存）对不上 */
internal fun prefetchSizeLabel(prefetchBytes: Long): String =
    if (prefetchBytes <= 0L) SettingsText.nothingBackup else formatApproxSize(prefetchBytes) + SettingsText.sizeExcludesContentCache

/** 导出文件名：MiMoTTS备份_yyyyMMdd_HHmmss.json / .zip（勾选预制书时走 ZIP） */
internal fun backupFileName(now: Date = Date(), zip: Boolean = false): String {
    val fmt = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
    val ext = if (zip) "zip" else "json"
    return "${SettingsText.backupFileNamePrefix}${fmt.format(now)}.$ext"
}

/** ZIP 恢复确认对话框的分节摘要（解析阶段已按磁盘状态算好跳过章数） */
internal fun prefetchRestoreSummarySections(result: RestoreResult): List<RestoreSummarySection> {
    val sections = mutableListOf<RestoreSummarySection>()

    val chapterTotal = result.chaptersImported + result.chaptersSkipped
    val bookItems = buildList {
        if (chapterTotal > 0) add(SettingsText.chapterAudioCount(chapterTotal))
        if (result.bookMetaImported > 0) add(SettingsText.bookMetaCount(result.bookMetaImported))
        if (result.coversImported > 0) add(SettingsText.coverCount(result.coversImported))
        if (result.tasksImported > 0) add(SettingsText.prefetchTaskCount(result.tasksImported))
    }
    val notes = buildList {
        if (result.chaptersSkipped > 0) add(SettingsText.chaptersSkippedNote(result.chaptersSkipped))
        if (result.tasksSkipped > 0) add(SettingsText.tasksKeptNote(result.tasksSkipped))
        if (result.tasksVoiceMissing > 0) {
            add(SettingsText.taskVoiceMissingNote(result.tasksVoiceMissing))
        }
        // 正文缓存是恢复后要重建的东西，跟「跳过几章」同属预制书的后果，说在一起
        prefetchRestoreFootnote(result)?.let { add(it) }
    }
    // 只剩「跳过」「音色缺失」这类说明时也要出这一节，否则用户以为包里没东西
    if (bookItems.isNotEmpty() || notes.isNotEmpty()) {
        val content = if (bookItems.isEmpty()) SettingsText.noNewItems else bookItems.joinToString("、")
        sections += RestoreSummarySection(SettingsText.itemPrefetchTitle, content, notes)
    }

    result.backupData?.let { data ->
        backupContentSection(data)?.let { sections += it }
        sections += backupFileSection(data)
    }
    return sections
}

/** 正文缓存脚注：一条都没落盘时不提，免得让人以为动了数据 */
internal fun prefetchRestoreFootnote(result: RestoreResult): String? =
    if (result.chaptersImported > 0 || result.tasksImported > 0) {
        SettingsText.contentCacheFootnote
    } else {
        null
    }

/** ZIP 恢复结果 Toast 文案 */
internal fun prefetchRestoreResultMessage(result: RestoreResult): String {
    val parts = mutableListOf<String>()
    if (result.chaptersImported > 0) parts.add(SettingsText.importedChapterAudio(result.chaptersImported))
    if (result.tasksImported > 0) parts.add(SettingsText.prefetchTaskCount(result.tasksImported))
    if (result.coversImported > 0) parts.add(SettingsText.coverCount(result.coversImported))
    if (result.bookMetaImported > 0) parts.add(SettingsText.bookMetaCount(result.bookMetaImported))
    result.backupData?.let { data ->
        restoreResultMessage(
            com.mimotts.core.ImportResult(
                settingsApplied = data.settings?.let { 1 } ?: 0,
                voicesImported = data.voices?.size ?: 0,
            )
        ).takeIf { it.startsWith(SettingsText.restoredPrefix) }?.let {
            parts.add(it.removePrefix("${SettingsText.restoredPrefix} "))
        }
    }
    val skipped = if (result.chaptersSkipped > 0) SettingsText.chaptersSkippedSuffix(result.chaptersSkipped) else ""
    val tasksKept = if (result.tasksSkipped > 0) SettingsText.tasksKeptSuffix(result.tasksSkipped) else ""
    val voiceMissing = if (result.tasksVoiceMissing > 0) SettingsText.voiceMissingSuffix(result.tasksVoiceMissing) else ""
    return when {
        parts.isEmpty() -> SettingsText.noRestoreNeeded + skipped + tasksKept
        else -> "${SettingsText.restoredPrefix} ${parts.joinToString("、")}$skipped$tasksKept$voiceMissing"
    }
}

/** 预制任务运行中时禁止导出/恢复：并发写盘会打包半截音频或互相覆盖任务状态 */
private fun prefetchRunning(manager: PrefetchBookManager): Boolean =
    manager.task.value?.status == PrefetchTaskStatus.PROCESSING

/** 文件头嗅探：ZIP 以 "PK" 开头（应用导出的 JSON 以 "{" 开头，不会混淆） */
internal fun isZipPayload(bytes: ByteArray): Boolean =
    bytes.size >= 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()

/** 导出 MIME：勾选预制书走 ZIP，其余维持 JSON */
private const val ZIP_MIME = "application/zip"
