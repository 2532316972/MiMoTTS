package com.mimotts.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimotts.BuildConfig
import com.mimotts.core.AnnouncementClient
import com.mimotts.core.LogManager
import com.mimotts.core.UpdateCheckResult
import com.mimotts.R
import com.mimotts.text.CommonText
import com.mimotts.text.SettingsText
import com.mimotts.ui.announcement.UpdateDialog
import com.mimotts.ui.designsystem.AppCard
import com.mimotts.ui.designsystem.IconRow
import com.mimotts.ui.preview.theme.successColor
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin

/**
 * 关于页面
 *
 * 禅意极简风格，呼应语音/声音的产品核心
 * 大量留白、轻柔层次、音波动效
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(
    onBackClick: () -> Unit = {},
    announcementClient: AnnouncementClient? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // 页面级返回已收编到 MainActivity 中央预测式返回处理器（跟手转场）

    // 当前版本号
    val currentVersion = remember {
        try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0.0"
        } catch (e: Exception) {
            "1.0.0"
        }
    }

    // 更新检查状态
    var isCheckingUpdate by remember { mutableStateOf(false) }
    var updateResult by remember { mutableStateOf<UpdateCheckResult?>(null) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    var updateOutcome by remember { mutableStateOf<UpdateCheckOutcome?>(null) }

    // 更新对话框
    if (showUpdateDialog && updateResult != null) {
        UpdateDialog(
            updateResult = updateResult!!,
            onUpdateClick = { url ->
                if (url != null) {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    context.startActivity(intent)
                }
                showUpdateDialog = false
            },
            onDismiss = {
                showUpdateDialog = false
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(SettingsText.aboutTitle) },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(
                            imageVector = Icons.Default.ArrowBack,
                            contentDescription = CommonText.back
                        )
                    }
                }
            )
        }
    ) { paddingValues ->
        val context = LocalContext.current
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // ===== Logo + 应用名 =====
            Spacer(modifier = Modifier.height(40.dp))

            AppLogoWithGlow()

            Spacer(modifier = Modifier.height(20.dp))

            Text(
                text = "MiMo TTS",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = SettingsText.aboutSlogan,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(16.dp))

            // 音波呼吸线
            SoundWaveLine()

            Spacer(modifier = Modifier.height(16.dp))

            // 版本号 + 检查更新
            VersionChip(
                version = currentVersion,
                isChecking = isCheckingUpdate,
                outcome = updateOutcome,
                onClick = {
                    if (!isCheckingUpdate && announcementClient != null) {
                        scope.launch {
                            isCheckingUpdate = true
                            updateOutcome = null
                            try {
                                val fingerprint = announcementClient.generateDeviceFingerprint()
                                val result = announcementClient.checkForceUpdate(
                                    currentVersion, fingerprint, emitToFlow = false
                                )
                                updateResult = result
                                when (val outcome = resolveUpdateCheckOutcome(result)) {
                                    // 没拿到远端数据 ≠ 已是最新版本：红字说明，不弹更新窗
                                    UpdateCheckOutcome.FETCH_FAILED -> {
                                        updateOutcome = outcome
                                    }
                                    UpdateCheckOutcome.NEW_VERSION -> {
                                        showUpdateDialog = true
                                        updateOutcome = outcome
                                        // 已是最新版时的「本次更新内容」只弹一次
                                        if (result.showChangesOnly) {
                                            announcementClient.markChangelogShown(result.version)
                                        }
                                    }
                                    UpdateCheckOutcome.UP_TO_DATE -> {
                                        updateOutcome = outcome
                                    }
                                }
                            } catch (e: Exception) {
                                LogManager.e("AboutScreen", "检查更新失败", e)
                                updateOutcome = UpdateCheckOutcome.FETCH_FAILED
                            } finally {
                                isCheckingUpdate = false
                            }
                        }
                    }
                }
            )

            Spacer(modifier = Modifier.height(36.dp))

            // ===== 信息区域 — 引导页风格卡片列表 =====
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AppCard(modifier = Modifier.fillMaxWidth()) {
                    IconRow(
                        icon = Icons.Default.Description,
                        title = SettingsText.aboutIntroTitle,
                        description = SettingsText.aboutIntroDescription
                    )
                }

                AppCard(modifier = Modifier.fillMaxWidth()) {
                    IconRow(
                        icon = Icons.Default.Person,
                        title = SettingsText.aboutAuthorTitle,
                        description = SettingsText.aboutAuthorName
                    )
                }

                AppCard(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        if (BuildConfig.QQ_GROUP_URL.isNotBlank()) {
                            val intent = Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse(BuildConfig.QQ_GROUP_URL)
                            )
                            context.startActivity(intent)
                        }
                    }
                ) {
                    IconRow(
                        icon = Icons.Default.OpenInNew,
                        title = SettingsText.aboutCommunityTitle,
                        description = SettingsText.aboutCommunityDescription,
                        trailing = {
                            Icon(
                                imageVector = Icons.Default.ChevronRight,
                                contentDescription = null,
                                modifier = Modifier.size(24.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.weight(1f, fill = false))

            // 底部版权
            Text(
                text = SettingsText.aboutCopyright,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.padding(bottom = 24.dp, top = 32.dp)
            )
        }
    }
}

/**
 * Logo + 旋转光晕
 */
