package com.mimotts.ui.settings

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimotts.MiMoTTSApplication
import com.mimotts.core.prefetch.PrefetchBookManager
import com.mimotts.core.prefetch.PrefetchTaskStatus
import com.mimotts.core.prefetch.PrefetchTextProcessor
import com.mimotts.text.CommonText
import com.mimotts.text.SettingsText
import com.mimotts.ui.designsystem.rememberStaggeredAppear
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 存储占用管理页（设置 → 存储占用）。
 *
 * 版面只讲一件事：谁占了多少。签名元素是书脊书架——每本书一根书脊，厚度按占用
 * 线性映射（10–64dp），书名竖排，站在一根搁板上，从左到右按占用降序；其余全部
 * 安静，不用卡片、不用分段条、不用序号。自上而下是
 * 1. 抬头：总量大数字 + 单位 + 「N 本书 · M 章音频」，右上角给手机剩余空间做参照，
 *    下面一行构成拆分（音频 / 封面 / 正文缓存，零值不印）；
 * 2. 书架：点书脊切换下方明细，选中那根上 primary；
 * 3. 明细：书名 + 元信息 + 大小 + 删除入口（只有一本书时大小与占比不重复印）；
 * 4. 底部清理入口：中性色整行，红色只留在左侧小图标与确认弹窗里。
 * 占用数据随删除与预制进度（dataVersion）自动重算。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StorageManagementScreen(onBackClick: () -> Unit) {
    val context = LocalContext.current
    val app = remember { context.applicationContext as MiMoTTSApplication }
    val manager = remember { app.prefetchBookManager }
    val scope = rememberCoroutineScope()

    // 页面级返回已收编到 MainActivity 中央预测式返回处理器（跟手转场）

    val dataVersion by manager.dataVersion.collectAsState()
    val bookshelf by manager.bookshelf.collectAsState()
    val completedCounts by manager.completedCounts.collectAsState()
    // 本地预制库：离线（书架快照为空）时也要有书名，否则书架只剩一串哈希
    val localLibrary by manager.localLibrary.collectAsState()
    val task by manager.task.collectAsState()

    // 占用报告与剩余空间：删除/预制进度变化（dataVersion）后重算；扫盘在 IO 线程
    var report by remember { mutableStateOf<PrefetchBookManager.StorageReport?>(null) }
    var freeBytes by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(dataVersion) {
        report = manager.storageReport()
        freeBytes = manager.availableStorageBytes()
    }

    // 书名解析：书架快照 ∪ 本地预制库（后者是离线时的唯一来源）
    val bookNames = remember(bookshelf, localLibrary) {
        val names = bookshelf.associate { PrefetchTextProcessor.safeDirName(it.bookUrl) to it.name }.toMutableMap()
        localLibrary.values.forEach { local ->
            if (!names.containsKey(local.bookId)) names[local.bookId] = local.bookName
        }
        names
    }

    // 选中的书脊：默认第一根（占用最大的那本），删除后自动落到新的第一本
    var selectedBookId by remember { mutableStateOf<String?>(null) }
    var deleteTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showClearAllDialog by remember { mutableStateOf(false) }
    var showClearContentsDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(SettingsText.storageTitle) },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(imageVector = Icons.Default.ArrowBack, contentDescription = CommonText.back)
                    }
                },
            )
        }
    ) { paddingValues ->
        val current = report
        val perBook = current?.perBook.orEmpty()
        // 按占用降序：书脊从左到右由厚到薄，明细默认落在最大的那本
        val sortedBooks = perBook.entries.sortedByDescending { it.value }
        val totalBytes = current?.totalBytes ?: 0L
        val audioBytesTotal = current?.audioBytes?.values?.sum() ?: 0L
        val coverBytesTotal = current?.coverBytes?.values?.sum() ?: 0L
        val contentBytesTotal = current?.contentBytes?.values?.sum() ?: 0L
        val audioChapters = sortedBooks.sumOf { completedCounts[it.key] ?: 0 }
        val selectedId = sortedBooks.firstOrNull { it.key == selectedBookId }?.key
            ?: sortedBooks.firstOrNull()?.key
        val single = sortedBooks.size == 1

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp)
        ) {
            // 首帧 report 还是 null（扫盘在 IO 线程），此时什么都不画，避免闪一下空态
            if (current == null) {
                item {}
            } else if (sortedBooks.isEmpty()) {
                // 空态不印抬头：0 KB 的总量、0 本书都是噪声，只留一句去哪开始
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 170.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = SettingsText.storageEmptyTitle,
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = SettingsText.storageEmptyHint,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                            )
                        }
                    }
                }
            } else {
                item {
                    StorageHeader(
                        totalBytes = totalBytes,
                        freeBytes = freeBytes,
                        bookCount = sortedBooks.size,
                        audioChapters = audioChapters,
                        audioBytes = audioBytesTotal,
                        coverBytes = coverBytesTotal,
                        contentBytes = contentBytesTotal
                    )
                }

                item {
                    ShelfSectionLabel(count = sortedBooks.size)
                }

                item {
                    BookShelf(
                        books = sortedBooks,
                        totalBytes = totalBytes,
                        selectedId = selectedId,
                        single = single,
                        onSelect = { selectedBookId = it }
                    )
                }

                val selected = sortedBooks.firstOrNull { it.key == selectedId }
                if (selected != null) {
                    item {
                        val bookId = selected.key
                        val name = bookNames[bookId] ?: SettingsText.unknownBook(bookId.take(8))
                        val processing = task?.let {
                            it.book.bookId == bookId && it.status == PrefetchTaskStatus.PROCESSING
                        } ?: false
                        BookDetailRow(
                            name = name,
                            bytes = selected.value,
                            totalBytes = totalBytes,
                            audioChapters = completedCounts[bookId] ?: 0,
                            contentChapters = current.contentCounts[bookId] ?: 0,
                            coverBytes = current.coverBytes[bookId] ?: 0L,
                            processing = processing,
                            single = single,
                            onDelete = { deleteTarget = bookId to name }
                        )
                    }
                }

                item { Spacer(modifier = Modifier.height(26.dp)) }

                item {
                    CleanupRow(
                        icon = { tint ->
                            Icon(
                                imageVector = Icons.Default.DeleteSweep,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = tint
                            )
                        },
                        iconTint = MaterialTheme.colorScheme.error,
                        title = SettingsText.clearAllTitle,
                        subtitle = SettingsText.clearAllSubtitle,
                        onClick = { showClearAllDialog = true }
                    )
                }

                // 正文缓存可单独清理：它只是离线预制的加速层，删掉不影响已合成音频
                if (contentBytesTotal > 0L) {
                    item {
                        Spacer(modifier = Modifier.height(8.dp))
                        CleanupRow(
                            icon = { tint ->
                                Icon(
                                    imageVector = Icons.Default.DeleteOutline,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = tint
                                )
                            },
                            iconTint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                            title = SettingsText.clearContentsTitle,
                            subtitle = SettingsText.clearContentsSubtitle(formatStorageSizeFine(contentBytesTotal)),
                            onClick = { showClearContentsDialog = true }
                        )
                    }
                }
            }
        }
    }

    deleteTarget?.let { (bookId, name) ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(SettingsText.deleteBookDialogTitle) },
            text = { Text(SettingsText.deleteBookDialogMessage(name)) },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget = null
                    scope.launch {
                        val ok = manager.deleteBookAudio(bookId)
                        if (!ok) {
                            Toast.makeText(context, SettingsText.toastDeleteBookBusy, Toast.LENGTH_SHORT).show()
                        } else if (manager.task.value?.book?.bookId == bookId) {
                            // 数据已删，任务记录（收据/可继续入口）一并清掉
                            manager.deleteTask()
                        }
                    }
                }) { Text(CommonText.delete, color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text(CommonText.cancel) }
            }
        )
    }

    if (showClearAllDialog) {
        AlertDialog(
            onDismissRequest = { showClearAllDialog = false },
            title = { Text(SettingsText.clearAllTitle) },
            text = { Text(SettingsText.clearAllDialogMessage) },
            confirmButton = {
                TextButton(onClick = {
                    showClearAllDialog = false
                    scope.launch {
                        val ok = manager.deleteAllAudio()
                        if (!ok) Toast.makeText(context, SettingsText.toastClearAllBusy, Toast.LENGTH_SHORT).show()
                    }
                }) { Text(CommonText.clear, color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showClearAllDialog = false }) { Text(CommonText.cancel) }
            }
        )
    }

    if (showClearContentsDialog) {
        AlertDialog(
            onDismissRequest = { showClearContentsDialog = false },
            title = { Text(SettingsText.clearContentsTitle) },
            text = { Text(SettingsText.clearContentsDialogMessage) },
            confirmButton = {
                TextButton(onClick = {
                    showClearContentsDialog = false
                    scope.launch {
                        manager.clearContentCache()
                        Toast.makeText(context, SettingsText.toastContentsCleared, Toast.LENGTH_SHORT).show()
                    }
                }) { Text(CommonText.clear, color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showClearContentsDialog = false }) { Text(CommonText.cancel) }
            }
        )
    }
}

