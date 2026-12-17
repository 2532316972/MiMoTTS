package com.mimotts.core

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.edit
import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import com.google.gson.annotations.SerializedName
import com.mimotts.core.PerVoiceStyleConfig.StyleSnapshot
import com.mimotts.data.LEGACY_DEFAULT_VOICE_ID
import com.mimotts.data.migrateLegacyVoiceId
import com.mimotts.data.presetVoices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.util.Base64

/** 备份文件格式不符合预期（非 JSON、缺少版本、版本过新等） */
class BackupFormatException(message: String) : Exception(message)

/**
 * 备份文件 v1 根结构。
 *
 * @param version 备份格式版本；collect 恒写 [BackupManager.CURRENT_VERSION]，parse 只接受它
 * @param settings 勾选「应用设置」时非 null；null = 该部分未包含在备份中
 * @param presetStyles 预置音色与内置克隆音色的风格快照，key 为 voiceId（归属「应用设置」；
 *   内置克隆音色本体不进备份——目标端由 assets 自动注册且 id 固定，仅随此恢复其风格）
 * @param voices 勾选「音色库」时非 null（仅非内置克隆音色）
 */
data class BackupData(
    val version: Int = 0,
    val exportedAt: Long = 0,
    val appVersion: String = "",
    val settings: BackupSettings? = null,
    val presetStyles: Map<String, StyleSnapshot>? = null,
    val voices: List<VoiceCloneBackup>? = null,
)

/**
 * 应用设置快照。字段名经 @SerializedName 对齐 DataStore key。
 *
 * 所有字段可空：null = 备份中不存在该项（用户从未改过或未勾选），导入时跳过。
 * 强类型而非 key→value 映射：类型在编译期锁定，Gson 往返不失真。
 */
data class BackupSettings(
    @SerializedName("api_key") val apiKey: String? = null,
    @SerializedName("api_url") val apiUrl: String? = null,
    @SerializedName("selected_voice") val selectedVoice: String? = null,
    @SerializedName("selected_voice_category") val selectedVoiceCategory: String? = null,
    @SerializedName("last_used_clone_voice") val lastUsedCloneVoice: String? = null,
    @SerializedName("last_used_preset_voice") val lastUsedPresetVoice: String? = null,
    @SerializedName("synthesis_last_used_preset_voice") val synthesisLastUsedPresetVoice: String? = null,
    @SerializedName("prefetch_voice") val prefetchVoice: String? = null,
    @SerializedName("prefetch_content_cache_limit") val prefetchContentCacheLimit: Int? = null,
    @SerializedName("style_instruction") val styleInstruction: String? = null,
    @SerializedName("style_tag") val styleTag: String? = null,
    @SerializedName("style_control_enabled") val styleControlEnabled: Boolean? = null,
    @SerializedName("style_scope") val styleScope: String? = null,
    @SerializedName("debug_mode") val debugMode: Boolean? = null,
    @SerializedName("history_context_enabled") val historyContextEnabled: Boolean? = null,
    @SerializedName("synthesis_result_cache_enabled") val synthesisResultCacheEnabled: Boolean? = null,
    @SerializedName("paragraph_pause_duration") val paragraphPauseDuration: Int? = null,
    @SerializedName("background_audio_enabled") val backgroundAudioEnabled: Boolean? = null,
    @SerializedName("background_audio_playlist") val backgroundAudioPlaylist: String? = null,
    @SerializedName("background_audio_play_mode") val backgroundAudioPlayMode: String? = null,
    @SerializedName("background_audio_tts_source") val backgroundAudioTtsSource: String? = null,
    @SerializedName("background_audio_volume") val backgroundAudioVolume: Float? = null,
)

/** 克隆音色备份条目：元数据 + 参考音频（Base64，无 data: 前缀）+ 风格快照 */
data class VoiceCloneBackup(
    val id: String = "",
    val name: String = "",
    val mimeType: String = "",
    val createdAt: Long = 0,
    val audioBase64: String = "",
    val style: StyleSnapshot? = null,
)

/** 导入结果统计，供 UI 反馈 */
data class ImportResult(
    val settingsApplied: Int = 0,
    val settingsSkipped: Int = 0,
    val voicesImported: Int = 0,
    val voicesFailed: Int = 0,
)

