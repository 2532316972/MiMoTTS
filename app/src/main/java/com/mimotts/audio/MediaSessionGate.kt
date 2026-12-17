package com.mimotts.audio

import android.content.ComponentName
import android.content.Context
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState

/**
 * 来源 App 媒体会话信号（AUTO 模式的第二闸门输入）。
 *
 * 背景：阅读 App（Legado）暂停/停止朗读后并不取消后台预下载，/api/tts 请求还会持续
 * 数分钟——「本服务有合成流量」≠「阅读 App 真的在朗读」。其朗读服务持有标准媒体会话
 * （暂停→PAUSED、停止→STOPPED/会话释放），据此判定真实播放状态。
 */
enum class MediaSessionSignal {
    /** 目标 App 有媒体会话且处于播放状态 */
    PLAYING,

    /** 目标 App 无媒体会话，或会话处于暂停/停止/缓冲等非播放状态 */
    NOT_PLAYING,

    /** 信号不可用：未选择来源、未授予通知使用权或查询失败 */
    UNAVAILABLE
}

/**
 * 媒体会话看门狗：查询指定来源 App 的媒体会话播放状态，供背景音 AUTO 判定参考。
 *
 * 依赖「通知使用权」（[MediaSessionWatchService] 在系统设置中启用后由系统绑定），
 * 这是公开 API 里唯一能按包名查询媒体会话的途径；无该权限时 [getActiveSessions]
 * 抛 SecurityException，信号退化为 [MediaSessionSignal.UNAVAILABLE]。
 *
 * 纯判定逻辑在 [evaluate]/[autoStartAllowed]（可单测），本类只做 Android 查询的薄封装。
 */
class MediaSessionGate(
    context: Context,
    private val logger: AudioLogger = AudioLogger.default()
) {
    companion object {
        private const val TAG = "MediaSessionGate"

        /**
         * AUTO 起停判定（纯函数）：只看来源 App 的媒体会话。
         * 会话在播就放，暂停/停止就停；信号不可用（未选择来源/未授权/查询失败）
         * 一律不放——旧版「合成流量」判定已删除（段落间隙流量会过期、暂停后预下载
         * 流量仍在，两个方向都不可靠）。
         */
        fun autoStartAllowed(signal: MediaSessionSignal): Boolean =
            signal == MediaSessionSignal.PLAYING

        /**
         * 由会话快照计算信号（纯函数）。
         * [sessions] 为 null 表示查询失败（无权限/系统异常）→ 不可用；
         * 来源未选择 → 不可用；找不到目标包的会话 → 明确没在播
         * （来源 App 被卸载时同样查不到会话，天然收敛到「不放」）。
         */
        fun evaluate(
            watchedPackage: String?,
            sessions: List<SessionSnapshot>?
        ): MediaSessionSignal {
            if (watchedPackage.isNullOrBlank()) return MediaSessionSignal.UNAVAILABLE
            if (sessions == null) return MediaSessionSignal.UNAVAILABLE
            val target = sessions.firstOrNull { it.packageName == watchedPackage }
                ?: return MediaSessionSignal.NOT_PLAYING
            return if (target.isPlaying) MediaSessionSignal.PLAYING else MediaSessionSignal.NOT_PLAYING
        }
    }

    /** 媒体会话快照：只留判定所需字段，隔离平台类型便于纯测试 */
    data class SessionSnapshot(val packageName: String, val isPlaying: Boolean)

    /** 观察的来源 App 包名；null/空 = 未选择，信号恒为不可用 */
    @Volatile var watchedPackage: String? = null

    private val sessionManager = context.getSystemService(MediaSessionManager::class.java)
    private val listenerComponent = ComponentName(context, MediaSessionWatchService::class.java)

    @Volatile private var lastSignal: MediaSessionSignal? = null
    @Volatile private var warnedNoPermission = false

    /** 当前信号。定时被轮询调用，仅记录信号变化，避免日志刷屏。 */
    fun currentSignal(): MediaSessionSignal {
        val pkg = watchedPackage
        val signal = evaluate(pkg, querySessions())
        if (signal != lastSignal) {
            logger.d(TAG, "媒体会话信号 $lastSignal → $signal（来源=${pkg ?: "未选择"}）")
            lastSignal = signal
        }
        return signal
    }

    /** 查询活跃媒体会话快照；无通知使用权或系统异常返回 null（信号不可用） */
    private fun querySessions(): List<SessionSnapshot>? = try {
        sessionManager.getActiveSessions(listenerComponent).map { controller ->
            SessionSnapshot(
                packageName = controller.packageName,
                isPlaying = controller.playbackState?.state == PlaybackState.STATE_PLAYING
            )
        }
    } catch (e: SecurityException) {
        if (!warnedNoPermission) {
            warnedNoPermission = true
            logger.w(TAG, "未授予通知使用权，媒体会话闸门不可用，退回纯流量判定")
        }
        null
    } catch (e: Exception) {
        logger.w(TAG, "查询媒体会话失败：${e.message}")
        null
    }
}
