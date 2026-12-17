package com.mimotts.ui.settings

import com.mimotts.BuildConfig

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Cached
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Headset
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.SpatialAudio
import androidx.compose.material.icons.filled.SettingsBackupRestore
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.DisposableEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimotts.MiMoTTSApplication
import com.mimotts.core.ConfigManager
import com.mimotts.core.LogManager
import com.mimotts.text.CommonText
import com.mimotts.text.SettingsText
import com.mimotts.ui.designsystem.AppCard
import com.mimotts.ui.designsystem.FormCard
import com.mimotts.ui.designsystem.IconRow
import com.mimotts.ui.designsystem.PrimaryButton
import com.mimotts.ui.onboarding.GuideAnchor
import com.mimotts.ui.onboarding.GuideDemo
import com.mimotts.core.OnboardingPage
import com.mimotts.ui.onboarding.GuideReplayCard
import com.mimotts.ui.onboarding.ONBOARDING_GUIDE_ENABLED
import com.mimotts.ui.onboarding.SETTINGS_GUIDE_STEPS
import com.mimotts.ui.onboarding.guideAnchor
import com.mimotts.ui.onboarding.guideTypeInto
import com.mimotts.ui.onboarding.rememberPageGuide
import com.mimotts.ui.preview.theme.warningColor
import kotlinx.coroutines.launch

/**
 * 设置页「听书背景音」入口卡的显隐开关：**跟随构建类型**——debug 包显示、
 * release 包隐藏。「调试模式」「段落历史上下文」「合成结果缓存」三张卡已成熟，
 * 两种包都显示（不再受本开关控制）。
 *
 * 「系统 TTS」页已于 2026-11 整体删除：它唯一的持久化配置是「系统朗读固定哪个
 * 音色」，而默认行为（跟随首页选中 → 兜底冰糖）本来就是对的，克隆音色照样能经
 * 首页选中被系统朗读使用。引擎本身仍在 Manifest 注册可用，只是不再有应用内页面。
 *
 * 只隐藏设置页入口，底层功能保留：听书背景音仍按已存配置工作。需要临时在 release
 * 包上验证这张卡时，把赋值改成 true 即可。
 *
 * 不能写成 `const val`：BuildConfig.DEBUG 不是 Kotlin 编译期常量。
 */
