package com.mimotts.service

import com.mimotts.MiMoTTSApplication
import com.mimotts.audio.AudioDecoder
import com.mimotts.audio.AudioLogger
import com.mimotts.audio.AudioPipeline
import com.mimotts.audio.BackgroundAudioPlayer
import com.mimotts.core.AnnouncementClient
import com.mimotts.core.ConfigManager
import com.mimotts.core.MiMoApiClient
import com.mimotts.core.ParagraphHistory
import com.mimotts.core.PerVoiceStyleManager
import com.mimotts.core.SilentAudioGenerator
import com.mimotts.core.VoiceCloneManager
import com.mimotts.core.VoiceDisplayNameResolver
import com.mimotts.core.prefetch.PrefetchBookManager
import android.content.Context

/**
 * TTS 服务组件装配器：集中管理所有组件的创建与依赖注入。
 *
 * 将 TtsForegroundService.onCreate() 中的组件创建逻辑抽出，
 * 降低 Service 作为上帝类的复杂度，提升局部性。
 */
class ServiceComponents(applicationContext: Context) {

    private val app = applicationContext as MiMoTTSApplication
    val configManager: ConfigManager = app.configManager
    /** 风格读写单例：全应用共享 Application 上的实例，此处不另建（防未来加缓存变双源真相） */
    val perVoiceStyleManager: PerVoiceStyleManager get() = app.perVoiceStyleManager
    val voiceCloneManager: VoiceCloneManager = VoiceCloneManager.getInstance(applicationContext)
    /**
     * 全局唯一的 MiMoApiClient：HTTP 服务、系统 TTS 引擎、应用内预览共享同一
     * `serialMutex` 串行锁与短期结果缓存。MiMo API 并发即 429，多实例各自为政
     * 会导致跨入口并发打爆限额（见 docs/agent/mimo-api.md「请求节奏约束」）。
     */
    val apiClient: MiMoApiClient
        get() = app.apiClient
    val audioPipeline: AudioPipeline = AudioPipeline()
    val silentGenerator: SilentAudioGenerator = SilentAudioGenerator()

    private val audioLogger: AudioLogger = AudioLogger.default()

    /** 背景音组件：进程级单例在 [MiMoTTSApplication] 上（HTTP 服务与系统 TTS 引擎共用） */
    val backgroundAudioPlayer: BackgroundAudioPlayer get() = app.backgroundAudioPlayer
    /** 段落历史：进程级单例在 [MiMoTTSApplication] 上（HTTP 双链、系统 TTS 引擎、预制书共享前文上下文） */
    val paragraphHistory: ParagraphHistory get() = app.paragraphHistory
    val announcementClient: AnnouncementClient = app.announcementClient

    /** 预制书任务编排器：Application 级单例（与 UI tab、查表共享） */
    val prefetchBookManager: PrefetchBookManager get() = app.prefetchBookManager

    init {
        AudioDecoder.logger = audioLogger
    }

    fun isCloneVoice(voiceId: String): Boolean = voiceCloneManager.getClone(voiceId) != null

    fun resolveVoiceDisplayName(voice: String): String =
        VoiceDisplayNameResolver.resolve(voice) { voiceCloneManager.getClone(it) }

    fun generateSilentMp3(): ByteArray = silentGenerator.generateSilentMp3()

    fun generateSilentMp3(durationMs: Int): ByteArray = silentGenerator.generateSilentMp3(durationMs)
}
