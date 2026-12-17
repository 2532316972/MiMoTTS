@file:OptIn(ExperimentalMaterial3Api::class)

package com.mimotts.ui.synthesis

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mimotts.MiMoTTSApplication
import com.mimotts.data.VoiceClone
import com.mimotts.data.VoiceItem
import com.mimotts.data.presetVoices
import com.mimotts.text.SynthesisText
import com.mimotts.ui.designsystem.SegmentedTabRow
import com.mimotts.ui.onboarding.GuideAnchor
import com.mimotts.ui.onboarding.GuideDemo
import com.mimotts.core.OnboardingPage
import com.mimotts.ui.onboarding.SYNTHESIS_GUIDE_STEPS
import com.mimotts.ui.onboarding.guideAnchor
import com.mimotts.ui.onboarding.guideTypeInto
import com.mimotts.ui.onboarding.rememberPageGuide
import kotlinx.coroutines.delay

enum class SynthesisMode(val displayName: String) {
    PRESET(SynthesisText.modePreset),
    VOICE_DESIGN(SynthesisText.modeVoiceDesign),
    VOICE_CLONE(SynthesisText.modeVoiceClone)
}

// 音色行演示的节拍：进这一步后先停一下让视线落到音色行，再开始滚
private const val GUIDE_VOICE_LEAD_IN_MS = 320L
// 每滚过一张音色停一拍，看得出「一张一张过去了」而不是一帧滑到底
private const val GUIDE_VOICE_STEP_PAUSE_MS = 260L
// 已经滚到头时不再空滚，直接跳过（见 play 里的说明）
private const val GUIDE_VOICE_MAX_STEPS = 3