/**
 * 备份文件的体积预估。
 *
 * 导出前给用户一个「会写出多大」的预期，避免勾完才发现文件大到没法微信传、
 * 或者只差一点就超限。音色库是大头：参考音频按 4/3 膨胀成 Base64，
 * 每个克隆音色单独一项，便于用户判断「少勾一个能不能压到 1 MB 以下」。
 */
data class BackupSizeEstimate(
    /** 仅「应用设置」的预估体积（字节） */
    val settingsBytes: Long = 0,
    /** 仅「音色库」的预估体积（字节） */
    val voicesBytes: Long = 0,
    /** 参与预估的克隆音色数量（不含内置，不含音频缺失被跳过的） */
    val voiceCount: Int = 0,
) {
    /** 按当前勾选得到的合计体积 */
    fun total(includeSettings: Boolean, includeVoices: Boolean): Long =
        (if (includeSettings) settingsBytes else 0) + (if (includeVoices) voicesBytes else 0)

    /** 是否勾不出任何内容（两侧都没数据），此时导出按钮应禁用 */
    val isEmpty: Boolean get() = settingsBytes == 0L && voicesBytes == 0L
}

/**
 * 配置备份与恢复。
 *
 * 导出范围（勾选「应用设置」）：DataStore "settings" 中的用户配置白名单 +
 * 预置/内置克隆音色的 per-voice 风格；运行时状态（server_running）、
 * 一次性提示标记（onboarding、clone_duration_hint）等设备相关状态不导出。
 * 导出范围（勾选「音色库」）：非内置克隆音色的元数据 + 参考音频 + 该音色的 per-voice 风格。
 *
 * 导入先音色后设置：设置中的音色引用校验需要先知道导入后存在哪些音色。
 */
