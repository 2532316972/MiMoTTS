package com.mimotts.tts

import android.content.Context
import android.media.AudioFormat
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.speech.tts.SynthesisCallback
import android.speech.tts.SynthesisRequest
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeechService
import android.speech.tts.Voice
import com.mimotts.BuildConfig
import com.mimotts.MiMoTTSApplication
import com.mimotts.core.AnnouncementClient
import com.mimotts.core.ConfigManager
import com.mimotts.core.LogManager
import com.mimotts.core.ParagraphSynthesizer
import com.mimotts.core.SynthesisException
import com.mimotts.core.UpdateCheckResult
import com.mimotts.core.VoiceCloneManager
import com.mimotts.core.VoiceDisplayNameResolver
import com.mimotts.data.presetVoices
import com.mimotts.service.TtsNotificationManager
import com.mimotts.text.ServiceText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.Locale

/**
 * Android 系统语音引擎：设置 → 文字转语音输出 中可选择本应用。
 *
 * 薄适配层：框架协议（语言 / 音色 / PCM 输出）在此翻译，合成业务全部委托
 * [SystemTtsEngine]——它经 [ParagraphSynthesizer] 与 HTTP 朗读共用同一套
 * 风格决策 / 克隆分流 / 段落历史逻辑。绑定拉起即用，无需前台通知；
 * 端口 4000 的 HTTP 服务与本引擎相互独立、可同时可用。
 *
 * 服务级语义与 HTTP 模式对齐：API Key 缺失/失效通知（成功合成后撤销）、背景音朗读活动
 * 上报（附加/交付/终止，驱动背景音 AUTO 方式）、段落间隔静音、空文本短静音、
 * 强制更新拦截（拒绝合成 + 通知 + 30 分钟轮询）。
 * WakeLock/WiFiLock 采用「朗读期持有」策略：合成期间获取、结束/停止后延迟释放，
 * 空闲不持锁——比 HTTP 服务全程持锁省电（连续朗读时因框架流水线自然连续持有）。
 *
 * 关键约束（详见 AGENTS.md「系统 TTS 约束」）：
 * - 引擎只能输出裸 PCM16，`start()` 声明采样率/声道后分片 ≤8192 字节写入
 * - 默认音色 = 应用内选中的音色（Legado 不调 setVoice/setLanguage）
 * - 合成线程由框架串行调度，长段落阻塞（克隆 7s+）属正常现象
 */
class MimoTtsEngineService : TextToSpeechService() {

    companion object {
        private const val TAG = "SystemTts"

        /** 朗读停止/段落间隔超过该时长后释放锁；连续朗读时下一次合成会取消释放（框架流水线间隔远小于此值） */
        private const val LOCK_RELEASE_DELAY_MS = 10_000L
    }

    private lateinit var configManager: ConfigManager
    private lateinit var voiceCatalog: TtsVoiceCatalog
    private lateinit var engine: SystemTtsEngine
    private lateinit var notificationManager: TtsNotificationManager
    private lateinit var cloneManager: VoiceCloneManager
    private lateinit var announcementClient: AnnouncementClient

    /** 更新轮询等异步工作（与 TtsForegroundService.serviceScope 同角色） */
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var hasNotifiedApiKeyError = false
    private var hasNotifiedUpdateRequired = false
    private var updateCheckResult: UpdateCheckResult? = null

    /** 朗读期持有的锁：合成期间获取，停止后延迟释放（setReferenceCounted(false)，幂等获取） */
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val releaseLocksRunnable = Runnable { releaseTtsLocks() }

    override fun onCreate() {
        super.onCreate()
        val app = applicationContext as MiMoTTSApplication
        configManager = app.configManager
        cloneManager = VoiceCloneManager.getInstance(applicationContext)
        announcementClient = app.announcementClient
        notificationManager = TtsNotificationManager(applicationContext)
        createTtsLocks()

        val paragraphSynthesizer = ParagraphSynthesizer(
            // 单例纪律：风格读写全应用共享 Application 上的实例，此处不另建
            perVoiceStyle = app.perVoiceStyleManager,
            synthesizer = app.ttsSynthesizer,
            paragraphHistory = app.paragraphHistory,
            isCloneVoice = { cloneManager.getClone(it) != null },
            logTag = TAG,
        )
        voiceCatalog = TtsVoiceCatalog(
            presets = presetVoices.map {
                TtsVoiceCatalog.PresetVoice(
                    id = it.id,
                    displayName = it.displayName,
                    // 语言标签唯一真相源在 data/VoiceData.kt（英文音色自带 en-US），此处不再硬编码 id 集合
                    languageTag = it.languageTag,
                )
            },
            clonesProvider = { cloneManager.clones.value.map { clone -> clone.id to clone.name } },
        )
        engine = SystemTtsEngine(
            config = configManager,
            paragraphSynthesizer = paragraphSynthesizer,
            voiceCatalog = voiceCatalog,
            onSynthesisError = ::onSynthesisError,
            onRequestSucceeded = ::onRequestSucceeded,
            resolveVoiceDisplayName = ::resolveVoiceDisplayName,
        )
        startUpdateChecker()
    }