/**
 * 抬头：小标签 + 右上「手机剩余」+ 大数字（数值与单位分级）+ 一行统计 + 构成拆分。
 *
 * 大数字用 40sp Bold 压住整页，是这个版面的视觉锚点；单位单独用 13sp 排，
 * 避免「11 MB」整串放大后单位喧宾夺主。构成拆分回答「这些字节都是什么」，
 * 零值分项直接不印。
 */
@Composable
private fun StorageHeader(
    totalBytes: Long,
    freeBytes: Long?,
    bookCount: Int,
    audioChapters: Int,
    audioBytes: Long,
    coverBytes: Long,
    contentBytes: Long
) {
    val cs = MaterialTheme.colorScheme
    val (value, unit) = splitSizeLabel(totalBytes)

    Column(modifier = Modifier.padding(top = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = SettingsText.ledgerTitle,
                fontSize = 12.5.sp,
                lineHeight = 16.sp,
                color = cs.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            if (freeBytes != null) {
                Text(
                    text = SettingsText.freeSpaceLabel(formatStorageSize(freeBytes)),
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = cs.onSurfaceVariant.copy(alpha = 0.85f),
                    maxLines = 1
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = value,
                fontSize = 40.sp,
                lineHeight = 44.sp,
                fontWeight = FontWeight.Bold,
                color = cs.onBackground,
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontFeatureSettings = "tnum"
                )
            )
            if (unit.isNotEmpty()) {
                Text(
                    text = unit,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = cs.onBackground,
                    modifier = Modifier.padding(start = 5.dp, bottom = 6.dp)
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = SettingsText.ledgerBooks(bookCount) + SettingsText.ledgerAudioChapters(audioChapters),
                fontSize = 11.sp,
                lineHeight = 14.sp,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .padding(bottom = 8.dp)
            )
        }

        val parts = buildList {
            if (audioBytes > 0L) add(SettingsText.composeAudio to formatStorageSizeFine(audioBytes))
            if (coverBytes > 0L) add(SettingsText.composeCover to formatStorageSizeFine(coverBytes))
            if (contentBytes > 0L) add(SettingsText.composeContent to formatStorageSizeFine(contentBytes))
        }
        if (parts.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            // 三项全满 + 大数值时可能顶到屏幕外，给一个可横向滚的兜底，别让文字被硬裁掉
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                parts.forEachIndexed { index, (label, size) ->
                    if (index > 0) {
                        Text(text = "·", fontSize = 11.sp, color = cs.onSurfaceVariant)
                    }
                    Text(text = label, fontSize = 11.sp, color = cs.onSurfaceVariant)
                    Text(
                        text = size,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onBackground,
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum")
                    )
                }
            }
        }
    }
}

