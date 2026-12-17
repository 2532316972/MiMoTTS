package com.mimotts.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager
import com.mimotts.core.LogManager
import com.mimotts.core.SynthesisException
import com.mimotts.core.UpdateCheckResult
import com.mimotts.audio.PlayMode
import com.mimotts.text.ServiceText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

class TtsForegroundService : Service() {

    companion object {
        const val ACTION_START = "com.mimotts.START_SERVER"
        const val ACTION_STOP = "com.mimotts.STOP_SERVER"
    }

    private var server: TtsNanoHttpd? = null
    private val serverStarting = AtomicBoolean(false)
    private val updateCheckerStarted = AtomicBoolean(false)

    private lateinit var components: ServiceComponents
    private lateinit var ttsRequestHandler: TtsRequestHandler
    private lateinit var prefetchRequestHandler: PrefetchRequestHandler
    private lateinit var notificationManager: TtsNotificationManager

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var hasNotifiedApiKeyError = false
    private var hasNotifiedUpdateRequired = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var updateCheckResult: UpdateCheckResult? = null

    override fun onCreate() {
        super.onCreate()
        components = ServiceComponents(applicationContext)
        notificationManager = TtsNotificationManager(applicationContext)

        ttsRequestHandler = TtsRequestHandler(
            config = components.configManager,
            perVoiceStyle = components.perVoiceStyleManager,
            synthesizer = components.apiClient,
            audioPipeline = components.audioPipeline,
            paragraphHistory = components.paragraphHistory,
            isCloneVoice = ::isCloneVoice,
            resolveVoiceDisplayName = ::resolveVoiceDisplayName,
            fallbackSilentMp3 = ::generateSilentMp3,
            pauseSilentMp3 = ::generateSilentMp3,
            onSynthesisError = ::onSynthesisError,
            onRequestSucceeded = ::onRequestSucceeded,
        )

        prefetchRequestHandler = PrefetchRequestHandler(
            lookup = components.prefetchBookManager,
            config = components.configManager,
            perVoiceStyle = components.perVoiceStyleManager,
            synthesizer = components.apiClient,
            paragraphHistory = components.paragraphHistory,
            audioPipeline = components.audioPipeline,
            isCloneVoice = ::isCloneVoice,
            fallbackSilentMp3 = ::generateSilentMp3,
            pauseSilentMp3 = ::generateSilentMp3,
            onSynthesisError = ::onSynthesisError,
        )

        acquireWakeLocks()
        observeBackgroundAudioConfig()
    }

    private fun isCloneVoice(voiceId: String): Boolean = components.isCloneVoice(voiceId)

    private fun resolveVoiceDisplayName(voice: String): String = components.resolveVoiceDisplayName(voice)

    private fun generateSilentMp3(): ByteArray = components.generateSilentMp3()

    private fun generateSilentMp3(durationMs: Int): ByteArray = components.generateSilentMp3(durationMs)

    /**
     * 合成失败回调。API Key 缺失/无效、克隆参考音频不可用都是**用户侧配置问题**：
     * 朗读整章时每个段落都会失败一次回调一次，日志与通知一样按会话去重
     * （[hasNotifiedApiKeyError] 由 [onRequestSucceeded] 在成功一次后复位），
     * 否则日志页会被同一句 `API Key未配置` 刷满。
     */
    private fun onSynthesisError(e: SynthesisException) {
        if (hasNotifiedApiKeyError) return
        val logMessage: String
        val notifyMessage: String
        when (e) {
            is SynthesisException.ApiKeyMissing -> {
                logMessage = ServiceText.apiKeyMissingLog
                notifyMessage = e.message ?: ServiceText.apiKeyMissingNotify
            }
            is SynthesisException.ApiKeyInvalid -> {
                logMessage = ServiceText.apiKeyInvalidLog
                notifyMessage = e.message ?: ServiceText.apiKeyInvalidNotify
            }
            // 克隆参考音频不可用：同样是用户侧配置问题，重试无意义——一并通知
            is SynthesisException.CloneAudioMissing -> {
                logMessage = ServiceText.cloneAudioMissingLog(e.message)
                notifyMessage = e.message ?: ServiceText.cloneAudioMissingNotify
            }
            else -> return
        }
        hasNotifiedApiKeyError = true
        LogManager.e("TtsServer", logMessage)
        notificationManager.showApiKeyErrorNotification(notifyMessage)
    }