@Composable
fun SynthesisContent(
    onNeedSetApiKey: () -> Unit = {},
    viewModel: SynthesisViewModel = viewModel(
        factory = SynthesisViewModel.factory(
            LocalContext.current.applicationContext as android.app.Application,
            (LocalContext.current.applicationContext as MiMoTTSApplication).ttsSynthesizer
        )
    )
) {
    val context = LocalContext.current

    val text by viewModel.text.collectAsState()
    val selectedMode by viewModel.selectedMode.collectAsState()
    val selectedVoiceIndex by viewModel.selectedVoiceIndex.collectAsState()
    val selectedCloneIndex by viewModel.selectedCloneIndex.collectAsState()
    val voiceDesignText by viewModel.voiceDesignText.collectAsState()
    val isPlaying by viewModel.isPlaying.collectAsState()
    val isSynthesizing by viewModel.isSynthesizing.collectAsState()
    val hasSynthesized by viewModel.hasSynthesized.collectAsState()
    val playbackProgress by viewModel.playbackProgress.collectAsState()
    val errorMessage by viewModel.errorMessage.collectAsState()
    val warningMessage by viewModel.warningMessage.collectAsState()
    val cloneVoices by viewModel.cloneVoices.collectAsState()

    LaunchedEffect(Unit) {
        while (true) {
            delay(100)
            viewModel.updatePlaybackProgress()
        }
    }

    // 引导演示：音色行真的滚、输入框真的打字。**不演「切模式」**——挖孔已圈出三个
    // chip，「能切」不需要演；而切了会把音色区变成描述输入框，下一步的滚动演示
    // 就没得滚了（真机反馈过）。模式切换的 handler 保留，供日后真有需要时使用。
    // ViewModel 的 update* 只改 StateFlow、不落盘，所以这里的演示天然没有副作用，
    // 但仍然要快照还原——引导走完后页面上留下的是用户自己原来的选择。
    var guideSnapMode by remember { mutableStateOf(SynthesisMode.PRESET) }
    var guideSnapVoice by remember { mutableStateOf(0) }
    var guideSnapText by remember { mutableStateOf("") }
    // 音色行的滚动状态提到这里：演示要真的把行滚起来，而 play 够不到
    // VoiceSelectionSection 内部的 rememberLazyListState
    val guideVoiceRowState = rememberLazyListState()
    rememberPageGuide(
        page = OnboardingPage.SYNTHESIS,
        steps = SYNTHESIS_GUIDE_STEPS,
        snapshot = {
            guideSnapMode = selectedMode
            guideSnapVoice = selectedVoiceIndex
            guideSnapText = text
        },
        restore = {
            viewModel.updateMode(guideSnapMode)
            viewModel.updateVoiceIndex(guideSnapVoice)
            viewModel.updateText(guideSnapText)
        },
        play = { demo ->
            when (demo) {
                is GuideDemo.SelectTab -> {
                    viewModel.updateMode(
                        when (demo.target) {
                            "文字设计" -> SynthesisMode.VOICE_DESIGN
                            "音色克隆" -> SynthesisMode.VOICE_CLONE
                            else -> SynthesisMode.PRESET
                        }
                    )
                }
                is GuideDemo.ScrollCarousel -> {
                    // 只改下标是「静默换选中」，行不会动——用户看不出这里能滚。
                    // 真机反馈过：这一步看起来什么都没发生（选中框本来就在第一张）。
                    // 所以要**真的把行滚起来**：从当前位置往后滚几张再滚回来，
                    // 滚完仍停回演示该停的位置（demo.index），不改变用户的最终选择。
                    // 注意这里**不 launch**：play 本身就在 GuideDemoRunner 的 job 里跑，
                    // 换步 / 还原时那个 job 会被 cancel，滚动动画跟着一起停；
                    // 自己再起一个 scope 的话，上一步的滚动会演到下一步里去
                    // 前置状态：只有「预置」模式下才有这一排音色卡（另两个模式下
                    // 音色区分别变成描述输入框和克隆列表）。用户回播时可能正停在
                    // 文字设计 / 音色克隆上，那样这一行根本不组合，滚动就演给了空气。
                    // 这里不是「演示切模式」，是**把演示要用的界面摆出来**，
                    // 引导结束由 restore 还原（文案照讲，不讲模式切换本身）。
                    if (selectedMode != SynthesisMode.PRESET) {
                        viewModel.updateMode(SynthesisMode.PRESET)
                        // 等重组把 LazyRow 挂上，否则下面 scrollToItem 作用在一个没接上的 state
                        delay(GUIDE_VOICE_LEAD_IN_MS)
                    }
                    delay(GUIDE_VOICE_LEAD_IN_MS)
                    // 起点先归零，保证「已经停在第 1 张」时也有得滚
                    guideVoiceRowState.scrollToItem(0)
                    val last = (viewModel.voices.size - 1).coerceAtLeast(0)
                    // 音色不够多就按实际张数滚，别空滚到不存在的下标
                    val span = minOf(last, GUIDE_VOICE_MAX_STEPS)
                    if (span > 0) {
                        for (i in 1..span) {
                            guideVoiceRowState.animateScrollToItem(i)
                            delay(GUIDE_VOICE_STEP_PAUSE_MS)
                        }
                        guideVoiceRowState.animateScrollToItem(0)
                        delay(GUIDE_VOICE_STEP_PAUSE_MS)
                    }
                    viewModel.updateVoiceIndex(demo.index.coerceIn(0, last))
                    // 选中项可能在可视区外（窗口很窄时），滚回它并留出前一张做参照
                    if (last > 0) {
                        guideVoiceRowState.animateScrollToItem(demo.index.coerceIn(0, last))
                    }
                }
                is GuideDemo.TypeText -> {
                    // 已经有内容就不重打：引导是「教怎么写」，不是「替用户清空重写」。
                    // 真机反馈过——用户填了半句，演示把整段冲掉换成示例文字。
                    if (viewModel.text.value.isBlank()) {
                        guideTypeInto(demo.text) { viewModel.updateText(it) }
                    }
                }
                else -> Unit
            }
        }
    )

    LaunchedEffect(errorMessage) {
        errorMessage?.let { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            viewModel.clearError()
        }
    }

    LaunchedEffect(warningMessage) {
        warningMessage?.let { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            viewModel.clearWarning()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .navigationBarsPadding(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f)
                    .padding(horizontal = 20.dp),
            ) {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = SynthesisText.title,
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.5).sp
                    ),
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = SynthesisText.subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(20.dp))

                LazyColumn(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    item {
                        SynthesisModeSection(
                            selectedMode = selectedMode,
                            onModeSelected = { viewModel.updateMode(it) }
                        )
                    }
                    item {
                        VoiceSelectionSection(
                            selectedMode = selectedMode,
                            voices = viewModel.voices,
                            selectedVoiceIndex = selectedVoiceIndex,
                            cloneVoices = cloneVoices,
                            selectedCloneIndex = selectedCloneIndex,
                            voiceDesignText = voiceDesignText,
                            onVoiceIndexSelected = { viewModel.updateVoiceIndex(it) },
                            onCloneIndexSelected = { viewModel.updateCloneIndex(it) },
                            onVoiceDesignTextChange = { viewModel.updateVoiceDesignText(it) },
                            voiceRowState = guideVoiceRowState,
                            modifier = Modifier.guideAnchor(GuideAnchor.SYN_VOICE)
                        )
                    }
                    item {
                        TextInputSection(
                            text = text,
                            onTextChange = { viewModel.updateText(it) },
                            modifier = Modifier.guideAnchor(GuideAnchor.SYN_TEXT)
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = hasSynthesized,
                enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
                exit = slideOutVertically(targetOffsetY = { it }) + fadeOut()
            ) {
                PlaybackControlsSection(
                    voiceName = viewModel.getCurrentVoiceName(),
                    isSynthesizing = isSynthesizing,
                    isPlaying = isPlaying,
                    playbackProgress = playbackProgress,
                    currentPosition = viewModel.getCurrentPosition(),
                    duration = viewModel.getDuration(),
                    onTogglePlayback = { viewModel.togglePlayback() },
                    onSeek = { viewModel.seekTo(it) },
                    onDownload = { viewModel.downloadAudio() }
                )
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 4.dp
            ) {
                Button(
                    onClick = { viewModel.synthesizeAndPlay(onNeedSetApiKey) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .guideAnchor(GuideAnchor.SYN_BUTTON)
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                        .height(52.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    enabled = text.isNotBlank() && !isSynthesizing
                ) {
                    if (isSynthesizing) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(SynthesisText.synthesizing, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))
                    } else {
                        Icon(Icons.Default.Mic, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(SynthesisText.synthesizeButton, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))
                    }
                }
            }
        }
    }
}

