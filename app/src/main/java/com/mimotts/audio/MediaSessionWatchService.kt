package com.mimotts.audio

import android.service.notification.NotificationListenerService

/**
 * 空「通知使用权」服务：不读任何通知，只为取得 MediaSessionManager.getActiveSessions
 * 的查询资格（系统要求调用方持有已启用的 NotificationListenerService）。
 *
 * 放在 audio/ 包：它是媒体会话闸门（[MediaSessionGate]）的能力载体，按领域分包
 * （同 [com.mimotts.tts.MimoTtsEngineService]），避免 audio → service 反向依赖。
 * 用户在系统设置 → 通知使用权 中授权后，系统自动绑定本服务。
 */
class MediaSessionWatchService : NotificationListenerService()
