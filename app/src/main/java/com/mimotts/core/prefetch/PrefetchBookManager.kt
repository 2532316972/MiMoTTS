package com.mimotts.core.prefetch

import com.mimotts.audio.AudioPipeline
import com.mimotts.core.BatchSynthesisMode
import com.mimotts.core.DebounceDropException
import com.mimotts.core.LogManager
import com.mimotts.core.ParagraphHistory
import com.mimotts.core.ParagraphSynthesizer
import com.mimotts.core.PerVoiceStyleConfig
import com.mimotts.core.RealtimeDemand
import com.mimotts.core.SynthesisException
import com.mimotts.core.TtsRequestConfig
import com.mimotts.core.TtsSynthesizer
import com.mimotts.text.PrefetchText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant

/**
 * 「备份/恢复支持预制书音频」开关：2026-11 用户拍板**钉死 true**，debug / release
 * 两包都显示「备份与恢复」页的「预制书」勾选项，导出含 `prefetch/` 条目、恢复按章
 * 合并落盘（见 [com.mimotts.core.prefetch.PrefetchBackup]）。
 *
 * 开关**保留为紧急回退口**，改回 `BuildConfig.DEBUG`（记得补回文件头的
 * `import com.mimotts.BuildConfig`）即回到「release 隐藏入口 + 底层不生效」
 * （导出不含预制书条目、恢复含条目的包时静默丢弃），底层那道判断不用动。
 * 预制书入口本身已无开关（常量已删），本开关是两者中仅存的一个。
 *
 * 「预制正文缓存」**不经过本开关**：同月用户拍板放开，两包恒显恒生效
 * （设置页卡片与存储页显示无门控）。
 *
 * 不能写 `const val`：日后回退成 `BuildConfig.DEBUG` 时它不是 Kotlin 常量。
 */
val PREFETCH_NEW_FEATURES_ENABLED: Boolean = true

/**
 * 预制书任务编排器（Application 级单例）。
 *
 * 职责：
 * - 从阅读 Web 服务拉取书架/章节/正文（[LegadoWebClient]）
 * - 书架快照：拉取成功即全量覆盖写（元数据 + 各书章节列表），离线书架的数据源
 * - 本地预制库（[localLibrary]）：由 index.json 派生的「盘上有什么」——
 *   **未连接阅读时也能浏览已预制书籍与章节**（本项目的离线展示形态）
 * - 批量预制任务：章节串行 + 段落串行（复用全局 [ParagraphSynthesizer]，
 *   MiMo 侧由 `serialMutex` 串行锁天然保障），渐进落盘 index.json，断点续传
 * - 暂停/恢复/删除；启动自愈（遗留 processing → paused）
 * - 播放时查表 [findAudioByText]：常驻内存索引 + 精确归一化等值命中（O(1)），
 *   未命中再做长度剪枝后的 LCS 相似度扫描（阈值 0.95 / 0.85 变体 / 0.6 仅记日志）
 * - 预制正文缓存：播放命中后自动缓存预制进度之后 N 章正文（含正在预制的章；
 *   [maybePrefetchContent]，
 *   设置章数 0 = 关闭），预制这些章节时不再依赖阅读 Web 服务在线
 *
 * v1 全局同一时刻只允许一个活动任务；任务文件只保留最新一份。
 */