/** 分区标题行：左「各书占用」，右书目数；搁板线本身承担分隔职责，不再画细线 */
@Composable
private fun ShelfSectionLabel(count: Int) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 22.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = SettingsText.sectionBooksTitle,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = cs.onBackground,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = SettingsText.sectionBookCount(count),
            fontSize = 11.sp,
            color = cs.onSurfaceVariant
        )
    }
}

/** 书架：一排书脊（厚度按占用）+ 一根 2dp 搁板。书多时可横向滚动，不压缩厚度映射 */
@Composable
private fun BookShelf(
    books: List<Map.Entry<String, Long>>,
    totalBytes: Long,
    selectedId: String?,
    single: Boolean,
    onSelect: (String) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val maxBytes = books.maxOfOrNull { it.value } ?: 0L

    Column {
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(SPINE_GAP)
        ) {
            books.forEachIndexed { index, entry ->
                val appear = rememberStaggeredAppear(index)
                BookSpine(
                    name = entry.key,
                    bytes = entry.value,
                    totalBytes = totalBytes,
                    maxBytes = maxBytes,
                    selected = entry.key == selectedId,
                    showPercent = !single,
                    onClick = { onSelect(entry.key) },
                    modifier = Modifier.graphicsLayer {
                        alpha = appear.value
                        translationY = (1f - appear.value) * 10.dp.toPx()
                    }
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(BOARD_HEIGHT)
                .background(cs.outline)
        )
    }
}

/**
 * 单根书脊：厚度 = 占用在 [SPINE_MIN_WIDTH]–[SPINE_MAX_WIDTH] 之间的线性映射，
 * 书名逐字竖排，底部脚注占比。
 *
 * 书名先按 17dp 行距排，放不下才压行距（最小 13.5dp），再放不下才截断加省略号——
 * 中文书名 2–6 字居多，压缩行距比截断更常见也更可读。
 */
@Composable
private fun BookSpine(
    name: String,
    bytes: Long,
    totalBytes: Long,
    maxBytes: Long,
    selected: Boolean,
    showPercent: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val bookName = remember(name) { resolveBookName(name) }
    val ratio = if (maxBytes > 0L) bytes.toFloat() / maxBytes else 0f
    val width = SPINE_MIN_WIDTH + (SPINE_MAX_WIDTH - SPINE_MIN_WIDTH) * ratio

    val layout = remember(bookName) {
        val room = SPINE_NAME_ROOM
        var lineHeight = 17f
        if (bookName.length * lineHeight > room) {
            lineHeight = max(13.5f, room / bookName.length)
        }
        val maxChars = (room / lineHeight + 1e-6f).toInt()
        val shown = if (bookName.length > maxChars) bookName.take(maxChars - 1) + "…" else bookName
        shown to lineHeight
    }
    val percent = if (showPercent && width >= 20.dp) percentLabel(bytes, totalBytes) else null

    Column(
        modifier = modifier
            .width(width)
            .height(SPINE_HEIGHT)
            .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
            .background(if (selected) cs.primary else cs.surface)
            .clickable(onClickLabel = SettingsText.cdBookSpine(bookName), onClick = onClick)
            .padding(top = 8.dp, bottom = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier.weight(1f),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            layout.first.forEach { char ->
                Text(
                    text = char.toString(),
                    fontSize = 13.sp,
                    lineHeight = layout.second.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected) cs.onPrimary else lerp(cs.onBackground, cs.surface, 0.08f),
                    textAlign = TextAlign.Center,
                    maxLines = 1
                )
            }
        }
        if (percent != null) {
            Text(
                text = percent,
                fontSize = 9.5.sp,
                lineHeight = 12.sp,
                color = if (selected) lerp(cs.onPrimary, cs.primary, 0.22f) else cs.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1
            )
        }
    }
}

