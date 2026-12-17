package com.mimotts.ui.voice

import android.media.MediaMetadataRetriever
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.mimotts.MiMoTTSApplication
import com.mimotts.core.VoiceCloneManager
import com.mimotts.core.VoiceRemovalCoordinator
import com.mimotts.data.VoiceClone
import com.mimotts.text.CommonText
import com.mimotts.text.VoiceText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 克隆音色推荐时长下限（毫秒）：MIMO 官方建议 5~30s */
private const val MIN_DURATION_MS = 5_000L
/** 克隆音色推荐时长上限（毫秒） */
private const val MAX_DURATION_MS = 30_000L

/**
 * 添加/编辑克隆音色弹窗（共用一个表单：[initialClone] 非空即编辑，支持重命名/更换音频）。
 *
 * 从原克隆音色库页面迁移而来：音频经系统选择器选取，超出 5~30s 建议时长时
 * 弹提醒（可勾选「下次不再显示」，3 秒倒计时防误触）。
 */
@Composable
fun VoiceCloneDialog(
    voiceCloneManager: VoiceCloneManager,
    onDismiss: () -> Unit,
    initialClone: VoiceClone? = null
) {
    val context = LocalContext.current
    val app = remember { context.applicationContext as MiMoTTSApplication }
    val configManager = remember { app.configManager }
    val scope = rememberCoroutineScope()
    val isEdit = initialClone != null
    var name by remember { mutableStateOf(initialClone?.name ?: "") }
    var audioUri by remember { mutableStateOf<Uri?>(null) }
    var audioName by remember { mutableStateOf("") }

    // 时长提醒弹窗状态
    var durationWarnVisible by remember { mutableStateOf(false) }
    var continueCountdown by remember { mutableIntStateOf(0) }

    // 「下次不再显示」：显示值 = 用户本次勾选(override) ?: uiSnapshot 热快照（config 铁律）。
    // 勾选即落盘，不走「先读后写」的 LaunchedEffect——首帧快照默认值不会抢先冲掉既有设置，
    // 快照晚到时 override 仍优先，用户刚勾的选项不会被旧值覆盖。
    val uiConfig by configManager.uiSnapshot.collectAsState()
    var dontShowAgainOverride by remember { mutableStateOf<Boolean?>(null) }
    val dontShowAgain = dontShowAgainOverride ?: uiConfig.cloneDurationHintDismissed
    val toggleDontShowAgain: (Boolean) -> Unit = { checked ->
        dontShowAgainOverride = checked
        scope.launch { configManager.setCloneDurationHintDismissed(checked) }
    }

    // 弹窗出现后 3 秒倒计时，倒计时结束才允许"继续使用"
    LaunchedEffect(durationWarnVisible) {
        if (durationWarnVisible) {
            continueCountdown = 3
            while (continueCountdown > 0) {
                delay(1000)
                continueCountdown--
            }
        }
    }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        uri?.let {
            audioUri = it
            audioName = it.lastPathSegment?.substringAfterLast("/") ?: VoiceText.audioFileFallback
            // 异步读取音频时长，超出建议范围（5~30s）且未选择"下次不再显示"时弹出提醒
            scope.launch {
                val durationMs = withContext(Dispatchers.IO) {
                    queryAudioDurationMs(context, it)
                }
                if (durationMs != null &&
                    (durationMs < MIN_DURATION_MS || durationMs > MAX_DURATION_MS)
                ) {
                    if (!uiConfig.cloneDurationHintDismissed) {
                        durationWarnVisible = true
                    }
                }
            }
        }
    }

    // 保存逻辑：添加/编辑共用
    val performSave: () -> Unit = {
        val success = if (initialClone != null) {
            voiceCloneManager.updateClone(initialClone.id, name.trim(), audioUri)
        } else {
            voiceCloneManager.addClone(name.trim(), audioUri!!)
        }
        if (success) {
            onDismiss()
        } else {
            Toast.makeText(context, VoiceText.saveFailed, Toast.LENGTH_SHORT).show()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isEdit) VoiceText.titleEdit else VoiceText.titleAdd) },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(VoiceText.nameLabel) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                Spacer(modifier = Modifier.height(12.dp))
                TextButton(onClick = { launcher.launch("audio/*") }) {
                    Text(
                        when {
                            audioUri != null -> VoiceText.audioPicked(audioName)
                            isEdit -> VoiceText.pickNewAudio
                            else -> VoiceText.pickAudio
                        }
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = VoiceText.audioHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = performSave,
                enabled = name.isNotBlank() && (isEdit || audioUri != null)
            ) {
                Text(if (isEdit) CommonText.save else VoiceText.confirmAdd)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(CommonText.cancel)
            }
        }
    )

    // 时长提醒弹窗（不强制限制，3 秒后可继续操作）
    if (durationWarnVisible) {
        AlertDialog(
            onDismissRequest = { durationWarnVisible = false },
            shape = MaterialTheme.shapes.extraLarge,
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text(VoiceText.durationTitle) },
            text = {
                Column {
                    Text(
                        text = VoiceText.durationBody,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { toggleDontShowAgain(!dontShowAgain) },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = dontShowAgain,
                            onCheckedChange = toggleDontShowAgain
                        )
                        Text(
                            text = VoiceText.dontShowAgain,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { durationWarnVisible = false },
                    enabled = continueCountdown == 0
                ) {
                    Text(if (continueCountdown > 0) VoiceText.continueCountdown(continueCountdown) else VoiceText.continueNow)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    durationWarnVisible = false
                    launcher.launch("audio/*")
                }) {
                    Text(VoiceText.repick)
                }
            }
        )
    }
}

/**
 * 删除克隆音色确认弹窗：删除音色必须连带清理其风格配置
 * （[VoiceRemovalCoordinator]，否则 MD5(voiceId) 的 6 条 key 永久残留）。
 */
@Composable
fun VoiceCloneDeleteDialog(clone: VoiceClone, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val app = remember { context.applicationContext as MiMoTTSApplication }
    val voiceCloneManager = remember { VoiceCloneManager.getInstance(context) }
    val coordinator = remember {
        VoiceRemovalCoordinator(
            voiceCloneManager,
            app.perVoiceStyleManager,
            configManager = app.configManager,
            prefetchBookManager = app.prefetchBookManager,
        )
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(VoiceText.deleteTitle) },
        text = { Text(VoiceText.deleteConfirm(clone.name)) },
        confirmButton = {
            TextButton(onClick = {
                app.writeScope.launch { coordinator.remove(clone.id) }
                onDismiss()
            }) {
                Text(CommonText.delete)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(CommonText.cancel)
            }
        }
    )
}

/** 读取音频时长（毫秒），读取失败返回 null */
private fun queryAudioDurationMs(context: android.content.Context, uri: Uri): Long? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, uri)
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
    } catch (e: Exception) {
        null
    } finally {
        try {
            retriever.release()
        } catch (_: Exception) {
        }
    }
}
