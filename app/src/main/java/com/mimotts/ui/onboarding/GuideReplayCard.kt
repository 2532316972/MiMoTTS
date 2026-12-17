package com.mimotts.ui.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimotts.MiMoTTSApplication
import com.mimotts.core.ConfigManager
import com.mimotts.core.OnboardingPage
import com.mimotts.text.CommonText
import com.mimotts.text.OnboardingText
import com.mimotts.ui.designsystem.AppCard
import com.mimotts.ui.designsystem.IconRow
import kotlinx.coroutines.launch

/**
 * 「新手引导」卡片：分页面重放引导，或一键把全部页面恢复成未引导状态。
 *
 * 重放分两步：先用 [onNavigate] 把目标页面切到前台（它不在组合中时引导无处可播），
 * 再往 [GuideHost] 投请求，由目标页面进入组合后自行认领。
 */
@Composable
fun GuideReplayCard(
    /** 切到目标页面（tab / 二级页）；留在设置页时传空实现即可 */
    onNavigate: (OnboardingPage) -> Unit = {}
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val app = remember { context.applicationContext as MiMoTTSApplication }
    val configManager = remember { app.configManager }
    val scope = rememberCoroutineScope()
    var showResetConfirm by remember { mutableStateOf(false) }

    // 引导宿主在 MainActivity 里；设置页只负责投请求
    val host = LocalGuideHost.current

    AppCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            IconRow(
                icon = Icons.Default.HelpOutline,
                title = OnboardingText.replayTitle,
                description = OnboardingText.replayDesc,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
            )

            Spacer(modifier = Modifier.height(12.dp))

            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OnboardingPage.replayable.forEach { page ->
                    ReplayChip(
                        label = page.label,
                        onClick = {
                            host?.requestGuide(page)
                            onNavigate(page)
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            TextButton(
                onClick = { showResetConfirm = true }
            ) {
                Icon(
                    imageVector = Icons.Default.RestartAlt,
                    contentDescription = null,
                    modifier = Modifier.height(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = OnboardingText.replayResetAll,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text(OnboardingText.replayResetTitle) },
            text = {
                Text(
                    text = OnboardingText.replayResetBody,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showResetConfirm = false
                    scope.launch { resetPageGuides(configManager) }
                }) {
                    Text(OnboardingText.replayResetConfirm, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) { Text(CommonText.cancel) }
            }
        )
    }
}

@Composable
private fun ReplayChip(label: String, onClick: () -> Unit) {
    Surface(
        shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        onClick = onClick
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
        )
    }
}

/**
 * 只清页面引导标记；欢迎引导不在 [OnboardingPage.replayable] 里——
 * 那个带权限申请，重来一次没必要。
 */
private suspend fun resetPageGuides(configManager: ConfigManager) {
    configManager.resetOnboarding(*OnboardingPage.replayable.toTypedArray())
}
