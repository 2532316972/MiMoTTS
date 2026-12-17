package com.mimotts

import android.app.Application
import com.mimotts.audio.AudioLogger
import com.mimotts.audio.AudioPipeline
import com.mimotts.audio.BackgroundAudioPlayer
import com.mimotts.audio.BackgroundAudioProvider
import com.mimotts.audio.MediaSessionGate
import com.mimotts.core.AnnouncementClient
import com.mimotts.core.AnnouncementConfig
import com.mimotts.core.BackupManager
import com.mimotts.core.BuiltInStyleInitializer
import com.mimotts.core.ConfigManager
import com.mimotts.core.CrashHandler
import com.mimotts.core.LogManager
import com.mimotts.core.MiMoApiClient
import com.mimotts.core.PerVoiceStyleManager
import com.mimotts.core.ParagraphHistory
import com.mimotts.core.TtsSynthesizer
import com.mimotts.core.VoiceCloneManager
import com.mimotts.core.prefetch.LegadoWebClient
import com.mimotts.core.prefetch.PrefetchBackup
import com.mimotts.core.prefetch.PrefetchBookManager
import com.mimotts.core.prefetch.PrefetchStore
import com.mimotts.core.prefetch.PrefetchTaskStatus
import com.mimotts.data.presetVoices
import com.mimotts.service.PrefetchForegroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File

class MiMoTTSApplication : Application() {

    /**
     * 首次启动初始化专用作用域。
     *
     * 内置音色解压（assets → 内部存储）与内置风格写入 DataStore 都是磁盘 IO，
     * 且只在首次启动执行一次。放在主线程会让新用户「点了图标半天黑屏」。
     */
    private val initScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * 界面写入专用作用域（生命周期同进程）。
     *
     * 页面级 scope（rememberCoroutineScope / viewModelScope）会在退出页面时被取消，
     * 最后一次 DataStore 写入可能因此丢失（用户在输入框打完字立刻返回就会丢几个字）。
     * 风格配置这类「小但必须落盘」的写入统一放这里。
     */
    val writeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * 全局唯一的 ConfigManager 实例。
     *
     * 所有需要配置的组件应引用此实例，避免重复创建
     * （每次 new ConfigManager 都会创建新的 CoroutineScope）。
     */
    val configManager: ConfigManager by lazy {
        ConfigManager(applicationContext)
    }

    val perVoiceStyleManager: PerVoiceStyleManager by lazy {
        PerVoiceStyleManager(configManager.dataStore)
    }

    /** 配置备份与恢复（设置页「备份与恢复」使用），与 ConfigManager 共享同一 DataStore */
    val backupManager: BackupManager by lazy {
        BackupManager(
            dataStore = configManager.dataStore,
            cloneManager = VoiceCloneManager.getInstance(this),
            styleManager = perVoiceStyleManager,
            appVersionName = BuildConfig.VERSION_NAME,
        )
    }

    override fun onCreate() {
        super.onCreate()
        CrashHandler.init(this)
        LogManager.init(this, configManager.debugMode)
        CrashHandler.install()
        // 先快照上次运行的残留标记再置位本次运行，顺序不能反（见 CrashHandler.beginSession）
        CrashHandler.beginSession()

        // 首次启动的初始化在 IO 线程串行执行。
        // 必须先注册内置音色，BuiltInStyleInitializer 才能拿到它的 voiceId 去写默认风格指令。
        initScope.launch {
            // 主题同步镜像可能与 DataStore 不一致（旧版本升级 / 备份恢复），冷启动回填一次
            configManager.syncThemeBootSnapshot()
            // 系统 TTS 设置页已删除：清掉它留下的「专属默认音色」，否则会变成看不见的隐形配置
            configManager.clearLegacySystemTtsVoice()
            val cloneManager = VoiceCloneManager.getInstance(this@MiMoTTSApplication)
            cloneManager.registerBuiltInClonesIfNeeded()
            BuiltInStyleInitializer(
                prefs = getSharedPreferences("app_init", MODE_PRIVATE),
                cloneManager = cloneManager,
                styleConfig = perVoiceStyleManager,
            ).initIfNeeded()
        }

        observeBackgroundAudio()
        observePrefetchTask()
        observePrefetchContentLimit()
    }

