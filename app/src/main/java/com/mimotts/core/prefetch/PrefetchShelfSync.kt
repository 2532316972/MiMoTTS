package com.mimotts.core.prefetch

import com.mimotts.core.LogManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * 书架连接状态。
 *
 * **不能**用「有没有错误」来推断连没连上：进程刚起时还没试过连接，错误态是空的，
 * 而书架快照可能已经从磁盘恢复了几十本书——用 `bookshelfError == null` 当「已连接」，
 * 那一瞬就会把**整本书架（含没预制过的）**当成在线书架渲染出来，等真实连接结果到达后
 * 又收缩成「只有盘上真有预制音频的书」，用户看到的就是「未预制的书封面一闪而过」
 * （真机实测踩过）。「还没试过」必须与「试过且成功」分开。
 */
enum class ShelfState {
    /** 还没试过连接（进程刚起、或正在首次拉取）——不能当作已连接 */
    UNKNOWN,

    /** 至少成功拉取过一次书架 */
    CONNECTED,

    /** 试过且失败（阅读 Web 服务没开等） */
    FAILED,
}

/**
 * 阅读书架同步（深模块）：书架拉取 + 连接状态 + 失败日志口径 + 书架快照落盘 +
 * 章节列表拉取与并入快照 + 封面缓存。
 *
 * 调用方（[PrefetchBookManager] 与 UI）只需要四个状态流与几个动作，
 * 不必知道：快照什么时候写、章节列表为什么要就地并入快照、封面怎么去重与淘汰、
 * 「阅读 Web 服务没开」为什么只记一条日志。这些策略全在本类内部。
 */