@Composable
private fun AppLogoWithGlow() {
    val infiniteTransition = rememberInfiniteTransition(label = "glow")
    val glowAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(8000, easing = { it }),
            repeatMode = RepeatMode.Restart
        ),
        label = "glowAngle"
    )

    val outlineColor = MaterialTheme.colorScheme.outline
    val primaryColor = MaterialTheme.colorScheme.primary

    Box(
        modifier = Modifier.size(96.dp),
        contentAlignment = Alignment.Center
    ) {
        // 旋转光晕弧
        Canvas(modifier = Modifier.size(96.dp)) {
            val strokeWidth = 2.dp.toPx()
            val radius = (size.minDimension - strokeWidth) / 2
            val center = Offset(size.width / 2, size.height / 2)

            // 底圈
            drawCircle(
                color = outlineColor.copy(alpha = 0.15f),
                radius = radius,
                center = center,
                style = Stroke(width = strokeWidth)
            )

            // 旋转高光弧 — 缓慢旋转
            drawArc(
                brush = Brush.linearGradient(
                    colors = listOf(
                        primaryColor.copy(alpha = 0.6f),
                        primaryColor.copy(alpha = 0.05f)
                    ),
                    start = Offset(
                        center.x + radius * cos(Math.toRadians(glowAngle.toDouble())).toFloat(),
                        center.y + radius * sin(Math.toRadians(glowAngle.toDouble())).toFloat()
                    ),
                    end = Offset(center.x, center.y)
                ),
                startAngle = glowAngle,
                sweepAngle = 60f,
                useCenter = false,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
            )
        }

        // 应用图标
        Image(
            painter = painterResource(id = R.mipmap.ic_launcher),
            contentDescription = "App Icon",
            modifier = Modifier
                .size(76.dp)
                .clip(CircleShape),
            contentScale = ContentScale.Crop
        )
    }
}

/**
 * 音波呼吸线 — 三层正弦波，模拟声波
 */
@Composable
private fun SoundWaveLine() {
    val infiniteTransition = rememberInfiniteTransition(label = "wave")
    val phase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(3000, easing = { it }),
            repeatMode = RepeatMode.Restart
        ),
        label = "wavePhase"
    )

    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary

    Canvas(
        modifier = Modifier
            .fillMaxWidth(0.55f)
            .height(20.dp)
    ) {
        val width = size.width
        val height = size.height
        val centerY = height / 2

        // 三层波，不同的振幅和透明度
        val waves = listOf(
            Triple(4.dp.toPx(), primaryColor.copy(alpha = 0.5f), 1.0f),
            Triple(2.5.dp.toPx(), primaryColor.copy(alpha = 0.3f), 1.3f),
            Triple(1.5.dp.toPx(), secondaryColor.copy(alpha = 0.2f), 0.7f)
        )

        waves.forEach { (amplitude, color, freqMult) ->
            val strokeWidth = 1.5.dp.toPx()
            for (x in 0 until width.toInt()) {
                val xF = x.toFloat()
                val y = centerY + amplitude *
                        sin(Math.toRadians((xF / width * 360 * freqMult + phase).toDouble())).toFloat()
                if (x > 0) {
                    drawLine(
                        color = color,
                        start = Offset(xF - 1, centerY + amplitude *
                                sin(Math.toRadians(((xF - 1) / width * 360 * freqMult + phase).toDouble())).toFloat()),
                        end = Offset(xF, y),
                        strokeWidth = strokeWidth,
                        cap = StrokeCap.Round
                    )
                }
            }
        }
    }
}

/** 检查更新的三分支结局：决策收口在 [resolveUpdateCheckOutcome]，UI 只认枚举不嗅探文案。 */
internal enum class UpdateCheckOutcome { FETCH_FAILED, NEW_VERSION, UP_TO_DATE }

/** 检查结果 → UI 结局：失败 ≠ 已是最新（fetchFailed 语义见 UpdateCheckResult.fetchFailed）。 */
internal fun resolveUpdateCheckOutcome(result: UpdateCheckResult): UpdateCheckOutcome = when {
    result.fetchFailed -> UpdateCheckOutcome.FETCH_FAILED
    result.hasNewVersion -> UpdateCheckOutcome.NEW_VERSION
    else -> UpdateCheckOutcome.UP_TO_DATE
}

/** 各结局的用户表述；NEW_VERSION 走更新弹窗，芯片上不显示文字。 */
internal fun UpdateCheckOutcome.userMessage(): String? = when (this) {
    UpdateCheckOutcome.FETCH_FAILED -> SettingsText.checkUpdateFailed
    UpdateCheckOutcome.UP_TO_DATE -> SettingsText.updateUpToDate
    UpdateCheckOutcome.NEW_VERSION -> null
}

/**
 * 版本号芯片 — 轻触检查更新
 */
@Composable
private fun VersionChip(
    version: String,
    isChecking: Boolean,
    outcome: UpdateCheckOutcome?,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick
                )
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Text(
                text = "v$version",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.width(6.dp))

            if (isChecking) {
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    strokeWidth = 1.5.dp,
                    color = MaterialTheme.colorScheme.primary
                )
            } else {
                val isLatest = outcome == UpdateCheckOutcome.UP_TO_DATE
                val isFailed = outcome == UpdateCheckOutcome.FETCH_FAILED
                Icon(
                    imageVector = if (isLatest) Icons.Default.CheckCircle else Icons.Default.Refresh,
                    contentDescription = SettingsText.cdCheckUpdate,
                    modifier = Modifier.size(12.dp),
                    tint = when {
                        isLatest -> successColor()
                        isFailed -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                    }
                )
            }
        }

        // 检查结果提示
        val message = outcome?.userMessage()
        AnimatedVisibility(
            visible = message != null,
            enter = fadeIn() + slideInVertically(initialOffsetY = { -it / 2 }),
            exit = fadeOut()
        ) {
            Text(
                text = message ?: "",
                style = MaterialTheme.typography.labelSmall,
                color = if (outcome == UpdateCheckOutcome.FETCH_FAILED)
                    MaterialTheme.colorScheme.error
                else
                    successColor(),
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
}