class PrefetchBookManager(
    private val store: PrefetchStore,
    private val legadoClient: LegadoWebClient,
    private val perVoiceStyle: PerVoiceStyleConfig,
    synthesizer: TtsSynthesizer,
    paragraphHistory: ParagraphHistory,
    isCloneVoice: (String) -> Boolean,
    /**
     * 音色是否仍可用（预置 + 克隆）。任务启动/恢复时校验，删除克隆后旧任务不会
     * 拿一个不存在的音色白跑全章；默认 true 只为测试少写参数。
     */
    private val isKnownVoice: (String) -> Boolean = { true },
    private val audioPipeline: AudioPipeline,
    private val configSnapshot: suspend () -> TtsRequestConfig.Snapshot,
    /**
     * 预制音色设置；空白 = 尚未亲手选过，由 [effectiveVoice] 解析为 [PrefetchVoiceDefaults]
     * 的默认音色。音色烧进音频，生成/查表/回退三处统一用它。
     */
    private val prefetchVoiceProvider: suspend () -> String = { "" },
    /**
     * 「预制正文缓存」章数设置（0 = 关闭）。
     *
     * 朗读命中预制音频后，自动把预制进度之后（最新任务最后一个完成章起，**正在预制的
     * 章也包含在内**）的 N 章正文
     * 缓存到本地（[lookupSegment]
     * 触发），预制这些章节时不再依赖阅读 Web 服务在线。默认 0 只是为了让构造方少写
     * 一个参数——生产装配（Application）必须注入真实设置，与 ConfigManager 同源。
     */
    private val prefetchContentLimitProvider: suspend () -> Int = { 0 },
    private val realtimeDemand: RealtimeDemand = RealtimeDemand.global,
) : PrefetchLookup {

    companion object {
        private const val TAG = "PrefetchBook"

        /** 实时让位的轮询间隔（毫秒） */
        private const val YIELD_POLL_MS = 500L

        /**
         * 单段最多被实时朗读「挤掉」几次就放弃（记失败、留待续跑）。
         *
         * 被挤掉（[DebounceDropException]）本身不是失败：MiMo 那边一次请求都没发出去，
         * 等实时请求跑完重试本段即可。这个上限只是防止实时请求长期不断时死循环。
         */
        private const val MAX_DEBOUNCE_DROPS = 5

        /**
         * 章节内失败段的补跑轮数（首轮之外再补几轮）。
         *
         * 移植时丢掉了参考实现的「失败段重试一次」，于是首轮失败的段只会被记成
         * error 就跳过、生成循环径直去做下一章——用户看到的就是真机反馈的
         * 「第一章 101/108 没做完，第二章已经开始做了」。超时、服务端偶发错误、
         * 被实时朗读挤掉这类失败下一轮常常就好了，所以章内先补跑至多 3 轮、
         * 每轮只带上一轮仍失败的段；补完仍失败的才算本章未完成（PARTIAL），
         * 留给「继续」时的断点续跑。确定性失败（内容审核拒绝）另有硬拒豁免，
         * 不会在这里空转。
         */
        private const val MAX_SEGMENT_RETRY_ROUNDS = 3

        /**
         * 补跑冷却基数：第 n 轮补跑前等 base×2^(n-1)（3s→6s→12s 指数退避）。
         * 给超时/服务端偶发错误一点恢复时间，也避免贴着上一次失败重试又撞 429。
         */
        private const val SEGMENT_RETRY_DELAY_BASE_MS = 3_000L

        /** 测试缝：把冷却基数改小，单测就不必真实等待指数退避（生产代码不写它） */
        @Volatile
        internal var segmentRetryDelayBaseMs: Long = SEGMENT_RETRY_DELAY_BASE_MS

        /**
         * 致命合成错误：用户侧配置问题（未配置/无效 API Key），**重试无意义**。
         *
         * 普通合成失败（网络抖动、单段超时）按段重试即可；但 Key 缺失时每段都是
         * 毫秒级必败，逐段重跑只会把整本书刷成 FAILED（实测 30 章 2000 段 4 秒
         * 空转完毕），既烧 CPU/IO 又掩盖真实原因。因此识别出这类错误立即停任务，
         * 断点保留，UI 显示原因与「去设置」入口。
         */
        class FatalSynthesisError(val reason: String) : RuntimeException(reason)

        /** 异常是否属于「重试无意义」的致命配置错误（附用户可读原因） */
        fun fatalReason(e: Throwable): String? = when (e) {
            is SynthesisException.ApiKeyMissing -> e.message
            is SynthesisException.ApiKeyInvalid -> e.message
            // 克隆参考音频不可用（音色被删/文件丢失/超限）：同样每段必败
            is SynthesisException.CloneAudioMissing -> e.message
            else -> null
        }
    }

    /** 进程级作用域：任务跨服务启停存活，仅随进程结束 */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * 阅读书架同步（深模块，见 [PrefetchShelfSync]）：拉取/连接状态/快照落盘/
     * 章节列表/封面缓存全在它内部，本类只转发状态与动作。
     */
    private val shelfSync = PrefetchShelfSync(
        store = store,
        legadoClient = legadoClient,
        scope = scope,
        // 连接恢复后清掉任务上过期的连接类中止原因（任务条别和页头胶囊互相打脸）
        onConnected = { clearStaleConnectionAbort() },
    )

    val bookshelf: StateFlow<List<LegadoWebClient.LegadoBook>> = shelfSync.bookshelf
    val shelfState: StateFlow<ShelfState> = shelfSync.state
    val bookshelfError: StateFlow<String?> = shelfSync.error
    val covers: StateFlow<Map<String, ByteArray>> = shelfSync.covers

    /** 段落合成核心：与 HTTP / 系统 TTS 同一套业务（风格决策 + 克隆/预置分流 + 历史） */
    private val paragraphSynthesizer = ParagraphSynthesizer(
        perVoiceStyle = perVoiceStyle,
        synthesizer = synthesizer,
        paragraphHistory = paragraphHistory,
        isCloneVoice = isCloneVoice,
        logTag = TAG,
    )

    // ---- 状态 ----

    private val _task = MutableStateFlow<PrefetchTask?>(null)
    val task: StateFlow<PrefetchTask?> = _task.asStateFlow()

    /** 预制内容数据版本：章节完成/删除时递增，驱动 UI 刷新已预制标记 */
    private val _dataVersion = MutableStateFlow(0)
    val dataVersion: StateFlow<Int> = _dataVersion.asStateFlow()

    /** 各书已完整预制章节数（key = 书籍目录哈希名），IO 线程扫盘后供 UI 异步消费 */
    private val _completedCounts = MutableStateFlow<Map<String, Int>>(emptyMap())
    val completedCounts: StateFlow<Map<String, Int>> = _completedCounts.asStateFlow()

    /**
     * 本地已预制内容索引（离线书架的数据源）：key = 书籍目录哈希名。
     *
     * 由 index.json 派生——一本书只要有预制章节，离线就能看到书名、章节列表与
     * 段落进度，无需阅读 Web 服务在线（「未连接时展示已预制书籍与章节」的落点）。
     */
    private val _localLibrary = MutableStateFlow<Map<String, LocalBook>>(emptyMap())
    val localLibrary: StateFlow<Map<String, LocalBook>> = _localLibrary.asStateFlow()

    /**
     * 预制剩余时长预估（毫秒；null = 还没有可用样本，或当前没有活动任务）。
     *
     * 长任务最折磨人的是「不知道还要多久」，尤其手机端一段要好几秒。这里用本机实测的
     * 「秒/字」速率外推：每合成完一段就采一次样（[PrefetchEta.Meter]，保留最近若干次），
     * 再用 [PrefetchEta.remainingMillis] 乘以剩余字数。速率未知时按经验值兜底。
     */
    private val _etaMillis = MutableStateFlow<Long?>(null)
    val etaMillis: StateFlow<Long?> = _etaMillis.asStateFlow()

    /** 「秒/字」采样器：只统计真正落在合成上的时间（见 [PrefetchEta.Meter]） */
    private val etaMeter = PrefetchEta.Meter()

    /**
     * 当前生效的预制音色：设置音色，空白时用预制默认音色
     * （[PrefetchVoiceDefaults.resolvedVoiceId]，查表过滤与回退合成同源）。
     *
     * 刻意**不**回退到 `configSnapshot().voice`（应用内选中音色）：音色烧进音频，
     * 界面弹窗显示的默认值与这里必须解析出同一个音色，否则「窗口显示冰糖、请求发的是
     * 应用内选中音色」，用户完全看不出预制内容用的是哪个声音。
     */
    override suspend fun effectiveVoice(): String =
        prefetchVoiceProvider().ifBlank { PrefetchVoiceDefaults.resolvedVoiceId }

    /** 暂停标志：跑完当前段即停（优雅语义，见 [pauseTask]） */
    @Volatile
    private var pauseRequested = false

    /**
     * [startTask] 的串行化闸门。
     *
     * 「查是否有进行中任务 → 建任务 → 启动生成循环」这三步必须是一个原子段：
     * 中间任何一处被另一个 [startTask] 插进来，两次调用都会通过「没有进行中任务」的
     * 检查，然后各自 `scope.launch` 一个循环 —— 两个循环抢同一个 `_task`、互写状态，
     * 正是「绝不能靠共享布尔标志调度两个循环」要避免的情形。UI 连点两下「开始预制」
     * 就能触发（第一次调用在 `withContext(IO)` 里，还没走到 `_task.value = newTask`）。
     */
    private val startMutex = Mutex()

    /** 当前生成循环的 Job：新任务/清除记录抢占旧循环的依据（避免双循环互写任务状态） */
    private var activeLoopJob: Job? = null

    // ---- 查表内存索引 ----

    /**
     * 查表索引（深模块，见 [PrefetchLookupIndex]）：匹配算法（精确等值 / LCS 相似度 /
     * 变体匹配 / 预算剪枝）与本地预制库派生都在它内部。
     *
     * 本类只负责「什么时候更新一下索引」与「把查询结果翻译成文件路径」。
     */
    private val lookupIndex = PrefetchLookupIndex()

    /**
     * 预制正文缓存（深模块，见 [PrefetchContentCache]）：前沿怎么算、什么时候别做、
     * 冷却多久、怎么裁剪全在它内部；本类只在命中时触发、预制取正文时读。
     */
    private val contentCache = PrefetchContentCache(
        store = store,
        legadoClient = legadoClient,
        scope = scope,
        currentTask = { _task.value },
        loopRunning = { isLoopRunning() },
        limitProvider = prefetchContentLimitProvider,
    )

    private val initJob: Job

    init {
        initJob = scope.launch {
            // 书架快照恢复：离线（阅读失联）时书架网格显示上次拉到的书与章节
            shelfSync.restoreSnapshot()
            // 启动自愈：遗留 processing 任务回退 paused，进程被杀后可断点续传
            healResumedTask()
            rebuildStateFromDisk()
        }
    }

    /** 等待启动自愈与查表索引重建完成（UI 首帧与测试用） */
    suspend fun awaitReady() = initJob.join()

    /**
     * 阅读 Web 服务重新连上后，清掉任务上过期的连接类中止原因。
     *
     * 任务因 [LegadoWebClient.LegadoApiException] 停下时会把原因写进任务文件
     * （见生成循环的连接失败分支），这条记录只在「继续」时才被清掉。服务恢复后
     * 若还挂着，页头胶囊已经是「已连接」，任务条却仍显示「未连接阅读 Web 服务」
     * 并给出「去连接」——用户不知道该信哪边。
     *
     * 只动 [PrefetchAbortKind.CONNECTION]，且任务不在跑：配置类（Key）/内部错误
     * 和连接无关；正在跑的循环会自己在真正停下时重写原因。
     */
    private fun clearStaleConnectionAbort() {
        val current = _task.value ?: return
        if (current.abortKind != PrefetchAbortKind.CONNECTION) return
        if (current.abortReason.isNullOrBlank()) return
        if (current.status == PrefetchTaskStatus.PROCESSING || current.status == PrefetchTaskStatus.PENDING) return
        val cleared = current.copy(abortReason = null)
        runCatching { store.saveTask(cleared) }
            .onFailure { LogManager.w(TAG, "清除过期连接原因落盘失败: ${it.message}") }
        _task.value = cleared
        LogManager.i(TAG, "阅读已重新连接，清除任务上过期的连接中止原因: ${cleared.taskId}")
    }

    /** 遗留任务自愈：processing 回退 paused（进程被杀/备份恢复后都可断点续传） */
    private fun healResumedTask() {
        store.listTasks().firstOrNull()?.let { last ->
            val healed = if (last.status == PrefetchTaskStatus.PROCESSING) {
                last.copy(status = PrefetchTaskStatus.PAUSED)
            } else {
                last
            }
            store.saveTask(healed)
            _task.value = healed
            LogManager.i(TAG, "恢复遗留任务: ${healed.taskId}, status=${healed.status}")
        }
    }

    /** 从磁盘重建全部内存态（查表索引 / 完成计数 / 本地书架）；init 与备份恢复共用 */
    private suspend fun rebuildStateFromDisk() {
        rebuildLookupIndex()
        refreshCompletedCounts()
        rebuildLocalLibrary()
        LogManager.i(TAG, "查表索引就绪: ${lookupIndex.chapterCount} 章, 本地预制 ${_localLibrary.value.size} 本")
    }

    /**
     * 备份恢复（[com.mimotts.core.prefetch.PrefetchBackup.restore]）落盘后重建内存态。
     *
     * 调用方保证此刻没有生成循环在写盘（备份页恢复是用户显式动作，不在预制过程中）。
     * 任务自愈沿用启动逻辑：包内带回来的 PROCESSING 任务回退 paused。
     */
    suspend fun reloadAfterRestore() = withContext(Dispatchers.IO) {
        pauseRequested = false
        // 1) 包内目录已并回 cache/shelf.json（PrefetchBackup.restore），装进内存——
        //    否则离线打开章节页只看到盘上那几章，「整本目录丢了」的观感照旧
        shelfSync.restoreSnapshot()
        healResumedTask()
        rebuildStateFromDisk()
        // 2) 封面纯磁盘预热：备份包带回来的 covers/<hash>.img 要在书架/页头立刻可见，
        //    不等联网、不发请求（恢复完往往还是离线状态）
        shelfSync.warmCoversFromDisk(_localLibrary.value.keys)
    }

    // ---- 书架与封面 ----

    /**
     * 拉取阅读书架（兼连接测试）；失败返回原样异常。
     *
     * 拉取/状态/快照落盘/失败日志口径全在 [PrefetchShelfSync] 内部；本类额外做一件
     * 本地事：为书架上有预制内容的书补拉封面（离线书架仍要显示封面）。
     *
     * 失败时**不清空**现有书架（它可能来自上次的快照或本地预制内容）——
     * 这是离线浏览的根基。
     */
    suspend fun refreshBookshelf(): Result<List<LegadoWebClient.LegadoBook>> {
        val result = shelfSync.refresh()
        // 已预制书的封面：离线时书架仍要显示封面
        if (result.isSuccess) shelfSync.requestCoversForLocalLibrary(_localLibrary.value.keys)
        // 连上阅读 Web 服务即主动补正文缓存（不依赖朗读命中）：闸门与串行锁在
        // PrefetchContentCache 内部，后台协程跑，不拖慢书架刷新返回
        if (result.isSuccess) scope.launch { contentCache.onShelfConnected() }
        return result
    }


    /**
     * 拉取某书的章节列表（章节选择页用）；拉取成功顺手并入书架快照、失败回退快照，
     * 这些策略都在 [PrefetchShelfSync.chapters] 内部。
     */
    suspend fun fetchChapters(book: LegadoWebClient.LegadoBook): Result<List<LegadoWebClient.LegadoChapter>> =
        shelfSync.chapters(book)

    /**
     * 书架快照里缓存的章节列表（离线章节页的目录来源）：见 [PrefetchShelfSync.cachedChapters]。
     *
     * 离线时章节页要展示**整本书的目录**，而不是只有盘上那几章：用户需要看到「还有哪些章没预制」，
     * 否则一屏只剩两三行、连书的规模都感受不到。从没在线拉过这本书时返回 null，
     * 由 UI 退回本地预制索引里那几章。
     */
    suspend fun cachedChapters(bookId: String): List<LegadoWebClient.LegadoChapter>? =
        shelfSync.cachedChapters(bookId)

    /** 请求封面（store 磁盘缓存优先，未命中走网络下载后落盘；去重/淘汰见 [PrefetchShelfSync]） */
    fun requestCover(bookId: String, coverUrl: String) = shelfSync.requestCover(bookId, coverUrl)

    // ---- 已预制标记 ----

    /**
     * 某本书已完整预制的章节 id 集合。同步扫盘，只供 IO 协程调用。
     *
     * **不按音色过滤**：判据是「盘上有没有完整音频」。换音色后旧音色章节仍在盘上、
     * 也仍会被 [lookupSegment] 回退命中播放，若按音色过滤，它们会同时显示成「没预制」
     * 又照旧出声——用户只能靠界面判断该不该重新预制，界面必须说真话（真机 bug 的教训）。
     * 逐章音色见 [LocalChapter.voiceId]。
     */
    suspend fun completedChapterIds(bookId: String): Set<String> =
        withContext(Dispatchers.IO) { store.listCompletedChapterIds(bookId) }

    /**
     * 某本书正文缓存里已缓存的章节 id 集合（转发 [PrefetchStore.listContentIds]）。
     *
     * 离线章节页据此把「有正文缓存」的章计入可勾选集：预制时 web 连不上会
     * 回退这份缓存，离线也能把它们合成出来。
     */
    suspend fun cachedContentChapterIds(bookId: String): Set<String> =
        withContext(Dispatchers.IO) { store.listContentIds(bookId) }

    /**
     * 某本书「已完整预制章节 → 该章固化的音色」映射。
     *
     * 换音色后保留的旧音色章在与当前生效音色不同，UI 据此逐章标注（「旧音色」），
     * 并在用户点开始预制时询问是保留这些章节还是整章重做。同步扫盘，只供 IO 协程调用。
     */
    suspend fun completedChapterVoices(bookId: String): Map<String, String> =
        withContext(Dispatchers.IO) {
            store.listCompletedChapters(bookId).associate { it.chapterId to it.voiceId }
        }

    private suspend fun refreshCompletedCounts() = withContext(Dispatchers.IO) {
        // 同上：角标口径是「盘上有几章」，不是「当前音色能命中几章」
        _completedCounts.value = store.listCompletedCounts()
    }

    /**
     * 从查表内存索引派生本地预制库（离线书架数据源）。
     *
     * 派生规则（不按音色过滤：离线视图回答的是「我盘上有什么」）在
     * [PrefetchLookupIndex.localLibrary] 内部，本类只负责把结果发出去。
     */
    private fun rebuildLocalLibrary() {
        _localLibrary.value = lookupIndex.localLibrary()
    }

    private fun invalidateCompleted(bookId: String) {
        _dataVersion.update { it + 1 }
        rebuildLocalLibrary()
        scope.launch {
            val hash = PrefetchTextProcessor.safeDirName(bookId)
            val count = store.listCompletedChapterIds(bookId).size
            _completedCounts.update { (it - hash) + (hash to count) }
        }
    }

    // ---- 任务编排 ----

    /**
     * 启动（或合并续传）一个批量预制任务。
     *
     * 同一本书存在未完结任务且**音色相同**时复用其任务 id 与章节推进状态（已完成章节保留）；
     * 不同书、音色不同或旧任务已完结则新建任务文件（旧文件删除，音频与章节索引不受影响）。
     * 段落一律以**原速**落盘——语速不固化，播放端点按阅读请求的语速本地变速。
     * 音色在任务创建时取当前生效预制音色并固化——音色烧进音频，任务中途不变。
     *
     * 换音色后旧音色章节的处置由 [regenerateAll] 决定（用户在章节页选择）：
     * - false（默认）= 保留旧音频并计入已预制，只补没做过的章节（本书会混音色，UI 逐章标注）；
     * - true = 旧音色章节删除重做，整本统一到新音色。
     */
    suspend fun startTask(
        book: PrefetchBookInfo,
        chapters: List<PrefetchChapterRef>,
        regenerateAll: Boolean = false,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        // 建任务本身就要写任务文件：磁盘满时 saveTask 会抛 InsufficientStorageException，
        // 直接穿出去会崩掉调用方（UI 线程上的 startTask），这里收成失败原因交给 UI 展示
        try {
            startMutex.withLock { startTaskLocked(book, chapters, regenerateAll) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** [startTask] 的临界区，由 [startMutex] 串行化（见其 KDoc） */
    private suspend fun startTaskLocked(
        book: PrefetchBookInfo,
        chapters: List<PrefetchChapterRef>,
        regenerateAll: Boolean,
    ): Result<Unit> {
        val current = _task.value
        if (current != null && current.status == PrefetchTaskStatus.PROCESSING) {
            return Result.failure(IllegalStateException(PrefetchText.rejectTaskRunning))
        }
        if (chapters.isEmpty()) {
            return Result.failure(IllegalArgumentException(PrefetchText.rejectNoChapters))
        }
        val voiceId = effectiveVoice()
        // 音色可能刚被删除/下线：继续跑只会逐段向 MiMo 请求一个不存在的音色，
        // 全章失败还白烧配额，启动前就拒绝并给出可读原因。
        if (!isKnownVoice(voiceId)) {
            return Result.failure(IllegalStateException(PrefetchText.voiceMissing(voiceId)))
        }
        // 抢占仍在收尾的旧循环（如刚清除记录/刚暂停）：cancel 并等其完全退出，
        // 否则旧循环会被下面 pauseRequested=false 复活，与新循环互写任务状态
        activeLoopJob?.let { old ->
            old.cancel()
            old.join()
            activeLoopJob = null
        }

        // 仅「同书 + 同音色 + 未要求重做」的任务可续传：
        // - 音色变更后旧章节状态一律作废（生成循环会重生成）；
        // - regenerateAll=true 时更要作废旧任务的已完成章——若沿用 COMPLETED 章，生成循环对
        //   COMPLETED 章直接 continue，「重新预制」空转（旧音频不删、任务瞬间收尾），并因前台
        //   服务 start/stop 连击触发 ForegroundServiceDidNotStartInTimeException（真机崩溃过）
        val reuse = current?.takeIf { it.book.bookId == book.bookId && it.voiceId == voiceId && !regenerateAll }
        val existingById = reuse?.chapters?.associateBy { it.chapterId } ?: emptyMap()
        // 所选章全部已是 COMPLETED 且可续传时，生成循环一章都不会跑：任务瞬间收尾，Application
        // 观察者立刻 stop 前台服务，与刚发出的 startForegroundService 形成连击，fast-enforcing
        // ROM 上直接崩 ForegroundServiceDidNotStartInTimeException（真机日志「创建任务」后 19ms
        // 就是 FATAL）。这里没有可做的事，明确拒绝并告诉用户，别让任务空转（旧音频也不会被删）。
        if (reuse != null && chapters.all { ref -> existingById[ref.chapterId]?.status == PrefetchChapterStatus.COMPLETED }) {
            return Result.failure(IllegalStateException(PrefetchText.rejectAllCompleted))
        }
        // 风格与音色一样固化进任务：任务可能跑几十分钟，中途改风格不应让前后段混用两种风格。
        // 续传沿用旧任务的快照；旧任务没有快照（升级前创建）则保持 null、回退实时配置。
        val styleConfig = if (reuse == null) configSnapshot() else null
        val now = Instant.now().toString()
        val newTask = PrefetchTask(
            taskId = reuse?.taskId ?: "task_${System.currentTimeMillis()}",
            book = book,
            chapters = chapters.map { ref ->
                existingById[ref.chapterId]
                    ?: PrefetchChapterState(ref.chapterId, ref.chapterTitle, ref.chapterIndex, PrefetchChapterStatus.PENDING, 0, 0, null)
            },
            voiceId = voiceId,
            // 直接落 PROCESSING（而不是 PENDING 等循环起来再改）：循环是异步启动的，
            // 若这里留 PENDING，紧接着的第二次 startTask 会读到「没有进行中任务」而
            // 再起一个循环。UI 对 PENDING / PROCESSING 一视同仁，没有观感差异。
            status = PrefetchTaskStatus.PROCESSING,
            regenerateAll = regenerateAll,
            createdAt = reuse?.createdAt ?: now,
            updatedAt = now,
            styleControlEnabled = reuse?.styleControlEnabled ?: styleConfig?.styleControlEnabled,
            styleSnapshot = reuse?.styleSnapshot ?: styleConfig?.let { perVoiceStyle.styleSnapshot(voiceId) },
        )
        if (current != null && current.taskId != newTask.taskId) {
            store.deleteTask(current.taskId)
        }
        pauseRequested = false
        store.saveTask(newTask)
        _task.value = newTask
        LogManager.i(TAG, "创建任务: ${newTask.taskId}, book=${book.bookName}, chapters=${chapters.size}, voice=$voiceId, 重做旧章=$regenerateAll")
        // 异步启动生成循环：startTask 立即返回，进度经 task StateFlow 观察
        activeLoopJob = scope.launch { launchTaskLoop() }
        return Result.success(Unit)
    }

    /** 暂停：跑完当前段后停止，断点保留（取消与暂停同语义，音频与进度都保留） */
    fun pauseTask() {
        if (_task.value?.status == PrefetchTaskStatus.PROCESSING) {
            pauseRequested = true
            LogManager.i(TAG, "请求暂停任务")
        }
    }

    /**
     * 恢复任务前判断：剩余章节是否都能只靠磁盘断点续跑（不需要阅读 Web 服务在线）。
     *
     * 与 [processChapter] 共用断点选择：优先已提交索引，换音色重做时还可复用
     * 音色匹配的暂存索引；断点均不可用时才检查正文缓存（两包恒生效，无构建开关）。
     * 两条路径都读同步磁盘 IO，调用方应在 IO 线程调；实际处理前文件仍可能变化。
     *
     * @return false = 至少一章既无可复用断点、正文缓存里也没有，必须联网取正文
     *（此时未连接阅读就不能恢复，否则每章必失败）
     */
    fun canResumeOffline(): Boolean {
        val task = _task.value ?: return true
        return isOfflineResumable(task.book.bookId, task.chapters, task.voiceId, task.regenerateAll)
    }

    /**
     * [canResumeOffline] 的核心判定，抽出来供测试按「构造的章节集合」验证
     * （真机场景里 `_task.value` 就是唯一输入，UI 不自行拼集合）。
     */
    internal fun isOfflineResumable(
        bookId: String,
        chapters: List<PrefetchChapterState>,
        voiceId: String,
        regenerateAll: Boolean,
    ): Boolean = chapters
        .filter { it.status != PrefetchChapterStatus.COMPLETED }
        .all { state ->
            selectChapterResume(bookId, state.chapterId, voiceId, regenerateAll).index != null ||
                readCachedContent(bookId, state.chapterId) != null
        }

    /** 离线预检与章节处理共用断点选择，避免允许离线后实际仍需联网取正文。 */
    private data class ChapterResume(
        val existing: PrefetchChapterIndex?,
        val index: PrefetchChapterIndex?,
        val isRedo: Boolean,
    )

    private fun selectChapterResume(
        bookId: String,
        chapterId: String,
        voiceId: String,
        regenerateAll: Boolean,
    ): ChapterResume {
        val existing = store.readIndex(bookId, chapterId)
        val reusable = existing?.takeIf { it.voiceId == voiceId || !regenerateAll }
        val isRedo = reusable == null && existing != null
        val staged = if (isRedo) {
            store.readStagingIndex(bookId, chapterId)?.takeIf { it.voiceId == voiceId }
        } else null
        return ChapterResume(existing, reusable ?: staged, isRedo)
    }

    /**
     * 恢复：从断点继续（pending/failed/partial 章节重跑，已完成章节与段落跳过）。
     *
     * PARTIAL / FAILED 的任务同样可恢复——它们只是「本轮队列跑完」的收敛态，
     * 失败章节会在恢复后重试（对齐参考实现的重试语义）。
     *
     * **恢复前必须确认阅读 Web 服务在线**（或 [canResumeOffline] 为 true）：缺断点
     * 索引的章节要联网取正文，离线恢复只会把每一章都跑成失败。UI 侧负责拦截与提示，
     * 这里不重复探测——连接状态的唯一判据是书架请求成败，UI 已经持有。
     *
     * @return true = 本次调用真的启动了生成循环；false = 被拒绝（没有任务 / 正在跑 /
     * 已完成 / 上一轮循环还在收尾）。**调用方必须区分这两种结果**：静默 return 会让
     * 「继续」按钮点了毫无反应，用户只能反复点。
     */
    fun resumeTask(): Boolean {
        val current = _task.value ?: return false
        if (current.status == PrefetchTaskStatus.PROCESSING || current.status == PrefetchTaskStatus.COMPLETED) return false
        // 旧循环可能仍在收尾（finalizeTask 已改完状态、job 还没结束），避免双循环
        if (activeLoopJob?.isActive == true) {
            LogManager.w(TAG, "恢复请求被忽略：上一轮生成循环仍在收尾")
            return false
        }
        pauseRequested = false
        // 同步置 PROCESSING，避免观察者把恢复前的终态误读为仍未完成；
        // 同时清掉上次的中止原因——继续后任务已在跑，原因栏应交给生成循环在
        // 真正停下时重新写（launchTaskLoop 启动时也会清一次）
        _task.value = current.copy(status = PrefetchTaskStatus.PROCESSING, abortReason = null)
        activeLoopJob = scope.launch { launchTaskLoop() }
        LogManager.i(TAG, "恢复任务: ${current.taskId}")
        return true
    }

    /**
     * 删除任务记录（保留全部已生成音频与章节索引）。
     *
     * **必须取消生成循环，不能只置 [pauseRequested]**：循环只在段间/章间检查暂停位，
     * 而 `_task.value` 一置空，[isBookProcessing] 立刻判 false → 用户紧接着删音频会被
     * 放行，可循环此刻仍在合成当前段，回来照样 `writeSegmentAudio` / `writeIndex` /
     * `rebuildChapterLookupEntry`：删掉的 mp3 被重新写回、已清空的书又出现在离线书架，
     * 且索引里的 `audioFile`/`fileSize` 指向不存在的文件（该段永久「已完成」但无音频，
     * 查表命中后解析不出文件 → 永远回退实时合成，任何续传都不会补）。
     *
     * 正文缓存一并删除：缓存范围是「任务进度之后 N 章」，任务记录没了就再也没有
     * 命中触发的缓存轮来滚动淘汰它，留着只会变成存储页里看不见、也清不掉的死数据。
     */
    fun deleteTask() {
        val current = _task.value ?: return
        pauseRequested = true
        // 取消而不是等它自然收尾：见上面的 KDoc，收尾期间的写盘正是问题本身
        activeLoopJob?.cancel()
        store.deleteTask(current.taskId)
        store.deleteBookContents(current.book.bookId)
        _task.value = null
        LogManager.i(TAG, "删除任务记录: ${current.taskId}")
    }

    /**
     * 生成循环是否仍在运行（含「任务记录已清除、循环正在收尾」的窗口）。
     *
     * 删除保护必须看它而不是只看 [isBookProcessing]：后者以 `_task.value` 为准，
     * 而 [deleteTask] 会把 `_task` 置空，此刻循环可能还在写盘。
     *
     * 判据用 `!isCompleted` 而不是 `isActive`：[Job.cancel] 返回后 job 立刻进入
     * Cancelling（`isActive` 已为 false）但协程体尚未退出，仍可能完成当前这一段的
     * 落盘。只有 `isCompleted` 才代表「真的不会再写了」。
     */
    private fun isLoopRunning(): Boolean = activeLoopJob?.let { !it.isCompleted } == true

    /** 该书是否有处理中的任务（删除保护共用判定） */
    private fun isBookProcessing(bookId: String): Boolean =
        _task.value?.let { it.book.bookId == bookId && it.status == PrefetchTaskStatus.PROCESSING } == true

    /**
     * 删除整书预制音频（章节索引 + 段落 MP3 + 封面）。
     *
     * **不动书架快照**：用户在阅读里还有这本书，下次连接照样该显示；
     * 删的只是「已预制音频」，离线书架的书名/章节来自快照，与之无关。
     *
     * @return false 表示该书有处理中的任务，拒绝删除（运行中的循环会重新落盘）
     */
    suspend fun deleteBookAudio(bookId: String): Boolean {
        if (isLoopRunning() || isBookProcessing(bookId)) {
            LogManager.w(TAG, "拒绝删除：该书任务处理中 $bookId")
            return false
        }
        withContext(Dispatchers.IO) {
            store.deleteBook(bookId)
            store.deleteCover(bookId)
            // 正文缓存联动删除：音频都没了，缓存的正文留着只会污染下次预制
            store.deleteBookContents(bookId)
        }
        lookupIndex.removeBook(bookId)
        invalidateCompleted(bookId)
        // 音频没了，任务里该书的章节状态不能还挂着 COMPLETED——否则页面显示「已完成」，
        // 续跑又不会重做，用户只能手动重选章节。
        if (_task.value?.book?.bookId == bookId) {
            updateTask { t ->
                t.copy(
                    status = PrefetchTaskStatus.PAUSED,
                    chapters = t.chapters.map {
                        it.copy(
                            status = PrefetchChapterStatus.PENDING,
                            completedSegments = 0,
                            totalSegments = 0,
                            error = null,
                        )
                    },
                )
            }
        }
        LogManager.i(TAG, "删除整书音频: $bookId")
        return true
    }

    /**
     * 删除单章预制音频。
     *
     * @return false 表示该书有处理中的任务，拒绝删除（与整书删除同一写竞争保护）
     */
    suspend fun deleteChapterAudio(bookId: String, chapterId: String): Boolean {
        if (isLoopRunning() || isBookProcessing(bookId)) {
            LogManager.w(TAG, "拒绝删除单章：该书任务处理中 $bookId/$chapterId")
            return false
        }
        withContext(Dispatchers.IO) { store.deleteChapter(bookId, chapterId) }
        // 正文缓存联动删除：该章音频已删，缓存正文留着会在下次预制时被误用为断点
        withContext(Dispatchers.IO) { store.deleteContent(bookId, chapterId) }
        lookupIndex.removeChapter(bookId, chapterId)
        invalidateCompleted(bookId)
        // 与整书删除同理：该章音频已删，任务里不能仍标 COMPLETED
        if (_task.value?.book?.bookId == bookId) {
            updateChapterState(chapterId) {
                it.copy(
                    status = PrefetchChapterStatus.PENDING,
                    completedSegments = 0,
                    totalSegments = 0,
                    error = null,
                )
            }
            // COMPLETED 任务删掉一章后要退回 PARTIAL，否则「继续」会被
            // resumeTask 的 COMPLETED 判断拒绝，用户无法补回这一章
            _task.value?.takeIf { it.status == PrefetchTaskStatus.COMPLETED }?.let {
                updateTask { task -> task.copy(status = PrefetchTaskStatus.PARTIAL) }
            }
        }
        LogManager.i(TAG, "删除单章音频: $bookId/$chapterId")
        return true
    }

    /**
     * 清空全部预制音频（含封面缓存）。
     *
     * @return false 表示有处理中的任务，拒绝清空
     */
    suspend fun deleteAllAudio(): Boolean {
        if (isLoopRunning() || _task.value?.status == PrefetchTaskStatus.PROCESSING) {
            LogManager.w(TAG, "拒绝清空：有处理中的任务")
            return false
        }
        withContext(Dispatchers.IO) {
            store.deleteAllAudio()
            store.clearCovers()
            // 正文缓存联动清空：与「清空全部」语义一致，不留任何预制相关数据
            store.clearContents()
            // 离线书架缓存一并清空：用户清了全部数据，离线书架不该再显示任何书
            store.clearCachedBooks()
        }
        lookupIndex.clear()
        _completedCounts.value = emptyMap()
        _localLibrary.value = emptyMap()
        // 音色无关的音频清空后，任务进度回到 0：任务记录保留（按钮文案承诺），
        // 但不能让章节状态停留在 COMPLETED——那会显示「已完成」却没有任何音频。
        updateTask { t ->
            t.copy(
                status = PrefetchTaskStatus.PAUSED,
                chapters = t.chapters.map {
                    it.copy(
                        status = PrefetchChapterStatus.PENDING,
                        completedSegments = 0,
                        totalSegments = 0,
                        error = null,
                    )
                },
            )
        }
        _dataVersion.update { it + 1 }
        LogManager.i(TAG, "清空全部预制音频")
        return true
    }

    /** 预制内容磁盘占用（字节）；walk 全树，IO 线程执行，UI 经 LaunchedEffect 调用 */
    suspend fun diskUsageBytes(): Long = withContext(Dispatchers.IO) { store.diskUsageBytes() }

    /**
     * 预制书所在卷的当前可用空间（字节）；读取失败/无法判定返回 null。
     *
     * 预制前的容量提示会与预计新增大小并列展示，调用方自行决定是否标红，
     * 不得据此阻塞任务（估算本身是近似值，真正写盘仍由 writeBytesChecked 兜底）。
     */
    suspend fun availableStorageBytes(): Long? = withContext(Dispatchers.IO) {
        store.usableSpaceBytes()
    }

    /**
     * 音色被删除后的任务联动：用到该音色的任务立即停下，并留下可读原因。
     *
     * 已生成的音频保留（还能播放），但继续跑只会逐段向 MiMo 请求不存在的音色；
     * 用户重新选音色后「继续」即可从断点续跑。
     */
    suspend fun onVoiceRemoved(voiceId: String) {
        val task = _task.value ?: return
        if (task.voiceId != voiceId) return
        if (task.status == PrefetchTaskStatus.PROCESSING) {
            pauseRequested = true
            activeLoopJob?.cancel()
        }
        val reason = PrefetchText.voiceRemoved(voiceId)
        updateTask {
            it.copy(
                status = PrefetchTaskStatus.PAUSED,
                abortReason = reason,
                abortKind = PrefetchAbortKind.CONFIG,
            )
        }
        LogManager.w(TAG, reason)
    }

    /**
     * 存储占用报告（设置-存储管理用）。
     *
     * [perBook] 的 key = 书籍目录哈希名（`safeDirName(bookUrl)`），值是该书段落音频、
     * 封面与正文缓存的**合计**字节数——封面归到所属书籍，不再单列成一行（数量太少，
     * 单列只会在图表里留一条看不见的细线）。书架快照等零碎文件不计入。
     *
     * [audioBytes]/[coverBytes] 是同一口径下的构成分项（存储页抬头「音频 / 封面 / 正文缓存」
     * 拆分用），三者相加即 [perBook]；分项只对 [perBook] 里存在的书有意义。
     */
    data class StorageReport(
        val perBook: Map<String, Long>,
        /** 每本书的正文缓存字节（含只有正文缓存、没有音频的书） */
        val contentBytes: Map<String, Long> = emptyMap(),
        /** 每本书缓存的正文章数（设置页/存储页展示用） */
        val contentCounts: Map<String, Int> = emptyMap(),
        /** 每本书的段落音频字节（构成拆分用） */
        val audioBytes: Map<String, Long> = emptyMap(),
        /** 每本书的封面字节（构成拆分用） */
        val coverBytes: Map<String, Long> = emptyMap(),
    ) {
        val totalBytes: Long get() = perBook.values.sum()
    }

    /** 汇总存储占用（逐书 walk 在 IO 线程） */
    suspend fun storageReport(): StorageReport = withContext(Dispatchers.IO) {
        val audio = store.bookAudioUsage()
        val covers = store.bookCoverUsage()
        val contents = store.bookContentUsage()
        // 只剩封面、音频已清的书不单列（删音频时封面联动删除，残留属异常且量极小）
        StorageReport(
            perBook = audio.mapValues { (bookId, bytes) ->
                bytes + (covers[bookId] ?: 0L) + (contents[bookId] ?: 0L)
            },
            contentBytes = contents,
            contentCounts = contents.mapValues { (bookId, _) -> store.countContents(bookId) },
            audioBytes = audio,
            coverBytes = covers,
        )
    }

    /**
     * 应用新的「预制正文缓存」章数：立刻把每本书的缓存裁到 [limit] 章（0 = 全清）。
     *
     * 设置页改章数只写 DataStore，若不在改完时裁剪，旧缓存会一直占盘到下一次
     * 朗读命中触发的缓存轮——用户以为「改成 5 章」立刻生效，实际没少。
     */
    suspend fun applyContentLimit(limit: Int) {
        contentCache.applyLimit(limit)
        _dataVersion.update { it + 1 }
    }

    /** 清空全部正文缓存（备份恢复后调用：旧正文可能与新音频/书源不一致） */
    suspend fun clearContentCache() {
        contentCache.clear()
        _dataVersion.update { it + 1 }
    }

    // ---- 生成循环 ----

    /**
     * 生成循环主体（经 [scope.launch] 运行，Job 记录在 [activeLoopJob]）。
     *
     * 被取消（新任务/恢复抢占）时静默退出：不落终态、不写任务文件，
     * 章节与段落状态由磁盘上的 index.json 断点保证。
     */
    private suspend fun launchTaskLoop() {
        try {
            // 新的一轮循环：清掉上一轮的速率样本，避免用旧任务（不同音色/不同段落长度）
            // 的速率去外推本任务的剩余时长
            etaMeter.reset()
            updateTask { it.copy(status = PrefetchTaskStatus.PROCESSING, abortReason = null) }
            val task = _task.value ?: return
            // 恢复的旧任务/备份恢复的任务可能指向已删除的音色：先停在可读原因上，
            // 不要逐章失败到任务结束（用户只会看到一堆「合成失败」）。
            if (!isKnownVoice(task.voiceId)) {
                val reason = PrefetchText.voiceMissing(task.voiceId)
                LogManager.w(TAG, reason)
                updateTask {
                    it.copy(
                        status = PrefetchTaskStatus.PAUSED,
                        abortReason = reason,
                        abortKind = PrefetchAbortKind.CONFIG,
                    )
                }
                return
            }
            // 还没合成任何段落：先用经验速率给个初值，别让界面空着「计算中」
            refreshEta()

            for (chapter in task.chapters) {
                currentCoroutineContext().ensureActive()
                if (pauseRequested) break
                if (chapter.status == PrefetchChapterStatus.COMPLETED) continue
                processChapter(task, chapter)
            }
            finalizeTask()
        } catch (e: kotlinx.coroutines.CancellationException) {
            LogManager.i(TAG, "生成循环被抢占取消")
            throw e
        } catch (e: FatalSynthesisError) {
            // 致命配置错误（Key 缺失/无效）：立即停任务，断点保留。
            // 置 PAUSED 而非 FAILED——配好 Key 后点「继续」即从断点续跑，
            // 用户不需要重新进章节选择页再选一遍书。
            LogManager.w(TAG, "任务中止: ${e.reason}")
            updateTask {
                it.copy(
                    status = PrefetchTaskStatus.PAUSED,
                    abortReason = e.reason,
                    abortKind = PrefetchAbortKind.CONFIG,
                )
            }
        } catch (e: LegadoWebClient.LegadoApiException) {
            // 阅读 Web 服务不可达（未开启/断网/中途掉线）：与致命配置错误同一处理——
            // 停任务、断点保留、原因写到任务条。区别只在原因与出口：这是「连接」问题，
            // 用户要去做的是开启阅读的 Web 服务，UI 给连接指引而不是设置页。
            // 不逐章标 FAILED：那一章连正文都没拿到，判它失败会把「服务没开」
            // 显示成「内容坏了」，修好连接后还得逐个重试。
            // 同步把书架连接状态置 FAILED：任务条说「未连接阅读」时，页头胶囊与书架
            // 不能还挂着「已连接」——同一屏两处说法相反，用户不知道信哪个（真机反馈）。
            LogManager.w(TAG, "任务中断：无法连接阅读 Web 服务, ${e.message}")
            shelfSync.markUnreachable(e.message)
            updateTask {
                it.copy(
                    status = PrefetchTaskStatus.PAUSED,
                    abortReason = PrefetchText.abortOffline,
                    abortKind = PrefetchAbortKind.CONNECTION,
                )
            }
        } catch (e: Throwable) {
            // 兜底：**任何**逃逸异常都必须把任务落成非 PROCESSING。
            // 典型场景是写盘失败（磁盘满 / tasks 目录不可写）让 finalizeTask 的
            // saveTask 抛 IOException：异常穿出协程后 job 直接失败，而 _task 与磁盘上的
            // 任务文件仍是 PROCESSING —— 此时暂停（没有循环再读 pauseRequested）、继续
            // （status==PROCESSING 直接 return）、开始预制（「已有任务进行中」）三个入口
            // 全部失效，界面永远显示「正在合成」，用户只能杀进程等重启自愈。
            val reason = PrefetchText.taskAborted(e.message ?: e.javaClass.simpleName)
            LogManager.e(TAG, reason, e)
            val aborted = _task.value?.copy(
                status = PrefetchTaskStatus.PAUSED,
                abortReason = reason,
                abortKind = PrefetchAbortKind.INTERNAL,
            )
            // 先改内存再尽力落盘：失败的那一步本身可能就是 saveTask
            _task.value = aborted
            runCatching { aborted?.let { store.saveTask(it) } }
        }
    }

    /**
     * 实时优先让位：有实时朗读请求在处理时挂起等待（可被取消/暂停打断）。
     *
     * **只在进入/退出等待时各记一条**，不在轮询里逐次记：这里是 500ms 一次的循环，
     * 朗读整章期间会挂几十秒到几分钟，逐次记一条 D 会把日志页刷成同一句话
     * （真机实测就是这类日志最淹没有效信息）。时长写在退出那条里，信息不丢。
     */
    private suspend fun yieldToRealtime() {
        if (!realtimeDemand.active || pauseRequested) return
        val startAt = System.currentTimeMillis()
        LogManager.i(TAG, "检测到实时朗读，预制让位等待")
        while (realtimeDemand.active && !pauseRequested) {
            delay(YIELD_POLL_MS)
        }
        val seconds = (System.currentTimeMillis() - startAt) / 1000.0
        LogManager.i(
            TAG,
            if (pauseRequested) "预制让位结束（已请求暂停），共等待 ${"%.1f".format(seconds)} 秒"
            else "实时朗读结束，恢复预制，让位 ${"%.1f".format(seconds)} 秒"
        )
    }

    /**
     * 章节正文取数：直接走阅读 Web 服务（章节处理的主路径，web 优先保证正文最新）。
     *
     * 曾把全书正文缓存到 texts/ 供离线预制，已移除；现在由「预制正文缓存」
     * 在播放命中后**有界地**缓存预制进度之后的章节（见 [maybePrefetchContent]），
     * 阅读Web服务连不上时章节处理回退它（见 [processChapter]），离线也能预制。
     */
    private suspend fun readChapterContent(bookUrl: String, chapterIndex: Int): String =
        legadoClient.getBookContent(bookUrl, chapterIndex)

    /** 预制单个章节：取正文（或复用断点索引）→ 逐段合成 → 渐进落盘 */
    private suspend fun processChapter(task: PrefetchTask, state: PrefetchChapterState) {
        updateChapterState(state.chapterId) { it.copy(status = PrefetchChapterStatus.PROCESSING, error = null) }
        LogManager.i(TAG, "开始章节: ${state.chapterTitle}")

        try {
            // 先复用已提交断点（同音色，或不同音色但未选重做），其次复用匹配音色的暂存断点。
            // 换音色重做时先保留旧音频，在暂存区生成成功后再提交，暂停或失败不会先删旧音频。
            val resume = selectChapterResume(task.book.bookId, state.chapterId, task.voiceId, task.regenerateAll)
            val isRedo = resume.isRedo
            val index: PrefetchChapterIndex = resume.index ?: run {
                if (isRedo) {
                    LogManager.i(
                        TAG,
                        "按选择重新预制章节: ${state.chapterTitle} (${resume.existing!!.voiceId} → ${task.voiceId})，旧音色先保留、新音色合成成功后再替换",
                    )
                }
                // 阅读Web服务优先：阅读侧正文可能已变化（换源/重新搜索缓存），缓存的正文
                // 可能过期，在线时永远用最新正文；只有连不上（未开启/断网/响应异常）才回退
                // 本地正文缓存（播放时「预制正文缓存」提前缓存过的含标题全文）——离线也能预制
                val fullText = try {
                    PrefetchTextProcessor.contentWithTitle(
                        state.chapterTitle,
                        readChapterContent(task.book.bookUrl, state.chapterIndex),
                    )
                } catch (e: LegadoWebClient.LegadoApiException) {
                    // 连不上时回退正文缓存；缓存也没有就回退 pending 保留断点并上抛，让
                    // 生成循环把任务停成 PAUSED + 原因，而不是一路跑完所有章节、每章刷一条
                    // 失败日志（换音色重做时旧音色音频还在，未命中由它兜底）。
                    // 日志只在外层 catch 记一次：这里再记就是同一条失败打两遍（真机日志见过）
                    readCachedContent(task.book.bookId, state.chapterId) ?: run {
                        updateChapterState(state.chapterId) {
                            it.copy(status = PrefetchChapterStatus.PENDING, completedSegments = 0, error = null)
                        }
                        throw e
                    }
                }
                val segments = PrefetchTextProcessor.splitTextByNewline(fullText)
                if (segments.isEmpty()) throw LegadoWebClient.LegadoApiException(PrefetchText.chapterEmptySegments)
                val now = Instant.now().toString()
                val built = PrefetchChapterIndex(
                    bookId = task.book.bookId,
                    bookName = task.book.bookName,
                    chapterId = state.chapterId,
                    chapterTitle = state.chapterTitle,
                    voiceId = task.voiceId,
                    // 段落一律原速落盘（speed=10 走编码快路径）；播放时按请求语速本地变速
                    speed = 10,
                    chapterIndex = state.chapterIndex,
                    content = fullText,
                    segments = segments.mapIndexed { i, text ->
                        PrefetchSegment(PrefetchTextProcessor.segmentId(i), text, null, 0, null, null)
                    },
                    metadata = PrefetchIndexMetadata(segments.size, 0, now, now, PrefetchIndexStatus.PROCESSING.name),
                )
                // 换音色重做写暂存区（已提交的旧音色索引/音频不动）；首做/补做写已提交索引
                if (isRedo) store.writeStagingIndex(built) else store.writeIndex(built)
                built
            }

            // 断点续传：只重跑「无音频 / 空文件 / 有错误 / 盘上文件与索引对不上」的段。
            // 最后一条不能省：索引里的 fileSize 只是「当时写成功了多少字节」的记录，
            // 文件本身可能已经不在盘上（用户清存储、手工删、系统清理）。只信索引就会
            // 把读不出字节的段落当成已完成，该段当场哑掉且永远不会被重做。
            // 换音色重做的段落音频在暂存区，盘上清单也要查暂存区（首做/补做查已提交音频目录）
            val onDisk = if (isRedo) {
                store.stagingAudioFilesWithSize(task.book.bookId, state.chapterId)
            } else {
                store.audioFilesWithSize(task.book.bookId, state.chapterId)
            }
            val pending = index.segments.filter { seg ->
                val name = seg.audioFile
                seg.error != null || name.isNullOrBlank() || seg.fileSize <= 0 || onDisk[name] != seg.fileSize
            }
            var working = index
            // 首轮跑全部待补段；之后每轮只补「上一轮仍然失败」的段（最多补 MAX_SEGMENT_RETRY_ROUNDS 轮）。
            // 没有这一轮补跑，首轮失败的段就只剩一条 error 留在索引里、生成循环直接去做下一章，
            // 用户看到的就是「第一章 101/108 没做完，第二章已经开始做了」。
            // 本次进章实际合成的累计耗时（含补跑轮；续跑章节只算本次新做的段）：
            // 「章节完成」日志据此给出本章实测速率，与 PrefetchEta 的任务级估算互为对照
            var chapterChars = 0L
            var chapterSynthMs = 0L
            var chapterEncodeWriteMs = 0L
            var queue: List<PrefetchSegment> = pending
            var round = 0
            while (true) {
                val failedThisRound = mutableListOf<PrefetchSegment>()
                for (segment in queue) {
                    currentCoroutineContext().ensureActive()
                    // 实时优先让位：等实时朗读请求结束再合成下一段
                    yieldToRealtime()
                    if (pauseRequested) {
                        // 章节回退 pending，已落盘段落自然成为断点；
                        // 补跑中的「N 段失败…」提示一并清掉，别让过期文案挂在暂停态上
                        val snapshot = working
                        updateChapterState(state.chapterId) {
                            it.copy(
                                status = PrefetchChapterStatus.PENDING,
                                completedSegments = countSynthesized(snapshot),
                                totalSegments = snapshot.segments.size,
                                error = null,
                            )
                        }
                        return
                    }
                    // 本段可能被实时朗读请求从 300ms 防抖窗口里挤掉（DebounceDropException）：
                    // 那不是失败——MiMo 那边一次请求都没发出去——等实时请求跑完重试本段即可。
                    // 上限只为防死循环：真的被连续挤掉多次，记失败让用户「续跑」，不要静默空转。
                    var drops = 0
                    var ok = false
                    var retryable = true
                    while (!ok) {
                        currentCoroutineContext().ensureActive()
                        try {
                            // 批量合成标记（BatchSynthesisMode）：让本次请求跳过 300ms 防抖。
                            // 防抖治的是「阅读器翻页/改语速连发同一段」，预制是自己一段一段排着发的，
                            // 相邻段根本不是同一段，不该互相顶掉；而每段白等 300ms，一章几十段就是
                            // 白等十几秒。串行锁照旧（防 429 的根本）。
                            val startedAt = System.currentTimeMillis()
                            val wav = withContext(BatchSynthesisMode()) {
                                when (
                                    val outcome = paragraphSynthesizer.synthesize(
                                        text = segment.text,
                                        voice = task.voiceId,
                                        cfg = configSnapshot(),
                                        // 任务创建时固化的风格：暂停后改风格不影响续跑
                                        styleSnapshotOverride = task.styleSnapshot,
                                        styleControlOverride = task.styleControlEnabled,
                                    )
                                ) {
                                    is ParagraphSynthesizer.Outcome.Rejected ->
                                        throw IllegalStateException(PrefetchText.synthesizeRejected(outcome.reason))
                                    is ParagraphSynthesizer.Outcome.Wav -> outcome.wav
                                }
                            }
                            val synthMs = System.currentTimeMillis() - startedAt
                            // 采样本机「秒/字」速率：剩余时长预估的唯一数据来源（不含编码/落盘，
                            // 那些是毫秒级，混进来反而把速率稀释得不准）
                            etaMeter.record(segment.text.length, synthMs)
                            // 原速编码（speed=10 走快路径，跳过 Sonic）
                            val encodeStart = System.currentTimeMillis()
                            val mp3 = audioPipeline.process(wavBytes = wav, speed = 10)
                                ?: error(PrefetchText.mp3EncodeFailed)
                            // 换音色重做写进暂存区（旧音色音频不动）；首做/补做直接写已提交目录
                            val size = if (isRedo) {
                                store.writeStagingSegmentAudio(task.book.bookId, state.chapterId, segment.segmentId, mp3)
                            } else {
                                store.writeSegmentAudio(task.book.bookId, state.chapterId, segment.segmentId, mp3)
                            }
                            val encodeWriteMs = System.currentTimeMillis() - encodeStart
                            working = updateSegment(working, segment.segmentId) {
                                // 逐段记下音色：换音色后续跑时，本章会同时出现新旧两种嗓音
                                it.copy(
                                    audioFile = PrefetchStore.segmentAudioPath(segment.segmentId),
                                    fileSize = size,
                                    generatedAt = Instant.now().toString(),
                                    error = null,
                                    voiceId = task.voiceId,
                                )
                            }
                            ok = true
                            chapterChars += segment.text.length
                            chapterSynthMs += synthMs
                            chapterEncodeWriteMs += encodeWriteMs
                            // 每段一条耗时基线（用户反馈「预制很慢」的排查数据）：段落墙钟
                            // ≈ MiMo 请求耗时 + 串行锁排队。请求耗时另有「请求完成」日志
                            //（含「秒/秒」，实测正常 0.23–0.32，见 docs/agent/mimo-api.md）；
                            // 两条对差值，差得大说明时间花在排队（多为实时朗读占用通道）。
                            // 内容不在这里重复展示：本段的内容预览只出现在上面那条请求画像里。
                            LogManager.d(
                                TAG,
                                "段落耗时: ${segment.segmentId}(${index.segments.indexOf(segment) + 1}/${index.segments.size}) " +
                                    "${segment.text.length}字, 合成${synthMs}ms(${"%.2f".format(synthMs / 1000.0 / segment.text.length)}秒/字), " +
                                    "编码落盘${encodeWriteMs}ms",
                            )
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: DebounceDropException) {
                            drops++
                            if (drops > MAX_DEBOUNCE_DROPS) {
                                LogManager.w(TAG, "段落连续 $drops 次被实时请求挤掉，记为失败: ${segment.segmentId}")
                                working = updateSegment(working, segment.segmentId) {
                                    it.copy(
                                        audioFile = null,
                                        fileSize = 0,
                                        generatedAt = null,
                                        error = PrefetchText.segmentSkippedRealtime,
                                    )
                                }
                                break
                            }
                            LogManager.i(TAG, "段落让位实时朗读后重试: ${segment.segmentId}")
                            yieldToRealtime()
                        } catch (e: SynthesisException.ContentRejected) {
                            // 服务端内容安全硬拒：同一段重试多少次都会再被判，不进补跑轮。
                            // 错误原文就是给用户看的「为什么会这样」（任务条副行会引用它）。
                            LogManager.w(TAG, "段落被内容审核拒绝，不补跑: ${segment.segmentId}")
                            working = updateSegment(working, segment.segmentId) {
                                it.copy(
                                    audioFile = null,
                                    fileSize = 0,
                                    generatedAt = null,
                                    error = e.message ?: PrefetchText.contentRejected,
                                )
                            }
                            retryable = false
                            break
                        } catch (e: PrefetchStore.InsufficientStorageException) {
                            // 磁盘满：后面的段、后面的章只会一模一样地失败，还会白白再拉一遍正文。
                            // 直接上抛，让生成循环把任务停成 PAUSED 并显示中文原因（不再空转几百章）。
                            throw e
                        } catch (e: Exception) {
                            // 致命配置错误（Key 缺失/无效）：不再逐段空转，立即上抛停任务
                            fatalReason(e)?.let { throw FatalSynthesisError(it) }
                            LogManager.w(TAG, "段落合成失败: ${segment.segmentId}, ${e.message}")
                            working = updateSegment(working, segment.segmentId) {
                                it.copy(audioFile = null, fileSize = 0, generatedAt = null, error = e.message ?: PrefetchText.synthesizeFailed)
                            }
                            break
                        }
                    }
                    if (!ok && retryable) failedThisRound += segment
                    val snapshot = working
                    if (isRedo) {
                        // 换音色重做：进度写进暂存区；旧音色的查表条目保持不变（旧音频全程可播），
                        // 整章成功收尾时才换成新音色，避免把查表指向尚未提交的暂存音频。
                        store.writeStagingIndex(working)
                    } else {
                        store.writeIndex(working)
                        // 段级索引刷新：未完成章节的已合成段落也立即可查（否则要等整章完成或进程重启）
                        rebuildChapterLookupEntry(working)
                    }
                    updateChapterState(state.chapterId) {
                        it.copy(completedSegments = countSynthesized(snapshot), totalSegments = snapshot.segments.size)
                    }
                    refreshEta()
                }

                round++
                // 首轮的失败段再补跑：瞬时失败（超时/服务端偶发/被挤掉）下一轮常就好了，
                // 补完仍失败的才留底为 PARTIAL，交给「继续」时的断点续跑。
                if (failedThisRound.isEmpty() || round > MAX_SEGMENT_RETRY_ROUNDS) break
                LogManager.i(TAG, "本章还有 ${failedThisRound.size} 段失败，补跑第 $round 轮: ${state.chapterTitle}")
                // 段级反馈：补跑期间任务条副行显示「正在补跑 · 章节 · N 段失败…」，
                // 让用户看得见这章为什么停着不动。章末成功时会一并清掉。
                updateChapterState(state.chapterId) {
                    it.copy(error = PrefetchText.segmentRetryNote(failedThisRound.size, round, MAX_SEGMENT_RETRY_ROUNDS))
                }
                delay(segmentRetryDelayBaseMs shl (round - 1))
                queue = failedThisRound
            }

            val finalIndex = working
            val completed = countSynthesized(finalIndex)
            // 章节级失败反馈：未完成时把「几段失败、为什么」写进章节状态，任务条
            // （PARTIAL/FAILED 副行）据此告诉用户原因——只留一个 101/108 的数字，
            // 用户永远不知道这章为什么没做完。原因取第一条段级错误原文（如内容审核拒绝）。
            val failedSegments = finalIndex.segments.filter { it.error != null }
            val chapterError = if (completed == finalIndex.segments.size || failedSegments.isEmpty()) {
                null
            } else {
                PrefetchText.chapterFailedNote(failedSegments.size, failedSegments.first().error.orEmpty())
            }
            val chapterStatus = when {
                completed == finalIndex.segments.size -> {
                    val committed = finalIndex.copy(
                        metadata = finalIndex.metadata.copy(
                            completedSegments = completed,
                            updatedAt = Instant.now().toString(),
                            status = PrefetchIndexStatus.COMPLETED.name,
                        )
                    )
                    if (isRedo) {
                        // 换音色重做整章成功：提交暂存区的新音频与索引，再把查表条目换成新音色
                        store.commitStagedChapter(task.book.bookId, state.chapterId, committed)
                        rebuildChapterLookupEntry(committed)
                    } else {
                        store.writeIndex(committed)
                    }
                    PrefetchChapterStatus.COMPLETED
                }
                completed > 0 -> PrefetchChapterStatus.PARTIAL
                else -> PrefetchChapterStatus.FAILED
            }
            updateChapterState(state.chapterId) {
                it.copy(
                    status = chapterStatus,
                    completedSegments = completed,
                    totalSegments = finalIndex.segments.size,
                    error = chapterError,
                )
            }
            if (chapterStatus == PrefetchChapterStatus.COMPLETED) {
                // 正文缓存联动清理：该章已完成，index.content 就是全文，缓存正文留着
                // 只会在 trimContents 时被当「最旧」淘汰，删掉把窗口让给前沿之后的章
                withContext(Dispatchers.IO) { store.deleteContent(task.book.bookId, state.chapterId) }
                invalidateCompleted(task.book.bookId)
            }
            val chapterTiming = if (chapterChars > 0) {
                ", 本次合成${chapterChars}字${"%.1f".format(chapterSynthMs / 1000.0)}秒" +
                    "(${"%.2f".format(chapterSynthMs / 1000.0 / chapterChars)}秒/字), 编码落盘合计${"%.1f".format(chapterEncodeWriteMs / 1000.0)}秒"
            } else {
                ""
            }
            LogManager.i(TAG, "章节完成: ${state.chapterTitle}, status=$chapterStatus, $completed/${finalIndex.segments.size}$chapterTiming")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: LegadoWebClient.LegadoApiException) {
            // 阅读 Web 服务不可达（未开启/断网/中途掉线）：本章没拿到正文，不是它的错。
            // 回退 pending 保留断点，重新上抛让生成循环把任务停成 PAUSED + 原因，
            // 而不是一路跑完所有章节、每章刷一条失败。
            LogManager.w(TAG, "章节取正文失败: ${state.chapterTitle}, ${e.message}")
            updateChapterState(state.chapterId) {
                it.copy(status = PrefetchChapterStatus.PENDING, completedSegments = 0, error = null)
            }
            throw e
        } catch (e: FatalSynthesisError) {
            // 致命错误：章节回退 pending（断点自然保留，不写 FAILED——它不是合成失败），
            // 上抛让生成循环停任务
            LogManager.w(TAG, "章节中止: ${state.chapterTitle}, ${e.reason}")
            updateChapterState(state.chapterId) {
                it.copy(status = PrefetchChapterStatus.PENDING, error = null)
            }
            throw e
        } catch (e: PrefetchStore.InsufficientStorageException) {
            // 空间不足：不按「章节失败」吞掉（那会一路跑完几百章、每章都白拉一遍正文），
            // 也不留 PROCESSING——回退 PENDING 保留断点后上抛，让生成循环把任务停成
            // PAUSED 并显示中文原因，用户清完空间点「继续」即可接着跑
            LogManager.w(TAG, "章节中止（存储空间不足）: ${state.chapterTitle}, ${e.message}")
            updateChapterStateBestEffort(state.chapterId) {
                it.copy(status = PrefetchChapterStatus.PENDING, error = null)
            }
            throw e
        } catch (e: Exception) {
            LogManager.w(TAG, "章节失败: ${state.chapterTitle}, ${e.message}")
            updateChapterState(state.chapterId) {
                it.copy(status = PrefetchChapterStatus.FAILED, error = e.message ?: PrefetchText.chapterFailed)
            }
        }
    }

    /** 收尾：按章节推进结果收敛任务状态 */
    private suspend fun finalizeTask() {
        updateTask { task ->
            val states = task.chapters
            val status = when {
                states.isNotEmpty() && states.all { it.status == PrefetchChapterStatus.COMPLETED } ->
                    PrefetchTaskStatus.COMPLETED
                pauseRequested -> PrefetchTaskStatus.PAUSED
                states.none { it.status == PrefetchChapterStatus.PENDING || it.status == PrefetchChapterStatus.PROCESSING } ->
                    if (states.any { it.status == PrefetchChapterStatus.COMPLETED || it.status == PrefetchChapterStatus.PARTIAL }) {
                        PrefetchTaskStatus.PARTIAL
                    } else {
                        PrefetchTaskStatus.FAILED
                    }
                else -> PrefetchTaskStatus.PAUSED
            }
            task.copy(status = status)
        }
        pauseRequested = false
        // 任务收尾后不再对外报「还剩多久」（进度通知/任务条此时该显示结果而不是倒计时）
        _etaMillis.value = null
        etaMeter.reset()
    }

    /**
     * 刷新剩余时长预估。
     *
     * 速率用本机实测样本（[etaMeter]）；还没样本时 [PrefetchEta.remainingMillis] 内部
     * 退回经验值，因此这里不需要额外分支。任务不在 PROCESSING 时清空（不对外报倒计时）。
     */
    private fun refreshEta() {
        val task = _task.value
        _etaMillis.value = if (task == null || task.status != PrefetchTaskStatus.PROCESSING) {
            null
        } else {
            PrefetchEta.remainingMillis(task, etaMeter.secondsPerChar() ?: PrefetchEta.DEFAULT_SECONDS_PER_CHAR)
        }
    }

    private suspend fun updateTask(transform: (PrefetchTask) -> PrefetchTask) {
        val updated = transform(_task.value ?: return)
        store.saveTask(updated)
        _task.value = updated
    }

    private suspend fun updateChapterState(chapterId: String, transform: (PrefetchChapterState) -> PrefetchChapterState) {
        updateTask { t ->
            t.copy(chapters = t.chapters.map { if (it.chapterId == chapterId) transform(it) else it })
        }
    }

    /**
     * 先改内存再尽力落盘的章节状态更新。
     *
     * 只在「因为存储空间不足而中止」的分支用：那时 [PrefetchStore.saveTask] 必然同样
     * 抛 InsufficientStorageException，若照 [updateChapterState] 的先落盘后改内存，
     * 章节会永远停在 PROCESSING——任务条显示已暂停，章节却像还在跑。
     */
    private suspend fun updateChapterStateBestEffort(
        chapterId: String,
        transform: (PrefetchChapterState) -> PrefetchChapterState,
    ) {
        val current = _task.value ?: return
        val updated = current.copy(
            chapters = current.chapters.map { if (it.chapterId == chapterId) transform(it) else it },
        )
        _task.value = updated
        runCatching { store.saveTask(updated) }
            .onFailure { LogManager.w(TAG, "章节状态落盘失败（存储空间不足）: $chapterId, ${it.message}") }
    }

    /**
     * 已合成的段数：索引里 audioFile 非空且没有 error。
     *
     * 进度一律按索引现场数，不再用循环里的累加变量——首轮失败、补跑成功的段
     * 也必须计入（累加变量在补跑轮里会漏记：同一段会被数两次意图、一次成功）。
     */
    private fun countSynthesized(index: PrefetchChapterIndex): Int =
        index.segments.count { !it.audioFile.isNullOrBlank() && it.error == null }

    /** 不可变索引的单段更新（保持段落顺序） */
    private fun updateSegment(index: PrefetchChapterIndex, segmentId: String, transform: (PrefetchSegment) -> PrefetchSegment): PrefetchChapterIndex =
        index.copy(segments = index.segments.map { if (it.segmentId == segmentId) transform(it) else it })

    // ---- 查表 ----

    /** 启动或恢复时全量重建查表索引；本地库由调用方在重建完成后统一发布。 */
    private suspend fun rebuildLookupIndex() = withContext(Dispatchers.IO) {
        lookupIndex.replaceAll(store::listAllIndexes) { index ->
            store.audioFilesWithSize(index.bookId, index.chapterId)
        }
    }

    /**
     * 章节（重新）完成时增量更新内存索引（只收盘上确有音频的段）。
     *
     * 收录判据以**磁盘实际文件**为准，而不是只看索引里的 fileSize：被删掉的 mp3 若仍被收录，
     * 查表会命中一个读不出字节的段落 → 播放当场哑掉（且不会回退实时合成）。
     */
    private fun rebuildChapterLookupEntry(index: PrefetchChapterIndex) {
        val onDisk = store.audioFilesWithSize(index.bookId, index.chapterId)
        if (lookupIndex.upsertChapter(index, onDisk)) {
            rebuildLocalLibrary()
        }
    }

    /**
     * 文本 → 已预制音频查表。
     *
     * 匹配算法在 [PrefetchLookupIndex] 内（精确等值 / LCS 相似度 / 变体匹配 / 预算剪枝）；
     * 本方法只负责切线程与暴露入口。
     *
     * [voice] 非空时只匹配该音色的章节（严格过滤，供显式指定音色的调用方与测试使用）；
     * 播放侧的「旧音色回退」由 [lookupSegment] 用两次调用实现，不在此处放宽。
     */
    suspend fun findAudioByText(text: String, voice: String? = null): PrefetchLookupResult? =
        withContext(Dispatchers.Default) { lookupIndex.find(text, voice) }

    /**
     * 查表并解析段落音频文件（原速 MP3；文件缺失视为未命中）。
     *
     * **两段式**：先用当前生效音色严格匹配（音色一致优先，避免旧章抢走新音色章节）；
     * 未命中再放开音色限制回退匹配——换音色后保留在盘上的旧音色章节仍然出声，
     * 既不闷掉，也不白白重新合成一遍（这是用户选定的「保留旧音频并计入进度」语义）。
     * 回退命中时该章音色与当前不同，日志里明确写出，便于排查「听着还是旧声音」。
     *
     * 命中且音频可读时顺带触发「预制正文缓存」（[maybePrefetchContent]）：
     * 命中即证明用户正在读这本书的这一章，把之后的章节正文提前缓存下来，
     * 下次预制就不用守着阅读 Web 服务。
     */
    override suspend fun lookupSegment(text: String): File? {
        // 等启动索引重建完成：进程刚启动的窗口期直接放行会全部未命中、白白回退实时合成
        awaitReady()
        val voice = effectiveVoice()
        val strict = findAudioByText(text, voice)
        val fallback = strict == null
        val result = strict ?: findAudioByText(text) ?: run {
            LogManager.d(TAG, "未命中预制音频: voice=$voice, ${text.take(30)}")
            return null
        }
        val file = withContext(Dispatchers.IO) {
            store.resolveSegmentFile(result.bookId, result.chapterId, result.audioFile)
        }
        when {
            file == null ->
                LogManager.w(TAG, "命中但音频缺失: ${result.bookName}/${result.chapterTitle}/${result.segmentId}")
            // 旧音色回退播放：该段音频固化的音色与当前生效音色不同（换音色后保留的旧章）
            fallback ->
                LogManager.i(
                    TAG,
                    "命中预制音频(旧音色 ${result.voiceId} / 当前 $voice): " +
                        "${result.bookName}/${result.chapterTitle}/${result.segmentId}, score=${result.score}"
                )
            else ->
                LogManager.i(TAG, "命中预制音频: ${result.bookName}/${result.chapterTitle}/${result.segmentId}, score=${result.score}")
        }
        if (file != null) maybePrefetchContent(result.bookId)
        return file
    }

    // ---- 预制正文缓存 ----

    /**
     * 播放命中后的正文预缓存触发：串行闸门、冷却、前沿计算全在 [PrefetchContentCache] 内部，
     * 本类只把「命中」这一件事告诉它（它自己是吞错不抛的）。
     */
    private suspend fun maybePrefetchContent(bookId: String) = contentCache.onPlaybackHit(bookId)

    /** 正文缓存读取（web 取正文失败时的回退；离线预检也用它判缓存命中） */
    private fun readCachedContent(bookId: String, chapterId: String): String? =
        contentCache.read(bookId, chapterId)

}