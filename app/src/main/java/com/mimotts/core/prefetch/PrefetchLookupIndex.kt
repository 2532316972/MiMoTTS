package com.mimotts.core.prefetch

import com.mimotts.core.LogManager
import java.util.concurrent.ConcurrentHashMap

/**
 * 预制音频查表索引（深模块）：**文本 → 已预制段落** 的全部匹配逻辑收在这里。
 *
 * 它回答一个问题：「这段文字，盘上有没有对应的预制音频？」——
 * 具体是哪些章、哪些段、匹配度多少、音色是什么。
 * [PrefetchBookManager] 只管「什么时候把索引更新一下」，
 * 不再关心匹配算法本身（精确等值 / LCS 相似度 / 变体匹配 / 预算剪枝）。
 *
 * 匹配策略（两级 + 预算约束）：
 * 1. **归一化精确等值**（HashMap，O(1)）——覆盖绝大多数请求；
 * 2. 未命中再走 **LCS 相似度扫描**：长度上界剪枝 → ≥0.95 直接命中 →
 *    ≥0.85 变体精确匹配 → ≥0.6 仅记日志不返回；LCS 次数受
 *    [MAX_FUZZY_LCS_RUNS] 预算上限约束，保证最坏情况也在几十毫秒内结束，
 *    不会拖垮 HTTP 响应。
 *
 * 索引的**内容判据是磁盘实际文件**，不是 index.json 里记的 fileSize：
 * 被删掉/只落了一半的 mp3 若仍被收录，查表会命中一个读不出字节的段落
 * → 播放当场哑掉（且不会回退实时合成）。
 */
class PrefetchLookupIndex {

    companion object {
        private const val TAG = "PrefetchBook"

        /**
         * 模糊扫描的 LCS 预算上限：未命中回退时最多对这么多候选跑 O(m·n) DP。
         * 精确等值命中（O(1)）覆盖绝大多数请求；超预算后停止扫描、返回已得最优——
         * 保证最坏情况下查表也在几十毫秒内结束，不会拖垮 HTTP 响应。
         */
        private const val MAX_FUZZY_LCS_RUNS = 4_000
    }

    /** 单个可播放段落（只收「盘上确有音频且无 error」的段） */
    data class SegmentEntry(
        val segmentId: String,
        val normalized: String,
        val raw: String,
        val audioFile: String,
        val fileSize: Long,
    )

    /** 章节级条目：一章的元数据 + 它所有可播放的段 */
    data class ChapterEntry(
        val bookId: String,
        val bookName: String,
        val chapterId: String,
        val chapterTitle: String,
        /** 该章预制音色：查表按当前生效音色过滤，换音色后旧音频不命中 */
        val voiceId: String,
        /** 该章音频里实际出现过的全部音色（段级去重；旧索引只有章级一个值） */
        val voiceIds: List<String>,
        /** 该章章号（0 基；旧索引缺失时为 null），离线书架排序用 */
        val chapterIndex: Int?,
        /**
         * 该章**真实分段总数**（含失败/未生成的段）。
         *
         * [segments] 只收「有音频且无 error」的段——查表只需要这些，但离线库显示
         * 进度时必须知道分母，否则失败段会被两个口径同时漏掉，一个 3/4 的 PARTIAL
         * 章节会显示成 3/3（看起来已完成）。
         */
        val totalSegments: Int,
        val segments: List<SegmentEntry>,
        /** 归一化文本 → 段落（精确命中 O(1)） */
        val exact: Map<String, SegmentEntry>,
    )

    /** 全量重建先填入新表再替换，读者不会看到全量重建的中间状态。 */
    @Volatile
    private var chapters = ConcurrentHashMap<String, ChapterEntry>()

    /** 串行化索引写入，避免全量替换覆盖并发增量更新。 */
    private val writeLock = Any()

    /** 当前收录的章节数（启动日志用） */
    val chapterCount: Int get() = chapters.size

    /**
     * 根据磁盘实况更新章节；若已收录的章节不再有有效段，同时移除旧条目。
     *
     * @return 是否需要刷新派生的本地库（收录了有效章节，或移除了旧章节）
     */
    fun upsertChapter(index: PrefetchChapterIndex, onDisk: Map<String, Long>): Boolean = synchronized(writeLock) {
        val key = "${index.bookId}/${index.chapterId}"
        val entry = buildChapterEntry(index, onDisk)
        if (entry == null) chapters.remove(key) != null
        else {
            chapters[key] = entry
            true
        }
    }

