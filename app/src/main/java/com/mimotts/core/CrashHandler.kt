package com.mimotts.core

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.annotation.RequiresApi
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CrashHandler {

    private const val PREFS_NAME = "crash_prefs"
    private const val KEY_HAS_CRASH = "has_crash"
    private const val KEY_CRASH_LOG = "crash_log"
    private const val KEY_CRASH_TIME = "crash_time"
    private const val KEY_CRASH_COUNT = "crash_count"
    private const val KEY_IS_RUNNING = "is_running"
    private const val KEY_LAST_UPDATE_TIME = "last_update_time"

    /** 崩溃报告中附带的最近日志条数 */
    private const val CONTEXT_LOG_COUNT = 100

    /** 崩溃报告附带的系统错误（logcat）最大消息长度 */
    private const val SYSTEM_ERROR_MESSAGE_LENGTH = 8000

    private var prefs: SharedPreferences? = null

    /** 本应用包名，崩溃时用于从 logcat 过滤出本应用相关的系统错误。 */
    @Volatile
    private var appPackageName: String? = null

    fun init(context: Context) {
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        appPackageName = context.packageName
        appContext = context.applicationContext
    }

    /** 测试注入点：直接替换存储，不依赖 Android Context。 */
    internal fun initForTest(
        prefs: SharedPreferences,
        packageName: String = "",
        lastExitReason: Int? = null,
    ) {
        this.prefs = prefs
        this.appPackageName = packageName
        this.testLastExitReason = lastExitReason
        previousSessionUnclean = false
    }

    /** JVM 单测无法查询系统退出记录，由 [initForTest] 注入最近一次退出原因 */
    @Volatile
    private var testLastExitReason: Int? = null

    /**
     * 上一次运行是否非正常结束的快照（进程内只保存一次，见 [beginSession]）。
     *
     * 必须存内存而不是每次去问 [hasUncleanExit]：那个标志在 [beginSession] 里会被
     * 本次运行重新置为 true，读它就等于问「我现在正在运行吗」。
     */
    @Volatile
    private var previousSessionUnclean = false

    /**
     * 本次进程「运行时长不足以判定是否被杀」的宽限：刚被别的进程强杀（如 `adb install -r`
     * 更新安装）时，上一次运行的标记还在，但那只是一次正常的安装替换，不是崩溃。
     */

    /**
     * 进程启动时调用一次（`MiMoTTSApplication.onCreate`）：**先**把上次运行残留的
     * 「运行中」标记读进内存，**再**置位本次运行。
     *
     * 顺序不能反。反了的话，界面层读到的永远是本次刚置的 true，每次冷启动都会弹
     * 「上次异常退出」——真机上就是这么每次启动都误报的（时间显示「未知时间」、
     * 没有任何崩溃日志），而真正被系统杀掉的场景反而被这层噪音盖住。
     */
    fun beginSession() {
        previousSessionUnclean = hasUncleanExit()
        // 快照之后才更新安装时间：本次会话如果刚被覆盖安装，下一会话比对时
        // lastUpdateTime 已经相等（不会再误报），而真正的崩溃/回收不影响这个时间戳
        recordInstallTime()
        markRunning()
    }

    /**
     * 取走「上次异常退出」的结论：读过一次就清空，避免 Activity 重建（旋屏、切主题）
     * 时重复弹窗。只在界面层「全新创建」的分支里调用。
     */
    fun consumePreviousSessionUnclean(): Boolean {
        val unclean = previousSessionUnclean
        previousSessionUnclean = false
        return unclean
    }

    fun hasCrash(): Boolean {
        return prefs?.getBoolean(KEY_HAS_CRASH, false) ?: false
    }

    fun getCrashLog(): String? {
        return prefs?.getString(KEY_CRASH_LOG, null)
    }

    fun getCrashTime(): String? {
        return prefs?.getString(KEY_CRASH_TIME, null)
    }

    fun getCrashCount(): Int {
        return prefs?.getInt(KEY_CRASH_COUNT, 0) ?: 0
    }

    fun hasUncleanExit(): Boolean {
        // 应用自身被覆盖安装（adb install / 应用商店更新）：安装器会强杀旧进程，
        // 那一次退出连 onStop 都走不到，于是「运行中」标记残留、下一次启动必弹
        // 「上次异常退出」——可它根本不是崩溃。用「上次安装时间」把这一整类噪音
        // 挡掉：安装时间比快照时间新，说明进程是被安装换掉的，不是被杀的。
        if (isReplacedByInstall()) return false
        // 用户主动「强行停止」（含 adb am force-stop）同样会绕过 onStop 留下残留标记。
        // 系统退出记录把这类退出标成 USER_REQUESTED，不是异常，不能再弹「异常退出」。
        if (lastExitReason() == ApplicationExitInfo.REASON_USER_REQUESTED) return false
        return prefs?.getBoolean(KEY_IS_RUNNING, false) ?: false
    }

    /**
     * 最近一次进程退出原因（API 30+，`ActivityManager.getHistoricalProcessExitReasons`）。
     *
     * 低版本或查询失败返回 null，此时退回「运行中」标记的旧判断。
     */
    private fun lastExitReason(): Int? {
        testLastExitReason?.let { return it }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val context = appContext ?: return null
        return runCatching { queryLastExitReason(context) }.getOrNull()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun queryLastExitReason(context: Context): Int? {
        val activityManager = context.getSystemService(ActivityManager::class.java) ?: return null
        return activityManager
            .getHistoricalProcessExitReasons(context.packageName, 0, 1)
            .firstOrNull { it.processName == context.packageName }
            ?.reason
    }

    /**
     * 本次进程启动时读到的 APK 安装/更新时间，与上次记录的那份比对：
     * 变新 = 应用在两次会话之间被覆盖安装过（`adb install -r`、应用商店更新）。
     *
     * 安装器是**强杀**旧进程的，那次退出连 `onStop` 都走不到，于是「运行中」标记残留、
     * 下次启动必弹「上次异常退出」——可那根本不是崩溃。真机上每次装完包都弹这个框，
     * 而一次崩溃都没发生（时间与日志都是空的）。
     *
     * 这个时间戳只在被覆盖安装时变化、进程自己写不进去，所以拿它当「外部强杀」的证据可靠：
     * 自己崩溃 / 被系统回收都不会动它，那些场景照旧报出来。
     */
    private fun isReplacedByInstall(): Boolean {
        val context = appContext ?: return false
        val now = runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        }.getOrNull() ?: return false
        val recorded = prefs?.getLong(KEY_LAST_UPDATE_TIME, 0L) ?: 0L
        return now > recorded
    }

    /** 应用 Context（[init] 时记下，只用于查询安装时间；存 applicationContext 防泄漏） */
    private var appContext: android.content.Context? = null

    /** 本次会话看到的 APK 安装时间（[beginSession] 里在快照之后才落盘） */
    private fun recordInstallTime() {
        val context = appContext ?: return
        val now = runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        }.getOrNull() ?: return
        prefs?.edit()?.putLong(KEY_LAST_UPDATE_TIME, now)?.apply()
    }

    /**
     * 标记应用开始运行。
     * 使用 [commit] 保证同步落盘：若此处丢失，后续非正常退出将无法被检测。
     */
    fun markRunning() {
        prefs?.edit()?.putBoolean(KEY_IS_RUNNING, true)?.commit()
    }

    /**
     * 清掉「运行中」标记，表示这次是正常离开。
     *
     * 必须由界面层在用户正常离开时调用（见 `MainActivity.onStop`）：只有崩溃处理器
     * 会清这个标记的话，正常退出的进程下次启动就会被当成「上次异常退出」。
     */
    fun clearRunning() {
        prefs?.edit()?.putBoolean(KEY_IS_RUNNING, false)?.commit()
    }

    @Volatile
    private var previousHandler: Thread.UncaughtExceptionHandler? = null

    /** 安装的全局处理器实例，供 [install] 幂等判断与测试断言。 */
    internal val uncaughtExceptionHandler = Thread.UncaughtExceptionHandler { thread, exception ->
        dispatchUncaughtException(thread, exception, previousHandler)
    }

    /**
     * 安装全局未捕获异常处理器（应在 [android.app.Application.onCreate] 尽早调用）。
     *
     * 崩溃时先 [saveCrash] 同步落盘报告，再委托原处理器继续系统默认行为
     * （写 AndroidRuntime 崩溃日志并终止进程）。注意 [saveCrash] 阶段系统尚未写
     * AndroidRuntime 日志，因此报告中的堆栈来自 [saveCrash] 自身记录，而非 logcat。
     */
    fun install() {
        val current = Thread.getDefaultUncaughtExceptionHandler()
        if (current === uncaughtExceptionHandler) return
        previousHandler = current
        Thread.setDefaultUncaughtExceptionHandler(uncaughtExceptionHandler)
    }

    /** [uncaughtExceptionHandler] 的实际逻辑，拆出便于测试委托链。 */
    internal fun dispatchUncaughtException(
        thread: Thread,
        exception: Throwable,
        previous: Thread.UncaughtExceptionHandler?,
    ) {
        try {
            saveCrash(exception)
        } catch (ignored: Throwable) {
            // 报告保存失败不能阻断委托，否则进程无法按系统默认行为终止
        }
        previous?.uncaughtException(thread, exception)
    }

    /**
     * 保存崩溃信息。
     *
     * 在进程即将终止的崩溃线程上调用，因此：
     * - 先用 [commit] 同步写盘，避免 [apply] 异步丢失；
     * - 先 [LogManager.flushToDisk] 把待落盘日志写完；
     * - 附带崩溃前最近日志，便于事后回溯原因。
     */
    fun saveCrash(exception: Throwable) {
        LogManager.flushToDisk()

        val crashTime = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
        val crashLog = buildString {
            appendLine("崩溃时间: $crashTime")
            appendLine("线程: ${Thread.currentThread().name}")
            append(exception.stackTraceToString())

            // 崩溃发生时从 logcat 拉取系统错误（AndroidRuntime/System.err 等），
            // 弥补崩溃上下文缓冲为空（崩溃早于处理器注册 / 第三方库直打 logcat）的情况
            val systemErrors = appPackageName?.let {
                LogManager.readSystemErrors(it, SYSTEM_ERROR_MESSAGE_LENGTH)
            } ?: emptyList()
            if (systemErrors.isNotEmpty()) {
                appendLine()
                appendLine("---- 系统错误（logcat）----")
                systemErrors.forEach { entry ->
                    appendLine(LogManager.formatFileEntry(entry))
                }
            }

            val recentLogs = LogManager.getRecentLogs(CONTEXT_LOG_COUNT)
            if (recentLogs.isNotEmpty()) {
                appendLine()
                appendLine("---- 崩溃前最近日志 ----")
                recentLogs.forEach { entry ->
                    appendLine(LogManager.formatEntry(entry))
                }
            }
        }

        val config = prefs ?: return
        val crashCount = config.getInt(KEY_CRASH_COUNT, 0) + 1
        config.edit().apply {
            putBoolean(KEY_HAS_CRASH, true)
            putString(KEY_CRASH_LOG, crashLog)
            putString(KEY_CRASH_TIME, crashTime)
            putInt(KEY_CRASH_COUNT, crashCount)
            putBoolean(KEY_IS_RUNNING, false)
            commit()
        }
    }

    fun clearCrash() {
        prefs?.edit()?.apply {
            remove(KEY_HAS_CRASH)
            remove(KEY_CRASH_LOG)
            remove(KEY_CRASH_TIME)
            putBoolean(KEY_IS_RUNNING, false)
            commit()
        }
    }
}