package com.mimotts.ui.onboarding

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.with
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.PictureInPicture
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SettingsBackupRestore
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.mimotts.MiMoTTSApplication
import com.mimotts.core.BackupData
import com.mimotts.core.BackupFormatException
import com.mimotts.core.ConfigManager
import com.mimotts.core.LogManager
import com.mimotts.core.prefetch.PrefetchBackup.PrefetchBackupFormatException
import com.mimotts.core.prefetch.PrefetchBackup.RestoreResult
import com.mimotts.core.prefetch.PrefetchTaskStatus
import com.mimotts.text.CommonText
import com.mimotts.text.OnboardingText
import com.mimotts.text.SettingsText
import com.mimotts.ui.designsystem.GhostButton
import com.mimotts.ui.designsystem.PrimaryButton
import com.mimotts.ui.preview.theme.successColor
import com.mimotts.ui.settings.PrefetchTextMismatchWarning
import com.mimotts.ui.settings.RestoreSummaryView
import com.mimotts.ui.settings.isZipPayload
import com.mimotts.ui.settings.prefetchRestoreResultMessage
import com.mimotts.ui.settings.prefetchRestoreSummarySections
import com.mimotts.ui.settings.restoreResultMessage
import com.mimotts.ui.settings.restoreSummarySections
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 应用首次启动全屏引导页。
 *
 * 四步引导：
 * 1. 欢迎页：展示应用图标与基本信息
 * 2. 权限页：统一申请所有必需权限（不支持跳过）
 * 3. 后台运行页：引导设置电池优化为无限制、按机型开启自启动（可跳过）
 * 4. API Key 页：可选配置 MiMo API Key
 */