/**
 * 选中书脊的明细行：书名 + 元信息（章音频 / 正文缓存 / 封面 / 占比）+ 大小 + 删除。
 *
 * 只有一本书时，大小与占比都是废话（抬头已经写过总量），一律不印。
 */
@Composable
private fun BookDetailRow(
    name: String,
    bytes: Long,
    totalBytes: Long,
    audioChapters: Int,
    contentChapters: Int,
    coverBytes: Long,
    processing: Boolean,
    single: Boolean,
    onDelete: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val meta = buildString {
        append(SettingsText.bookMetaAudio(audioChapters))
        if (contentChapters > 0) append(" · ").append(SettingsText.bookMetaContent(contentChapters))
        if (coverBytes > 0L) append(" · ").append(SettingsText.bookMetaCover(formatStorageSizeFine(coverBytes)))
        if (processing) append(" · ").append(SettingsText.bookMetaProcessing)
        if (!single) append(" · ").append(SettingsText.bookMetaPercent(percentLabel(bytes, totalBytes)))
    }
    val (sizeValue, sizeUnit) = splitSizeLabel(bytes)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                fontSize = 15.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.SemiBold,
                color = cs.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = meta,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (!single) {
            Spacer(modifier = Modifier.width(10.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = sizeValue,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onBackground,
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum")
                )
                if (sizeUnit.isNotEmpty()) {
                    Text(
                        text = sizeUnit,
                        fontSize = 10.5.sp,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(start = 2.dp)
                    )
                }
            }
        }
        IconButton(
            onClick = onDelete,
            enabled = !processing,
            modifier = Modifier.size(36.dp)
        ) {
            Icon(
                imageVector = Icons.Default.DeleteOutline,
                contentDescription = SettingsText.cdDeleteBookAudio,
                modifier = Modifier.size(18.dp),
                tint = if (processing) {
                    cs.onSurfaceVariant.copy(alpha = 0.3f)
                } else {
                    cs.onSurfaceVariant.copy(alpha = 0.8f)
                }
            )
        }
    }
}