    /**
     * 按磁盘实况构造全新查表索引，完成后一次替换，避免读者看到空表或半成品。
     * 遍历过程中即使读取磁盘失败，也保留原表；写入与增量更新互斥。
     */
    fun replaceAll(
        loadIndexes: () -> Iterable<PrefetchChapterIndex>,
        audioFiles: (PrefetchChapterIndex) -> Map<String, Long>,
    ) {
        synchronized(writeLock) {
            val replacement = ConcurrentHashMap<String, ChapterEntry>()
            for (index in loadIndexes()) {
                val key = "${index.bookId}/${index.chapterId}"
                val entry = buildChapterEntry(index, audioFiles(index))
                if (entry == null) replacement.remove(key) else replacement[key] = entry
            }
            chapters = replacement
        }
    }

    /** 根据同一磁盘判据构造可播放章节；零有效段落时不收录。 */
    private fun buildChapterEntry(index: PrefetchChapterIndex, onDisk: Map<String, Long>): ChapterEntry? {
        val entries = index.segments
            .filter { seg ->
                val name = seg.audioFile
                seg.error == null && !name.isNullOrBlank() && seg.fileSize > 0 && onDisk[name] == seg.fileSize
            }
            .map {
                SegmentEntry(
                    segmentId = it.segmentId,
                    normalized = PrefetchTextProcessor.normalizeText(it.text),
                    raw = it.text,
                    audioFile = it.audioFile!!,
                    fileSize = it.fileSize,
                )
            }
        if (entries.isEmpty()) return null
        // 章级音色在前（它是建章时的音色，UI 概览按这个说话），再补段级记录里出现过的其它音色
        val voices = (listOf(index.voiceId) + index.segments.mapNotNull { it.voiceId })
            .filter { it.isNotBlank() }
            .distinct()
        return ChapterEntry(
            bookId = index.bookId,
            bookName = index.bookName,
            chapterId = index.chapterId,
            chapterTitle = index.chapterTitle,
            voiceId = index.voiceId,
            voiceIds = voices,
            chapterIndex = index.chapterIndex,
            totalSegments = index.segments.size,
            segments = entries,
            exact = entries.associateBy { it.normalized },
        )
    }

    /** 删除整本书的所有章节条目（盘上音频被删时同步清索引） */
    fun removeBook(bookId: String) {
        synchronized(writeLock) { chapters.keys.removeIf { it.startsWith("$bookId/") } }
    }

    /** 删除单章条目 */
    fun removeChapter(bookId: String, chapterId: String) {
        synchronized(writeLock) { chapters.remove("$bookId/$chapterId") }
    }

    /** 清空全部条目（清空全部预制音频时） */
    fun clear() {
        synchronized(writeLock) { chapters.clear() }
    }

    /**
     * 从查表内存索引派生本地预制库（离线书架数据源）。
     *
     * **不按音色过滤**：离线视图回答的是「我盘上有什么」，音色信息随
     * [LocalBook.voiceId] 一并给出，由 UI 标注。播放侧先用具���音色严格匹配、
     * 未命中再放开音色回退，与本地库是同一口径：盘上的内容都算数。
     *
     * 章节按章号升序（旧索引缺章号时退化为按标题），与阅读里的阅读顺序一致。
     */
    fun localLibrary(): Map<String, LocalBook> =
        chapters.values.groupBy { it.bookId }.map { (bookId, bookChapters) ->
            val voice = bookChapters.groupingBy { it.voiceId }.eachCount()
                .maxByOrNull { it.value }?.key ?: ""
            bookId to LocalBook(
                bookId = bookId,
                bookName = bookChapters.firstOrNull()?.bookName ?: bookId,
                voiceId = voice,
                chapters = bookChapters
                    .map { entry ->
                        LocalChapter(
                            chapterId = entry.chapterId,
                            chapterTitle = entry.chapterTitle,
                            chapterIndex = entry.chapterIndex,
                            // 分子：成功生成的段（查表可用的那些）；
                            // 分母：真实分段总数（含失败段，否则 PARTIAL 章节会显示成已完成）
                            completedSegments = entry.segments.count { it.fileSize > 0 },
                            totalSegments = entry.totalSegments,
                            // 逐章音色：换音色后保留的旧音色章要与当前音色区分开（UI 标注）
                            voiceId = entry.voiceId,
                            voiceIds = entry.voiceIds,
                        )
                    }
                    .sortedWith(
                        compareBy(
                            { it.chapterIndex ?: Int.MAX_VALUE },
                            { it.chapterTitle },
                        )
                    ),
            )
        }.toMap()

