package com.mimotts.core.prefetch

/**
 * 本地已预制书籍（离线浏览用）。
 *
 * 「盘上有什么」的答案：书名、固化音色、章节列表与段落进度。
 * 派生自查表内存索引（见 [PrefetchLookupIndex.localLibrary]）。
 */
data class LocalBook(
    val bookId: String,
    val bookName: String,
    /**
     * 预制时固化的音色。
     *
     * 多章时取**多数值**，只作概览——换音色后「保留已有音频、只补新章」会让一本书
     * 混两种音色，此时必须看 [LocalChapter.voiceId]（逐章真值）与 [voiceIds]。
     */
    val voiceId: String,
    val chapters: List<LocalChapter>,
) {
    /** 章级音色去重（按首现顺序），概览与混音色标注用 */
    val voiceIds: List<String> get() = chapters
        .flatMap { it.voiceIds.ifEmpty { listOf(it.voiceId) } }
        .filter { it.isNotBlank() }
        .distinct()

    /** 章级音色是否不止一种（混音色的书要在 UI 里说出来，否则用户无从判断某章是谁的声音） */
    val mixedVoice: Boolean get() = voiceIds.size > 1
}

/**
 * 本地已预制章节（段落进度来自 index.json 内存索引，不再读盘）。
 *
 * 注意「完成」的分子分母口径：分子是**成功生成的段**，分母是**真实分段总数**
 * （含失败段）——否则 PARTIAL 章节会显示成已完成。
 */
data class LocalChapter(
    val chapterId: String,
    val chapterTitle: String,
    val chapterIndex: Int?,
    val completedSegments: Int,
    val totalSegments: Int,
    /** 该章音频固化的音色：与当前生效音色不同即「旧音色章」（仍可查表命中播放，UI 需标注） */
    val voiceId: String = "",
    /**
     * 该章音频里**实际出现过的**全部音色（段级记录去重，首现顺序）。
     *
     * 换音色后「保留旧音频、只补新段」会让一章混两种声音，只报 [voiceId] 一个值
     * 就是在骗人（真机被反馈过「明明这一章是多个音色，为什么只显示一个」）。
     * 旧索引没有段级音色，退化为章级单值。
     */
    val voiceIds: List<String> = if (voiceId.isBlank()) emptyList() else listOf(voiceId),
) {
    val completed: Boolean get() = totalSegments > 0 && completedSegments >= totalSegments
}
