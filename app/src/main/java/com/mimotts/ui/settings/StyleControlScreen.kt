package com.mimotts.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import android.widget.Toast
import com.mimotts.MiMoTTSApplication
import com.mimotts.core.BuiltInStyleResetter
import com.mimotts.core.ConfigManager
import com.mimotts.core.DebouncedStyleSaver
import com.mimotts.core.DirectorFields
import com.mimotts.core.DirectorFieldsParser
import com.mimotts.core.PerVoiceStyleConfig
import com.mimotts.core.VoiceCloneManager
import com.mimotts.core.VoiceDisplayNameResolver
import com.mimotts.text.CommonText
import com.mimotts.text.SettingsText
import com.mimotts.ui.designsystem.AppBadge
import com.mimotts.ui.designsystem.AppCard
import com.mimotts.ui.designsystem.SectionLabel
import kotlinx.coroutines.launch

private fun buildDirectorInstruction(fields: DirectorFields): String = fields.buildInstruction()

private enum class StyleMode(
    val label: String,
    val icon: ImageVector,
    val tagline: String
) {
    NATURAL(SettingsText.styleModeNatural, Icons.Default.Translate, SettingsText.styleModeNaturalTagline),
    TAG(SettingsText.styleModeTag, Icons.Default.AutoAwesome, SettingsText.styleModeTagTagline),
    DIRECTOR(SettingsText.styleModeDirector, Icons.Default.RecordVoiceOver, SettingsText.styleModeDirectorTagline)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StyleControlScreen(
    onBackClick: () -> Unit = {}
) {
    val context = LocalContext.current
    val app = remember { context.applicationContext as MiMoTTSApplication }
    val configManager = remember { app.configManager }
    val perVoiceStyle = remember { app.perVoiceStyleManager }
    // 写入不能跟随页面生命周期：退出页面会取消协程，最后几个字就丢了
    val saver = remember { DebouncedStyleSaver(app.writeScope, perVoiceStyle) }
    val scope = rememberCoroutineScope()

    // 热快照：首帧即真值，进风格页时不会先按「未选择音色」画一帧再跳
    val uiConfig by configManager.uiSnapshot.collectAsState()
    val styleControlEnabled: Boolean? = uiConfig.styleControlEnabled
    val currentVoiceId: String? = uiConfig.selectedVoice.ifEmpty { null }
    val voiceCloneManager = remember { VoiceCloneManager.getInstance(context) }
    val voiceDisplayName = remember(currentVoiceId) {
        currentVoiceId?.let {
            VoiceDisplayNameResolver.resolve(it) { voiceCloneManager.getClone(it) }
        }
    }

    val resetter = remember { BuiltInStyleResetter(voiceCloneManager, perVoiceStyle) }
    val isBuiltInVoice = remember(currentVoiceId) {
        currentVoiceId?.let { voiceCloneManager.isBuiltInVoice(it) } ?: false
    }

    // 输入态不挂配置 key：delegate 在页面生命周期内稳定，退出时 onDispose 捕获的草稿才是最新值
    var instructionInput by remember { mutableStateOf("") }
    var tagInput by remember { mutableStateOf("") }
    var directorFields by remember { mutableStateOf(DirectorFields()) }

    var voiceStyleScope by remember { mutableStateOf(PerVoiceStyleConfig.SCOPE_ALL) }
    var selectedMode by remember { mutableIntStateOf(0) }

    suspend fun reloadSnapshot() {
        val id = currentVoiceId ?: return
        val snap = perVoiceStyle.styleSnapshot(id)
        voiceStyleScope = snap.styleScope
        selectedMode = snap.styleMode
        // 自然语言与导演各自独立保存：切模式不搬运、不清空，界面显示的就是实际下发的
        instructionInput = snap.styleInstruction
        tagInput = snap.styleTag
        directorFields = DirectorFieldsParser.parse(snap.styleDirector.trim()) ?: DirectorFields()
    }

    LaunchedEffect(currentVoiceId) {
        reloadSnapshot()
    }

    var expandedStates by rememberSaveable { mutableStateOf(setOf(0)) }

    fun currentDraft() = PerVoiceStyleConfig.StyleSnapshot(
        styleInstruction = instructionInput,
        styleDirector = buildDirectorInstruction(directorFields),
        styleTag = tagInput,
        styleScope = voiceStyleScope,
        styleMode = selectedMode,
    )

    /** 合并短时间内的连续编辑；退出页面前用 [flushDraft] 兜底 */
    fun saveDraft() {
        val id = currentVoiceId ?: return
        saver.schedule(id, currentDraft())
    }

    fun flushDraft() {
        val id = currentVoiceId ?: return
        saver.flush(id, currentDraft())
    }

    DisposableEffect(currentVoiceId) {
        // 捕获进入时的音色：切换音色（或退出页面）前把旧音色的草稿落盘，避免丢字
        val voiceIdAtEntry = currentVoiceId
        onDispose {
            if (voiceIdAtEntry != null) saver.flush(voiceIdAtEntry, currentDraft())
        }
    }

    // 页面级返回已收编到 MainActivity 中央预测式返回处理器（跟手转场）；
    // 草稿落盘由上方 DisposableEffect(currentVoiceId) 的 onDispose 兜底

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(SettingsText.styleTitle) },
                navigationIcon = {
                    IconButton(onClick = { flushDraft(); onBackClick() }) {
                        Icon(Icons.Default.ArrowBack, contentDescription = CommonText.back)
                    }
                },
                actions = {
                    if (isBuiltInVoice) {
                        IconButton(onClick = {
                            scope.launch {
                                val id = currentVoiceId ?: return@launch
                                if (resetter.reset(id)) {
                                    reloadSnapshot()
                                    Toast.makeText(context, SettingsText.toastBuiltInStyleRestored, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }) {
                            Icon(
                                imageVector = Icons.Default.RestartAlt,
                                contentDescription = SettingsText.cdResetBuiltInStyle
                            )
                        }
                    }
                    IconButton(onClick = {
                        val intent = Intent(
                            Intent.ACTION_VIEW,
                            Uri.parse("https://mimo.mi.com/docs/zh-CN/quick-start/usage-guide/audio/speech-synthesis-v2.5?target=自然语言控制")
                        )
                        context.startActivity(intent)
                    }) {
                        Icon(
                            imageVector = Icons.Default.HelpOutline,
                            contentDescription = SettingsText.cdUsageHelp
                        )
                    }
                }
            )
        }
    ) { paddingValues ->
        if (styleControlEnabled == null) return@Scaffold

        Box(modifier = Modifier.fillMaxSize().padding(paddingValues)) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 48.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Spacer(modifier = Modifier.height(4.dp))

                // 总开关关闭时必须明确告知：否则用户以为「保存成功」就生效了，实际白配
                if (styleControlEnabled == false) {
                    GlobalSwitchOffHint()
                }

                SectionLabel(SettingsText.sectionControlMode)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    StyleMode.entries.forEachIndexed { index, mode ->
                        ModeCard(
                            mode = mode,
                            selected = selectedMode == index,
                            onClick = {
                                selectedMode = index
                                saveDraft()
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                when (selectedMode) {
                    0 -> InputCard(
                        marker = SettingsText.markerInstruction,
                        placeholder = SettingsText.placeholderInstruction,
                        value = instructionInput,
                        onValueChange = {
                            instructionInput = it
                            saveDraft()
                        },
                        expanded = true,
                        onExpandChange = {},
                        showFullscreen = true
                    )
                    1 -> InputCard(
                        marker = SettingsText.markerTag,
                        placeholder = SettingsText.placeholderTag,
                        value = tagInput,
                        onValueChange = {
                            tagInput = it
                            saveDraft()
                        },
                        expanded = true,
                        onExpandChange = {},
                        showFullscreen = true
                    )
                    2 -> {
                        val fields = listOf(
                            Triple(SettingsText.directorCharacter, SettingsText.directorCharacterHint, directorFields.character),
                            Triple(SettingsText.directorScene, SettingsText.directorSceneHint, directorFields.scene),
                            Triple(SettingsText.directorDirection, SettingsText.directorDirectionHint, directorFields.direction)
                        )
                        fields.forEachIndexed { index, (marker, placeholder, value) ->
                            val isExpanded = index in expandedStates
                            InputCard(
                                marker = marker,
                                placeholder = placeholder,
                                value = value,
                                onValueChange = { v ->
                                    directorFields = when (index) {
                                        0 -> directorFields.copy(character = v)
                                        1 -> directorFields.copy(scene = v)
                                        else -> directorFields.copy(direction = v)
                                    }
                                    saveDraft()
                                },
                                expanded = isExpanded,
                                onExpandChange = { expand ->
                                    expandedStates = if (expand) expandedStates + index
                                    else expandedStates - index
                                },
                                showFullscreen = true
                            )
                        }
                    }
                }

                SectionLabel(SettingsText.sectionScope)
                ScopeSegmentedControl(
                    selected = voiceStyleScope,
                    onSelect = {
                        voiceStyleScope = it
                        saveDraft()
                    }
                )

                Spacer(modifier = Modifier.height(4.dp))
            }

            if (voiceDisplayName != null) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(bottom = 8.dp),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.RecordVoiceOver,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = voiceDisplayName,
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 全局风格总开关关闭时的醒目提示。
 *
 * 此前页面在关闭状态下照常渲染、照常可写，用户保存后以为生效，实际朗读时什么都没应用。
 */
@Composable
private fun GlobalSwitchOffHint() {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Default.HelpOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = SettingsText.globalSwitchOffHint,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
        }
    }
}

@Composable
private fun ModeCard(
    mode: StyleMode,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val borderColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
        label = "border"
    )
    val bgAlpha by animateFloatAsState(
        targetValue = if (selected) 0.08f else 0f,
        label = "bg"
    )

    Surface(
        modifier = modifier,
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.primary.copy(alpha = bgAlpha),
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier.size(36.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = mode.icon,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = if (selected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = mode.label,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = mode.tagline,
                fontSize = 10.sp,
                lineHeight = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 2,
                minLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun InputCard(
    marker: String,
    placeholder: String,
    value: String,
    onValueChange: (String) -> Unit,
    expanded: Boolean,
    onExpandChange: (Boolean) -> Unit,
    showFullscreen: Boolean = false
) {
    val primary = MaterialTheme.colorScheme.primary
    var showFullscreenDialog by rememberSaveable { mutableStateOf(false) }

    AppCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onExpandChange(!expanded) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(3.dp, 20.dp)
                        .clip(RoundedCornerShape(1.5.dp))
                        .background(primary.copy(alpha = 0.4f))
                )
                Text(
                    text = SettingsText.cardMarker(marker),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                    color = primary
                )
                if (value.isNotEmpty() && !expanded) {
                    Text(
                        text = value.take(30) + if (value.length > 30) "…" else "",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }
                if (showFullscreen && expanded && value.isNotEmpty()) {
                    Icon(
                        imageVector = Icons.Default.Fullscreen,
                        contentDescription = SettingsText.cdFullscreenEdit,
                        modifier = Modifier
                            .size(18.dp)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { showFullscreenDialog = true }
                            ),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = Icons.Default.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier
                        .size(18.dp)
                        .graphicsLayer(rotationZ = if (expanded) 180f else 0f),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (expanded) {
                Column(modifier = Modifier.padding(start = 24.dp, end = 14.dp, bottom = 12.dp)) {
                    OutlinedTextField(
                        value = value,
                        onValueChange = onValueChange,
                        placeholder = { Text(placeholder, fontSize = 13.sp) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 120.dp),
                        maxLines = 4,
                        shape = RoundedCornerShape(8.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = primary.copy(alpha = 0.4f),
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f),
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                        ),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp)
                    )
                }
            }
        }
    }

    if (showFullscreenDialog) {
        FullscreenEditDialog(
            title = SettingsText.editTitle(marker),
            value = value,
            onValueChange = onValueChange,
            placeholder = placeholder,
            onDismiss = { showFullscreenDialog = false }
        )
    }
}

@Composable
private fun FullscreenEditDialog(
    title: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    onDismiss: () -> Unit
) {
    var localValue by rememberSaveable { mutableStateOf(value) }

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        shape = RoundedCornerShape(16.dp),
        title = {
            Text(
                text = title,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxSize()) {
                OutlinedTextField(
                    value = localValue,
                    onValueChange = { localValue = it },
                    placeholder = { Text(placeholder, fontSize = 14.sp) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f),
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f),
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                    ),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 22.sp)
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onValueChange(localValue)
                onDismiss()
            }) {
                Text(CommonText.confirm)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(CommonText.cancel)
            }
        }
    )
}

@Composable
private fun ScopeSegmentedControl(
    selected: String,
    onSelect: (String) -> Unit
) {
    // 取值统一引用常量：手写字串拼错时编译器不会报错，只会让风格静默失效
    val segments = listOf(
        PerVoiceStyleConfig.SCOPE_ALL to SettingsText.scopeAll,
        PerVoiceStyleConfig.SCOPE_HTTP_ONLY to SettingsText.scopeHttpOnly,
        PerVoiceStyleConfig.SCOPE_APP_ONLY to SettingsText.scopeAppOnly
    )

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp)
        ) {
            segments.forEach { (key, label) ->
                val isSelected = selected == key
                val bg by animateColorAsState(
                    targetValue = if (isSelected) MaterialTheme.colorScheme.surface
                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0f),
                    label = "segBg"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(bg)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { onSelect(key) }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        fontSize = 13.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isSelected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}
