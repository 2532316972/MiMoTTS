package com.mimotts.core.prefetch

import com.mimotts.core.LogManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

/**
 * 预制正文缓存（深模块）：把「朗读命中预制音频后，把预制进度前沿之后的 N 章正文
 * 提前缓存到本地」这一整套策略收在一处。
 *
 * 对外只有五个动作：[onPlaybackHit]（朗读命中后触发一轮，异步）、[onShelfConnected]
 * （连上阅读服务时触发一轮，异步）、[read]（预制时 web 连不上时的正文回退，未缓存
 * 返回 null）、[applyLimit]（设置页改章数后立即裁剪）、[clear]。两条触发路共用同一
 * 串行闸门。调用方（[PrefetchBookManager]）不需要知道：
 * - **前沿怎么算**：最新任务里最后一个完成/部分完成的章；没有完成章时正在预制的章
 *   也算（它本轮结束就完整）；连正在预制章都没有时退到任务首章之前——续跑时正好用得上；
 * - **章节表从哪来**：书架快照优先（能覆盖任务范围之外的后续章），快照缺失时回退
 *   任务自带的章节表（还原备份后 `cache/shelf.json` 为空，不至于整本都缓存不了）；
 * - **什么时候干脆别做**：限流（一轮没跑完不开新一轮的串行闸门）、连接类失败冷却
 *   （阅读服务没开时歇 3 分钟，避免朗读每命中一段就刷一轮 WARN 刷屏）、预制运行中
 *   （会和预制抢同一批章，白拉正文）；
 * - **书址从哪来**：书架快照优先，快照缺失回退任务里的 bookUrl。
 *
 * 全程**吞错不抛**（[CancellationException] 除外）：这是挂在播放路径上的锦上添花，
 * 任何失败都只记日志，绝不能影响正在进行的朗读。
 */