    override fun onDestroy() {
        engine.cancelActive()
        mainHandler.removeCallbacks(releaseLocksRunnable)
        releaseTtsLocks()
        serviceScope.cancel()
        super.onDestroy()
    }

    // ── 与 HTTP 模式对齐的服务级回调 ──

    /** API Key 缺失/失效：每次会话只提醒一次（同 TtsForegroundService.onSynthesisError） */
    private fun onSynthesisError(e: SynthesisException) {
        when (e) {
            is SynthesisException.ApiKeyMissing -> notifyApiKeyErrorOnce(e.message)
            is SynthesisException.ApiKeyInvalid -> notifyApiKeyErrorOnce(e.message)
            // 克隆参考音频不可用：同为「重试无意义」的用户侧配置问题
            is SynthesisException.CloneAudioMissing -> notifyApiKeyErrorOnce(e.message)
            else -> Unit
        }
    }

    private fun notifyApiKeyErrorOnce(message: String?) {
        if (hasNotifiedApiKeyError) return
        hasNotifiedApiKeyError = true
        LogManager.e(TAG, "API Key 异常: $message")
        notificationManager.showApiKeyErrorNotification(message ?: ServiceText.apiKeyMissingNotify)
    }

    /**
     * 真实合成成功：撤销 Key 错误通知。
     *
     * 背景音的朗读活动信号由 [onSynthesizeText] 的附加/交付与 [onStop] 的终止上报，
     * 此处无需再通知播放器。
     */
    private fun onRequestSucceeded() {
        if (hasNotifiedApiKeyError) {
            hasNotifiedApiKeyError = false
            notificationManager.cancelErrorNotification()
        }
    }

    /** 音色显示名解析：克隆名 → 预置显示名 → 原样兜底（同 ServiceComponents） */
    private fun resolveVoiceDisplayName(voice: String): String =
        VoiceDisplayNameResolver.resolve(voice) { cloneManager.getClone(it) }

    // ── 强制更新拦截（同 TtsForegroundService.startUpdateChecker / TtsNanoHttpd 的版本门）──

    private fun startUpdateChecker() {
        serviceScope.launch {
            announcementClient.lastResult.collect { result ->
                // 与 TtsForegroundService 同一兜底：失败结果不覆盖版本门
                if (result == null || result.fetchFailed) return@collect
                updateCheckResult = result
                if (result.forceUpdate) onForceUpdate()
            }
        }
        serviceScope.launch {
            while (true) {
                try {
                    val currentVersion = packageManager.getPackageInfo(packageName, 0).versionName
                        ?: BuildConfig.VERSION_NAME
                    val fingerprint = announcementClient.generateDeviceFingerprint()
                    announcementClient.checkForceUpdate(currentVersion, fingerprint)
                } catch (e: Exception) {
                    LogManager.e(TAG, "更新检查失败", e)
                }
                delay(30 * 60 * 1000L)
            }
        }
    }

    private fun onForceUpdate() {
        if (hasNotifiedUpdateRequired) return
        hasNotifiedUpdateRequired = true
        updateCheckResult?.let { result ->
            LogManager.w(TAG, "版本过低，拒绝系统TTS合成: current=${BuildConfig.VERSION_NAME}, required=${result.version}")
            notificationManager.showUpdateRequiredNotification(result.version, result.message)
        }
    }

    // ── 朗读期持有的锁（空闲不持锁，比 HTTP 全程持锁省电）──

