package com.mimotts.core

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * 全项目日志统一入口。
 *
 * - 始终写入 logcat（不依赖调试模式），便于 `adb logcat` 排查；
 * - 调试模式开启时：镜像进内存缓冲（供设置页 / 悬浮窗查看），并异步落盘（大小轮转）；
 * - 无论调试模式与否：维护一个固定大小的崩溃上下文缓冲，供崩溃报告附带最近日志；
 * - 所有内存写入使用 `MutableStateFlow.update` 原子操作，避免并发丢日志。
 */
object LogManager {

    /** 内存缓冲上限（条），用于调试页面 / 悬浮窗展示 */
    private const val MAX_BUFFER_SIZE = 1000

    /** 崩溃上下文缓冲上限（条），始终维护，与调试模式无关 */
    private const val MAX_CRASH_CONTEXT_SIZE = 200

    /** 单条消息最大长度，防止异常堆栈 / 错误响应体撑爆内存；需容纳完整 TTS 请求文本 */
    private const val MAX_MESSAGE_LENGTH = 8000

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

    @Volatile
    private var isDebugModeEnabled = false

    @Volatile
    private var fileWriter: LogFileWriter? = null

    /** 待落盘行队列（见 [LogWriteQueue]）；未 [init] 前为 null，此时落盘静默跳过 */
    @Volatile
    private var writeQueue: LogWriteQueue? = null

    private val crashLock = Any()
    private var crashContext = ArrayDeque<LogEntry>()