class PrefetchShelfSync(
    private val store: PrefetchStore,
    private val legadoClient: LegadoWebClient,
    private val scope: CoroutineScope,
    /** 书架拉取成功后回调（连接已恢复）：从清任务上过期的连接中止原因等，由宿主决定做什么 */
    private val onConnected: () -> Unit = {},
) {

    companion object {
        /** 与 [PrefetchBookManager] 同一日志标签：日志页按「PrefetchBook」筛仍能看到全部预制书动作 */
        private const val TAG = "PrefetchBook"

        /**
         * 封面内存缓存上限（本数）。一本书一张封面，几十本就能铺满一屏；
         * 阅读书架动辄上百本，无上限地留着字节只会白占内存（每张几十~几百 KB）。
         */
        internal const val MAX_CACHED_COVERS = 64

        /**
         * 把封面缓存裁到 [MAX_CACHED_COVERS] 以内：按插入顺序淘汰最旧的。
         *
         * 返回「裁剪后的缓存」与「被淘汰的 bookId」——调用方必须把被淘汰的书
         * 从去重集合里移除，否则它永远进不了 `covers`（[requestCover] 见该书已
         * 请求过就直接 return），封面会变成永久缺失。淘汰只是内存层面的：磁盘
         * 缓存（covers/）还在，下次请求会命中磁盘、无需回源。
         */
        internal fun capCovers(
            current: Map<String, ByteArray>,
            max: Int = MAX_CACHED_COVERS,
        ): Pair<Map<String, ByteArray>, List<String>> {
            if (current.size <= max) return current to emptyList()
            val evicted = current.keys.take(current.size - max)
            val evictedSet = evicted.toSet()
            return current.filterKeys { it !in evictedSet } to evicted
        }
    }

    private val _bookshelf = MutableStateFlow<List<LegadoWebClient.LegadoBook>>(emptyList())
    val bookshelf: StateFlow<List<LegadoWebClient.LegadoBook>> = _bookshelf.asStateFlow()

    private val _state = MutableStateFlow(ShelfState.UNKNOWN)
    val state: StateFlow<ShelfState> = _state.asStateFlow()

    /** 最近一次书架拉取失败原因（null = 无错误），供 UI 展示 */
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    /**
     * 封面缓存：**bookId（= 书哈希）→ 图片字节**。
     *
     * 键必须是 bookId 而不是 coverUrl：离线派生书的 `coverUrl` 恒为空
     * （见 [com.mimotts.ui.book.resolveDisplayBooks]），按 URL 作键时它们永远取不到封面，
     * 连盘上已有的 `covers/<hash>.img` 都读不出来（2026-11 报障）。
     * 磁盘缓存本来就是按 bookId 存的（[PrefetchStore.saveCover]），内存键与之对齐。
     */
    private val _covers = MutableStateFlow<Map<String, ByteArray>>(emptyMap())
    val covers: StateFlow<Map<String, ByteArray>> = _covers.asStateFlow()

    /**
     * 上一次已记过日志的「阅读 Web 服务」失败签名（null = 上次成功或从未失败）。
     * 见 [logServiceFailure]：同一原因连续失败只在首次记一条，成功一次后重新计数。
     */
    @Volatile
    private var loggedFailure: String? = null

    private val requestedCovers: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** 启动恢复：把上次落盘的书架快照装进内存（离线时书架网格显示上次拉到的书） */
    suspend fun restoreSnapshot() = withContext(Dispatchers.IO) {
        val cached = store.readCachedBooks()
        if (cached.isNotEmpty()) {
            _bookshelf.value = cached
            LogManager.i(TAG, "书架快照恢复: ${cached.size} 本")
        }
    }

    /**
     * 拉取阅读书架（兼连接测试）；失败返回原样异常。
     *
     * 成功后顺手做三件本地事，让「未连接时也能看已预制内容」成立：
     * 1. **全量覆盖写书架快照**（元数据 + 已在本地缓存过的各书章节列表）——
     *    离线书架的数据源。章节列表**不在此处批量拉取**：书架可能有几十上百本，
     *    逐本拉一次章节列表会把刷新拖成 N 次网络请求；章节等用户打开某本书时
     *    由 [chapters] 顺手落盘，离线浏览照样成立；
     * 2. 通知宿主「连接已恢复」（[onConnected]）；
     * 3. 为书架上有预制内容的书补拉封面（store 磁盘缓存优先）。
     *
     * 失败时**不清空**现有书架（它可能来自上次的快照或本地预制内容）——
     * 这是离线浏览的根基。
     */
    suspend fun refresh(): Result<List<LegadoWebClient.LegadoBook>> = withContext(Dispatchers.IO) {
        // 取消（页面销毁 / 切 tab）不是「拉取失败」：runCatching 会把 CancellationException
        // 一并吞进 onFailure，于是离开页面被记成一次连接失败、还把错误态写进 UI——
        // 真机日志里出现过 `书架拉取失败: The coroutine scope left the composition`。
        // 取消必须原样上抛，让结构化并发正常收尾。
        val books = try {
            legadoClient.getBookshelf()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            _error.value = e.message ?: "连接失败"
            _state.value = ShelfState.FAILED
            logServiceFailure("书架拉取失败", e)
            return@withContext Result.failure(e)
        }
        _bookshelf.value = books
        _error.value = null
        _state.value = ShelfState.CONNECTED
        loggedFailure = null
        LogManager.i(TAG, "书架拉取成功: ${books.size} 本")
        // 快照：书目全量覆盖，章节列表由 store 就地继承（不额外发请求，也不会被并发抹掉）
        runCatching { store.saveBookshelf(books, emptyMap()) }
            .onFailure { LogManager.w(TAG, "书架快照落盘失败: ${it.message}") }
        onConnected()
        Result.success(books)
    }

    /**
     * 拉取某书的章节列表（章节选择页用）。
     *
     * 拉取成功即**顺手并入书架快照**：下次失联时这本书的章节仍可浏览，
     * 不必用户额外做什么。失败回退快照里的列表——离线也能浏览/规划章节
     * （正文拉取失败的章节按既有失败语义落 FAILED，恢复后断点续传）。
     */
    suspend fun chapters(book: LegadoWebClient.LegadoBook): Result<List<LegadoWebClient.LegadoChapter>> =
        withContext(Dispatchers.IO) {
            // 与 refresh 同一口径：取消原样上抛（页面销毁不是失败），
            // 真失败才回退快照里的章节列表，无缓存才算失败并记日志。
            try {
                // 目录去重：阅读侧书源损坏时可能返回重复章节 url，章节页 LazyColumn
                // 以 url 为 key，重复即「key was already used」崩溃（这本书再也点不开）。
                val chapters = legadoClient.getChapterList(book.bookUrl)
                    .let { com.mimotts.ui.book.dedupeChaptersByUrl(it) }
                loggedFailure = null
                mergeIntoSnapshot(book, chapters)
                Result.success(chapters)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val cached = runCatching { store.readChapters(book.bookUrl) }.getOrNull()
                if (cached != null) {
                    Result.success(cached)
                } else {
                    logServiceFailure("章节列表拉取失败", e, book.name)
                    Result.failure(e)
                }
            }
        }

    /**
     * 书架快照里缓存的章节列表（离线章节页的目录来源）。
     *
     * 离线时章节页要展示**整本书的目录**，而不是只有盘上那几章：用户需要看到「还有哪些章没预制」，
     * 否则一屏只剩两三行、连书的规模都感受不到。目录与书架快照同源（`cache/shelf.json`），
     * 从没在线拉过这本书时返回 null，由 UI 退回本地预制索引里那几章。
     */
    suspend fun cachedChapters(bookId: String): List<LegadoWebClient.LegadoChapter>? =
        withContext(Dispatchers.IO) { runCatching { store.readChapters(bookId) }.getOrNull() }

    /**
     * 请求封面：**store 磁盘缓存优先**，未命中且 [coverUrl] 非空时走网络下载后落盘。
     *
     * [coverUrl] 允许为空——离线派生书（[com.mimotts.ui.book.resolveDisplayBooks] 造的
     * 占位元数据）只有 bookId、没有 URL，此时**只读磁盘缓存、不回源**。
     * 早期实现首行 `coverUrl.isBlank() -> return`，把这些书的封面永久遮住了：
     * 备份恢复回来的 `covers/<hash>.img` 明明在盘上，书架却还是占位图标（2026-11 报障）。
     */
    fun requestCover(bookId: String, coverUrl: String) {
        if (bookId.isBlank()) return
        if (_covers.value.containsKey(bookId)) return
        if (!requestedCovers.add(bookId)) return
        scope.launch {
            // 注意 readCover 未命中是「返回 null」而非抛异常，不能用它决定是否回源
            val cached = runCatching { store.readCover(bookId) }.getOrNull()
                ?.takeIf { it.isNotEmpty() }
            val bytes = cached ?: if (coverUrl.isBlank()) {
                null
            } else {
                runCatching { legadoClient.downloadCover(coverUrl) }.getOrNull()
                    ?.takeIf { it.isNotEmpty() }
                    ?.also { runCatching { store.saveCover(bookId, it) } }
            }
            if (bytes != null) {
                _covers.update { current ->
                    val (capped, evicted) = capCovers(current + (bookId to bytes))
                    // 被淘汰的封面要放开去重标记，否则再也进不来（磁盘缓存还在，重取很便宜）
                    if (evicted.isNotEmpty()) requestedCovers.removeAll(evicted.toSet())
                    capped
                }
            } else {
                // 无图可放（无 URL 且磁盘也没有）：解除去重标记，联网后可重试
                requestedCovers.remove(bookId)
            }
        }
    }

    /**
     * 为本地已预制内容的书补拉封面。
     *
     * 书架快照（cache/）与封面缓存（covers/）都可能比音频旧：用户预制过、之后
     * 在阅读里换了封面 URL，离线时就会缺图。这里按「本地有预制音频」补拉——
     * 离线书架仍然显示封面，与预制内容同源。
     */
    fun requestCoversForLocalLibrary(localBookIds: Set<String>) {
        if (localBookIds.isEmpty()) return
        _bookshelf.value.forEach { book ->
            val bookId = PrefetchTextProcessor.safeDirName(book.bookUrl)
            if (bookId in localBookIds) requestCover(bookId, book.coverUrl)
        }
    }

    /**
     * 只用磁盘缓存预热封面（**不回源**）：给恢复备份后、或离线打开书架时补图用。
     *
     * 与 [requestCoversForLocalLibrary] 的区别：那次要书架上有这本书才轮到它，
     * 这里直接按 bookId 列表走，且一律传空 URL —— 纯磁盘命中，不发任何网络请求。
     */
    fun warmCoversFromDisk(bookIds: Collection<String>) {
        if (bookIds.isEmpty()) return
        bookIds.forEach { requestCover(it, "") }
    }

    /**
     * 预制循环撞上「阅读 Web 服务不可达」时同步连接状态：任务条说「未连接阅读」时，
     * 页头胶囊与书架不能还挂着「已连接」——同一屏两处说法相反，用户不知道信哪个（真机反馈）。
     */
    fun markUnreachable(message: String?) {
        _error.value = message ?: "连接失败"
        _state.value = ShelfState.FAILED
    }

    /** 把一本书的章节列表并回书架快照（离线浏览的数据源；写入失败只记日志） */
    private fun mergeIntoSnapshot(
        book: LegadoWebClient.LegadoBook,
        chapters: List<LegadoWebClient.LegadoChapter>,
    ) {
        runCatching { store.updateBookChapters(book, chapters) }
            .onFailure { LogManager.w(TAG, "章节列表并入快照失败: ${it.message}") }
    }

    /**
     * 「连不上阅读 Web 服务」这类失败的统一日志口径：**同一原因连续失败只记一条**。
     *
     * 阅读 Web 服务没开（127.0.0.1:1122 拒绝连接）是**用户侧的正常状态**，不是本程序的
     * 故障——进页面、点刷新、点「重新连接」每次都会失败一次，逐次记一条 W 只会让调试
     * 日志被同一句话刷满（真机反馈「日志老是弹连接阅读 Web 服务失败」）。所以：
     * - 连接被拒/超时（服务没开）记 I，并直接写清用户该去做什么；
     * - 其它失败（HTTP 4xx/5xx、响应格式异常）仍记 W，那才需要排查；
     * - 签名（动作 + 对象 + 原因）与上次相同就跳过，成功一次后重新计数
     *   （恢复/再失联都留痕）。
     */
    private fun logServiceFailure(action: String, e: Throwable, target: String = "") {
        val down = webServiceDown(e)
        val signature = "$action|$target|${e.message ?: e::class.java.simpleName}|${if (down) "down" else "other"}"
        if (signature == loggedFailure) return
        loggedFailure = signature
        val prefix = if (target.isBlank()) action else "$action（$target）"
        if (down) {
            LogManager.i(
                TAG,
                "$prefix: 阅读 Web 服务未连接（${LegadoWebClient.LOCAL_BASE_URL}）" +
                    "——通常是没打开阅读 APP 或没开启「我的 → Web 服务」"
            )
        } else {
            LogManager.w(TAG, "$prefix: ${e.message}")
        }
    }

    /** 是否属于「阅读 Web 服务没开」这类用户侧失败（沿 cause 链看连接被拒/连接超时） */
    private fun webServiceDown(e: Throwable): Boolean {
        var cur: Throwable? = e
        while (cur != null) {
            if (cur is java.net.ConnectException || cur is java.net.SocketTimeoutException) return true
            val cause = cur.cause
            if (cause === cur) break
            cur = cause
        }
        return false
    }
}
