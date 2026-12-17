package com.mimotts.core

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mimotts.core.prefetch.PrefetchVoiceConfig
import com.mimotts.data.VoiceCategory
import com.mimotts.data.migrateLegacyVoiceId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/**
 * 全局配置管理器：基于 DataStore Preferences 的扁平设置袋。
 *
 * 实现 [TtsRequestConfig]、[TtsCoreConfig]、[RuntimeConfig]、[PrefetchVoiceConfig]。
 * 调用方可按需依赖窄接口，不必依赖完整 ConfigManager。
 */
class ConfigManager(
    internal val dataStore: DataStore<Preferences>,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    /** 主题的同步镜像，只给冷启动上色用（见 [ThemeBootSnapshot]）。 */
    private val themeBootSnapshot: ThemeBootSnapshot = NoopThemeBootSnapshot,
) : TtsRequestConfig, TtsCoreConfig, RuntimeConfig, PrefetchVoiceConfig {

    constructor(context: Context) : this(
        context.dataStore,
        themeBootSnapshot = SharedPreferencesThemeBootSnapshot(context),
    )

    /**
     * 所有配置字段的默认值，集中定义。
     *
     * Flow 属性、suspend fun 读取、Snapshot 构造均引用此处，
     * 修改默认值时只改一处，消除三处重复。
     */
    private object Defaults {
        const val API_KEY = ""
        const val API_URL = "https://api.xiaomimimo.com/v1/chat/completions"
        const val SELECTED_VOICE = "冰糖"
        const val SELECTED_VOICE_CATEGORY = "PRESET"
        const val LAST_USED_CLONE_VOICE = ""
        const val LAST_USED_PRESET_VOICE = ""
        const val SYNTHESIS_LAST_USED_PRESET_VOICE = ""
        const val STYLE_INSTRUCTION = ""
        const val STYLE_TAG = ""
        const val SERVER_RUNNING = false
        const val DEBUG_MODE = false
        const val HISTORY_CONTEXT_ENABLED = false
        const val BACKGROUND_AUDIO_ENABLED = false
        const val BACKGROUND_AUDIO_PLAYLIST = ""
        const val BACKGROUND_AUDIO_PLAY_MODE = "LOOP"
        /** 系统 TTS 朗读来源，空 = 系统 TTS 不驱动背景音（引擎全机共享，须显式授权） */
        const val BACKGROUND_AUDIO_TTS_SOURCE = ""
        const val BACKGROUND_AUDIO_VOLUME = 0.3f
        const val CLONE_DURATION_HINT_DISMISSED = false
        /**
         * 合成结果短期缓存**出厂默认关闭**。
         *
         * 开启后，完全相同的请求（正文+音色+风格+历史的指纹一致）在 10 分钟内
         * 复用上次音频，不再重复推理——拖语速滑条时阅读 App 会整章重下，
         * 那些重发请求的指纹完全相同，开启可省掉整章重算。
         * 默认关闭：缓存会占用最多 12 MB 内存，且用户可能更希望每次都重新合成。
         */
        const val SYNTHESIS_RESULT_CACHE_ENABLED = false
        /**
         * 风格控制总开关出厂默认**开启**。
         *
         * 关闭时用户在风格页配的一切都不会下发，而页面此前没有任何提示，
         * 用户会以为「保存成功」就生效了。默认开启才能让内置音色的预置风格开箱即用；
         * 不想要风格的用户可以在设置页关掉。
         */
        const val STYLE_CONTROL_ENABLED = true
        const val STYLE_SCOPE = "ALL"
        const val PARAGRAPH_PAUSE_DURATION = 300
        const val SERVER_PORT = 4000
        /**
         * 「预制正文缓存」章数出厂默认 10：当前章之后自动缓存 10 章正文，
         * 预制这些章节时不再依赖阅读 Web 服务在线。0 = 关闭。
         */
        const val PREFETCH_CONTENT_CACHE_LIMIT = 10
        /**
         * 主题出厂默认**浅色**：不再跟随系统深色模式，改由设置页右上角按钮手动切换。
         *
         * 原先默认取 `isSystemInDarkTheme()`，系统一切换深色整个应用跟着变，
         * 用户无法固定自己喜欢的配色。现在出厂即浅色，是否深色完全由用户决定。
         */
        const val THEME_DARK = false
    }

    companion object {
        /**
         * 清洗 API Key：去掉首尾空白与内部换行/回车。
         *
         * 用户从网页/聊天里复制 Key 时经常连换行一起带走，粘贴进设置页就是
         * `"sk-xxx\n"`。OkHttp 构造请求头时直接抛
         * `Unexpected char 0x0a at NN in api-key value`，且被包成 UnknownError，
         * 界面上只看到「请求失败」，完全不像 Key 的问题——排查成本极高。
         *
         * 写入与读取两侧都过这里：存量设备上已经存坏的 Key 不必等用户重新输入。
         */
        fun sanitizeApiKey(raw: String): String =
            raw.replace("\r", "").replace("\n", "").trim()

        private val API_KEY = stringPreferencesKey("api_key")
        private val API_URL = stringPreferencesKey("api_url")
        private val SELECTED_VOICE = stringPreferencesKey("selected_voice")
        private val SELECTED_VOICE_CATEGORY = stringPreferencesKey("selected_voice_category")
        /**
         * 已下线的「系统 TTS 专属默认音色」存储键。
         *
         * 设置页删除后不再有读取方：音色统一由首页选中决定（系统朗读跟随它）。
         * 仅用于启动时清掉存量值，避免留下一个用户看不见、也改不掉的隐形配置。
         */
        private val LEGACY_SYSTEM_TTS_VOICE = stringPreferencesKey("system_tts_voice")
        private val LAST_USED_CLONE_VOICE = stringPreferencesKey("last_used_clone_voice")
        private val LAST_USED_PRESET_VOICE = stringPreferencesKey("last_used_preset_voice")
        private val SYNTHESIS_LAST_USED_PRESET_VOICE = stringPreferencesKey("synthesis_last_used_preset_voice")
        private val STYLE_INSTRUCTION = stringPreferencesKey("style_instruction")
        private val STYLE_TAG = stringPreferencesKey("style_tag")
        private val SERVER_RUNNING = booleanPreferencesKey("server_running")
        private val DEBUG_MODE = booleanPreferencesKey("debug_mode")
        private val HISTORY_CONTEXT_ENABLED = booleanPreferencesKey("history_context_enabled")
        private val BACKGROUND_AUDIO_ENABLED = booleanPreferencesKey("background_audio_enabled")
        private val BACKGROUND_AUDIO_PLAYLIST = stringPreferencesKey("background_audio_playlist")
        private val BACKGROUND_AUDIO_PLAY_MODE = stringPreferencesKey("background_audio_play_mode")
        private val BACKGROUND_AUDIO_TTS_SOURCE = stringPreferencesKey("background_audio_tts_source")
        private val BACKGROUND_AUDIO_VOLUME = floatPreferencesKey("background_audio_volume")
        private val CLONE_DURATION_HINT_DISMISSED = booleanPreferencesKey("clone_duration_hint_dismissed")
    private val SYNTHESIS_RESULT_CACHE_ENABLED = booleanPreferencesKey("synthesis_result_cache_enabled")
        private val STYLE_CONTROL_ENABLED = booleanPreferencesKey("style_control_enabled")
        private val STYLE_SCOPE = stringPreferencesKey("style_scope")
        private val PARAGRAPH_PAUSE_DURATION = intPreferencesKey("paragraph_pause_duration")
        private val THEME_DARK = booleanPreferencesKey("theme_dark")
        private val ONBOARDING_WELCOME_SHOWN = booleanPreferencesKey("onboarding_welcome_shown")
        private val PREFETCH_VOICE = stringPreferencesKey("prefetch_voice")
        private val PREFETCH_GROUP_NAMES = stringPreferencesKey("prefetch_group_names")
        private val PREFETCH_CONTENT_CACHE_LIMIT = intPreferencesKey("prefetch_content_cache_limit")
        private val ONBOARDING_HOME_SHOWN = booleanPreferencesKey("onboarding_home_shown")
        private val ONBOARDING_SYNTHESIS_SHOWN = booleanPreferencesKey("onboarding_synthesis_shown")
        private val ONBOARDING_BOOK_SHOWN = booleanPreferencesKey("onboarding_book_shown")
        private val ONBOARDING_SETTINGS_SHOWN = booleanPreferencesKey("onboarding_settings_shown")
        private val ONBOARDING_LOG_SHOWN = booleanPreferencesKey("onboarding_log_shown")
        /**
         * 页面 → 落盘键。
         *
         * 键曾经是裸字符串（`"home"` …），与页面侧的常量各存一份，拼错没有编译错误。
         * 现在以 [OnboardingPage] 为键，新增一页时枚举里加一项，这里不补就会漏读盘——
         * 而漏补会被 `when` 穷尽性检查挡住（见 [onboardingKeyOf]）。
         */
        private val onboardingKeys = mapOf(
            OnboardingPage.WELCOME to ONBOARDING_WELCOME_SHOWN,
            OnboardingPage.HOME to ONBOARDING_HOME_SHOWN,
            OnboardingPage.SYNTHESIS to ONBOARDING_SYNTHESIS_SHOWN,
            OnboardingPage.BOOK to ONBOARDING_BOOK_SHOWN,
            OnboardingPage.SETTINGS to ONBOARDING_SETTINGS_SHOWN,
            OnboardingPage.LOG to ONBOARDING_LOG_SHOWN
        )

        /** 枚举齐全性由 map 的键类型保证；漏补一项就是 `getValue` 抛异常，不会静默漏读。 */
        private fun onboardingKeyOf(page: OnboardingPage): Preferences.Key<Boolean> =
            onboardingKeys.getValue(page)
    }

    // ---- TtsCoreConfig: API ----

    // Key/URL 读出与写入都过清洗：存量设备上可能已经存着带换行的 Key（见 [sanitizeApiKey]），
    // 读侧清洗可让它们不必等用户重新输入就能恢复正常
    override val apiKey: Flow<String> = dataStore.data.map { sanitizeApiKey(it[API_KEY] ?: Defaults.API_KEY) }
    override val apiUrl: Flow<String> = dataStore.data.map { (it[API_URL] ?: Defaults.API_URL).trim() }
    override val serverPort: Int = Defaults.SERVER_PORT
    override suspend fun setApiKey(key: String) { dataStore.edit { it[API_KEY] = sanitizeApiKey(key) } }
    override suspend fun setApiUrl(url: String) { dataStore.edit { it[API_URL] = url.trim() } }

    // ---- TtsCoreConfig: 音色 ----

    // 三处音色存储值统一过 [migrateLegacyVoiceId]：下线音色（mimo_default）在存量设备上
    // 可能仍存于 preferences，读取处迁移可保证界面显示与实际请求同为冰糖。
    override val selectedVoice: Flow<String> = dataStore.data.map {
        migrateLegacyVoiceId(it[SELECTED_VOICE] ?: Defaults.SELECTED_VOICE)
    }
    override val selectedVoiceCategory: Flow<VoiceCategory> = dataStore.data.map {
        try { VoiceCategory.valueOf(it[SELECTED_VOICE_CATEGORY] ?: Defaults.SELECTED_VOICE_CATEGORY) }
        catch (_: Exception) { VoiceCategory.PRESET }
    }
    override val lastUsedCloneVoice: Flow<String> = dataStore.data.map { it[LAST_USED_CLONE_VOICE] ?: Defaults.LAST_USED_CLONE_VOICE }
    override val lastUsedPresetVoice: Flow<String> = dataStore.data.map { it[LAST_USED_PRESET_VOICE] ?: Defaults.LAST_USED_PRESET_VOICE }
    override val synthesisLastUsedPresetVoice: Flow<String> = dataStore.data.map { it[SYNTHESIS_LAST_USED_PRESET_VOICE] ?: Defaults.SYNTHESIS_LAST_USED_PRESET_VOICE }
    override suspend fun setSelectedVoice(voice: String) { dataStore.edit { it[SELECTED_VOICE] = voice } }
    override suspend fun setSelectedVoiceCategory(category: VoiceCategory) { dataStore.edit { it[SELECTED_VOICE_CATEGORY] = category.name } }
    override suspend fun setLastUsedCloneVoice(voiceId: String) { dataStore.edit { it[LAST_USED_CLONE_VOICE] = voiceId } }
    override suspend fun setLastUsedPresetVoice(voiceId: String) { dataStore.edit { it[LAST_USED_PRESET_VOICE] = voiceId } }
    override suspend fun setSynthesisLastUsedPresetVoice(voiceId: String) { dataStore.edit { it[SYNTHESIS_LAST_USED_PRESET_VOICE] = voiceId } }


    // ---- TtsCoreConfig: 风格 ----

    override val styleInstruction: Flow<String> = dataStore.data.map { it[STYLE_INSTRUCTION] ?: Defaults.STYLE_INSTRUCTION }
    override val styleTag: Flow<String> = dataStore.data.map { it[STYLE_TAG] ?: Defaults.STYLE_TAG }
    override val styleControlEnabled: Flow<Boolean> = dataStore.data.map { it[STYLE_CONTROL_ENABLED] ?: Defaults.STYLE_CONTROL_ENABLED }
    override val styleScope: Flow<String> = dataStore.data.map { it[STYLE_SCOPE] ?: Defaults.STYLE_SCOPE }
    override suspend fun setStyleInstruction(instruction: String) { dataStore.edit { it[STYLE_INSTRUCTION] = instruction } }
    override suspend fun setStyleTag(tag: String) { dataStore.edit { it[STYLE_TAG] = tag } }
    override suspend fun setStyleControlEnabled(enabled: Boolean) { dataStore.edit { it[STYLE_CONTROL_ENABLED] = enabled } }
    override suspend fun setStyleScope(scope: String) { dataStore.edit { it[STYLE_SCOPE] = scope } }

    // ---- RuntimeConfig: 背景音频 ----

    override val backgroundAudioEnabled: Flow<Boolean> = dataStore.data.map { it[BACKGROUND_AUDIO_ENABLED] ?: Defaults.BACKGROUND_AUDIO_ENABLED }
    override val backgroundAudioPlaylist: Flow<List<String>> = dataStore.data.map { prefs ->
        prefs[BACKGROUND_AUDIO_PLAYLIST]?.split(",")?.filter { it.isNotBlank() } ?: emptyList()
    }
    override val backgroundAudioPlayMode: Flow<String> = dataStore.data.map { it[BACKGROUND_AUDIO_PLAY_MODE] ?: Defaults.BACKGROUND_AUDIO_PLAY_MODE }
    override val backgroundAudioTtsSource: Flow<String> = dataStore.data.map { it[BACKGROUND_AUDIO_TTS_SOURCE] ?: Defaults.BACKGROUND_AUDIO_TTS_SOURCE }
    override val backgroundAudioVolume: Flow<Float> = dataStore.data.map { it[BACKGROUND_AUDIO_VOLUME] ?: Defaults.BACKGROUND_AUDIO_VOLUME }
    override val paragraphPauseDuration: Flow<Int> = dataStore.data.map { it[PARAGRAPH_PAUSE_DURATION] ?: Defaults.PARAGRAPH_PAUSE_DURATION }
    override suspend fun setBackgroundAudioEnabled(enabled: Boolean) { dataStore.edit { it[BACKGROUND_AUDIO_ENABLED] = enabled } }
    override suspend fun setBackgroundAudioPlaylist(playlist: List<String>) { dataStore.edit { it[BACKGROUND_AUDIO_PLAYLIST] = playlist.joinToString(",") } }
    override suspend fun setBackgroundAudioPlayMode(mode: String) { dataStore.edit { it[BACKGROUND_AUDIO_PLAY_MODE] = mode } }
    override suspend fun setBackgroundAudioTtsSource(packageName: String) { dataStore.edit { it[BACKGROUND_AUDIO_TTS_SOURCE] = packageName } }
    override suspend fun setBackgroundAudioVolume(volume: Float) { dataStore.edit { it[BACKGROUND_AUDIO_VOLUME] = volume } }
    override suspend fun setParagraphPauseDuration(durationMs: Int) { dataStore.edit { it[PARAGRAPH_PAUSE_DURATION] = durationMs } }

    // ---- UI: 主题 ----

    /**
     * 深色主题开关：true = 深色，false = 浅色（出厂默认）。
     *
     * 只被界面层（[com.mimotts.MainActivity] 的主题包裹）读取，与合成链路无关。
     * 已移除「跟随系统」语义——读取处不再回退到 `isSystemInDarkTheme()`。
     */
    val themeDark: Flow<Boolean> = dataStore.data.map { it[THEME_DARK] ?: Defaults.THEME_DARK }

    /**
     * 界面层读配置用的**热流快照**（见 [UiConfigSnapshot]）。
     *
     * 这是「切 tab 回实时页时整页闪一下」的正解：DataStore 的 `data` 是冷 Flow，
     * 页面用 `collectAsState(initial = 默认值)` 收集时首帧必然是默认值，真值到达后
     * 整页控件集体跳一下（分类 pill 从预置闪到克隆、音色卡换页）。
     *
     * 历史上有过两次改法都治标：
     * - 「配置就绪前不渲染内容」的门控：变成「先画一帧空页、再啪地出现」，闪烁换了个形状；
     * - 逐个字段改 `initial = null` 再在页面里判空：字段多、漏一个就闪一个。
     *
     * 改成热流后 `collectAsState()` 首帧直接拿到真值，压根不存在「默认值帧」，
     * 页面也不需要任何门控。冷启动首帧仍需等一次读盘（否则会先按浅色画一帧再
     * 渐变成深色），那由 [UiConfigSnapshot.themeDark] 为 null 来表达。
     *
     * 快照在应用层只收集一次 DataStore，页面各自 `collectAsState` 读同一份。
     */
    val uiSnapshot: StateFlow<UiConfigSnapshot> = dataStore.data
        .map { prefs -> prefs.toUiSnapshot() }
        .stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = UiConfigSnapshot(),
        )

    /** 把一份 DataStore 读数转成界面快照。键与 [Defaults] 严格同源，避免两处默认值漂移。 */
    private fun Preferences.toUiSnapshot(): UiConfigSnapshot = UiConfigSnapshot(
        ready = true,
        apiKey = this[API_KEY] ?: Defaults.API_KEY,
        apiUrl = this[API_URL] ?: Defaults.API_URL,
        selectedVoice = migrateLegacyVoiceId(this[SELECTED_VOICE] ?: Defaults.SELECTED_VOICE),
        selectedVoiceCategory = try {
            VoiceCategory.valueOf(this[SELECTED_VOICE_CATEGORY] ?: Defaults.SELECTED_VOICE_CATEGORY)
        } catch (_: Exception) {
            VoiceCategory.PRESET
        },
        lastUsedCloneVoice = this[LAST_USED_CLONE_VOICE] ?: Defaults.LAST_USED_CLONE_VOICE,
        lastUsedPresetVoice = this[LAST_USED_PRESET_VOICE] ?: Defaults.LAST_USED_PRESET_VOICE,
        prefetchVoice = migrateLegacyVoiceId(this[PREFETCH_VOICE] ?: ""),
        prefetchGroupNames = com.mimotts.core.prefetch.PrefetchGroupNames
            .deserialize(this[PREFETCH_GROUP_NAMES].orEmpty()),
        prefetchContentCacheLimit = this[PREFETCH_CONTENT_CACHE_LIMIT] ?: Defaults.PREFETCH_CONTENT_CACHE_LIMIT,
        styleInstruction = this[STYLE_INSTRUCTION] ?: Defaults.STYLE_INSTRUCTION,
        styleTag = this[STYLE_TAG] ?: Defaults.STYLE_TAG,
        styleControlEnabled = this[STYLE_CONTROL_ENABLED] ?: Defaults.STYLE_CONTROL_ENABLED,
        styleScope = this[STYLE_SCOPE] ?: Defaults.STYLE_SCOPE,
        historyContextEnabled = this[HISTORY_CONTEXT_ENABLED] ?: Defaults.HISTORY_CONTEXT_ENABLED,
        paragraphPauseDuration = this[PARAGRAPH_PAUSE_DURATION] ?: Defaults.PARAGRAPH_PAUSE_DURATION,
        synthesisResultCacheEnabled = this[SYNTHESIS_RESULT_CACHE_ENABLED] ?: Defaults.SYNTHESIS_RESULT_CACHE_ENABLED,
        cloneDurationHintDismissed = this[CLONE_DURATION_HINT_DISMISSED] ?: Defaults.CLONE_DURATION_HINT_DISMISSED,
        serverRunning = this[SERVER_RUNNING] ?: Defaults.SERVER_RUNNING,
        debugMode = this[DEBUG_MODE] ?: Defaults.DEBUG_MODE,
        backgroundAudioEnabled = this[BACKGROUND_AUDIO_ENABLED] ?: Defaults.BACKGROUND_AUDIO_ENABLED,
        backgroundAudioPlaylist = this[BACKGROUND_AUDIO_PLAYLIST]?.split(",")?.filter { it.isNotBlank() } ?: emptyList(),
        backgroundAudioPlayMode = this[BACKGROUND_AUDIO_PLAY_MODE] ?: Defaults.BACKGROUND_AUDIO_PLAY_MODE,
        backgroundAudioTtsSource = this[BACKGROUND_AUDIO_TTS_SOURCE] ?: Defaults.BACKGROUND_AUDIO_TTS_SOURCE,
        backgroundAudioVolume = this[BACKGROUND_AUDIO_VOLUME] ?: Defaults.BACKGROUND_AUDIO_VOLUME,
        themeDark = this[THEME_DARK] ?: Defaults.THEME_DARK,
        onboarding = OnboardingState(
            welcome = this[ONBOARDING_WELCOME_SHOWN] ?: false,
            home = this[ONBOARDING_HOME_SHOWN] ?: false,
            synthesis = this[ONBOARDING_SYNTHESIS_SHOWN] ?: false,
            book = this[ONBOARDING_BOOK_SHOWN] ?: false,
            settings = this[ONBOARDING_SETTINGS_SHOWN] ?: false,
            log = this[ONBOARDING_LOG_SHOWN] ?: false
        ),
    )

    /**
     * 冷启动上色用的主题同步快照（null = 还没有镜像值）。
     *
     * 只给 [com.mimotts.MainActivity] 在 `onCreate` 最早期挑静态启动主题用：
     * 那一层（系统启动画面 + Compose 首帧前的窗口背景）在 DataStore 读出来之前就画完了。
     */
    fun themeDarkBootSnapshot(): Boolean? = themeBootSnapshot.read()

    suspend fun setThemeDark(dark: Boolean) {
        // 先写同步镜像：下次冷启动的启动画面/窗口底色要用它，等不了 DataStore
        themeBootSnapshot.write(dark)
        dataStore.edit { it[THEME_DARK] = dark }
    }

    /**
     * 把 DataStore 里的权威主题回填进同步镜像。
     *
     * 旧版本升级、备份恢复、以及任何绕过 [setThemeDark] 的写入之后，镜像都可能过期；
     * 冷启动时在 IO 线程跑一次（`MainActivity` 读镜像时通常已经写完）。
     */
    suspend fun syncThemeBootSnapshot() {
        themeBootSnapshot.write(dataStore.data.first()[THEME_DARK] ?: Defaults.THEME_DARK)
    }

    /**
     * 清掉已下线的「系统 TTS 专属默认音色」（设置页删除时的一次性迁移）。
     *
     * 留着不管会变成隐形配置：老用户以前固定过的音色仍会作用于系统朗读，
     * 但应用内既看不到也取消不掉，只会表现为「系统朗读的音色怎么改不动」。
     */
    suspend fun clearLegacySystemTtsVoice() {
        if (!dataStore.data.first().contains(LEGACY_SYSTEM_TTS_VOICE)) return
        dataStore.edit { it.remove(LEGACY_SYSTEM_TTS_VOICE) }
    }

    // ---- RuntimeConfig: 状态 ----

    override val serverRunning: Flow<Boolean> = dataStore.data.map { it[SERVER_RUNNING] ?: Defaults.SERVER_RUNNING }
    override val debugMode: Flow<Boolean> = dataStore.data.map { it[DEBUG_MODE] ?: Defaults.DEBUG_MODE }
    override suspend fun setServerRunning(running: Boolean) { dataStore.edit { it[SERVER_RUNNING] = running } }
    override suspend fun setDebugMode(enabled: Boolean) { dataStore.edit { it[DEBUG_MODE] = enabled } }

    // ---- TtsRequestConfig ----

    val historyContextEnabled: Flow<Boolean> = dataStore.data.map { it[HISTORY_CONTEXT_ENABLED] ?: Defaults.HISTORY_CONTEXT_ENABLED }
    val cloneDurationHintDismissed: Flow<Boolean> = dataStore.data.map { it[CLONE_DURATION_HINT_DISMISSED] ?: Defaults.CLONE_DURATION_HINT_DISMISSED }

    /**
     * 合成结果短期缓存开关（默认关闭）。
     *
     * 由应用层的 [com.mimotts.MiMoTTSApplication] 收集并作用到全局 [MiMoApiClient] 上，
     * 请求路径不读它——请求路径只管提交，缓存与否由 [MiMoApiClient.dispatch] 决定。
     */
    val synthesisResultCacheEnabled: Flow<Boolean> = dataStore.data.map {
        it[SYNTHESIS_RESULT_CACHE_ENABLED] ?: Defaults.SYNTHESIS_RESULT_CACHE_ENABLED
    }

    override suspend fun snapshot(): TtsRequestConfig.Snapshot {
        val p = dataStore.data.first()
        return TtsRequestConfig.Snapshot(
            voice = migrateLegacyVoiceId(p[SELECTED_VOICE] ?: Defaults.SELECTED_VOICE),
            backgroundAudioEnabled = p[BACKGROUND_AUDIO_ENABLED] ?: Defaults.BACKGROUND_AUDIO_ENABLED,
            historyContextEnabled = p[HISTORY_CONTEXT_ENABLED] ?: Defaults.HISTORY_CONTEXT_ENABLED,
            styleControlEnabled = p[STYLE_CONTROL_ENABLED] ?: Defaults.STYLE_CONTROL_ENABLED,
            paragraphPauseDuration = p[PARAGRAPH_PAUSE_DURATION] ?: Defaults.PARAGRAPH_PAUSE_DURATION,
        )
    }

    // ---- PrefetchVoiceConfig: 预制音色 ----

    val prefetchVoice: Flow<String> = dataStore.data.map { migrateLegacyVoiceId(it[PREFETCH_VOICE] ?: "") }

    /** 预制音色；空白 = 尚未亲手选过，此时界面与合成都用 [com.mimotts.core.prefetch.PrefetchVoiceDefaults] 的默认音色 */
    override suspend fun prefetchVoice(): String =
        migrateLegacyVoiceId(dataStore.data.first()[PREFETCH_VOICE] ?: "")

    suspend fun setPrefetchVoice(voice: String) { dataStore.edit { it[PREFETCH_VOICE] = voice } }

    // ---- 阅读书架分组名（本地命名，见 PrefetchGroupNames） ----

    /**
     * 分组编号 → 用户起的名字。
     *
     * 阅读侧没有分组名接口（只有 `Book.group` 位掩码），所以名字由本机存：
     * 用户在书架页给「分类 1 / 分类 2」起一次名，之后一直生效。
     * 序列化格式见 [com.mimotts.core.prefetch.PrefetchGroupNames.serialize]。
     */
    val prefetchGroupNames: Flow<Map<Int, String>> = dataStore.data.map { prefs ->
        com.mimotts.core.prefetch.PrefetchGroupNames.deserialize(prefs[PREFETCH_GROUP_NAMES].orEmpty())
    }

    /** 覆盖写入整份分组名映射（一次事务，避免「改了 A 还没改 B」的半截状态） */
    suspend fun setPrefetchGroupNames(names: Map<Int, String>) {
        dataStore.edit {
            it[PREFETCH_GROUP_NAMES] = com.mimotts.core.prefetch.PrefetchGroupNames.serialize(names)
        }
    }

    /** 给单个分组命名；[name] 为空白 = 删除这个名字（退回「分类 N」） */
    suspend fun setPrefetchGroupName(bitIndex: Int, name: String) {
        dataStore.edit { prefs ->
            val current = com.mimotts.core.prefetch.PrefetchGroupNames
                .deserialize(prefs[PREFETCH_GROUP_NAMES].orEmpty())
                .toMutableMap()
            val trimmed = name.trim()
            if (trimmed.isEmpty()) current.remove(bitIndex) else current[bitIndex] = trimmed
            prefs[PREFETCH_GROUP_NAMES] = com.mimotts.core.prefetch.PrefetchGroupNames.serialize(current)
        }
    }

    // ---- 预制正文缓存 ----

    /**
     * 「预制正文缓存」章数：朗读命中预制音频后，自动把当前章之后的 N 章正文缓存到
     * 本地（cache/contents/），预制这些章节时不再依赖阅读 Web 服务在线。0 = 关闭。
     *
     * 由 [com.mimotts.MiMoTTSApplication] 以 `prefetchContentLimitProvider` 注入
     * [com.mimotts.core.prefetch.PrefetchBookManager]，播放查表命中时读取。
     */
    val prefetchContentCacheLimit: Flow<Int> =
        dataStore.data.map { it[PREFETCH_CONTENT_CACHE_LIMIT] ?: Defaults.PREFETCH_CONTENT_CACHE_LIMIT }

    suspend fun setPrefetchContentCacheLimit(limit: Int) {
        dataStore.edit { it[PREFETCH_CONTENT_CACHE_LIMIT] = limit.coerceIn(0, 99) }
    }

    /**
     * 删除克隆音色后清理设置里的引用：命中则回落到各自默认值。
     *
     * 三个设置项都可能指向刚被删除的克隆音色；不清理的话，朗读/预制会拿着
     * 一个不存在的音色继续请求，表现为「每段都失败」却看不出原因。
     * @return 被清理的项数（日志用）
     */
    suspend fun clearVoiceReferences(voiceId: String): Int {
        var cleared = 0
        if (prefetchVoice() == voiceId) { setPrefetchVoice(""); cleared++ }
        if (selectedVoice.first() == voiceId) { setSelectedVoice(Defaults.SELECTED_VOICE); cleared++ }
        return cleared
    }

    // ---- Non-interface methods ----

    suspend fun setHistoryContextEnabled(enabled: Boolean) { dataStore.edit { it[HISTORY_CONTEXT_ENABLED] = enabled } }
    suspend fun setCloneDurationHintDismissed(dismissed: Boolean) { dataStore.edit { it[CLONE_DURATION_HINT_DISMISSED] = dismissed } }

    suspend fun setSynthesisResultCacheEnabled(enabled: Boolean) { dataStore.edit { it[SYNTHESIS_RESULT_CACHE_ENABLED] = enabled } }

    suspend fun setOnboardingShown(page: OnboardingPage, shown: Boolean = true) {
        val prefKey = onboardingKeyOf(page)
        dataStore.edit { it[prefKey] = shown }
    }

    suspend fun resetOnboarding(vararg pages: OnboardingPage) {
        dataStore.edit { prefs -> pages.forEach { prefs[onboardingKeyOf(it)] = false } }
    }
}