    /** 监听 [ConfigManager.debugMode] 变化并联动 [setDebugMode]，消除调用方的隐性桥接 */
    private val configScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val writerExecutor by lazy {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "MiMoLogWriter").apply { isDaemon = true }
        }
    }

    /**
     * 初始化 LogManager。
     *
     * @param context Android Context（用于获取文件目录）
     * @param debugModeFlow 可选的调试模式 Flow；传入后自动监听变化并联动 [setDebugMode]。
     *   若不传，则需在 Application 层手动调用 [setDebugMode] 来同步状态。
     */
    fun init(context: Context, debugModeFlow: kotlinx.coroutines.flow.Flow<Boolean>? = null) {
        if (fileWriter != null) return
        val dir = File(context.filesDir, "logs").apply { mkdirs() }
        val writer = LogFileWriter(dir)
        fileWriter = writer
        writeQueue = LogWriteQueue(writer = writer::write, executor = writerExecutor)
        seenPrefs = context.getSharedPreferences(SEEN_PREFS_NAME, Context.MODE_PRIVATE)
        // 基线取本次安装/更新时间：升级后 logcat 缓冲里更早的历史崩溃不再重复展示
        ensureSystemErrorsSeenBaseline(packageLastUpdateTime(context))
        debugModeFlow?.let { observeDebugMode(it) }
    }

    /** 测试注入点：直接替换文件写入器，不依赖 Android Context（参考 [CrashHandler.initForTest]）。
     *  [executor] 可注入自定义执行器（如 no-op 禁用后台 drain），默认走 [writerExecutor]。 */
    internal fun initForTest(
        writer: LogFileWriter?,
        seenPrefs: SharedPreferences? = null,
        executor: java.util.concurrent.Executor? = null
    ) {
        fileWriter = writer
        this.seenPrefs = seenPrefs
        writeQueue = if (writer != null) {
            LogWriteQueue(writer = writer::write, executor = executor ?: writerExecutor)
        } else {
            null
        }
    }

    /** 「配置变化 → 调试模式」的联动统一收口在这里，调用方无需再自行桥接。 */
    private fun observeDebugMode(debugModeFlow: kotlinx.coroutines.flow.Flow<Boolean>) {
        configScope.launch {
            debugModeFlow.collect { enabled ->
                setDebugMode(enabled)
            }
        }
    }

    fun setDebugMode(enabled: Boolean) {
        isDebugModeEnabled = enabled
        if (!enabled) {
            clear()
        }
    }

    fun d(tag: String, message: String) = log("D", tag, message, null)

    fun i(tag: String, message: String) = log("I", tag, message, null)

    fun w(tag: String, message: String) = log("W", tag, message, null)

    fun e(tag: String, message: String, throwable: Throwable? = null) = log("E", tag, message, throwable)

    private fun log(level: String, tag: String, message: String, throwable: Throwable?) {
        // 1) 始终写 logcat
        when (level) {
            "D" -> Log.d(tag, message)
            "I" -> Log.i(tag, message)
            "W" -> Log.w(tag, message)
            "E" -> if (throwable != null) Log.e(tag, message, throwable) else Log.e(tag, message)
        }

        // 2) 构造完整消息（含堆栈），截断防膨胀
        val fullMessage = if (throwable != null) {
            "$message\n${throwable.stackTraceToString()}"
        } else {
            message
        }.take(MAX_MESSAGE_LENGTH)

        val entry = LogEntry.create(System.currentTimeMillis(), level, tag, fullMessage)

        // 3) 崩溃上下文始终记录（有界）
        synchronized(crashLock) {
            crashContext.addLast(entry)
            while (crashContext.size > MAX_CRASH_CONTEXT_SIZE) {
                crashContext.removeFirst()
            }
        }

        // 4) 调试模式下：内存镜像 + 落盘。
        // 连续完全相同的日志（同级 + 同标签 + 同消息）折叠进上一条，只累加 repeatCount，
        // 不再各记一条——阅读 App 的连发请求会反复打出同一句「克隆请求…」，
        // 不折叠时日志页被同一条刷屏（用户实际反馈的问题）。
        // 只合并「相邻」的：中间隔着别的日志就各记各的；时间戳/epoch 保留首条，
        // 因为日志页的 item key 含 timestamp，每条重复都改时间戳会让最后一项反复重建、屏幕闪烁。
        // 落盘与崩溃上下文不受影响（下面仍按原始事件入队 / 第 3 步已逐事件记入）。
        if (isDebugModeEnabled) {
            _logs.update { current ->
                val last = current.lastOrNull()
                val next = if (
                    last != null && last.level == level && last.tag == tag && last.message == fullMessage
                ) {
                    current.dropLast(1) + last.copy(repeatCount = last.repeatCount + 1)
                } else {
                    current + entry
                }
                if (next.size > MAX_BUFFER_SIZE) next.drop(next.size - MAX_BUFFER_SIZE) else next
            }
            enqueueLine(entry)
        }
    }

    /** 返回最近 [count] 条日志（崩溃报告用），与调试模式无关。 */
    fun getRecentLogs(count: Int): List<LogEntry> {
        synchronized(crashLock) {
            return crashContext.takeLast(count)
        }
    }

    fun clear() {
        _logs.value = emptyList()
        synchronized(crashLock) {
            crashContext.clear()
        }
        writeQueue?.clear()
        fileWriter?.deleteAll()
    }

    /**
     * 行格式唯一实现：`HH:mm:ss.SSS level/tag: message`（重复条目追加 ` ×N`）。
     * 内存镜像展示、复制日志、崩溃报告统一走这里，不再各写一份。
     *
     * 崩溃上下文里的条目 repeatCount 恒为 1（逐事件记录），所以崩溃报告不受影响。
     */
    internal fun formatEntry(entry: LogEntry): String {
        val repeat = if (entry.repeatCount > 1) " ×${entry.repeatCount}" else ""
        return "${entry.timestamp} ${entry.level}/${entry.tag}: ${entry.message}$repeat"
    }

    /**
     * 落盘行格式唯一实现：带完整日期（yyyy-MM-dd HH:mm:ss.SSS），便于事后按时间回溯。
     */
    internal fun formatFileEntry(entry: LogEntry): String =
        "${formatFileTime(entry.epochMillis)} ${entry.level}/${entry.tag}: ${entry.message}"

    private fun formatFileTime(epochMillis: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault()).format(Date(epochMillis))

    /** 把待落盘队列中的行立即同步写入文件（崩溃时调用）。 */
    fun flushToDisk() {
        writeQueue?.flush()
    }

    /** 入队一行待落盘（仅在调试模式下由 [log] 调用）。 */
    private fun enqueueLine(entry: LogEntry) {
        writeQueue?.enqueue(formatFileEntry(entry))
    }

    // ---- 从 logcat 读取系统错误日志 ----

    /**
     * logcat 默认线程时间格式行，例如：`07-25 10:00:00.123  1234  5678 E AndroidRuntime: xxx`。
     * 捕获组：1=时间 2=PID 3=TID 4=级别 5=标签 6=消息。
     */
    private val LOGCAT_LINE = Regex(
        """^(\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3})\s+(\d+)\s+(\d+)\s+([VDIWEF])\s+(\S+):\s?(.*)$"""
    )

    /** 结果条数上限，防止超长崩溃堆栈 / 大量 System.err 撑爆展示与崩溃报告。 */
    private const val MAX_SYSTEM_ERROR_ENTRIES = 100

    /** 单条系统错误消息的最大长度，与崩溃报告路径一致，保证日志页展示与复制的内容完整。 */
    const val MAX_SYSTEM_ERROR_MESSAGE_LENGTH = 8000

    private const val SEEN_PREFS_NAME = "log_prefs"
    private const val KEY_SYSTEM_ERRORS_SEEN_UNTIL = "system_errors_seen_until"

    /** 「系统错误已查看时间」的持久化存储；未 init 时为 null，此时视为全部未查看。 */
    @Volatile
    private var seenPrefs: SharedPreferences? = null

    /**
     * 从 logcat 缓冲导出并解析本应用相关的系统错误。
     *
     * 保留规则（满足其一）：
     * - 行由本应用进程写出：即崩溃报告 `Process: <包名>, PID: x` 声明的 PID，
     *   或当前进程 PID（覆盖 AndroidRuntime 崩溃全文与 System.err 堆栈）；
     * - 行由系统进程写出但点名了本应用（如 ActivityManager 的 ANR / Killing 记录）。
     *
     * 不按「行内容是否包含包名」过滤——崩溃堆栈里只有 `Process:` 一行含包名，
     * 那样会把 `FATAL EXCEPTION`、异常类型与完整堆栈全部砍掉。
     *
     * @param packageName 应用包名，用于识别崩溃报告归属；为空时直接返回空列表
     * @param maxMessageLength 单条消息最大长度
     */
    fun readSystemErrors(packageName: String, maxMessageLength: Int = MAX_SYSTEM_ERROR_MESSAGE_LENGTH): List<LogEntry> {
        if (packageName.isBlank()) return emptyList()
        return try {
            val builder = ProcessBuilder(
                "logcat", "-d", "-s",
                "AndroidRuntime:E", "System.err:W", "ActivityManager:E", "WindowManager:E"
            )
            builder.redirectErrorStream(true)
            val process = builder.start()
            val lines = try {
                process.inputStream.bufferedReader().readLines()
            } finally {
                process.destroy()
            }
            parseSystemErrors(lines, packageName, maxMessageLength, android.os.Process.myPid())
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** [readSystemErrors] 的解析逻辑（纯函数），拆出便于单元测试。 */
    internal fun parseSystemErrors(
        lines: List<String>,
        packageName: String,
        maxMessageLength: Int,
        currentPid: Int,
    ): List<LogEntry> {
        // 子进程名为 `包名:子进程后缀`（如 com.mimotts:service），同样视为本应用
        val processLine = Regex("""^Process: ${Regex.escape(packageName)}(:\S*)?, PID: (\d+)$""")

        val parsed = mutableListOf<ParsedSystemLine>()
        val appPids = mutableSetOf(currentPid)
        for (line in lines) {
            val match = LOGCAT_LINE.matchEntire(line) ?: continue
            val pid = match.groupValues[2].toIntOrNull() ?: continue
            val epoch = parseLogcatTime(match.groupValues[1]) ?: continue
            val message = match.groupValues[6]
            if (message.isBlank()) continue
            processLine.matchEntire(message)?.let { declared ->
                declared.groupValues[2].toIntOrNull()?.let(appPids::add)
            }
            parsed.add(ParsedSystemLine(epoch, pid, match.groupValues[4], match.groupValues[5], message))
        }
        return parsed
            // 注意 contains("") 恒为 true，包名为空时必须跳过该规则
            .filter { it.pid in appPids || (packageName.isNotEmpty() && it.message.contains(packageName)) }
            .sortedBy { it.epoch }
            .takeLast(MAX_SYSTEM_ERROR_ENTRIES)
            .map { LogEntry.create(it.epoch, it.level, it.tag, it.message.take(maxMessageLength)) }
    }

    // ---- 系统错误的「已查看」标记 ----
    //
    // logcat 缓冲会跨应用重启保留历史崩溃，日志页若每次进入都全量展示，
    // 旧崩溃会反复出现、看起来像新问题。因此日志页只展示「已查看时间」之后的
    // 新条目，看过的不再重复。崩溃报告路径（CrashHandler）不过滤，必须完整。

    /** 取应用最近一次安装/更新的时间，作为「已查看」的初始基线：升级后不再展示更早的旧崩溃。 */
    @Suppress("DEPRECATION")
    private fun packageLastUpdateTime(context: Context): Long = try {
        context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
    } catch (e: Exception) {
        0L
    }

    /** 仅在基线未初始化时写入，已存在则保留（不覆盖用户已查看的进度）。 */
    internal fun ensureSystemErrorsSeenBaseline(packageLastUpdateTime: Long) {
        val prefs = seenPrefs ?: return
        if (!prefs.contains(KEY_SYSTEM_ERRORS_SEEN_UNTIL)) {
            prefs.edit().putLong(KEY_SYSTEM_ERRORS_SEEN_UNTIL, packageLastUpdateTime).commit()
        }
    }

    /** 标记该时刻之前的系统错误均已查看（默认取当前时间）。 */
    fun markSystemErrorsSeen(epochMillis: Long = System.currentTimeMillis()) {
        seenPrefs?.edit()?.putLong(KEY_SYSTEM_ERRORS_SEEN_UNTIL, epochMillis)?.commit()
    }

    fun getSystemErrorsSeenUntil(): Long =
        seenPrefs?.getLong(KEY_SYSTEM_ERRORS_SEEN_UNTIL, 0L) ?: 0L

    /**
     * 日志页专用：返回「尚未查看过」的系统错误（晚于已查看时间的条目），
     * 并把当前时刻标记为已查看——即每次进入页面，历史条目只展示这一次。
     * 崩溃报告路径应使用 [readSystemErrors]（不过滤），否则会漏掉上下文。
     */
    fun readUnseenSystemErrors(packageName: String): List<LogEntry> {
        val entries = readSystemErrors(packageName)
        val unseen = filterUnseenEntries(entries)
        markSystemErrorsSeen()
        return unseen
    }

    /** [readUnseenSystemErrors] 的过滤逻辑（纯逻辑），拆出便于单元测试。 */
    internal fun filterUnseenEntries(entries: List<LogEntry>): List<LogEntry> {
        val seenUntil = getSystemErrorsSeenUntil()
        return entries.filter { it.epochMillis > seenUntil }
    }

    private fun parseLogcatTime(text: String): Long? {
        return try {
            val df = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.getDefault())
            val cal = Calendar.getInstance()
            val parsed = df.parse(text) ?: return null
            cal.time = parsed
            cal.set(Calendar.YEAR, Calendar.getInstance().get(Calendar.YEAR))
            cal.timeInMillis
        } catch (e: Exception) {
            null
        }
    }
}

/**
 * [LogManager.parseSystemErrors] 的中间解析结果：先全量收集，再按 PID 归组过滤。
 */
private data class ParsedSystemLine(
    val epoch: Long,
    val pid: Int,
    val level: String,
    val tag: String,
    val message: String
)

/**
 * 日志条目。使用 [epochMillis] 排序，[timestamp] 仅用于展示。
 *
 * [repeatCount] 仅参与「调试页 / 悬浮窗内存缓冲」的连续重复合并（见 [LogManager.log]）：
 * 崩溃上下文与日志文件仍逐事件记录（那里的条目恒为 1）。
 */
data class LogEntry(
    val epochMillis: Long,
    val level: String,
    val tag: String,
    val message: String,
    val timestamp: String,
    val repeatCount: Int = 1
) {
    companion object {
        private fun formatTime(epochMillis: Long): String =
            SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault()).format(Date(epochMillis))

        fun create(epochMillis: Long, level: String, tag: String, message: String): LogEntry =
            LogEntry(epochMillis, level, tag, message, formatTime(epochMillis))
    }
}