    /** 背景音观察作用域：进程级，只随配置变化，不随任一服务启停 */
    private val backgroundAudioObserveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * 背景音配置联动：把所选来源包名喂给媒体会话闸门。
     *
     * 放在 Application 层而非某个服务：HTTP 前台服务与系统 TTS 引擎可同时/分别运行，
     * 这些是进程级状态，只随配置变化，不应跟随任一服务的生命周期。
     */
    private fun observeBackgroundAudio() {
        // 来源包名喂给媒体会话闸门：AUTO 只看该 App 的媒体会话是否在播
        backgroundAudioObserveScope.launch {
            configManager.backgroundAudioTtsSource.collect { pkg ->
                mediaSessionGate.watchedPackage = pkg.takeIf { it.isNotBlank() }
            }
        }
    }

    /**
     * 预制任务 ↔ 前台服务的联动：任务开跑就起 [PrefetchForegroundService]（持唤醒锁 + 进度通知），
     * 任务结束/暂停就收掉。
     *
     * 放在 Application 层而不是 UI：预制是长时间后台作业，用户切走界面、灭屏后仍要继续跑，
     * 而 UI 随时可能被销毁重建——服务启停不能跟着某个 Composable 的生命周期走。
     * 判据只用 [PrefetchTaskStatus] 这一个状态（不另维护布尔标志），避免两处状态打架。
     */
    private fun observePrefetchTask() {
        backgroundAudioObserveScope.launch {
            prefetchBookManager.task
                .map { it?.status }
                .distinctUntilChanged()
                .collect { status ->
                    if (status == PrefetchTaskStatus.PROCESSING) {
                        // 先等一个极短窗口再复核：任务可能在毫秒内就收尾（所选章全是已完成 /
                        // 章节极短）。若直接 startForegroundService，紧接着的 stop 会与之连击，
                        // fast-enforcing ROM 上判「晋级未完成就停服务」→
                        // ForegroundServiceDidNotStartInTimeException（真机「创建任务」后 19ms 崩溃）。
                        // 复核时任务已不是 PROCESSING 就干脆不起服务，连击从源头消失。
                        delay(START_RECHECK_DELAY_MS)
                        if (prefetchBookManager.task.value?.status != PrefetchTaskStatus.PROCESSING) {
                            return@collect
                        }
                        PrefetchForegroundService.start(applicationContext)
                    } else {
                        PrefetchForegroundService.stop(applicationContext)
                    }
                }
        }
    }

    private companion object {
        /** 起前台服务前的复核延迟：只用来掐掉「刚 start 就 stop」的连击，越短越好 */
        const val START_RECHECK_DELAY_MS = 300L
    }

    /**
     * 「预制正文缓存」章数 ↔ 磁盘联动：设置一改（含备份恢复写入）就按新上限裁剪，
     * 不必等下一次朗读命中的缓存轮。
     *
     * 0 = 关闭并清空已有正文缓存；改小立即淘汰最旧的几章。
     */
    private fun observePrefetchContentLimit() {
        writeScope.launch {
            configManager.prefetchContentCacheLimit
                .distinctUntilChanged()
                .collect { limit -> prefetchBookManager.applyContentLimit(limit) }
        }
    }

    /**
     * 全局唯一的公告客户端。
     *
     * MainActivity、TtsForegroundService、AboutScreen 共用同一实例，
     * 避免重复请求公告接口，并保证强制更新状态前后端一致。
     */
    /** 全局 TTS 合成器实例（供 SynthesisViewModel 等消费）。 */
    val ttsSynthesizer: TtsSynthesizer by lazy {
        val voiceCloneManager = VoiceCloneManager.getInstance(this)
        MiMoApiClient(configManager, voiceCloneManager).also { observeResultCacheSwitch(it) }
    }

    /**
     * 与 [ttsSynthesizer] 同一个实例的具体类型视图（供 UI 读取合成器自身的运行态）。
     *
     * 需要具体类型的是 [MiMoApiClient.lastFailure]——「最近一次合成失败」这份状态
     * 是生产实现才有的运行态，不适合塞进 [TtsSynthesizer] 端口（那会逼所有测试
     * fake 都去实现它）。UI 经本字段消费，避免向下强转。
     */
    val apiClient: MiMoApiClient by lazy { ttsSynthesizer as MiMoApiClient }