// ---- 子模块 ----

@Composable
private fun SynthesisModeSection(
    selectedMode: SynthesisMode,
    onModeSelected: (SynthesisMode) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(SynthesisText.sectionMode, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.onSurfaceVariant)
        // 公告弹窗同款分段控件：整条灰底 + 蓝色滑块弹簧平移（MediumBouncy 回弹）。
        // 锚点仍挂在整块上：三个模式是一个功能单元，按格拆框用户看不出这是一排选项
        SegmentedTabRow(
            tabs = SynthesisMode.entries.map { it.displayName },
            selectedTab = SynthesisMode.entries.indexOf(selectedMode).coerceAtLeast(0),
            onTabSelected = { index -> onModeSelected(SynthesisMode.entries[index]) },
            modifier = Modifier.fillMaxWidth().guideAnchor(GuideAnchor.SYN_MODE_PRESET)
        )
    }
}

@Composable
private fun VoiceSelectionSection(
    selectedMode: SynthesisMode,
    voices: List<VoiceItem>,
    selectedVoiceIndex: Int,
    cloneVoices: List<VoiceClone>,
    selectedCloneIndex: Int,
    voiceDesignText: String,
    onVoiceIndexSelected: (Int) -> Unit,
    onCloneIndexSelected: (Int) -> Unit,
    onVoiceDesignTextChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    voiceRowState: LazyListState = rememberLazyListState()
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(SynthesisText.sectionVoice, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.onSurfaceVariant)
        when (selectedMode) {
            SynthesisMode.PRESET -> {
                // state 由外层传入：引导演示要真的把这一行滚起来（见 play 里的 ScrollCarousel）
                LazyRow(state = voiceRowState, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(voices) { index, voice ->
                        VoiceChip(
                            label = voice.displayName,
                            avatarText = voice.avatarText,
                            avatarColor = voice.avatarColor,
                            accent = MaterialTheme.colorScheme.primary,
                            accentContainer = MaterialTheme.colorScheme.primaryContainer,
                            onAccentContainer = MaterialTheme.colorScheme.onPrimaryContainer,
                            isSelected = index == selectedVoiceIndex,
                            onClick = { onVoiceIndexSelected(index) }
                        )
                    }
                }
            }
            SynthesisMode.VOICE_DESIGN -> {
                OutlinedTextField(
                    value = voiceDesignText,
                    onValueChange = onVoiceDesignTextChange,
                    placeholder = { Text(SynthesisText.voiceDesignHint, style = MaterialTheme.typography.bodyMedium) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    minLines = 2, maxLines = 3,
                    colors = OutlinedTextFieldDefaults.colors(
                        unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                    )
                )
            }
            SynthesisMode.VOICE_CLONE -> {
                if (cloneVoices.isEmpty()) {
                    Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)) {
                        Text(SynthesisText.cloneVoicesEmpty, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp), textAlign = TextAlign.Center)
                    }
                } else {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        itemsIndexed(cloneVoices) { index, clone ->
                            VoiceChip(
                                label = clone.name,
                                avatarText = clone.name.first().toString(),
                                avatarColor = MaterialTheme.colorScheme.tertiary,
                                accent = MaterialTheme.colorScheme.tertiary,
                                accentContainer = MaterialTheme.colorScheme.tertiaryContainer,
                                onAccentContainer = MaterialTheme.colorScheme.onTertiaryContainer,
                                isSelected = index == selectedCloneIndex,
                                onClick = { onCloneIndexSelected(index) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TextInputSection(
    text: String,
    onTextChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(SynthesisText.sectionText, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (text.isNotEmpty()) {
                Text(SynthesisText.charCount(text.length), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f))
            }
        }
        OutlinedTextField(
            value = text,
            onValueChange = onTextChange,
            placeholder = { Text(SynthesisText.textHint, style = MaterialTheme.typography.bodyMedium) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
            )
        )
    }
}

@Composable
private fun PlaybackControlsSection(
    voiceName: String,
    isSynthesizing: Boolean,
    isPlaying: Boolean,
    playbackProgress: Float,
    currentPosition: Int,
    duration: Int,
    onTogglePlayback: () -> Unit,
    onSeek: (Float) -> Unit,
    onDownload: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 8.dp,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp))
                        .background(Brush.linearGradient(listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)))),
                    contentAlignment = Alignment.Center
                ) {
                    Text(voiceName.first().toString(), style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    // 状态文本切换：旧文案向上滑出、新文案从下滑入（方向跟状态推进一致）
                    AnimatedContent(
                        targetState = when {
                            isSynthesizing -> SynthesisText.playbackSynthesizing
                            isPlaying -> SynthesisText.playbackPlaying
                            playbackProgress >= 1f -> SynthesisText.playbackDone
                            else -> SynthesisText.playbackPaused
                        },
                        transitionSpec = {
                            (slideInVertically(tween(180)) { it / 2 } + fadeIn(tween(180))) togetherWith
                                (slideOutVertically(tween(140)) { -it / 2 } + fadeOut(tween(140)))
                        },
                        label = "playbackStateText",
                    ) { stateText ->
                        Text(
                            text = stateText,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(voiceName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDownload, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Download, contentDescription = SynthesisText.cdDownload, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                    }
                    IconButton(
                        onClick = { if (!isSynthesizing) onTogglePlayback() },
                        modifier = Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary)
                    ) {
                        // 播放/暂停图标切换：旧图标缩小淡出、新图标放大淡入，替代硬切
                        AnimatedContent(
                            targetState = isPlaying,
                            transitionSpec = {
                                (scaleIn(tween(160), initialScale = 0.6f) + fadeIn(tween(160))) togetherWith
                                    (scaleOut(tween(120), targetScale = 0.6f) + fadeOut(tween(120)))
                            },
                            label = "playPauseIcon",
                        ) { playing ->
                            Icon(
                                if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (playing) SynthesisText.cdPause else SynthesisText.cdPlay,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(formatTime(currentPosition), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Slider(
                    value = playbackProgress,
                    onValueChange = onSeek,
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(thumbColor = MaterialTheme.colorScheme.primary, activeTrackColor = MaterialTheme.colorScheme.primary, inactiveTrackColor = MaterialTheme.colorScheme.outlineVariant)
                )
                Text(formatTime(duration), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** 毫秒格式化为 m:ss，满 1 小时为 h:mm:ss；负值（如拿不到时长时的 -1）一律按 0 处理。 */
internal fun formatTime(ms: Int): String {
    val totalSeconds = (ms / 1000).coerceAtLeast(0)
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}

// ---- 可复用组件 ----

// SynthesisModeChip 已删除：合成模式切换改用公告弹窗同款 SegmentedTabRow（见 SynthesisModeSection），
// 没有其它调用方，不留死代码。

/**
 * 音色胶囊（预设与克隆共用一个结构）。
 *
 * 两种音色的差异只在配色与头像内容：预设走 primary 系 + 数据自带的头像色/字，
 * 克隆走 tertiary 系 + 名字首字做头像，由调用方把这三组决定传进来。
 */
@Composable
private fun VoiceChip(
    label: String,
    avatarText: String,
    avatarColor: Color,
    accent: Color,
    accentContainer: Color,
    onAccentContainer: Color,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val borderWidth by animateFloatAsState(targetValue = if (isSelected) 2.dp.value else 0.dp.value, animationSpec = tween(200), label = "voiceBorder")

    Surface(
        modifier = Modifier.clip(RoundedCornerShape(14.dp))
            .width(96.dp)
            .then(if (isSelected) Modifier.border(borderWidth.dp, accent, RoundedCornerShape(14.dp)) else Modifier.border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp)))
            .clickable(onClick = onClick),
        color = if (isSelected) accentContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        shape = RoundedCornerShape(14.dp)
    ) {
        Row(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.size(28.dp).clip(CircleShape).background(avatarColor), contentAlignment = Alignment.Center) {
                Text(avatarText, color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
            }
            Spacer(modifier = Modifier.width(8.dp))
            // 名字独占剩余宽度：胶囊固定 96dp，长名（如「御姐-慵懒版」）自动省略号截断
            Text(label, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium), color = if (isSelected) onAccentContainer else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