    private fun onRequestSucceeded(snapshot: com.mimotts.core.TtsRequestConfig.Snapshot) {
        if (hasNotifiedApiKeyError) {
            hasNotifiedApiKeyError = false
            notificationManager.cancelErrorNotification()
        }
    }

    private fun observeBackgroundAudioConfig() {
        serviceScope.launch {
            combine(
                components.configManager.backgroundAudioEnabled,
                components.configManager.backgroundAudioPlaylist,
                components.configManager.backgroundAudioPlayMode,
                components.configManager.backgroundAudioVolume
            ) { enabled, playlist, mode, vol ->
                BackgroundAudioSnapshot(enabled, playlist, mode, vol)
            }.collect { s ->
                components.backgroundAudioPlayer.configure(s.playlist, PlayMode.fromName(s.playMode), s.volume)
                components.backgroundAudioPlayer.setEnabled(s.enabled)
            }
        }
    }

    /** 背景音四项配置的合并快照（combine 需要单载荷类型） */
    private data class BackgroundAudioSnapshot(
        val enabled: Boolean,
        val playlist: List<String>,
        val playMode: String,
        val volume: Float,
    )

    private fun acquireWakeLocks() {
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mimotts:tts_service").apply { acquire() }
        try {
            val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            wifiLock = wifiManager.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "mimotts:tts_wifi")
            wifiLock?.acquire()
        } catch (e: Exception) {
            LogManager.w("TtsServer", "获取WiFi锁失败: ${e.message}")
        }
    }

    private fun releaseWakeLocks() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        wifiLock?.let { if (it.isHeld) it.release() }
        wifiLock = null
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopServer()
            else -> {
                if (!enterForeground()) return START_NOT_STICKY
                startServer()
            }
        }
        return START_STICKY
    }

    /**
     * 提升为前台服务。清单已声明 FOREGROUND_SERVICE_SPECIAL_USE，但部分设备（系统更新或
     * 应用自更新后）权限授予状态与清单不同步，startForeground 会抛 SecurityException——
     * 若不捕获，进程崩溃后在 START_STICKY 下反复拉起形成崩溃循环。此处降级为一次性失败：
     * 通知用户自救步骤，返回 START_NOT_STICKY 阻止系统再拉起。
     */
    private fun enterForeground(): Boolean {
        return try {
            startForeground(TtsNotificationManager.NOTIFICATION_ID, notificationManager.buildNotification(ServiceText.serviceStarting))
            true
        } catch (e: SecurityException) {
            val granted = checkSelfPermission(android.Manifest.permission.FOREGROUND_SERVICE_SPECIAL_USE) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
            LogManager.e(
                "TtsServer",
                "前台服务启动失败：系统判定未授予 FGS specialUse 权限（运行时自检 granted=$granted，清单已声明）。" +
                    "常见于系统更新/应用自更新后权限授予状态不同步，请重启手机；若仍失败请卸载重装应用",
                e
            )
            notificationManager.showStartupFailedNotification(ServiceText.fgsPermissionFailed)
            stopSelf()
            false
        }
    }

    private fun startServer() {
        if (!serverStarting.compareAndSet(false, true)) return
        serviceScope.launch {
            try {
                if (server?.isAlive == true) {
                    val port = components.configManager.serverPort
                    startForeground(TtsNotificationManager.NOTIFICATION_ID, notificationManager.buildNotification(ServiceText.serviceRunning(port)))
                    return@launch
                }
                server?.stop()
                server = null

                val port = components.configManager.serverPort
                server = TtsNanoHttpd(
                    port = port,
                    ttsRequestHandler = ttsRequestHandler,
                    prefetchRequestHandler = prefetchRequestHandler,
                    silentGenerator = components.silentGenerator,
                    getUpdateCheckResult = { updateCheckResult },
                    onForceUpdate = {
                        if (!hasNotifiedUpdateRequired) {
                            updateCheckResult?.let { result ->
                                notificationManager.showUpdateRequiredNotification(result.version, result.message)
                            }
                            hasNotifiedUpdateRequired = true
                        }
                    },
                )
                // 端口绑定失败（最常见：端口 4000 被占用）绝不能静默：首页按设计不展示
                // 服务状态，用户侧唯一感知就是「阅读里导入成功却没声音」。走通知把
                // 原因与自救步骤送达（复用 FGS 权限失败同一条错误通知通道）
                try {
                    server?.start()
                } catch (e: Exception) {
                    LogManager.e("TtsServer", "服务启动失败（端口 $port）", e)
                    notificationManager.showStartupFailedNotification(
                        ServiceText.portBindFailed(port)
                    )
                    stopSelf()
                    return@launch
                }

                // 服务状态落盘必须单独容错：它只用于设置页展示，磁盘满时 dataStore.edit
                // 会抛 IOException。若与端口绑定共用一个 catch，就会出现「端口明明已经
                // 监听成功，服务却自杀关掉端口」——阅读侧随即 ConnectException，用户看到
                // 的就是「突然连不上」，提示文案还会误导成「端口被占用」
                runCatching { components.configManager.setServerRunning(true) }
                    .onFailure { e ->
                        LogManager.e("TtsServer", "服务已监听端口 $port，但服务状态落盘失败（常见原因：磁盘已满）", e)
                        notificationManager.showStartupFailedNotification(
                            ServiceText.stateSaveFailed(port)
                        )
                    }

                try {
                    LogManager.i("TtsServer", "服务启动 端口=$port")
                    startForeground(TtsNotificationManager.NOTIFICATION_ID, notificationManager.buildNotification(ServiceText.serviceRunning(port)))
                    hasNotifiedApiKeyError = false
                    startUpdateChecker()
                } catch (e: Exception) {
                    LogManager.e("TtsServer", "服务启动收尾失败（端口 $port）", e)
                    notificationManager.showStartupFailedNotification(
                        ServiceText.startupFinalizeFailed(port)
                    )
                    stopSelf()
                }
            } finally {
                serverStarting.set(false)
            }
        }
    }

    private fun stopServer() {
        LogManager.i("TtsServer", "服务停止")
        server?.stop()
        server = null
        serviceScope.launch { runCatching { components.configManager.setServerRunning(false) } }
        stopForeground(STOP_FOREGROUND_REMOVE)
        notificationManager.cancelErrorNotification()
        stopSelf()
    }

    private fun startUpdateChecker() {
        if (!updateCheckerStarted.compareAndSet(false, true)) return
        serviceScope.launch {
            components.announcementClient.lastResult.collect { result ->
                // 失败结果不进 flow（checkForceUpdate 已保证）；此处再兜底一层：
                // 绝不把「没拿到数据」当成「没有新版本」写进版本门——那等于把
                // forceUpdate 的合成拒绝静默拆除，且用户不会再收到任何提示
                if (result == null || result.fetchFailed) return@collect
                updateCheckResult = result
                if (result.forceUpdate == true && !hasNotifiedUpdateRequired) {
                    notificationManager.showUpdateRequiredNotification(result.version, result.message)
                    hasNotifiedUpdateRequired = true
                }
            }
        }
        serviceScope.launch {
            while (true) {
                try {
                    val currentVersion = packageManager.getPackageInfo(packageName, 0).versionName ?: com.mimotts.BuildConfig.VERSION_NAME
                    val fingerprint = components.announcementClient.generateDeviceFingerprint()
                    components.announcementClient.checkForceUpdate(currentVersion, fingerprint)
                } catch (e: Exception) {
                    LogManager.e("TtsServer", "更新检查失败", e)
                }
                delay(30 * 60 * 1000L)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        // 播放器是 Application 级单例：服务销毁只停播放不释放，下次启动复用。
        components.backgroundAudioPlayer.stop()
        releaseWakeLocks()
        server?.stop()
        serviceScope.cancel()
    }
}
