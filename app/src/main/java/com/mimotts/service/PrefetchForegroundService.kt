package com.mimotts.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.mimotts.MainActivity
import com.mimotts.MiMoTTSApplication
import com.mimotts.R
import com.mimotts.core.LogManager
import com.mimotts.core.prefetch.PrefetchBookManager
import com.mimotts.core.prefetch.PrefetchChapterStatus
import com.mimotts.core.prefetch.PrefetchEta
import com.mimotts.core.prefetch.PrefetchTask
import com.mimotts.core.prefetch.PrefetchTaskStatus
import com.mimotts.text.ServiceText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * 预制书任务的前台服务：持唤醒锁 + WiFi 锁 + 常驻进度通知。
 *
 * 为什么需要它：预制一整本书是「几十上百次串行请求」的长任务，可能跑几十分钟。
 * 此前预制只由一个普通协程驱动（[PrefetchBookManager] 内部的 scope），灭屏后 CPU 与
 * 网络都可能被系统压住，任务与 UI 一起停摆——用户看到的就是「合成书怎么这么慢」。
 * 前台服务 + 唤醒锁让预制在这种长时间场景下保持正常速率，进度通知则让用户任何时候
 * 都能看到「跑到哪了、还剩多久」，不必反复打开 app 确认。
 *
 * 生命周期：由 [MiMoTTSApplication] 观察 [PrefetchBookManager.task] 的起停来 start/stop；
 * 服务自己也会在任务不再是 PROCESSING 时收尾，避免任务异常结束时留下僵尸通知。
 * 锁只在服务存活期间持有，任务一停立刻释放（与系统 TTS 引擎「仅朗读期持锁」同一取向）。
 */
class PrefetchForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observeJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var notificationManager: NotificationManager? = null

    private val manager: PrefetchBookManager by lazy {
        (application as MiMoTTSApplication).prefetchBookManager
    }

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createNotificationChannel()
        // startForegroundService 的 5 秒判定从「服务被创建」起算：onStartCommand 可能因 start/stop
        // 异步竞态被系统合并掉（任务瞬间结束、进度刷新已到），那时 startForeground 没满足就抛
        // ForegroundServiceDidNotStartInTimeException。onCreate 立即进前台（占位通知）把判定稳稳
        // 满足；onStartCommand / 进度刷新后续 update 同一条 NOTIFICATION_ID 通知，互不影响。
        enterForeground(null)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val task = manager.task.value
        // startForegroundService 拉起的服务必须先 startForeground 再收尾：start/stop 是
        // 异步竞态，到达这里时任务可能刚好已经停了，不先进前台在个别 ROM 上会抛
        // ForegroundServiceDidNotStartInTimeException
        if (!enterForeground(task)) return START_NOT_STICKY
        if (task == null || task.status != PrefetchTaskStatus.PROCESSING) {
            // 任务已经不在跑：不留一条永远 0 进度的常驻通知。走带宽限的 stop：刚 startForegroundService
            // 的 5 秒晋级窗口内直接停会被个别 ROM 判成 ForegroundServiceDidNotStartInTimeException
            stop(applicationContext)
            return START_NOT_STICKY
        }
        acquireLocks()
        observeTask()
        // 不 sticky：进程被杀时预制循环也一起没了，重拉起来没有可续的活
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        observeJob?.cancel()
        observeJob = null
        serviceScope.cancel()
        releaseLocks()
        notificationManager?.cancel(NOTIFICATION_ID)
        super.onDestroy()
    }

    private fun enterForeground(task: PrefetchTask?): Boolean {
        return try {
            startForeground(
                NOTIFICATION_ID,
                if (task != null) buildNotification(task, manager.etaMillis.value)
                else buildIdleNotification(),
            )
            true
        } catch (e: SecurityException) {
            // 缺 FOREGROUND_SERVICE_SPECIAL_USE 等自检失败：预制照常跑（只是可能被压速），
            // 但不能挂在后台任务上崩掉 app
            LogManager.e(TAG, "预制书前台服务启动失败: ${e.message}")
            stop(applicationContext)
            false
        }
    }

    /** 任务进度变化 → 刷新通知；任务结束 → 收尾（不依赖调用方记得 stop） */
    private fun observeTask() {
        if (observeJob != null) return
        observeJob = serviceScope.launch {
            combine(manager.task, manager.etaMillis) { task, eta -> task to eta }
                .collect { (task, eta) ->
                    if (task == null || task.status != PrefetchTaskStatus.PROCESSING) {
                        // 走带宽限的 stop（刚 startForegroundService 的 5 秒晋级窗口内不裸停）
                        stop(applicationContext)
                        return@collect
                    }
                    notificationManager?.notify(NOTIFICATION_ID, buildNotification(task, eta))
                }
        }
    }

    /** 没有任务时（start/stop 竞态窗口）先进前台再收尾用的占位通知，通常一闪而过 */
    private fun buildIdleNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(ServiceText.prefetchFinishingTitle)
            .setContentText(ServiceText.prefetchFinishingText)
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setShowWhen(false)
            .build()
    }

    private fun buildNotification(task: PrefetchTask, etaMillis: Long?): Notification {
        val progress = task.progress
        val text = buildText(task, etaMillis)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(ServiceText.prefetchTitle(task.book.bookName))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(contentIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .apply {
                if (progress.total > 0) setProgress(progress.total, progress.current, false)
            }
            .build()
    }

    /**
     * 通知副文案：章节进度 + 当前章段落进度 + 预估剩余时长。
     *
     * 段数只在拿到正文后才有意义（未拉正文的章节 totalSegments 为 0），因此按 0 过滤。
     */
    private fun buildText(task: PrefetchTask, etaMillis: Long?): String {
        val progress = task.progress
        val parts = mutableListOf<String>()
        if (progress.total > 0) {
            parts += ServiceText.chapterProgress(progress.current, progress.total)
        }
        val chapter = task.chapters.firstOrNull { it.status == PrefetchChapterStatus.PROCESSING }
        if (chapter != null && chapter.totalSegments > 0) {
            parts += ServiceText.segmentProgress(chapter.completedSegments, chapter.totalSegments)
        }
        if (etaMillis != null) {
            PrefetchEta.formatDuration(etaMillis)?.let { parts += ServiceText.etaRemaining(it) }
        }
        return if (parts.isEmpty()) ServiceText.synthesizing else parts.joinToString(ServiceText.progressSeparator)
    }

    private fun contentIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(
            this,
            NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(CHANNEL_ID, ServiceText.prefetchChannelName, NotificationManager.IMPORTANCE_LOW).apply {
            description = ServiceText.prefetchChannelDesc
            setShowBadge(false)
        }
        notificationManager?.createNotificationChannel(channel)
    }

    private fun acquireLocks() {
        if (wakeLock == null) {
            try {
                val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = powerManager
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mimotts:prefetch")
                    .apply { acquire() }
            } catch (e: Exception) {
                LogManager.w(TAG, "获取唤醒锁失败: ${e.message}")
            }
        }
        if (wifiLock == null) {
            try {
                val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                @Suppress("DEPRECATION")
                wifiLock = wifiManager.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "mimotts:prefetch_wifi")
                wifiLock?.acquire()
            } catch (e: Exception) {
                LogManager.w(TAG, "获取WiFi锁失败: ${e.message}")
            }
        }
    }

    private fun releaseLocks() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        wifiLock?.let { if (it.isHeld) it.release() }
        wifiLock = null
    }

    companion object {
        private const val TAG = "PrefetchTask"

        const val ACTION_START = "com.mimotts.PREFETCH_START"
        private const val CHANNEL_ID = "prefetch_task_channel"
        private const val NOTIFICATION_ID = 4

        /** startForegroundService 的 5 秒晋级窗口。 */
        private const val PROMOTION_GRACE_MS = 5_000L
        /** 最近一次 startForegroundService 的时刻（elapsedRealtime，进程内单调） */
        @Volatile private var lastStartAtMs = 0L
        private val mainHandler = Handler(Looper.getMainLooper())
        @Volatile private var pendingStop: Runnable? = null

        /** 预制任务开始时调用（由 Application 观察任务状态触发，天然幂等）。 */
        fun start(context: Context) {
            lastStartAtMs = SystemClock.elapsedRealtime()
            // 又起新任务：撤销挂起的延迟 stop，让它跟着新任务活到窗口结束
            cancelPendingStop()
            val intent = Intent(context, PrefetchForegroundService::class.java).setAction(ACTION_START)
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (e: Exception) {
                // 后台启动限制等：预制本身不依赖前台服务，拿不到就算了
                LogManager.w(TAG, "启动预制前台服务失败: ${e.message}")
            }
        }

        /**
         * 任务暂停/结束时调用；服务不在跑时是空操作。
         *
         * 关键点：刚 startForegroundService 的 5 秒晋级窗口内直接 stopService，会被个别 ROM 判成
         * ForegroundServiceDidNotStartInTimeException（startForeground 还没被系统登记）。所以窗口内
         * 的 stop 一律延后到窗口结束再真正停；期间若又 start() 了，cancelPendingStop 会撤销这次挂起、
         * 服务跟着新任务继续。服务内部收尾（onStartCommand / observeTask）也统一走这里，不留裸 stopSelf。
         */
        fun stop(context: Context) {
            val since = SystemClock.elapsedRealtime() - lastStartAtMs
            if (since >= PROMOTION_GRACE_MS) {
                stopNow(context)
                return
            }
            cancelPendingStop()
            val runnable = Runnable {
                pendingStop = null
                stopNow(context)
            }
            pendingStop = runnable
            mainHandler.postDelayed(runnable, PROMOTION_GRACE_MS - since)
        }

        private fun stopNow(context: Context) {
            try {
                context.stopService(Intent(context, PrefetchForegroundService::class.java))
            } catch (e: Exception) {
                LogManager.w(TAG, "停止预制前台服务失败: ${e.message}")
            }
        }

        private fun cancelPendingStop() {
            pendingStop?.let { mainHandler.removeCallbacks(it) }
            pendingStop = null
        }
    }
}