    @Suppress("DEPRECATION")
    private fun createTtsLocks() {
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mimotts:tts_engine").apply {
            setReferenceCounted(false)
        }
        try {
            val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            wifiLock = wifiManager.createWifiLock(
                WifiManager.WIFI_MODE_FULL_HIGH_PERF,
                "mimotts:tts_engine_wifi",
            ).apply { setReferenceCounted(false) }
        } catch (e: Exception) {
            LogManager.w(TAG, "创建WiFi锁失败: ${e.message}")
        }
    }

    /** 合成开始：取消待释放的定时（连续朗读时框架流水线间隔远小于释放延迟，锁自然连续持有） */
    @Synchronized
    private fun acquireTtsLocks() {
        mainHandler.removeCallbacks(releaseLocksRunnable)
        wakeLock?.acquire()
        try {
            wifiLock?.acquire()
        } catch (e: Exception) {
            LogManager.w(TAG, "获取WiFi锁失败: ${e.message}")
        }
    }

    /** 合成结束/停止：延迟释放，覆盖框架起播与段间隙 */
    private fun scheduleReleaseTtsLocks() {
        mainHandler.removeCallbacks(releaseLocksRunnable)
        mainHandler.postDelayed(releaseLocksRunnable, LOCK_RELEASE_DELAY_MS)
    }

    /** 与 [acquireTtsLocks] 串行化：释放定时越过 removeCallbacks 执行时，后续 acquire 仍能正确持有 */
    @Synchronized
    private fun releaseTtsLocks() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wifiLock?.let { if (it.isHeld) it.release() }
    }

    // ── 合成 ──

    override fun onSynthesizeText(request: SynthesisRequest, callback: SynthesisCallback) {
        acquireTtsLocks()
        try {
            // 协议顺序（start / error / done）统一由 TtsSink 负责，适配器只转发
            val sink = TtsSink(FrameworkSink(callback))
            // 版本门（对齐 TtsNanoHttpd）：强制更新期间拒绝合成并提醒更新
            updateCheckResult?.let { result ->
                if (result.forceUpdate) {
                    onForceUpdate()
                    sink.fail(TtsFailure.INVALID_REQUEST)
                    return
                }
            }
            val text = request.charSequenceText?.toString() ?: ""
            engine.synthesizeBlocking(
                text = text,
                voiceName = request.voiceName ?: "",
                speechRatePercent = request.speechRate,
                pitchPercent = request.pitch,
                sink = sink,
            )
        } finally {
            scheduleReleaseTtsLocks()
        }
    }

    override fun onStop() {
        engine.cancelActive()
        scheduleReleaseTtsLocks()
    }

    /**
     * 框架 [SynthesisCallback] → [TtsAudioPort] 适配器。
     *
     * **只做原样转发**：start / error / done 的顺序由 [TtsSink] 保证。
     * 历史 bug 正是出在这里自己拼顺序——先 error 再补 start，补发的 start 必然
     * 失败（错误码已置位），于是错误码永远派发不出去，客户端表现为「卡一下整段消失」。
     */
    private inner class FrameworkSink(private val callback: SynthesisCallback) : TtsAudioPort {

        override fun maxBufferSize(): Int = callback.maxBufferSize

        override fun start(sampleRate: Int, channelCount: Int): Boolean =
            callback.start(sampleRate, AudioFormat.ENCODING_PCM_16BIT, channelCount) != TextToSpeech.ERROR

        override fun audioAvailable(buffer: ByteArray, offset: Int, length: Int): Int =
            callback.audioAvailable(buffer, offset, length)

        override fun rangeStart(markerInFrames: Int, start: Int, end: Int) {
            callback.rangeStart(markerInFrames, start, end)
        }

        override fun done() {
            callback.done()
        }

        override fun error(code: Int) {
            callback.error(code)
        }
    }

    // ── 语言 ──

    override fun onGetLanguage(): Array<String> = arrayOf("zh", "CN", "")

    override fun onIsLanguageAvailable(language: String?, country: String?, variant: String?): Int =
        when (language?.lowercase()) {
            "zh" ->
                if (country.isNullOrBlank() || country.lowercase() == "cn") {
                    TextToSpeech.LANG_COUNTRY_AVAILABLE
                } else {
                    TextToSpeech.LANG_AVAILABLE
                }
            "en" -> TextToSpeech.LANG_AVAILABLE
            else -> TextToSpeech.LANG_NOT_SUPPORTED
        }

    override fun onLoadLanguage(language: String?, country: String?, variant: String?): Int =
        onIsLanguageAvailable(language, country, variant)

    // ── 音色（系统设置页与第三方客户端的 Voice 列表）──

    override fun onGetVoices(): List<Voice> =
        voiceCatalog.voices().map { info ->
            Voice(
                info.name,
                localeFor(info.languageTag),
                Voice.QUALITY_HIGH,
                // 云端合成、整段返回，延迟按最差档声明
                Voice.LATENCY_VERY_HIGH,
                true,
                emptySet(),
            )
        }

    override fun onGetDefaultVoiceNameFor(language: String?, country: String?, variant: String?): String {
        // 框架在 binder 线程调用，必须同步返回；快照读取是内存值 + 首次 IO
        val cfg = runBlocking { configManager.snapshot() }

        // 目录内部按语言挑：英文请求优先应用内选中的英文音色，其余走默认链
        return voiceCatalog.defaultVoiceNameFor(language ?: "", cfg.voice)
    }

    override fun onIsValidVoiceName(voiceName: String?): Int =
        if (voiceName != null && voiceCatalog.resolve(voiceName) != null) {
            TextToSpeech.SUCCESS
        } else {
            TextToSpeech.ERROR
        }

    override fun onLoadVoice(voiceName: String?): Int = onIsValidVoiceName(voiceName)

    private fun localeFor(languageTag: String): Locale =
        if (languageTag.startsWith("en", ignoreCase = true)) Locale.US else Locale.SIMPLIFIED_CHINESE
}