@OptIn(ExperimentalAnimationApi::class)
@Composable
fun WelcomeOnboardingScreen(
    configManager: ConfigManager,
    onFinished: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val versionName = remember {
        try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0.0"
        } catch (e: PackageManager.NameNotFoundException) {
            "1.0.0"
        }
    }

    // 通知权限状态
    var notificationGranted by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
        )
    }
    // 悬浮窗权限状态
    var overlayGranted by remember {
        mutableStateOf(AndroidSettings.canDrawOverlays(context))
    }
    // 从设置页返回时刷新悬浮窗权限状态
    val overlaySettingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        overlayGranted = AndroidSettings.canDrawOverlays(context)
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        notificationGranted = granted
    }

    // 电池优化状态（省电策略-无限制）
    val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    var batteryUnrestricted by remember {
        mutableStateOf(powerManager.isIgnoringBatteryOptimizations(context.packageName))
    }
    // 从应用详情页返回后刷新状态
    val appDetailsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        batteryUnrestricted = powerManager.isIgnoringBatteryOptimizations(context.packageName)
    }

    // API Key 输入（读热快照 uiSnapshot，禁冷 Flow：collectAsState(initial=…) 首帧是默认值，
    // 真值到达后 LaunchedEffect 重跑会把输入框内容闪一遍；StateFlow 首帧即真值）
    val uiConfig by configManager.uiSnapshot.collectAsState()
    val existingApiKey = uiConfig.apiKey
    val existingApiUrl = uiConfig.apiUrl
    var apiKeyInput by remember { mutableStateOf("") }
    var apiUrlInput by remember { mutableStateOf("https://api.xiaomimimo.com/v1/chat/completions") }
    var apiSaving by remember { mutableStateOf(false) }

    LaunchedEffect(existingApiKey, existingApiUrl) {
        if (apiKeyInput.isBlank() && existingApiKey.isNotBlank()) {
            apiKeyInput = existingApiKey
        }
        if (existingApiUrl.isNotBlank()) {
            apiUrlInput = existingApiUrl
        }
    }

    // 导入备份：与设置页「备份与恢复」同一套流程（选文件 → 解析 → 确认 → 覆盖式恢复）。
    // 换机 / 重装后不必手抄 API Key，导入成功即完成引导直接进应用
    val app = remember { context.applicationContext as MiMoTTSApplication }
    val backupManager = remember { app.backupManager }
    // 勾了「预制书」的备份是 ZIP（含音频），纯设置备份是 JSON；两者都要能导
    val prefetchBackup = remember { app.prefetchBackup }
    val prefetchBookManager = remember { { app.prefetchBookManager } }
    var pendingRestore by remember { mutableStateOf<BackupData?>(null) }
    // ZIP 两阶段：预览只解析不落盘，确认后凭 uri 重开流真正恢复
    var pendingPrefetchRestore by remember { mutableStateOf<RestoreResult?>(null) }
    var pendingPrefetchUri by remember { mutableStateOf<Uri?>(null) }
    var importing by remember { mutableStateOf(false) }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                // 只读文件头嗅探格式；ZIP 不整包读入内存（几百 MB 会 OOM，
                // 且按 UTF-8 解码必然成乱码 → 被当成「不是有效的 JSON」）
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
                    // 两阶段第一阶段：预览（校验清单/计数/解析内嵌 JSON，不落盘）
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
                LogManager.e("WelcomeOnboarding", "读取备份文件失败", e)
                Toast.makeText(context, SettingsText.readFailed(e.message), Toast.LENGTH_LONG).show()
            }
        }
    }

    val totalPages = 4
    var currentPage by remember { mutableStateOf(0) }
    val allPermissionsGranted = notificationGranted && overlayGranted

    // 跳过后台运行设置的警告弹窗（3 秒后才允许确定跳过）
    var showSkipWarning by remember { mutableStateOf(false) }
    var skipCountdown by remember { mutableIntStateOf(3) }
    LaunchedEffect(showSkipWarning) {
        if (showSkipWarning) {
            skipCountdown = 3
            while (skipCountdown > 0) {
                delay(1000)
                skipCountdown--
            }
        }
    }

    // 电池优化跳转应用的系统设置详情页
    val openAppDetailsSettings: () -> Unit = {
        val intent = Intent(
            AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}")
        )
        appDetailsLauncher.launch(intent)
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // 左上角上一步按钮（第一页不显示）
            if (currentPage > 0) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(top = 16.dp, start = 12.dp)
                        .zIndex(100f)
                        .size(width = 96.dp, height = 44.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { currentPage-- }
                        ),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 2.dp
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.ArrowBack,
                            contentDescription = OnboardingText.back,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = OnboardingText.back,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // 右上角浅色/深色主题切换：引导页是用户的第一次接触，主题应当在这里就能改，
            // 不必先走完流程进设置页。图标与语义沿用设置页那对（月亮=点下去进深色），
            // 切换后整屏按 ThemeTransitionMillis 过渡，引导页内容一并不跳变。
            val onboardingDark = uiConfig.themeDark == true
            Surface(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 16.dp, end = 12.dp)
                    .zIndex(100f)
                    .size(44.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {
                            scope.launch { configManager.setThemeDark(!onboardingDark) }
                        }
                    ),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 2.dp
            ) {
                Box(contentAlignment = Alignment.Center) {
                    // 两个图标接力（旧缩到 0、新再长出），与设置页同一套节奏，避免重影
                    AnimatedContent(
                        targetState = onboardingDark,
                        transitionSpec = {
                            (fadeIn(tween(160, delayMillis = 60)) +
                                scaleIn(
                                    initialScale = 0.35f,
                                    animationSpec = tween(160, delayMillis = 60)
                                ))
                                .togetherWith(
                                    fadeOut(tween(80)) +
                                        scaleOut(targetScale = 0f, animationSpec = tween(80))
                                )
                        },
                        label = "welcome-theme-icon"
                    ) { dark ->
                        Icon(
                            imageVector = if (dark) Icons.Default.LightMode else Icons.Default.DarkMode,
                            contentDescription = if (dark) OnboardingText.switchToLight else OnboardingText.switchToDark,
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 32.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                AnimatedContent(
                    targetState = currentPage,
                    transitionSpec = {
                        @Suppress("DEPRECATION")
                        if (targetState > initialState) {
                            slideInHorizontally(initialOffsetX = { it }) + fadeIn() with
                                slideOutHorizontally(targetOffsetX = { -it }) + fadeOut()
                        } else {
                            slideInHorizontally(initialOffsetX = { -it }) + fadeIn() with
                                slideOutHorizontally(targetOffsetX = { it }) + fadeOut()
                        }
                    },
                    label = "welcomePage"
                ) { page ->
                    when (page) {
                        0 -> WelcomePage(versionName = versionName)
                        1 -> PermissionPage(
                            notificationGranted = notificationGranted,
                            overlayGranted = overlayGranted,
                            onRequestNotification = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notificationGranted) {
                                    permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                            onRequestOverlay = {
                                if (!AndroidSettings.canDrawOverlays(context)) {
                                    val intent = Intent(
                                        AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        Uri.parse("package:${context.packageName}")
                                    )
                                    overlaySettingsLauncher.launch(intent)
                                }
                            }
                        )
                        2 -> BackgroundRunPage(
                            batteryUnrestricted = batteryUnrestricted,
                            onRequestBatteryOptimization = openAppDetailsSettings
                        )
                        3 -> ApiKeyPage(
                            apiKeyInput = apiKeyInput,
                            onApiKeyChange = { apiKeyInput = it },
                            apiUrlInput = apiUrlInput,
                            onApiUrlChange = { apiUrlInput = it },
                            saving = apiSaving
                        )
                    }
                }

                Spacer(modifier = Modifier.height(56.dp))

                // 指示点
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    repeat(totalPages) { index ->
                        Box(
                            modifier = Modifier
                                .width(if (index == currentPage) 28.dp else 8.dp)
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(
                                    if (index == currentPage) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outlineVariant
                                )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(40.dp))

                // 底部按钮
                when (currentPage) {
                    0 -> PrimaryButton(
                        text = OnboardingText.startSetup,
                        onClick = { currentPage = 1 }
                    )
                    1 -> {
                        if (allPermissionsGranted) {
                            PrimaryButton(
                                text = OnboardingText.next,
                                onClick = { currentPage = 2 }
                            )
                        } else {
                            PrimaryButton(
                                text = OnboardingText.grantAll,
                                onClick = {
                                    if (!notificationGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    } else if (!overlayGranted) {
                                        val intent = Intent(
                                            AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                            Uri.parse("package:${context.packageName}")
                                        )
                                        overlaySettingsLauncher.launch(intent)
                                    }
                                }
                            )
                        }
                    }
                    2 -> {
                        PrimaryButton(
                            text = OnboardingText.next,
                            onClick = { currentPage = 3 },
                            enabled = batteryUnrestricted
                        )
                        if (!batteryUnrestricted) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = OnboardingText.batteryMissingHint,
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        GhostButton(
                            text = OnboardingText.skipForNow,
                            onClick = {
                                if (batteryUnrestricted) {
                                    currentPage = 3
                                } else {
                                    showSkipWarning = true
                                }
                            }
                        )
                    }
                    3 -> {
                        val canSave = apiKeyInput.trim().isNotBlank()
                        PrimaryButton(
                            text = if (apiSaving) "" else OnboardingText.saveAndStart,
                            onClick = {
                                apiSaving = true
                                scope.launch {
                                    configManager.setApiKey(apiKeyInput.trim())
                                    configManager.setApiUrl(apiUrlInput.trim())
                                    apiSaving = false
                                    onFinished()
                                }
                            },
                            enabled = !apiSaving && canSave,
                            loading = apiSaving
                        )
                        if (!canSave) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = OnboardingText.apiKeyEmptyHint,
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        // 两个出口紧贴中线、分列「或」左右：跳过，稍后配置 或 从备份文件导入
                        // （换机 / 重装场景下备份里已有 API Key 与全部配置，导入后无需手抄）
                        // 左右半区等宽（各 weight(1f)）把「或」钉在屏幕中线上，按钮再贴各自半区的
                        // 内侧边缘（CenterEnd / CenterStart），与「或」之间只隔 TextButton 自带的
                        // 12dp 内边距，间距紧凑；两侧文案等长（各 7 字），左右留白天然对称
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier.weight(1f),
                                contentAlignment = Alignment.CenterEnd
                            ) {
                                GhostButton(text = OnboardingText.skipConfig, onClick = onFinished)
                            }
                            Text(
                                text = OnboardingText.orSeparator,
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.outline
                            )
                            Box(
                                modifier = Modifier.weight(1f),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                GhostButton(
                                    text = if (importing) OnboardingText.importing else OnboardingText.importFromBackup,
                                    onClick = { importLauncher.launch("*/*") }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // 跳过警告弹窗：2 秒内不可关闭
    if (showSkipWarning) {
        AlertDialog(
            onDismissRequest = {},
            shape = MaterialTheme.shapes.extraLarge,
            containerColor = MaterialTheme.colorScheme.surface,
            icon = {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            },
            title = { Text(OnboardingText.skipDialogTitle) },
            text = {
                Text(
                    text = OnboardingText.skipDialogBody,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 22.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showSkipWarning = false
                        currentPage = 3
                    },
                    enabled = skipCountdown == 0,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        disabledContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f),
                        disabledContentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    Text(
                        text = if (skipCountdown > 0) OnboardingText.skipConfirm(skipCountdown) else OnboardingText.confirm,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showSkipWarning = false }) {
                    Text(CommonText.cancel)
                }
            }
        )
    }

    // 导入确认对话框：文案与设置页「备份与恢复」对齐
    pendingRestore?.let { data ->
        AlertDialog(
            onDismissRequest = { if (!importing) pendingRestore = null },
            shape = MaterialTheme.shapes.extraLarge,
            containerColor = MaterialTheme.colorScheme.surface,
            icon = {
                Icon(
                    imageVector = Icons.Default.SettingsBackupRestore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            },
            title = { Text(SettingsText.restoreDialogTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    RestoreSummaryView(sections = restoreSummarySections(data))
                    if (data.settings != null) {
                        Text(
                            text = SettingsText.overwriteWarningDialog,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                Button(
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
                                // 备份带回了应用设置（含 API Key）才算配置齐全，直接完成引导进入应用；
                                // 只含音色库的备份仍缺 API Key，留在本页让用户补填或跳过
                                if (data.settings != null) onFinished()
                            } catch (e: Exception) {
                                LogManager.e("WelcomeOnboarding", "恢复备份失败", e)
                                Toast.makeText(context, SettingsText.restoreFailed(e.message), Toast.LENGTH_LONG).show()
                            } finally {
                                importing = false
                            }
                        }
                    },
                    enabled = !importing,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = Color.White,
                        disabledContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                        disabledContentColor = Color.White
                    )
                ) {
                    if (importing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = Color.White
                        )
                    } else {
                        Text(SettingsText.restoreConfirm, fontWeight = FontWeight.SemiBold)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRestore = null }, enabled = !importing) {
                    Text(CommonText.cancel)
                }
            }
        )
    }

    // ZIP 备份（含预制书音频）的确认对话框：流程与设置页一致——预览已做完，
    // 这里点「恢复」才真正落盘（重开输入流 commit=true）
    pendingPrefetchRestore?.let { preview ->
        AlertDialog(
            onDismissRequest = { if (!importing) { pendingPrefetchRestore = null; pendingPrefetchUri = null } },
            shape = MaterialTheme.shapes.extraLarge,
            containerColor = MaterialTheme.colorScheme.surface,
            icon = {
                Icon(
                    imageVector = Icons.Default.SettingsBackupRestore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            },
            title = { Text(SettingsText.restoreDialogTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    RestoreSummaryView(sections = prefetchRestoreSummarySections(preview))
                    if (preview.chaptersImported > 0) {
                        PrefetchTextMismatchWarning()
                    }
                    if (preview.backupData?.settings != null) {
                        Text(
                            text = SettingsText.overwriteWarningDialog,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val zipUri = pendingPrefetchUri
                        if (zipUri == null) {
                            pendingPrefetchRestore = null
                            return@Button
                        }
                        if (prefetchBookManager().task.value?.status == PrefetchTaskStatus.PROCESSING) {
                            Toast.makeText(context, SettingsText.toastRestoreBlockedByTask, Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        importing = true
                        scope.launch {
                            try {
                                // 先落盘预制书（commit=true 流式直写），再恢复内嵌的设置/音色，
                                // 最后重建预制书内存态；上面已确认没有预制任务在运行
                                context.contentResolver.openInputStream(zipUri)?.use { stream ->
                                    prefetchBackup.restore(stream, commit = true)
                                } ?: throw IllegalStateException(SettingsText.rereadBackupFailed)
                                preview.backupData?.let { backupManager.apply(it) }
                                prefetchBookManager().reloadAfterRestore()
                                Toast.makeText(
                                    context,
                                    prefetchRestoreResultMessage(preview),
                                    Toast.LENGTH_LONG
                                ).show()
                                pendingPrefetchRestore = null
                                pendingPrefetchUri = null
                                // 备份带回了应用设置（含 API Key）才算配置齐全，直接完成引导进入应用
                                if (preview.backupData?.settings != null) onFinished()
                            } catch (e: Exception) {
                                LogManager.e("WelcomeOnboarding", "恢复备份失败", e)
                                Toast.makeText(context, SettingsText.restoreFailed(e.message), Toast.LENGTH_LONG).show()
                            } finally {
                                importing = false
                            }
                        }
                    },
                    enabled = !importing,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = Color.White,
                        disabledContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                        disabledContentColor = Color.White
                    )
                ) {
                    if (importing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = Color.White
                        )
                    } else {
                        Text(SettingsText.restoreConfirm, fontWeight = FontWeight.SemiBold)
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingPrefetchRestore = null; pendingPrefetchUri = null },
                    enabled = !importing
                ) {
                    Text(CommonText.cancel)
                }
            }
        )
    }
}

// ==================== 第 1 页：欢迎 ====================

@Composable
private fun WelcomePage(versionName: String) {
    val context = LocalContext.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(32.dp)
    ) {
        // 应用图标
        Surface(
            modifier = Modifier
                .size(100.dp)
                .shadow(
                    elevation = 16.dp,
                    shape = RoundedCornerShape(24.dp),
                    ambientColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                    spotColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
                ),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Image(
                painter = painterResource(context.applicationInfo.icon),
                contentDescription = OnboardingText.appIcon,
                modifier = Modifier.fillMaxSize()
            )
        }

        // 标题和版本号
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "MiMoTTS",
                fontSize = 32.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = "v$versionName",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // 应用简介
        Text(
            text = OnboardingText.intro,
            fontSize = 15.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            lineHeight = 22.sp
        )
    }
}

// ==================== 第 2 页：权限一览（不支持跳过） ====================

@Composable
private fun PermissionPage(
    notificationGranted: Boolean,
    overlayGranted: Boolean,
    onRequestNotification: () -> Unit,
    onRequestOverlay: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        Text(
            text = OnboardingText.permissionTitle,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground
        )

        Text(
            text = OnboardingText.permissionSubtitle,
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            lineHeight = 20.sp
        )

        // 权限列表
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            PermissionItem(
                icon = if (notificationGranted) Icons.Default.NotificationsActive else Icons.Default.NotificationsNone,
                title = OnboardingText.notificationPermission,
                description = OnboardingText.notificationPermissionDesc,
                granted = notificationGranted,
                onClick = onRequestNotification
            )
            PermissionItem(
                icon = Icons.Default.PictureInPicture,
                title = OnboardingText.overlayPermission,
                description = OnboardingText.overlayPermissionDesc,
                granted = overlayGranted,
                onClick = onRequestOverlay
            )
        }
    }
}

@Composable
private fun PermissionItem(
    icon: ImageVector,
    title: String,
    description: String,
    granted: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp)),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 1.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Surface(
                modifier = Modifier.size(42.dp),
                shape = CircleShape,
                color = if (granted) successColor().copy(alpha = 0.1f) else MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                        tint = if (granted) successColor() else MaterialTheme.colorScheme.primary
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    fontSize = 15.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = description,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (granted) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = OnboardingText.granted,
                    modifier = Modifier.size(24.dp),
                    tint = successColor()
                )
            } else {
                TextButton(
                    onClick = onClick,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Text(
                        OnboardingText.grant,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

// ==================== 第 3 页：后台运行设置（可跳过） ====================

@Composable
private fun BackgroundRunPage(
    batteryUnrestricted: Boolean,
    onRequestBatteryOptimization: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        Text(
            text = OnboardingText.backgroundTitle,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground
        )

        Text(
            text = OnboardingText.backgroundSubtitle,
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            lineHeight = 20.sp
        )

        // 电池优化
        BackgroundRunItem(
            title = OnboardingText.batteryItemTitle,
            description = OnboardingText.batteryItemDesc,
            granted = batteryUnrestricted,
            grantedLabel = OnboardingText.batteryGranted,
            actionLabel = OnboardingText.batteryAction,
            onClick = onRequestBatteryOptimization
        )
    }
}

@Composable
private fun BackgroundRunItem(
    title: String,
    description: String,
    granted: Boolean,
    grantedLabel: String,
    actionLabel: String,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp)),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 1.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Surface(
                modifier = Modifier.size(42.dp),
                shape = CircleShape,
                color = if (granted) successColor().copy(alpha = 0.1f) else MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (granted) Icons.Default.CheckCircle else Icons.Default.Settings,
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                        tint = if (granted) successColor() else MaterialTheme.colorScheme.primary
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    fontSize = 15.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = description,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (granted) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = grantedLabel,
                    modifier = Modifier.size(24.dp),
                    tint = successColor()
                )
            } else {
                TextButton(
                    onClick = onClick,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Text(
                        actionLabel,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

// ==================== 第 4 页：API Key 配置 ====================

@Composable
private fun ApiKeyPage(
    apiKeyInput: String,
    onApiKeyChange: (String) -> Unit,
    apiUrlInput: String,
    onApiUrlChange: (String) -> Unit,
    saving: Boolean
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        Surface(
            modifier = Modifier.size(72.dp),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.VpnKey,
                    contentDescription = null,
                    modifier = Modifier.size(36.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = OnboardingText.apiKeyTitle,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = OnboardingText.apiKeySubtitle,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                lineHeight = 20.sp
            )
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 2.dp
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                OutlinedTextField(
                    value = apiKeyInput,
                    onValueChange = onApiKeyChange,
                    label = { Text("API Key") },
                    modifier = Modifier.fillMaxWidth(),
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    enabled = !saving,
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                        focusedLabelColor = MaterialTheme.colorScheme.primary,
                        unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                )

                OutlinedTextField(
                    value = apiUrlInput,
                    onValueChange = onApiUrlChange,
                    label = { Text(OnboardingText.apiUrlLabel) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    enabled = !saving,
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                        focusedLabelColor = MaterialTheme.colorScheme.primary,
                        unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                )
            }
        }
    }
}
