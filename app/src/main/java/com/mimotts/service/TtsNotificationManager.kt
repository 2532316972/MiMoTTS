package com.mimotts.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import androidx.core.app.NotificationCompat
import com.mimotts.MainActivity
import com.mimotts.R
import com.mimotts.core.LogManager
import com.mimotts.text.ServiceText

/**
 * TTS 通知管理 adapter：前台通知、API Key 错误通知、版本更新通知。
 * 从 TtsForegroundService 中提取，职责单一。
 */
class TtsNotificationManager(private val context: Context) {

    companion object {
        const val CHANNEL_ID = "tts_server_channel"
        const val NOTIFICATION_ID = 1
        const val ERROR_NOTIFICATION_ID = 2
        const val UPDATE_NOTIFICATION_ID = 3

        /** 错误渠道 ID（v2：渠道重要度设备上不可升级，换 ID 强制以 HIGH 重建） */
        private const val ERROR_CHANNEL_ID = "tts_error_channel_v2"
    }

    private val manager = context.getSystemService(NotificationManager::class.java)

    fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            ServiceText.ttsChannelName,
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = ServiceText.ttsChannelDesc
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    fun buildNotification(text: String): Notification {
        createNotificationChannel()

        val pendingIntent = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setContentTitle("MiMoTTS")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    /**
     * 确保错误渠道已注册（幂等，已存在时系统忽略重建）。
     *
     * 每个往错误渠道发通知的方法都必须先调它：渠道只在第一次 notify 前注册才生效，
     * API 26+ 上对未注册渠道 notify() 会被系统静默丢弃（logcat "No Channel found"）——
     * 而「启动失败」提示恰恰可能在全新安装首次启动时就触发，等不到别的通知先建渠道。
     */
    private fun ensureErrorChannel() {
        // 渠道重要度在设备上首次创建后不可再升级：换 ID 强制以 HIGH 重建，
        // 避免早期开发版本在设备上固化的渠道把错误提示降级成静默消息
        val channel = NotificationChannel(ERROR_CHANNEL_ID, ServiceText.errorChannelName, NotificationManager.IMPORTANCE_HIGH).apply {
            description = ServiceText.errorChannelDesc
            setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            enableVibration(true)
        }
        manager.createNotificationChannel(channel)
    }

    fun showApiKeyErrorNotification(message: String) {
        ensureErrorChannel()

        val pendingIntent = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_SHOW_SETTINGS, true)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(context, ERROR_CHANNEL_ID)
            .setContentTitle(ServiceText.apiKeyErrorTitle)
            .setContentText(message)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()

        manager.notify(ERROR_NOTIFICATION_ID, notification)
        LogManager.d("TtsServer", "已发送API Key错误通知")
    }

    fun cancelErrorNotification() {
        manager.cancel(ERROR_NOTIFICATION_ID)
    }

    /** 服务无法进入前台（如 FGS 权限授予状态异常）时的一次性降级提示，附用户可执行的自救步骤 */
    fun showStartupFailedNotification(message: String) {
        // 复用错误渠道（IMPORTANCE_HIGH + 声音振动），与 API Key 错误共用同一通知 ID：
        // 两者同属"服务不可用、需用户处理"，不应同时在通知栏堆叠
        ensureErrorChannel()

        val pendingIntent = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, ERROR_CHANNEL_ID)
            .setContentTitle(ServiceText.startupFailedTitle)
            .setContentText(message)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(pendingIntent)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()

        manager.notify(ERROR_NOTIFICATION_ID, notification)
    }

    fun showUpdateRequiredNotification(version: String, message: String?) {
        val channelId = "tts_update_channel"
        val channel = NotificationChannel(channelId, ServiceText.updateChannelName, NotificationManager.IMPORTANCE_HIGH)
        manager.createNotificationChannel(channel)

        val pendingIntent = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, channelId)
            .setContentTitle(ServiceText.updateNotificationTitle)
            .setContentText(message ?: ServiceText.updateNotificationText(version))
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()

        manager.notify(UPDATE_NOTIFICATION_ID, notification)
        LogManager.d("TtsServer", "已发送版本更新通知: $version")
    }
}