val EXPERIMENTAL_SETTINGS_ENABLED = BuildConfig.DEBUG

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBackClick: () -> Unit = {},
    onLogClick: () -> Unit = {},
    onAboutClick: () -> Unit = {},
    onBackgroundAudioClick: () -> Unit = {},
    onStyleControlClick: () -> Unit = {},
    onStorageClick: () -> Unit = {},
    onBackupRestoreClick: () -> Unit = {},
    /** 「新手引导」卡重放：切到目标页面（由 MainActivity 决定 tab / 二级页） */
    onGuideReplayNavigate: (OnboardingPage) -> Unit = {}
) {
    val context = LocalContext.current
    val configManager = remember { (context.applicationContext as MiMoTTSApplication).configManager }
    val scope = rememberCoroutineScope()

    // 页面级返回已收编到 MainActivity 中央预测式返回处理器（跟手转场）

    // 界面配置走**热**快照：StateFlow 首帧即真值。
    // 旧写法是冷 Flow + collectAsState(initial = null)，每次进设置页首帧都是 null，
    // 要等 DataStore 读回来才渲染内容（或者先画一帧默认值再跳）——两种都闪。
    val uiConfig by configManager.uiSnapshot.collectAsState()
    val apiKey = uiConfig.apiKey
    val apiUrl = uiConfig.apiUrl
    val debugMode = uiConfig.debugMode
    val historyContextEnabled = uiConfig.historyContextEnabled
    val styleControlEnabled = uiConfig.styleControlEnabled
    val paragraphPauseDuration = uiConfig.paragraphPauseDuration
    val resultCacheEnabled = uiConfig.synthesisResultCacheEnabled
    val prefetchContentCacheLimit = uiConfig.prefetchContentCacheLimit
    val backgroundAudioEnabled = uiConfig.backgroundAudioEnabled
    val themeDark = uiConfig.themeDark

    Scaffold(
        topBar = {
            // 顶栏背景自己画、M3 容器色固定透明——这是「切换深浅主题时闪一下」的真正原因：
            // material3 1.1.2 的 TopAppBar 内部把容器色做成了
            // animateColorAsState(spring(StiffnessMediumLow))（AppBar.kt:1049-1052），
            // 只要容器色的目标值随主题变化，背景就会花 ~0.2s 渐变过去；而标题/图标颜色是
            // 瞬时切换的，于是中间几帧出现「半旧色的顶栏 + 新色的文字」。
            // 让容器色恒为透明后该动画的目标值不再变化（不会启动动画），背景改由这里的
            // Modifier.background 直接绘制，跟页面其余部分同一帧换色；不重建节点，
            // ripple、内部状态都保留。
            val topBarColor = MaterialTheme.colorScheme.surface
            TopAppBar(
                modifier = Modifier.background(topBarColor),
                title = { Text(SettingsText.pageTitle) },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(
                            imageVector = Icons.Default.ArrowBack,
                            contentDescription = CommonText.back
                        )
                    }
                },
                // 右上角浅色/深色主题切换：切换后整个应用带一段颜色过渡换肤
                actions = {
                    if (themeDark != null) {
                        val isDark = themeDark == true                        // 图标用「月亮 / 太阳」一对：显示的是「点下去会变成什么」——
                        // 浅色时显示月亮（点它进深色），深色时显示太阳。
                        // 两个图标**接力**而不是交叉淡化：旧图标先缩到 0，新图标再从 0 长出。
                        // 同时在场那版实测在中段会出现「月牙套日轮」的重影（10 倍慢放逐帧可见），
                        // 缩到 0 再接力就干净，总时长仍与整屏颜色过渡（ThemeTransitionMillis）同量级。
                        IconButton(
                            onClick = { scope.launch { configManager.setThemeDark(!isDark) } }
                        ) {
                            AnimatedContent(
                                targetState = isDark,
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
                                label = "theme-icon"
                            ) { dark ->
                                Icon(
                                    imageVector = if (dark) Icons.Default.LightMode else Icons.Default.DarkMode,
                                    contentDescription = if (dark) SettingsText.themeSwitchToLight else SettingsText.themeSwitchToDark,
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                },
                // 内容色显式给出：容器色是透明的，contentColorFor(透明) 解析不出内容色
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    scrolledContainerColor = Color.Transparent,
                    navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
            )
        }
    ) { paddingValues ->
        if (themeDark == null) return@Scaffold

        var apiKeyInput by remember(apiKey) { mutableStateOf(apiKey) }
        var apiUrlInput by remember(apiUrl) { mutableStateOf(apiUrl) }
        // 段落间隔的输入态**不挂配置 key**：旧实现是 remember(paragraphPauseDuration)，
        // 而每敲一个键就写一次配置，写入回流又把这个 remember 重置成钳位后的值——
        // 连打「500」会被 5→50 的中间回流打断，输 30000 会当场跳成 3000。
        // 现在只在进入页面时取一次初值，失焦或按完成时才提交，并把钳位后的实际值写回框里。
        var paragraphPauseInput by remember { mutableStateOf(paragraphPauseDuration.toString()) }
        // 「预制正文缓存」章数输入态同样不挂配置 key（理由同上）
        var prefetchContentInput by remember { mutableStateOf(prefetchContentCacheLimit.toString()) }
        val focusManager = LocalFocusManager.current

        // 离开页面兜底提交用的独立 scope：页面自己的 scope 在 onDispose 里已被取消，
        // 兜底提交不能用它；只在输入与配置不一致时才写，避免空跑。
        val commitScope = remember { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
        val lastCommittedPause = remember { mutableStateOf(paragraphPauseDuration) }
        val lastCommittedContentLimit = remember { mutableStateOf(prefetchContentCacheLimit) }

        fun commitParagraphPause() {
            val ms = (paragraphPauseInput.toIntOrNull() ?: 0).coerceIn(0, 3000)
            paragraphPauseInput = ms.toString()
            lastCommittedPause.value = ms
            commitScope.launch { configManager.setParagraphPauseDuration(ms) }
        }

        fun commitPrefetchContentLimit() {
            val limit = (prefetchContentInput.toIntOrNull() ?: 0).coerceIn(0, 99)
            prefetchContentInput = limit.toString()
            lastCommittedContentLimit.value = limit
            commitScope.launch { configManager.setPrefetchContentCacheLimit(limit) }
        }

        DisposableEffect(Unit) {
            onDispose {
                val ms = (paragraphPauseInput.toIntOrNull() ?: 0).coerceIn(0, 3000)
                if (ms != lastCommittedPause.value) {
                    commitScope.launch { configManager.setParagraphPauseDuration(ms) }
                }
                val limit = (prefetchContentInput.toIntOrNull() ?: 0).coerceIn(0, 99)
                if (limit != lastCommittedContentLimit.value) {
                    commitScope.launch { configManager.setPrefetchContentCacheLimit(limit) }
                }
            }
        }
        var saved by remember { mutableStateOf(false) }

        // 引导演示：给 API Key 输入框逐字打入示例（不点保存就不会落盘）。
        // **已经填了内容就不演打字**：用户可能真把自己的 Key 填在这儿了，
        // 演示把它冲成 sk-xxxx 再还回去，中间那一秒等于把用户的 Key 显示在屏幕上
        // （而且掩盖了「这是你填的」这个事实）。文案讲得清，演示不必抢戏。
        val guideSnapApiKey = remember { mutableStateOf("") }
        rememberPageGuide(
            page = OnboardingPage.SETTINGS,
            steps = SETTINGS_GUIDE_STEPS,
            snapshot = { guideSnapApiKey.value = apiKeyInput },
            restore = { apiKeyInput = guideSnapApiKey.value },
            play = { demo ->
                if (demo is GuideDemo.TypeText && apiKeyInput.isBlank()) {
                    guideTypeInto(demo.text) { apiKeyInput = it }
                }
            }
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(16.dp)
                .verticalScroll(rememberScrollState())
        ) {
            FormCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .guideAnchor(GuideAnchor.SETTINGS_API)
            ) {
                Text(
                    text = SettingsText.apiCardTitle,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground
                )

                Spacer(modifier = Modifier.height(16.dp))

                OutlinedTextField(
                    value = apiKeyInput,
                    onValueChange = { apiKeyInput = it; saved = false },
                    label = { Text("API Key") },
                    modifier = Modifier.fillMaxWidth(),
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp)
                )

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = apiUrlInput,
                    onValueChange = { apiUrlInput = it; saved = false },
                    label = { Text(SettingsText.apiUrlLabel) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp)
                )

                Spacer(modifier = Modifier.height(16.dp))

                PrimaryButton(
                    text = if (saved) SettingsText.apiSaved else SettingsText.apiSave,
                    onClick = {
                        scope.launch {
                            // setApiKey/setApiUrl 内部已清洗（去换行与首尾空白），
                            // 这里保持原样传值即可，界面显示的仍是用户输入的内容
                            configManager.setApiKey(apiKeyInput)
                            configManager.setApiUrl(apiUrlInput)
                            saved = true
                        }
                    }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // 调试模式开关
            AppCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .guideAnchor(GuideAnchor.SETTINGS_DEBUG)
            ) {
                IconRow(
                    icon = Icons.Default.BugReport,
                    title = SettingsText.debugTitle,
                    description = SettingsText.debugDescription,
                    containerColor = if (debugMode)
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
                    else
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    iconColor = if (debugMode)
                        MaterialTheme.colorScheme.primary
                    else
                        MaterialTheme.colorScheme.onSurfaceVariant,
                    trailing = {
                        Switch(
                            checked = debugMode,
                            onCheckedChange = { enabled ->
                                scope.launch {
                                    configManager.setDebugMode(enabled)
                                    LogManager.setDebugMode(enabled)
                                }
                            }
                        )
                    }
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 风格控制开关
            AppCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .guideAnchor(GuideAnchor.SETTINGS_STYLE),
                onClick = { onStyleControlClick() }
            ) {
                IconRow(
                    icon = Icons.Default.SpatialAudio,
                    title = SettingsText.styleTitle,
                    description = if (styleControlEnabled)
                        SettingsText.styleDescriptionOn
                    else
                        SettingsText.styleDescriptionOff,
                    containerColor = if (styleControlEnabled)
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
                    else
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    iconColor = if (styleControlEnabled)
                        MaterialTheme.colorScheme.primary
                    else
                        MaterialTheme.colorScheme.onSurfaceVariant,
                    trailing = {
                        Box(modifier = Modifier.clickable(
                            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                            indication = null,
                            onClick = { /* 阻止事件传递到父级卡片 */ }
                        )) {
                            Switch(
                                checked = styleControlEnabled == true,
                                onCheckedChange = { enabled ->
                                    scope.launch { configManager.setStyleControlEnabled(enabled) }
                                }
                            )
                        }
                    }
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 段落历史上下文开关
            AppCard(modifier = Modifier.fillMaxWidth().guideAnchor(GuideAnchor.SETTINGS_HISTORY)) {
                IconRow(
                    icon = Icons.Default.MusicNote,
                    title = SettingsText.historyTitle,
                    description = if (historyContextEnabled) {
                        SettingsText.historyDescriptionOn
                    } else {
                        SettingsText.historyDescriptionOff
                    },
                    containerColor = if (historyContextEnabled) {
                        warningColor().copy(alpha = 0.1f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                    },
                    iconColor = if (historyContextEnabled) warningColor() else MaterialTheme.colorScheme.onSurfaceVariant,
                    trailing = {
                        Switch(
                            checked = historyContextEnabled,
                            onCheckedChange = { enabled ->
                                scope.launch {
                                    configManager.setHistoryContextEnabled(enabled)
                                }
                            }
                        )
                    }
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 合成结果缓存开关
            AppCard(modifier = Modifier.fillMaxWidth().guideAnchor(GuideAnchor.SETTINGS_RESULT_CACHE)) {
                IconRow(
                    icon = Icons.Default.Cached,
                    title = SettingsText.resultCacheTitle,
                    description = if (resultCacheEnabled) {
                        SettingsText.resultCacheDescriptionOn
                    } else {
                        SettingsText.resultCacheDescriptionOff
                    },
                    containerColor = if (resultCacheEnabled) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                    },
                    iconColor = if (resultCacheEnabled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    trailing = {
                        Switch(
                            checked = resultCacheEnabled,
                            onCheckedChange = { enabled ->
                                scope.launch {
                                    configManager.setSynthesisResultCacheEnabled(enabled)
                                }
                            }
                        )
                    }
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 听书背景音开关：和上面几张开关卡排在一起。点整卡进曲目管理页，
            // 点右侧开关只切开关（Box 吃掉点击，避免同时触发进入页面）
            if (EXPERIMENTAL_SETTINGS_ENABLED) {
                AppCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .guideAnchor(GuideAnchor.SETTINGS_BG_AUDIO),
                    onClick = { onBackgroundAudioClick() }
                ) {
                    IconRow(
                        icon = Icons.Default.Headset,
                        title = SettingsText.bgAudioTitle,
                        description = if (backgroundAudioEnabled)
                            SettingsText.bgAudioDescriptionOn
                        else
                            SettingsText.bgAudioDescriptionOff,
                        containerColor = if (backgroundAudioEnabled)
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
                        else
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        iconColor = if (backgroundAudioEnabled)
                            MaterialTheme.colorScheme.primary
                        else
                            MaterialTheme.colorScheme.onSurfaceVariant,
                        trailing = {
                            Box(modifier = Modifier.clickable(
                                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                                indication = null,
                                onClick = { /* 阻止事件传递到父级卡片 */ }
                            )) {
                                Switch(
                                    checked = backgroundAudioEnabled,
                                    onCheckedChange = { enabled ->
                                        scope.launch { configManager.setBackgroundAudioEnabled(enabled) }
                                    }
                                )
                            }
                        }
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
            }

            // 段落间隔
            AppCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .guideAnchor(GuideAnchor.SETTINGS_PAUSE)
            ) {
                IconRow(
                    icon = Icons.Default.SpatialAudio,
                    title = SettingsText.pauseTitle,
                    description = SettingsText.pauseDescription,
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .width(64.dp)
                                    .height(40.dp)
                                    .background(
                                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                                        shape = RoundedCornerShape(8.dp)
                                    )
                                    .border(
                                        width = 1.dp,
                                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                                        shape = RoundedCornerShape(8.dp)
                                    )
                                    .padding(horizontal = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                BasicTextField(
                                    value = paragraphPauseInput,
                                    onValueChange = { value ->
                                        // 只收数字且限长：中间态（空串、粘贴进非数字）会让
                                        // toIntOrNull 变 null，旧实现里那次输入就被静默丢掉了
                                        if (value.length <= 4 && value.all { it.isDigit() }) {
                                            paragraphPauseInput = value
                                        }
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onFocusChanged { if (!it.isFocused) commitParagraphPause() },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                                        fontSize = 14.sp,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        textAlign = TextAlign.Center
                                    ),
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Number,
                                        imeAction = ImeAction.Done
                                    ),
                                    keyboardActions = KeyboardActions(
                                        onDone = {
                                            commitParagraphPause()
                                            focusManager.clearFocus()
                                        }
                                    ),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary)
                                )
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "ms",
                                fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 预制正文缓存：朗读命中预制音频后自动缓存预制进度之后 N 章正文（含正在
            // 预制的章），预制这些章节时不再依赖阅读 Web 服务在线；0 = 关闭。
            AppCard(
                modifier = Modifier.fillMaxWidth().guideAnchor(GuideAnchor.SETTINGS_CONTENT_CACHE)
            ) {
                IconRow(
                    icon = Icons.Default.MenuBook,
                    title = SettingsText.contentCacheTitle,
                    description = if (prefetchContentCacheLimit > 0) {
                        SettingsText.contentCacheDescriptionOn(prefetchContentCacheLimit)
                    } else {
                        SettingsText.contentCacheDescriptionOff
                    },
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .width(64.dp)
                                    .height(40.dp)
                                    .background(
                                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                                        shape = RoundedCornerShape(8.dp)
                                    )
                                    .border(
                                        width = 1.dp,
                                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                                        shape = RoundedCornerShape(8.dp)
                                    )
                                    .padding(horizontal = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                BasicTextField(
                                    value = prefetchContentInput,
                                    onValueChange = { value ->
                                        // 只收数字且限长（0~99），理由同段落间隔
                                        if (value.length <= 2 && value.all { it.isDigit() }) {
                                            prefetchContentInput = value
                                        }
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onFocusChanged { if (!it.isFocused) commitPrefetchContentLimit() },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                                        fontSize = 14.sp,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        textAlign = TextAlign.Center
                                    ),
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Number,
                                        imeAction = ImeAction.Done
                                    ),
                                    keyboardActions = KeyboardActions(
                                        onDone = {
                                            commitPrefetchContentLimit()
                                            focusManager.clearFocus()
                                        }
                                    ),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary)
                                )
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = SettingsText.unitChapter,
                                fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 存储占用管理入口：预制音频按书删除、封面与缓存汇总、清空全部
            AppCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .guideAnchor(GuideAnchor.SETTINGS_STORAGE),
                onClick = { onStorageClick() }
            ) {
                IconRow(
                    icon = Icons.Default.Storage,
                    title = SettingsText.storageTitle,
                    description = SettingsText.storageDescription,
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

            Spacer(modifier = Modifier.height(12.dp))

            // 备份与恢复入口：导出/导入应用设置与音色库
            AppCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .guideAnchor(GuideAnchor.SETTINGS_BACKUP),
                onClick = { onBackupRestoreClick() }
            ) {
                IconRow(
                    icon = Icons.Default.SettingsBackupRestore,
                    title = SettingsText.backupTitle,
                    description = SettingsText.backupDescription,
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

            // 新手引导重看入口：分页面重放，或一键把全部页面恢复成「未引导」。
            // 跟随 ONBOARDING_GUIDE_ENABLED（release 隐藏），卡片与其上方间隔同门控
            if (ONBOARDING_GUIDE_ENABLED) {
                Spacer(modifier = Modifier.height(12.dp))
                GuideReplayCard(onNavigate = onGuideReplayNavigate)
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 关于入口
            AppCard(
                modifier = Modifier.fillMaxWidth().guideAnchor(GuideAnchor.SETTINGS_ABOUT),
                onClick = { onAboutClick() }
            ) {
                IconRow(
                    icon = Icons.Default.Info,
                    title = SettingsText.aboutTitle,
                    description = SettingsText.aboutDescription,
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
    }
}