class BackupManager(
    private val dataStore: DataStore<Preferences>,
    private val cloneManager: VoiceCloneManager,
    private val styleManager: PerVoiceStyleManager,
    private val appVersionName: String,
) {

    companion object {
        const val CURRENT_VERSION = 1

        /**
         * 应用设置的 JSON 骨架体积预估（字节）。
         *
         * 21 个白名单字段 + 预置/内置音色的风格快照，字段名与值都很短
         * （API Key 约 40 字符是最大单项），取 2 KB 足够表达量级。
         */
        private const val SETTINGS_JSON_OVERHEAD = 2L * 1024

        /**
         * 单个克隆音色在备份 JSON 里的非音频开销：字段名 + Base64 引号/转义 + 风格快照。
         */
        private const val VOICE_METADATA_OVERHEAD = 2L * 1024

        /** n 字节原始数据 Base64 编码（无换行）后的字符数，与 [VoiceCloneManager] 同口径 */
        private fun base64Length(n: Int): Long = ((n + 2).toLong() / 3) * 4

        // 导出白名单对应的 DataStore key。与 ConfigManager 的 key 名保持一致
        //（漂移由「collect → ConfigManager 读回」往返测试锁定）；
        // server_running / 一次性提示标记等运行时与设备状态有意不在白名单内。
        private val KEY_API_KEY = stringPreferencesKey("api_key")
        private val KEY_API_URL = stringPreferencesKey("api_url")
        private val KEY_SELECTED_VOICE = stringPreferencesKey("selected_voice")
        private val KEY_SELECTED_VOICE_CATEGORY = stringPreferencesKey("selected_voice_category")
        private val KEY_LAST_USED_CLONE_VOICE = stringPreferencesKey("last_used_clone_voice")
        private val KEY_LAST_USED_PRESET_VOICE = stringPreferencesKey("last_used_preset_voice")
        private val KEY_SYNTHESIS_LAST_USED_PRESET_VOICE = stringPreferencesKey("synthesis_last_used_preset_voice")
        private val KEY_PREFETCH_VOICE = stringPreferencesKey("prefetch_voice")
        private val KEY_PREFETCH_CONTENT_CACHE_LIMIT = intPreferencesKey("prefetch_content_cache_limit")
        private val KEY_STYLE_INSTRUCTION = stringPreferencesKey("style_instruction")
        private val KEY_STYLE_TAG = stringPreferencesKey("style_tag")
        private val KEY_STYLE_CONTROL_ENABLED = booleanPreferencesKey("style_control_enabled")
        private val KEY_STYLE_SCOPE = stringPreferencesKey("style_scope")
        private val KEY_DEBUG_MODE = booleanPreferencesKey("debug_mode")
        private val KEY_HISTORY_CONTEXT_ENABLED = booleanPreferencesKey("history_context_enabled")
        private val KEY_SYNTHESIS_RESULT_CACHE_ENABLED = booleanPreferencesKey("synthesis_result_cache_enabled")
        private val KEY_PARAGRAPH_PAUSE_DURATION = intPreferencesKey("paragraph_pause_duration")
        private val KEY_BACKGROUND_AUDIO_ENABLED = booleanPreferencesKey("background_audio_enabled")
        private val KEY_BACKGROUND_AUDIO_PLAYLIST = stringPreferencesKey("background_audio_playlist")
        private val KEY_BACKGROUND_AUDIO_PLAY_MODE = stringPreferencesKey("background_audio_play_mode")
        private val KEY_BACKGROUND_AUDIO_TTS_SOURCE = stringPreferencesKey("background_audio_tts_source")
        private val KEY_BACKGROUND_AUDIO_VOLUME = floatPreferencesKey("background_audio_volume")

        /** 未配置任何风格时的快照，collect 时据此过滤全默认风格 */
        private val DEFAULT_STYLE_SNAPSHOT = StyleSnapshot()

        /**
         * 已从 `presetVoices` 下线、但风格可能仍被用户配置过的音色 id。
         *
         * 备份遍历的是「现存预置音色」，下线项会被漏掉——用户给 `mimo_default`
         * 配的风格会在换设备后凭空消失。它在 `apply` 侧仍可被目录外的音色引用承接
         * （`validVoiceRef` 只校验设置项，风格按 id 落盘，不要求音色存在）。
         */
        private val LEGACY_VOICE_IDS = listOf(LEGACY_DEFAULT_VOICE_ID)
    }

    private val gson = Gson()

    fun serialize(data: BackupData): String = gson.toJson(data)

    /** 解析并校验备份 JSON；格式不符抛 [BackupFormatException] */
    fun parse(json: String): BackupData {
        val data = try {
            gson.fromJson(json, BackupData::class.java)
        } catch (e: JsonSyntaxException) {
            throw BackupFormatException("备份文件不是有效的 JSON")
        } ?: throw BackupFormatException("备份文件内容为空")
        when (data.version) {
            CURRENT_VERSION -> {}
            0 -> throw BackupFormatException("备份文件缺少版本信息")
            else -> throw BackupFormatException("不支持的备份文件版本: ${data.version}，请先升级应用")
        }
        return data
    }

    /**
     * 收集当前用户数据为备份结构。
     *
     * @param includeSettings 收集应用设置（DataStore 白名单 + 预置/内置音色风格）
     * @param includeVoices 收集音色库（非内置克隆音色：元数据 + 参考音频 + 风格）
     */
    suspend fun collect(includeSettings: Boolean, includeVoices: Boolean): BackupData = withContext(Dispatchers.IO) {
        val prefs = dataStore.data.first()

        val settings = if (includeSettings) BackupSettings(
            apiKey = prefs[KEY_API_KEY],
            apiUrl = prefs[KEY_API_URL],
            selectedVoice = prefs[KEY_SELECTED_VOICE],
            selectedVoiceCategory = prefs[KEY_SELECTED_VOICE_CATEGORY],
            lastUsedCloneVoice = prefs[KEY_LAST_USED_CLONE_VOICE],
            lastUsedPresetVoice = prefs[KEY_LAST_USED_PRESET_VOICE],
            synthesisLastUsedPresetVoice = prefs[KEY_SYNTHESIS_LAST_USED_PRESET_VOICE],
            prefetchVoice = prefs[KEY_PREFETCH_VOICE],
            prefetchContentCacheLimit = prefs[KEY_PREFETCH_CONTENT_CACHE_LIMIT],
            styleInstruction = prefs[KEY_STYLE_INSTRUCTION],
            styleTag = prefs[KEY_STYLE_TAG],
            styleControlEnabled = prefs[KEY_STYLE_CONTROL_ENABLED],
            styleScope = prefs[KEY_STYLE_SCOPE],
            debugMode = prefs[KEY_DEBUG_MODE],
            historyContextEnabled = prefs[KEY_HISTORY_CONTEXT_ENABLED],
            synthesisResultCacheEnabled = prefs[KEY_SYNTHESIS_RESULT_CACHE_ENABLED],
            paragraphPauseDuration = prefs[KEY_PARAGRAPH_PAUSE_DURATION],
            backgroundAudioEnabled = prefs[KEY_BACKGROUND_AUDIO_ENABLED],
            backgroundAudioPlaylist = prefs[KEY_BACKGROUND_AUDIO_PLAYLIST],
            backgroundAudioPlayMode = prefs[KEY_BACKGROUND_AUDIO_PLAY_MODE],
            backgroundAudioTtsSource = prefs[KEY_BACKGROUND_AUDIO_TTS_SOURCE],
            backgroundAudioVolume = prefs[KEY_BACKGROUND_AUDIO_VOLUME],
        ) else null

        // 预置音色的风格归属「应用设置」；内置克隆音色本体不导出（目标端自动注册），
        // 但用户可能改过其风格，所以风格随「应用设置」走，靠固定 id 在目标端接上。
        // 除现存预置音色外还要带上已下线音色的固定 id：老用户给 mimo_default 配过风格，
        // 只按现存目录遍历会让那条设置凭空消失（换设备后用户找不到，也说不清丢了什么）。
        val presetStyles = if (includeSettings) {
            val owners = presetVoices.map { it.id } +
                LEGACY_VOICE_IDS +
                cloneManager.clones.value.filter { it.builtIn }.map { it.id }
            owners.mapNotNull { voiceId ->
                val snapshot = styleManager.styleSnapshot(voiceId)
                if (snapshot != DEFAULT_STYLE_SNAPSHOT) voiceId to snapshot else null
            }.toMap()
        } else null

        val voices = if (includeVoices) {
            cloneManager.clones.value
                .filter { !it.builtIn }
                .mapNotNull { clone ->
                    val bytes = cloneManager.getAudioBytes(clone.id)
                    if (bytes == null) {
                        // 参考音频是克隆音色的本体，缺了它音色就废了，宁可少导出不导出残缺数据
                        LogManager.w("BackupManager", "克隆音色音频缺失，跳过导出: ${clone.name}")
                        return@mapNotNull null
                    }
                    VoiceCloneBackup(
                        id = clone.id,
                        name = clone.name,
                        mimeType = clone.mimeType,
                        createdAt = clone.createdAt,
                        audioBase64 = Base64.getEncoder().encodeToString(bytes),
                        style = styleManager.styleSnapshot(clone.id),
                    )
                }
        } else null

        BackupData(
            version = CURRENT_VERSION,
            exportedAt = System.currentTimeMillis(),
            appVersion = appVersionName,
            settings = settings,
            presetStyles = presetStyles,
            voices = voices,
        )
    }

    /**
     * 预估备份体积（不落盘、不序列化）。
     *
     * 音色库按「参考音频原始字节 → Base64 字符数」算，与 [collect] 同一口径：
     * `ceil(n/3)*4` 且不含换行。这里刻意**不**做 JSON 序列化——那要生成一份完整
     * 字符串只为量长度，克隆音色下是几 MB 的临时分配；体积差异在 JSON 骨架
     * （字段名/括号）上只占个位数百分比，标注为「约」即可。
     *
     * 音频读取失败的克隆音色在导出时会被 [collect] 跳过，预估同样跳过，
     * 保证「预估体积」与「实际体积」不会因为同一个文件而分叉。
     */
    suspend fun estimateSize(includeSettings: Boolean, includeVoices: Boolean): BackupSizeEstimate =
        withContext(Dispatchers.IO) {
            var settingsBytes = 0L
            var voicesBytes = 0L
            var voiceCount = 0

            if (includeSettings) {
                // 应用设置是固定字段集（21 项）+ 预置/内置音色的风格快照，
                // 字段名与值都很短，用 2 KB 常量即可表达量级
                settingsBytes = SETTINGS_JSON_OVERHEAD
            }

            if (includeVoices) {
                cloneManager.clones.value
                    .filter { !it.builtIn }
                    .forEach { clone ->
                        val bytes = cloneManager.getAudioBytes(clone.id) ?: return@forEach
                        // Base64 后的字符数按 UTF-8 单字节计，即 JSON 字符串长度
                        voicesBytes += base64Length(bytes.size) + VOICE_METADATA_OVERHEAD
                        voiceCount++
                    }
            }

            BackupSizeEstimate(
                settingsBytes = settingsBytes,
                voicesBytes = voicesBytes,
                voiceCount = voiceCount,
            )
        }

    /**
     * 将备份恢复到本机（覆盖式）。
     *
     * 顺序：先音色后设置——设置里的音色引用（选中/系统TTS/预制等）校验时，
     * 本次导入的音色 id 必须已经就位。设置项在一次 DataStore 事务内整体写入；
     * 引用类 key 指向「预置 ∪ 本地克隆 ∪ 本次导入克隆」之外的 id 时跳过
     *（ConfigManager 对悬空引用有回退兜底，但导入时就跳过更干净，统计也更准确）。
     */
    suspend fun apply(data: BackupData): ImportResult = withContext(Dispatchers.IO) {
        var voicesImported = 0
        var voicesFailed = 0

        // ---- 1. 音色库 ----
        val importedVoiceIds = mutableSetOf<String>()
        data.voices?.forEach { voice ->
            val audio = try {
                Base64.getDecoder().decode(voice.audioBase64)
            } catch (_: IllegalArgumentException) {
                LogManager.w("BackupManager", "音色音频 Base64 非法，跳过: ${voice.name}")
                null
            }
            val ok = audio != null && cloneManager.importClone(voice.id, voice.name, audio, voice.mimeType)
            if (ok) {
                voicesImported++
                importedVoiceIds += voice.id
                voice.style?.let { styleManager.saveStyle(voice.id, it) }
            } else {
                voicesFailed++
            }
        }

        // ---- 2. 预置/内置音色风格（归属「应用设置」）----
        data.presetStyles?.forEach { (voiceId, snapshot) ->
            // key 是 MD5(voiceId)，预置 id 与内置克隆 id 全设备固定，无需校验存在性
            styleManager.saveStyle(voiceId, snapshot)
        }

        // ---- 3. 应用设置 ----
        var skipped = 0
        val stringSets = mutableListOf<Pair<Preferences.Key<String>, String>>()
        val boolSets = mutableListOf<Pair<Preferences.Key<Boolean>, Boolean>>()
        val intSets = mutableListOf<Pair<Preferences.Key<Int>, Int>>()
        val floatSets = mutableListOf<Pair<Preferences.Key<Float>, Float>>()

        val settings = data.settings
        if (settings != null) {
            val knownVoiceIds = presetVoices.map { it.id }.toSet() +
                cloneManager.clones.value.map { it.id }.toSet() +
                importedVoiceIds
            val validVoiceRef: (String) -> Boolean = { it in knownVoiceIds }
            val validCategory: (String) -> Boolean = { it == "PRESET" || it == "CLONE" }
            val validScope: (String) -> Boolean = {
                it == PerVoiceStyleConfig.SCOPE_ALL || it == PerVoiceStyleConfig.SCOPE_HTTP_ONLY ||
                    it == PerVoiceStyleConfig.SCOPE_APP_ONLY
            }

            fun considerString(key: Preferences.Key<String>, value: String?, validate: ((String) -> Boolean)? = null) {
                if (value == null) return
                if (validate != null && !validate(value)) {
                    skipped++
                    return
                }
                stringSets.add(Pair(key, value))
            }

            /**
             * 音色类设置项：先迁移已下线音色，再校验是否指向现存音色。
             *
             * 旧备份文件里可能存着 `mimo_default`；直接校验会被当成「引用不存在的音色」
             * 而静默跳过，用户恢复后音色悄悄变回默认——文案说恢复成功，实际没恢复。
             * 迁移到等价音色（冰糖）后才算一次真正的写回。
             */
            fun considerVoiceString(key: Preferences.Key<String>, value: String?) {
                considerString(key, value?.let(::migrateLegacyVoiceId), validVoiceRef)
            }

            /**
             * 「跟随应用内音色」类设置项（prefetch_voice）：
             * 空串是合法持久值（= 跟随应用内），不是悬空引用，直接放行；
             * 非空才按音色引用校验。否则恢复到没有克隆音色的设备上，
             * 「跟随」状态恢复不了，还虚增 settingsSkipped 误导用户。
             */
            fun considerFollowVoiceString(key: Preferences.Key<String>, value: String?) {
                if (value == null) return
                if (value.isEmpty()) {
                    stringSets.add(Pair(key, value))
                } else {
                    considerVoiceString(key, value)
                }
            }

            fun considerBool(key: Preferences.Key<Boolean>, value: Boolean?) {
                if (value != null) boolSets.add(Pair(key, value))
            }

            fun considerInt(key: Preferences.Key<Int>, value: Int?) {
                if (value != null) intSets.add(Pair(key, value))
            }

            fun considerFloat(key: Preferences.Key<Float>, value: Float?) {
                if (value != null) floatSets.add(Pair(key, value))
            }

            // 备份文件里的 Key/URL 同样过清洗：旧包可能存着带换行的 Key（见 ConfigManager.sanitizeApiKey）
            considerString(KEY_API_KEY, settings.apiKey?.let { ConfigManager.sanitizeApiKey(it) })
            considerString(KEY_API_URL, settings.apiUrl?.trim())
            considerVoiceString(KEY_SELECTED_VOICE, settings.selectedVoice)
            considerString(KEY_SELECTED_VOICE_CATEGORY, settings.selectedVoiceCategory, validCategory)
            considerString(KEY_LAST_USED_CLONE_VOICE, settings.lastUsedCloneVoice, validVoiceRef)
            considerString(KEY_LAST_USED_PRESET_VOICE, settings.lastUsedPresetVoice, validVoiceRef)
            considerString(KEY_SYNTHESIS_LAST_USED_PRESET_VOICE, settings.synthesisLastUsedPresetVoice, validVoiceRef)
            considerFollowVoiceString(KEY_PREFETCH_VOICE, settings.prefetchVoice)
            // 章数上限与设置页同一范围（0=关闭，99 上限），越界值视为脏数据
            settings.prefetchContentCacheLimit?.let { intSets.add(Pair(KEY_PREFETCH_CONTENT_CACHE_LIMIT, it.coerceIn(0, 99))) }
            considerString(KEY_STYLE_INSTRUCTION, settings.styleInstruction)
            considerString(KEY_STYLE_TAG, settings.styleTag)
            considerBool(KEY_STYLE_CONTROL_ENABLED, settings.styleControlEnabled)
            considerString(KEY_STYLE_SCOPE, settings.styleScope, validScope)
            considerBool(KEY_DEBUG_MODE, settings.debugMode)
            considerBool(KEY_HISTORY_CONTEXT_ENABLED, settings.historyContextEnabled)
            considerBool(KEY_SYNTHESIS_RESULT_CACHE_ENABLED, settings.synthesisResultCacheEnabled)
            considerInt(KEY_PARAGRAPH_PAUSE_DURATION, settings.paragraphPauseDuration)
            considerBool(KEY_BACKGROUND_AUDIO_ENABLED, settings.backgroundAudioEnabled)
            considerString(KEY_BACKGROUND_AUDIO_PLAYLIST, settings.backgroundAudioPlaylist)
            considerString(KEY_BACKGROUND_AUDIO_PLAY_MODE, settings.backgroundAudioPlayMode)
            considerString(KEY_BACKGROUND_AUDIO_TTS_SOURCE, settings.backgroundAudioTtsSource)
            considerFloat(KEY_BACKGROUND_AUDIO_VOLUME, settings.backgroundAudioVolume)

            dataStore.edit { prefs ->
                stringSets.forEach { (k, v) -> prefs[k] = v }
                boolSets.forEach { (k, v) -> prefs[k] = v }
                intSets.forEach { (k, v) -> prefs[k] = v }
                floatSets.forEach { (k, v) -> prefs[k] = v }
            }
        }

        ImportResult(
            settingsApplied = stringSets.size + boolSets.size + intSets.size + floatSets.size,
            settingsSkipped = skipped,
            voicesImported = voicesImported,
            voicesFailed = voicesFailed,
        )
    }
}