    /**
     * 文本 → 已预制音频查表。
     *
     * 1. 归一化精确等值（HashMap，O(1)）；
     * 2. 未命中走 LCS 相似度扫描（长度上界剪枝 + [MAX_FUZZY_LCS_RUNS] 预算上限）：
     *    ≥0.95 直接命中，≥0.85 再对候选做变体精确匹配，≥0.6 仅记日志不返回。
     *
     * [voice] 非空时只匹配该音色的章节（严格过滤，供显式指定音色的调用方与测试使用）；
     * 播放侧的「旧音色回退」由调用方用两次调用实现，不在此处放宽。
     */
    fun find(text: String, voice: String? = null): PrefetchLookupResult? {
        val queryNorm = PrefetchTextProcessor.normalizeText(text)
        if (queryNorm.isEmpty()) return null
        fun matchesVoice(chapter: ChapterEntry): Boolean = voice == null || chapter.voiceId == voice
        // 精确与模糊两轮查询使用同一张表，避免全量重建恰在两轮之间切换。
        val snapshot = chapters.values

        // 1. 精确命中
        for (chapter in snapshot) {
            if (!matchesVoice(chapter)) continue
            val hit = chapter.exact[queryNorm] ?: continue
            return hit.toResult(chapter, 1.0)
        }

        // 2. 相似度扫描（长度上界 < SCORE_VARIANT 的候选直接剪枝；LCS 次数受预算约束）
        var bestSegment: SegmentEntry? = null
        var bestChapter: ChapterEntry? = null
        var bestScore = 0.0
        val variantCandidates = mutableListOf<Triple<ChapterEntry, SegmentEntry, Double>>()
        var lcsRuns = 0
        var budgetExhausted = false

        outer@ for (chapter in snapshot) {
            if (!matchesVoice(chapter)) continue
            for (segment in chapter.segments) {
                val upperBound = PrefetchTextProcessor.lcsUpperBoundScore(queryNorm, segment.normalized)
                if (upperBound < PrefetchTextProcessor.SCORE_VARIANT) continue
                if (lcsRuns >= MAX_FUZZY_LCS_RUNS) {
                    budgetExhausted = true
                    break@outer
                }
                lcsRuns++
                val score = PrefetchTextProcessor.calculateMatchScore(queryNorm, segment.normalized)
                if (score < PrefetchTextProcessor.SCORE_VARIANT) continue
                if (score > bestScore) {
                    bestScore = score
                    bestSegment = segment
                    bestChapter = chapter
                }
                variantCandidates.add(Triple(chapter, segment, score))
            }
        }
        if (budgetExhausted) {
            LogManager.w(TAG, "模糊扫描达到预算上限，返回当前最优: 已评估=$lcsRuns")
        }

        // ≥0.95 直接命中；≥0.85 变体精确匹配（按分数从高到低尝试）
        variantCandidates.sortByDescending { it.third }
        for ((chapter, segment, score) in variantCandidates) {
            if (score >= PrefetchTextProcessor.SCORE_EXACT) {
                return segment.toResult(chapter, score)
            }
            val matched = PrefetchTextProcessor.variantNoWhitespace(text) == PrefetchTextProcessor.variantNoWhitespace(segment.raw) ||
                PrefetchTextProcessor.variantNoPunctuation(text) == PrefetchTextProcessor.variantNoPunctuation(segment.raw) ||
                PrefetchTextProcessor.variantStripped(text) == PrefetchTextProcessor.variantStripped(segment.raw)
            if (matched) {
                return segment.toResult(chapter, 1.0)
            }
        }

        if (bestScore >= PrefetchTextProcessor.SCORE_MIN_GLOBAL) {
            LogManager.d(TAG, "相似但未命中(仅记日志): score=$bestScore, text=${text.take(30)}")
        }
        return null
    }

    private fun SegmentEntry.toResult(chapter: ChapterEntry, score: Double): PrefetchLookupResult =
        PrefetchLookupResult(
            bookId = chapter.bookId,
            bookName = chapter.bookName,
            chapterId = chapter.chapterId,
            chapterTitle = chapter.chapterTitle,
            voiceId = chapter.voiceId,
            segmentId = segmentId,
            audioFile = audioFile,
            score = score,
        )
}