/**
 * 清理入口行：中性色整行 + 左侧图标 + 标题/副标题 + 右侧箭头。
 *
 * 标题不再是红色：红色留给确认弹窗和左侧那个小图标，避免操作入口比数据更抢眼。
 */
@Composable
private fun CleanupRow(
    icon: @Composable (Color) -> Unit,
    iconTint: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(lerp(cs.background, cs.surface, 0.72f))
            .clickable(onClick = onClick)
            .padding(start = 14.dp, end = 10.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        icon(iconTint)
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 13.sp,
                lineHeight = 17.sp,
                color = cs.onBackground
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                fontSize = 10.5.sp,
                lineHeight = 14.sp,
                color = cs.onSurfaceVariant.copy(alpha = 0.85f)
            )
        }
        Icon(
            imageVector = Icons.Default.ChevronRight,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = cs.onSurfaceVariant.copy(alpha = 0.65f)
        )
    }
}

/** 书脊上留给书名的可用高度（dp）：书脊高 108 - 上下留白 8/16 = 84 */
private const val SPINE_NAME_ROOM = 84f
private val SPINE_HEIGHT = 108.dp
private val SPINE_MIN_WIDTH = 10.dp
private val SPINE_MAX_WIDTH = 64.dp
private val SPINE_GAP = 4.dp
private val BOARD_HEIGHT = 2.dp

/** 书名过长时按码点截断，避免把代理对（emoji/生僻字）劈成两半 */
private fun resolveBookName(name: String): String {
    if (name.codePointCount(0, name.length) <= 12) return name
    val end = name.offsetByCodePoints(0, 12)
    return name.substring(0, end)
}

/** 占比文案：不足 1% 记「<1%」，避免小数位噪声 */
private fun percentLabel(bytes: Long, total: Long): String {
    if (bytes <= 0L || total <= 0L) return "0%"
    val percent = bytes * 100.0 / total
    return if (percent < 1.0) "<1%" else "${percent.roundToInt()}%"
}

/** 把「11 MB」拆成数值与单位两段，供抬头分级排版（数值大、单位小） */
private fun splitSizeLabel(bytes: Long): Pair<String, String> {
    val text = formatStorageSize(bytes)
    val index = text.lastIndexOf(' ')
    return if (index <= 0) text to "" else text.substring(0, index) to text.substring(index + 1)
}

/** 存储大小格式化：GB 两位小数，MB 取整，不足 1 MB 显示 KB（0 亦为 KB，保持单位一致） */
private fun formatStorageSize(bytes: Long): String = when {
    bytes <= 0 -> "0 KB"
    bytes >= 1L shl 30 -> String.format("%.2f GB", bytes.toDouble() / (1L shl 30))
    bytes >= 1L shl 20 -> "${bytes / (1L shl 20)} MB"
    else -> "${(bytes + 1023) / 1024} KB"
}

/**
 * 构成拆分与封面大小用的格式化：MB 保留一位小数，避免「0 MB」把 0.4 MB 的封面
 * 说成不存在。总量与单书大小仍走 [formatStorageSize]（取整更好读）。
 */
private fun formatStorageSizeFine(bytes: Long): String = when {
    bytes <= 0 -> "0 KB"
    bytes >= 1L shl 30 -> String.format("%.2f GB", bytes.toDouble() / (1L shl 30))
    bytes >= 1L shl 20 -> String.format("%.1f MB", bytes.toDouble() / (1L shl 20))
    else -> "${(bytes + 1023) / 1024} KB"
}
