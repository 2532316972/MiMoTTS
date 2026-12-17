package com.mimotts.ui.announcement

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Update
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import kotlinx.coroutines.CancellationException
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimotts.core.Announcement
import com.mimotts.core.AnnouncementClient
import com.mimotts.core.AnnouncementData
import com.mimotts.core.Changelog
import com.mimotts.core.LogManager
import com.mimotts.text.AnnouncementText
import com.mimotts.text.CommonText

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnnouncementBottomSheet(
    announcementClient: AnnouncementClient?,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { true }
    )
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf(AnnouncementText.tabAnnouncement, AnnouncementText.tabChangelog)
    var detailAnnouncement by remember { mutableStateOf<Announcement?>(null) }

    // 公告与更新日志来自同一接口（fetchAnnouncement 一次返回 AnnouncementData），
    // 抓取上提到 sheet 级：弹窗生命周期内只拉一次（成功结果在 AnnouncementClient 内
    // 按 cacheTime 缓存，失败不缓存——绝不能由各 tab 自行 fetch，否则失败场景下
    // 切 tab / 进出详情页都会反复打网络）
    var fetchedData by remember { mutableStateOf<AnnouncementData?>(null) }
    var isFetching by remember { mutableStateOf(true) }
    LaunchedEffect(announcementClient) {
        try {
            fetchedData = announcementClient?.fetchAnnouncement()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LogManager.e("AnnouncementSheet", "加载公告数据失败", e)
        } finally {
            isFetching = false
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = {
            // 自定义拖拽指示器
            Box(
                modifier = Modifier
                    .padding(vertical = 14.dp)
                    .width(36.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            )
        }
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.82f)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
            ) {
                // 顶部装饰条
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .background(
                            brush = Brush.horizontalGradient(
                                colors = listOf(
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0f),
                                    MaterialTheme.colorScheme.primary,
                                    MaterialTheme.colorScheme.tertiary,
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0f)
                                )
                            )
                        )
                )

                // 标题区域
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (detailAnnouncement != null) Icons.Default.ArrowBack else Icons.Outlined.NotificationsActive,
                        contentDescription = if (detailAnnouncement != null) CommonText.back else null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .size(24.dp)
                            .clickable(
                                indication = null,
                                interactionSource = remember { MutableInteractionSource() }
                            ) {
                                if (detailAnnouncement != null) detailAnnouncement = null
                            }
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = if (detailAnnouncement != null) AnnouncementText.detailTitle else AnnouncementText.sheetTitle,
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (detailAnnouncement != null) AnnouncementText.detailSubtitle else AnnouncementText.sheetSubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // 内容区
                if (detailAnnouncement != null) {
                    AnnouncementDetailContent(
                        announcement = detailAnnouncement!!,
                        onBackClick = { detailAnnouncement = null }
                    )
                } else {
                    // 标签页
                    CustomTabRow(
                        selectedTab = selectedTab,
                        tabs = tabs,
                        onTabSelected = { selectedTab = it }
                    )

                    when (selectedTab) {
                        0 -> RemoteListContent(
                            items = fetchedData?.`公告` ?: emptyList(),
                            isFetching = isFetching,
                            errorMessage = if (fetchedData == null && !isFetching) AnnouncementText.loadFailed else null,
                            emptyIcon = Icons.Default.Campaign,
                            emptyTitle = AnnouncementText.emptyAnnouncementTitle,
                            emptySubtitle = AnnouncementText.emptyAnnouncementSubtitle,
                            itemSpacing = 12.dp
                        ) { announcement ->
                            AnnouncementCard(
                                announcement = announcement,
                                onClick = { detailAnnouncement = announcement }
                            )
                        }
                        1 -> RemoteListContent(
                            items = fetchedData?.`更新日志` ?: emptyList(),
                            isFetching = isFetching,
                            errorMessage = if (fetchedData == null && !isFetching) AnnouncementText.loadFailed else null,
                            emptyIcon = Icons.Default.Update,
                            emptyTitle = AnnouncementText.emptyChangelogTitle,
                            emptySubtitle = AnnouncementText.emptyChangelogSubtitle,
                            itemSpacing = 16.dp
                        ) { changelog ->
                            ChangelogCard(changelog = changelog)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CustomTabRow(
    selectedTab: Int,
    tabs: List<String>,
    onTabSelected: (Int) -> Unit
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 8.dp)
    ) {
        val tabWidth = maxWidth / tabs.size

        // 背景容器
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
        ) {
            // 动画指示器
            val indicatorOffset by animateDpAsState(
                targetValue = if (selectedTab == 0) 0.dp else tabWidth,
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

            // 标签文字
            Row(
                modifier = Modifier.fillMaxSize()
            ) {
                tabs.forEachIndexed { index, title ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clickable(
                                indication = null,
                                interactionSource = remember { MutableInteractionSource() }
                            ) { onTabSelected(index) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = if (selectedTab == index) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = if (selectedTab == index)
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
 * 远端列表四态渲染：抓取中 / 失败 / 空 / 列表。
 *
 * 公告与更新日志两个 tab 的 loading、错误、空态与 LazyColumn 骨架完全同构，
 * 只有数据类型、间距与卡片不同——用泛型 + 卡片槽位收口，骨架改动只写一处。
 */
@Composable
private fun <T> RemoteListContent(
    items: List<T>,
    isFetching: Boolean,
    errorMessage: String?,
    emptyIcon: ImageVector,
    emptyTitle: String,
    emptySubtitle: String,
    itemSpacing: Dp,
    itemContent: @Composable LazyItemScope.(T) -> Unit
) {
    when {
        isFetching -> {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(36.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
        errorMessage != null -> {
            EmptyStateView(
                icon = Icons.Default.Error,
                title = AnnouncementText.loadFailed,
                subtitle = errorMessage,
                tint = MaterialTheme.colorScheme.error
            )
        }
        items.isEmpty() -> {
            EmptyStateView(
                icon = emptyIcon,
                title = emptyTitle,
                subtitle = emptySubtitle
            )
        }
        else -> {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(itemSpacing)
            ) {
                items(items, itemContent = itemContent)
                item { Spacer(modifier = Modifier.height(16.dp)) }
            }
        }
    }
}

@Composable
private fun AnnouncementCard(
    announcement: Announcement,
    onClick: () -> Unit
) {
    val (icon, accentColor) = when (announcement.type) {
        "warning" -> Icons.Default.Warning to MaterialTheme.colorScheme.error
        "error" -> Icons.Default.Error to MaterialTheme.colorScheme.error
        else -> Icons.Default.Info to MaterialTheme.colorScheme.primary
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outline.copy(alpha = 0.15f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            // 图标容器
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(accentColor.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(22.dp)
                )
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = announcement.title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = announcement.content,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (announcement.publishTime.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = formatDate(announcement.publishTime),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                    )
                }
            }
        }
    }
}

@Composable
private fun ChangelogCard(changelog: Changelog) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outline.copy(alpha = 0.15f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            // 版本头部
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.Update,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = changelog.version,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (changelog.date.isNotEmpty()) {
                        Text(
                            text = changelog.date,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (changelog.forceUpdate) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(MaterialTheme.colorScheme.error.copy(alpha = 0.15f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = AnnouncementText.forceUpdateBadge,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }

            if (changelog.changes.isNotEmpty()) {
                Spacer(modifier = Modifier.height(14.dp))
                @Suppress("DEPRECATION")
                Divider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))
                Spacer(modifier = Modifier.height(12.dp))

                changelog.changes.forEach { (category, items) ->
                    Row(verticalAlignment = Alignment.Top) {
                        Box(
                            modifier = Modifier
                                .width(4.dp)
                                .height(16.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(MaterialTheme.colorScheme.tertiary)
                                .align(Alignment.Top)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = category,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.tertiary
                            )
                            items.forEach { item ->
                                Text(
                                    text = "·  $item",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(top = 2.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyStateView(
    icon: ImageVector,
    title: String,
    subtitle: String,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(tint.copy(alpha = 0.08f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(32.dp),
                    tint = tint
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

// 格式化日期显示：包内共享（MarkdownText.kt 的详情页头部也用），改动等于改全包日期样式
internal fun formatDate(isoDate: String): String {
    return try {
        // 简单格式化：取日期部分
        if (isoDate.contains("T")) {
            isoDate.substringBefore("T").replace("-", "/")
        } else {
            isoDate
        }
    } catch (e: Exception) {
        isoDate
    }
}
