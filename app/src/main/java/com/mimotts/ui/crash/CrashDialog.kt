package com.mimotts.ui.crash

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mimotts.core.CrashHandler
import com.mimotts.text.CommonText
import com.mimotts.text.CrashText
import com.mimotts.ui.copyToClipboard

@Composable
fun CrashDialog(
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    // 没有崩溃日志也要弹：被系统杀掉（内存不足 / 后台回收）时只有「运行中」标记、
    // 没有报告。旧实现在这里直接 return，既不渲染也不清标记，于是这个提示每次启动
    // 都误报、而真正的崩溃反而永远提示不出来
    val crashLog = CrashHandler.getCrashLog()
        ?: CrashText.noLogPlaceholder
    val crashTime = CrashHandler.getCrashTime() ?: CrashText.unknownTime
    val crashCount = CrashHandler.getCrashCount()

    AlertDialog(
        onDismissRequest = { },
        title = {
            Text(
                text = CrashText.title,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = CrashText.subtitle,
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = CrashText.time(crashTime) + if (crashCount > 0) CrashText.crashCountSuffix(crashCount) else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = CrashText.logHeader,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = crashLog.take(500),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    copyToClipboard(context, CrashText.clipboardLabel, crashLog, CrashText.copiedToast)
                    CrashHandler.clearCrash()
                    // 清完报告我们还活着：重新置位「运行中」，否则此后在前台被系统
                    // 杀掉也检测不到（下一次 onStart 才补回来）
                    CrashHandler.markRunning()
                    onDismiss()
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary
                )
            ) {
                Text(CrashText.copyLog)
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = {
                    CrashHandler.clearCrash()
                    CrashHandler.markRunning()
                    onDismiss()
                }
            ) {
                Text(CommonText.cancel)
            }
        }
    )
}