    /** 结果缓存开关观察作用域：进程级，随设置变化切换全局合成器的缓存实例 */
    private val resultCacheScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * 把「合成结果短期缓存」设置作用到全局合成器。
     *
     * 放在 Application 层：HTTP 前台服务、系统 TTS 引擎、应用内预览共用同一个合成器，
     * 开关是进程级设置，不应跟随任一服务的生命周期。
     */
    private fun observeResultCacheSwitch(client: MiMoApiClient) {
        resultCacheScope.launch {
            configManager.synthesisResultCacheEnabled.collect { enabled ->
                client.setResultCacheEnabled(enabled)
            }
        }
    }

    /**
     * 全局唯一的背景音 PCM 提供者：HTTP 前台服务、系统 TTS 引擎与设置页试听共享
     * 同一份文件列表与解码缓存，避免重复解码与删除后仍播放旧缓存。
     */
    val backgroundAudioProvider: BackgroundAudioProvider by lazy {
        BackgroundAudioProvider(AudioLogger.default())
    }

    /**
     * 全局唯一的段落历史：HTTP 实时朗读、系统 TTS 引擎与预制书共享同一份
     * 「前文上下文」（按音色分桶）。克隆音色的历史不共享的话，预制书记下的
     * 上下文对实时朗读无效，同一音色三条链路的语气衔接对不上。
     */
    val paragraphHistory: ParagraphHistory by lazy { ParagraphHistory() }

    /**
     * 媒体会话闸门：AUTO 方式的唯一信号——查询来源 App 的媒体会话是否真在播放。
     * 旧版「合成流量」判定已删除（段落间隙流量会过期、暂停后预下载流量仍在）。
     */
    val mediaSessionGate: MediaSessionGate by lazy {
        MediaSessionGate(applicationContext)
    }

    val backgroundAudioPlayer: BackgroundAudioPlayer by lazy {
        BackgroundAudioPlayer(
            applicationContext,
            backgroundAudioProvider,
            mediaSessionGate = mediaSessionGate,
        )
    }

    val announcementClient: AnnouncementClient by lazy {
        AnnouncementClient(
            context = applicationContext,
            config = AnnouncementConfig(
                url = AnnouncementClient.DEFAULT_URL,
                cacheTime = 5 * 60 * 1000L
            )
        )
    }

    /**
     * 预制书存储根（filesDir/prefetch）。预制书编排与备份恢复共用同一份磁盘布局，
     * 提为属性避免两处各自构造。
     */
    val prefetchStore: PrefetchStore by lazy { PrefetchStore(File(filesDir, "prefetch")) }

    /**
     * 全局唯一的预制书任务编排器。
     *
     * 与 UI（预制书 tab）、HTTP 预制端点共享同一实例：批量合成走 [ttsSynthesizer]
     * 单例（`serialMutex` 串行锁与结果缓存全局生效），任务与查表索引跨服务启停存活。
     */
    val prefetchBookManager: PrefetchBookManager by lazy {
        PrefetchBookManager(
            store = prefetchStore,
            legadoClient = LegadoWebClient(baseUrlProvider = { LegadoWebClient.LOCAL_BASE_URL }),
            perVoiceStyle = perVoiceStyleManager,
            synthesizer = ttsSynthesizer,
            paragraphHistory = paragraphHistory,
            isCloneVoice = { VoiceCloneManager.getInstance(this).getClone(it) != null },
            // 音色有效性：预置目录 ∪ 克隆目录；删除克隆后旧任务会停在可读原因上
            isKnownVoice = { id ->
                presetVoices.any { it.id == id } || VoiceCloneManager.getInstance(this).getClone(id) != null
            },
            audioPipeline = AudioPipeline(),
            configSnapshot = { configManager.snapshot() },
            prefetchVoiceProvider = { configManager.prefetchVoice() },
            // 「预制正文缓存」章数：播放命中后自动缓存预制进度之后 N 章正文（含正在预制的章）（0 = 关闭）
            prefetchContentLimitProvider = { configManager.prefetchContentCacheLimit.first() },
        )
    }

    /**
     * 预制书备份（ZIP 流式打包：设置/音色 JSON + 已预制章节音频）。
     * 依赖 [prefetchStore] 与 [backupManager]，随用随建。
     */
    val prefetchBackup: PrefetchBackup by lazy {
        PrefetchBackup(
            prefetchStore,
            backupManager,
            // 恢复任务时统计「音色已不存在」的任务数，摘要里提示用户
            isKnownVoice = { id ->
                presetVoices.any { it.id == id } || VoiceCloneManager.getInstance(this).getClone(id) != null
            },
        )
    }
}
