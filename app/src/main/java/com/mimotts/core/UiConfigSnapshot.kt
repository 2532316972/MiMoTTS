package com.mimotts.core

import com.mimotts.data.VoiceCategory

/**
 * 界面层读配置用的**快照**。
 *
 * 存在的理由：DataStore 的 `data` 是冷 Flow，每个 `collectAsState(initial = 默认值)`
 * 都会从默认值起步，等异步读盘回来再跳到真值——这在「切 tab 回实时页」时表现为
 * 整页控件闪一下（分类 pill 从预置闪到克隆、音色卡换页、设置项从默认值跳到真值）。
 * 之前用「配置就绪前不渲染内容」的门控去挡，反而变成「先画一帧空页、再啪地出现」，
 * 闪烁只是换了个形状。
 *
 * 正解是**热流**：[ConfigManager.uiSnapshot] 在应用层只收集一次 DataStore，
 * 结果放进 `StateFlow`。`StateFlow` 永远有值，`collectAsState()` 首帧拿到的就是真值，
 * 根本不需要任何门控，也就不存在「默认值帧」。
 *
 * 冷启动首帧仍需等一次读盘（否则会先按浅色画一帧再渐变成深色），那由
 * [themeDark] 为 null 来表达——MainActivity 在它为 null 时不画界面。
 */
data class UiConfigSnapshot(
    /** DataStore 是否已读出过一次数据。false = 还没有任何真值，默认值均为占位。 */
    val ready: Boolean = false,

    // ---- API ----
    val apiKey: String = "",
    val apiUrl: String = "",

    // ---- 音色 ----
    val selectedVoice: String = "",
    val selectedVoiceCategory: VoiceCategory = VoiceCategory.PRESET,
    val lastUsedCloneVoice: String = "",
    val lastUsedPresetVoice: String = "",
    val prefetchVoice: String = "",

    /**
     * 阅读书架分组名（编号 → 名字）。
     *
     * 阅读只给得出 `Book.group` 位掩码、给不出分组名，所以名字是本机起的，
     * 见 [com.mimotts.core.prefetch.PrefetchGroupNames]。
     */
    val prefetchGroupNames: Map<Int, String> = emptyMap(),

    /**
     * 「预制正文缓存」缓存的章数（当前章之后自动缓存 N 章正文）；0 = 关闭。
     * 见 [ConfigManager.prefetchContentCacheLimit]。
     */
    val prefetchContentCacheLimit: Int = 10,

    // ---- 风格 ----
    val styleInstruction: String = "",
    val styleTag: String = "",
    val styleControlEnabled: Boolean = true,
    val styleScope: String = "ALL",

    // ---- 合成 ----
    val historyContextEnabled: Boolean = false,
    val paragraphPauseDuration: Int = 300,
    val synthesisResultCacheEnabled: Boolean = false,
    val cloneDurationHintDismissed: Boolean = false,

    // ---- 状态 / 调试 ----
    val serverRunning: Boolean = false,
    val debugMode: Boolean = false,

    // ---- 背景音 ----
    val backgroundAudioEnabled: Boolean = false,
    val backgroundAudioPlaylist: List<String> = emptyList(),
    val backgroundAudioPlayMode: String = "LOOP",
    val backgroundAudioTtsSource: String = "",
    val backgroundAudioVolume: Float = 0.3f,

    /**
     * 主题深浅；**null = DataStore 还没读出来**。
     *
     * 冷启动首帧必须等它——否则会先按浅色画一帧、读出来后整屏渐变成深色，
     * 主题切换的过渡动画不该出现在冷启动。冷启动之后它恒为非 null。
     */
    val themeDark: Boolean? = null,

    /**
     * 各页新手引导的已读标记。
     *
     * 类型化而不是 `Map<String, Boolean>`：后者取值是 `Boolean?`，页面侧被迫写
     * `shown == true`，「键不存在」与「值为 false」两种含义压成同一个 null。
     */
    val onboarding: OnboardingState = OnboardingState(),
)