class PrefetchContentCache(
    private val store: PrefetchStore,
    private val legadoClient: LegadoWebClient,
    private val scope: CoroutineScope,
    /** 当前内存里的任务（[PrefetchBookManager.task] 的值）：判断是否预制运行中、是否无任务 */
    private val currentTask: () -> PrefetchTask?,
    /** 生成循环是否在跑：在跑就不掺和（等这轮跑完前沿推进，由下一次命中再缓存） */
    private val loopRunning: () -> Boolean,
    /** 「预制正文缓存」章数设置（0 = 关闭）；读设置失败按 0 处理 */
    private val limitProvider: suspend () -> Int,
) {

    companion object {
        /** 与 [PrefetchBookManager] 同一日志标签：日志页按「PrefetchBook」筛仍能看到全部预制书动作 */
        private const val TAG = "PrefetchBook"

        /** 正文缓存的连接失败冷却期（毫秒）：阅读服务连不上时歇 3 分钟再试下一次 */
        private const val CONTENT_PREFETCH_COOLDOWN_MS = 3 * 60_000L

        /** 连接类失败的 message 前缀（LegadoWebClient 对「连不上」的归一化措辞） */
        private const val CONTACT_FAILURE_PREFIX = "连接阅读 Web 服务失败"

        /** 测试缝：把正文缓存冷却期改小/改零，单测不必真实等待（生产代码不写它） */
        @Volatile
        internal var contentPrefetchCooldownMs: Long = CONTENT_PREFETCH_COOLDOWN_MS
    }

    /**
     * 触发串行闸门：阅读 App 每段都会查一次表，几十段就是几十次触发；
     * 不加锁的话每次触发都拉一遍章节列表、扫一遍缓存，纯浪费。持锁期间后到的
     * 触发直接跳过——上一轮刚缓存过，位置没挪几段，没必要立刻再来一遍。
     */
    private val mutex = Mutex()

    /**
     * 连接类失败的冷却截止时刻（epoch 毫秒）：阅读 Web 服务连不上时，之后 5 分钟内
     * 的命中直接放弃（静默，无日志）。成功缓存到正文即解除。
     */
    @Volatile
    private var blockedUntil = 0L

    /**
     * 播放命中后的正文预缓存入口：把该书**预制进度前沿之后**的 N 章正文缓存到本地
     * （N = [limitProvider]，0 = 关闭）。
     *
     * 正文缓存是给「预制」续跑用的，锚点因此是预制进度，不是正在朗读的章——
     * 前沿之前的章都已有 index.json，内容就在里面，缓存它们纯浪费。
     * 无任务的书没有进度可延伸，直接跳过。
     *
     * 触发只做两件事（读设置 + 抢锁），繁重工作全部移交 [scope] 后台协程。
     */
    suspend fun onPlaybackHit(bookId: String) {
        val limit = try {
            limitProvider().coerceIn(0, 99)
        } catch (_: Exception) {
            0
        }
        if (limit <= 0) return
        // 冷却期内静默放弃：刚连不上过阅读服务，朗读每段一次的命中不值得反复试
        if (System.currentTimeMillis() < blockedUntil) return
        // 预制正在跑就不掺和：正在进行的那章合成完、前沿就会推进，此刻按旧前沿
        // 缓存会与预制抢同一批章（预制优先，白拉正文）
        if (loopRunning() || currentTask()?.status == PrefetchTaskStatus.PROCESSING) return
        // 拿不到锁说明上一轮缓存还在跑：本轮放弃，等下一次命中再试
        if (!mutex.tryLock()) return
        // 锁的所有权移交后台协程（prefetchLocked 的 finally 释放）；
        // 这里当场释放就起不到「一轮没跑完就不开新一轮」的作用
        scope.launch { prefetchLocked(bookId, limit) }
    }

    /**
     * 连接驱动的补缓存入口：书架刷新连上阅读 Web 服务后调用，为**每本有任务的书**
     * 触发一轮补缓存（缺哪章补哪章、已缓存的连 web 比对重写，逻辑全在
     * [prefetchLocked]）。逐本转投 [onPlaybackHit]，闸门（限流/冷却/预制运行中
     * 跳过）与「一轮没跑完就不开新一轮」的串行锁都由它把守；无任务的书跳过
     * （没有前沿可延伸）。
     */
    suspend fun onShelfConnected() {
        val tasks = try {
            store.listTasks()
        } catch (_: Exception) {
            return
        }
        tasks.forEach { scope.launch { onPlaybackHit(it.book.bookId) } }
    }

    /** 正文缓存读取（预制取正文 web 失败时的回退）：未缓存返回 null */
    fun read(bookId: String, chapterId: String): String? = store.readContent(bookId, chapterId)

    /**
     * 应用新的「预制正文缓存」章数：立刻把每本书的缓存裁到 [limit] 章（0 = 全清）。
     *
     * 设置页改章数只写 DataStore，若不在改完时裁剪，旧缓存会一直占盘到下一次
     * 朗读命中触发的缓存轮——用户以为「改成 5 章」立刻生效，实际没少。
     */
    suspend fun applyLimit(limit: Int) = withContext(Dispatchers.IO) {
        val books = store.bookContentUsage().keys
        if (limit <= 0) {
            if (books.isNotEmpty()) store.clearContents()
        } else {
            books.forEach { bookId -> store.trimContents(bookId, limit) }
        }
        LogManager.i(TAG, "正文缓存上限调整为 $limit 章，已按上限清理")
    }

    /** 清空全部正文缓存（备份恢复后调用：旧正文可能与新音频/书源不一致） */
    suspend fun clear() = withContext(Dispatchers.IO) {
        store.clearContents()
        LogManager.i(TAG, "已清空全部正文缓存")
    }

    /** 正文缓存的一章目标：任务章节表与书架快照都归一成它，循环里不用区分来源 */
    private data class Target(val chapterId: String, val index: Int, val title: String)

    /**
     * 真正的缓存执行体（在 [scope] 里跑，持 [mutex]）。
     *
     * 流程：找该书最新任务 → 取预制前沿 → 从前沿之后的前 N 章逐章检查缓存/预制索引，
     * 缺正文的拉一次 [LegadoWebClient.getBookContent] 落盘，已缓存的也连 web 比对、
     * 不一致就重写（阅读侧正文可能已变化）→ 裁到 N 章以内。
     *
     * 整本书都完成时前沿是最后一章，其后没有章，等于空转一轮（不产生网络请求）。
     */
    private suspend fun prefetchLocked(bookId: String, limit: Int) {
        try {
            // 锚点是任务进度：无任务的书（纯查表命中、没预制过）没有「前沿」可延伸。
            // listTasks 按 createdAt 倒序，取最新一份该书任务；旧任务虽被 v1 语义压到一份，
            // 这里仍按倒序取，兼容将来放开多任务。
            val task = store.listTasks().firstOrNull { it.book.bookId == bookId } ?: run {
                LogManager.d(TAG, "正文缓存跳过: 该书没有预制任务 $bookId")
                return
            }
            // 书籍地址优先取书架快照（离线浏览用的正是它）；还原备份后快照为空
            // （cache/shelf.json 不进备份包），回退任务自带的 bookUrl 继续可用
            val bookUrl = store.readCachedBook(bookId)?.bookUrl?.takeIf { it.isNotBlank() }
                ?: task.book.bookUrl.takeIf { it.isNotBlank() }
                ?: run {
                    LogManager.d(TAG, "正文缓存跳过: 书籍地址缺失 $bookId")
                    return
                }
            val bookName = task.book.bookName
            // 预制前沿 = 任务里最后一个完成/部分完成的章（任务章节表与快照章节列表
            // 用同一套章序号 chapterIndex）。没有完成章但有正在预制章时，把正在预制
            // 的章视作「即将完成」：前沿=它的前一章，缓存从它之后开始，不和预制抢同一章；
            // 连正在预制章都没有（例如首轮就断网）时退到任务首章之前：从任务自己的
            // pending 章开始缓存，续跑时正好用得上。
            val frontier = task.chapters
                .filter { it.status == PrefetchChapterStatus.COMPLETED || it.status == PrefetchChapterStatus.PARTIAL }
                .maxOfOrNull { it.chapterIndex }
                ?: (task.chapters
                    .filter { it.status == PrefetchChapterStatus.PROCESSING }
                    .maxOfOrNull { it.chapterIndex }
                    ?.let { it - 1 }
                    ?: (task.chapters.minOfOrNull { it.chapterIndex }?.let { it - 1 } ?: run {
                        LogManager.d(TAG, "正文缓存跳过: 任务无章节 $bookName")
                        return
                    }))
            // 章节来源：书架快照优先（含任务范围之外的后续章）；快照缺失时回退任务
            // 自带的章节表，至少能覆盖任务范围内的章节（预制读缓存用的正是这同一批
            // chapterId，续跑时直接命中）
            val targets = (store.readChapters(bookId)?.let { chapters ->
                chapters.filter { it.index > frontier }.sortedBy { it.index }
                    .mapNotNull { chapter ->
                        chapter.url.takeIf { it.isNotBlank() }?.let { url ->
                            Target(PrefetchTextProcessor.safeDirName(url), chapter.index, chapter.title)
                        }
                    }
            } ?: task.chapters.filter { it.chapterIndex > frontier }
                .sortedBy { it.chapterIndex }
                .map { Target(it.chapterId, it.chapterIndex, it.chapterTitle) })
                // 窗口锚死预制前沿：只取前沿之后的前 N 章。不锚的话，比对轮抓新章
                // 凑名额 + trim 按时间淘汰旧章，窗口会沿书目向前滑、脱离朗读进度
                .take(limit)
            var cached = 0
            var refreshed = 0
            for (target in targets) {
                // 已完整预制的章跳过：index.content 本身就是全文，预制路径自己会命中
                // 断点索引；且章节完成时正文缓存已联动删除，这里只会见到未预制完的章
                if (store.readIndex(bookId, target.chapterId) != null) continue
                val existing = store.readContent(bookId, target.chapterId)
                if (existing != null) {
                    // 已缓存的章也要连 web 比对：阅读侧正文可能已变化（换源/重新搜索缓存），
                    // 不一致就重写缓存——web 连不上时预制回退这份缓存，保证用的还是新正文
                    try {
                        val fresh = PrefetchTextProcessor.contentWithTitle(
                            target.title,
                            legadoClient.getBookContent(bookUrl, target.index),
                        )
                        if (PrefetchTextProcessor.normalizeText(existing) != PrefetchTextProcessor.normalizeText(fresh)) {
                            store.saveContent(bookId, target.chapterId, fresh)
                            refreshed++
                            LogManager.i(TAG, "正文缓存更新一章 ${target.title}: 阅读侧正文已变化")
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // 与新增缓存同一套失败语义：连接类失败立即中止本轮并冷却，
                        // 单章失败只跳过该章，网络恢复后下一次命中会再比对
                        if (e.message?.startsWith(CONTACT_FAILURE_PREFIX) == true) {
                            blockedUntil = System.currentTimeMillis() + contentPrefetchCooldownMs
                            LogManager.w(TAG, "正文缓存中止: 阅读服务未连接，${contentPrefetchCooldownMs / 1000} 秒内不再尝试")
                            break
                        }
                        LogManager.w(TAG, "正文缓存校验一章失败 ${target.title}: ${e.message}")
                    }
                    continue
                }
                if (cached >= limit) break
                try {
                    val content = legadoClient.getBookContent(bookUrl, target.index)
                    store.saveContent(
                        bookId,
                        target.chapterId,
                        PrefetchTextProcessor.contentWithTitle(target.title, content),
                    )
                    cached++
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // 连接类失败（服务没开）再试后面的章没有意义——每一章都会以同样
                    // 方式失败，逐章硬试只会把前沿之后几百章各刷一条 WARN。立即中止
                    // 本轮并进入冷却，等冷却过了由下一次播放命中再试。
                    if (e.message?.startsWith(CONTACT_FAILURE_PREFIX) == true) {
                        blockedUntil = System.currentTimeMillis() + contentPrefetchCooldownMs
                        LogManager.w(TAG, "正文缓存中止: 阅读服务未连接，${contentPrefetchCooldownMs / 1000} 秒内不再尝试")
                        break
                    }
                    LogManager.w(TAG, "正文缓存跳过一章 ${target.title}: ${e.message}")
                    // 单章失败不中断：网络恢复后下一次命中会再补
                }
            }
            if (cached > 0 || refreshed > 0) {
                blockedUntil = 0L
                LogManager.i(TAG, "正文缓存新增 $cached 章、更新 $refreshed 章: $bookName")
            }
            store.trimContents(bookId, limit)
        } finally {
            mutex.unlock()
        }
    }
}
