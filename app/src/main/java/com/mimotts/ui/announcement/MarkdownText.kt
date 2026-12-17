package com.mimotts.ui.announcement

import android.text.method.LinkMovementMethod
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.mimotts.core.Announcement
import com.mimotts.text.AnnouncementText
import io.noties.markwon.Markwon

/**
 * Markdown渲染器缓存
 */
@Composable
fun rememberMarkwon(): Markwon {
    val context = LocalContext.current
    return remember {
        Markwon.builder(context)
            .usePlugin(io.noties.markwon.ext.tables.TablePlugin.create(context))
            .usePlugin(io.noties.markwon.ext.tasklist.TaskListPlugin.create(context))
            .usePlugin(io.noties.markwon.html.HtmlPlugin.create())
            .build()
    }
}

/**
 * Markdown文本渲染组件
 *
 * 注意：这里用的是原生 TextView，它**不会**继承 Compose 的配色——不显式 setTextColor
 * 就会退回 XML 主题（Theme.AppCompat.Light）的 textColorPrimary，也就是近黑色。
 * 深色主题下弹窗底色是深灰，正文就变成「黑字压深灰」，几乎看不清，所以在 update 里
 * 跟着 MaterialTheme.colorScheme 走：正文 onSurface、链接 primary。
 */
@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier
) {
    val markwon = rememberMarkwon()
    val textColor = MaterialTheme.colorScheme.onSurface.toArgb()
    val linkColor = MaterialTheme.colorScheme.primary.toArgb()
    // 主题过渡时整棵树每帧重组，Markdown 解析不必每帧重做一次
    val lastMarkdown = remember { arrayOfNulls<String>(1) }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            android.widget.TextView(ctx).apply {
                movementMethod = LinkMovementMethod.getInstance()
                textSize = 15f
                setLineSpacing(4f, 1f)
            }
        },
        update = { textView ->
            textView.setTextColor(textColor)
            textView.setLinkTextColor(linkColor)
            if (lastMarkdown[0] != markdown || textView.text.isNullOrEmpty()) {
                markwon.setMarkdown(textView, markdown)
                lastMarkdown[0] = markdown
            }
        }
    )
}

/**
 * 公告详情页面（在弹窗内显示）
 */
@Composable
fun AnnouncementDetailContent(
    announcement: Announcement,
    onBackClick: () -> Unit
) {
    val (icon, accentColor) = when (announcement.type) {
        "warning" -> Icons.Default.Warning to MaterialTheme.colorScheme.error
        "error" -> Icons.Default.Error to MaterialTheme.colorScheme.error
        else -> Icons.Default.Info to MaterialTheme.colorScheme.primary
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
    ) {
        // 类型标签
        Row(
            modifier = Modifier.padding(top = 8.dp, bottom = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(accentColor.copy(alpha = 0.12f))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = when (announcement.type) {
                        "warning" -> AnnouncementText.typeWarning
                        "error" -> AnnouncementText.typeError
                        else -> AnnouncementText.typeNotice
                    },
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = accentColor
                )
            }
            if (announcement.publishTime.isNotEmpty()) {
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = formatDate(announcement.publishTime),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // 标题
        Text(
            text = announcement.title,
            style = MaterialTheme.typography.headlineSmall.copy(
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.sp
            ),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(bottom = 20.dp)
        )

        // 分隔线
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            accentColor.copy(alpha = 0.4f),
                            accentColor.copy(alpha = 0.1f),
                            accentColor.copy(alpha = 0f)
                        )
                    )
                )
        )

        Spacer(modifier = Modifier.height(20.dp))

        // Markdown内容
        MarkdownText(
            markdown = announcement.content,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(48.dp))
    }
}
