package com.mimotts.ui.announcement

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mimotts.core.UpdateCheckResult
import com.mimotts.text.AnnouncementText
import com.mimotts.text.CommonText

@Composable
fun UpdateDialog(
    updateResult: UpdateCheckResult,
    onUpdateClick: (String?) -> Unit,
    onDismiss: () -> Unit
) {
    val isForceUpdate = updateResult.forceUpdate
    // 当前版本已是远端最新版本：只展示本次更新内容，没有新包可下载
    val showChangesOnly = updateResult.showChangesOnly
    // 内容区限高：更新条目多时不许撑满全屏，留出屏高 20% 的边距
    val maxContentHeight = LocalConfiguration.current.screenHeightDp.dp * 0.8f

    AlertDialog(
        onDismissRequest = {
            if (!isForceUpdate) {
                onDismiss()
            }
        },
        title = {
            Text(
                text = if (showChangesOnly) AnnouncementText.changesOnlyTitle else AnnouncementText.newVersionTitle,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxContentHeight)
                    .verticalScroll(rememberScrollState())
            ) {
                // 版本信息
                Text(
                    text = if (showChangesOnly) {
                        AnnouncementText.currentVersion(updateResult.version)
                    } else {
                        AnnouncementText.newVersion(updateResult.version)
                    },
                    style = MaterialTheme.typography.bodyLarge
                )

                if (updateResult.date.isNotEmpty()) {
                    Text(
                        text = AnnouncementText.releaseDate(updateResult.date),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                // 温和提示
                val gentleMessage = when {
                    !updateResult.message.isNullOrEmpty() -> updateResult.message
                    showChangesOnly -> AnnouncementText.hintChangesOnly
                    isForceUpdate -> AnnouncementText.hintForceUpdate
                    else -> AnnouncementText.hintNormal
                }
                Text(
                    text = gentleMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(12.dp))

                // 更新内容
                if (updateResult.changes.isNotEmpty()) {
                    Text(
                        text = AnnouncementText.changesHeader,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))

                    updateResult.changes.forEach { (category, items) ->
                        Text(
                            text = category,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        items.forEach { item ->
                            Text(
                                text = AnnouncementText.changeItem(item),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(start = 8.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                    }
                }
            }
        },
        confirmButton = {
            if (showChangesOnly) {
                // 已是最新版：没有新包可下载，只给关闭入口
                TextButton(onClick = { onUpdateClick(null) }) {
                    Text(AnnouncementText.gotIt)
                }
            } else {
                Row {
                    // 夸克下载按钮
                    if (!updateResult.quarkUrl.isNullOrEmpty()) {
                        TextButton(
                            onClick = { onUpdateClick(updateResult.quarkUrl) }
                        ) {
                            Text(AnnouncementText.quarkPan)
                        }
                    }

                    // 百度下载按钮
                    if (!updateResult.baiduUrl.isNullOrEmpty()) {
                        TextButton(
                            onClick = { onUpdateClick(updateResult.baiduUrl) }
                        ) {
                            Text(AnnouncementText.baiduPan)
                        }
                    }

                    // 如果没有下载链接，显示确定按钮
                    if (updateResult.quarkUrl.isNullOrEmpty() && updateResult.baiduUrl.isNullOrEmpty()) {
                        TextButton(
                            onClick = { onUpdateClick(null) }
                        ) {
                            Text(CommonText.confirm)
                        }
                    }
                }
            }
        },
        dismissButton = {
            if (!isForceUpdate && !showChangesOnly) {
                TextButton(onClick = onDismiss) {
                    Text(AnnouncementText.later)
                }
            }
        }
    )
}