package com.mimotts.core.prefetch

import com.mimotts.core.PerVoiceStyleConfig

/**
 * 预制书（离线预制 + 在线查表）数据模型。
 *
 * 结构对齐参考实现（DoBao-TTS）的 index.json / 任务文件：
 * - 章节索引 [PrefetchChapterIndex]：一段一音频，正文随索引落盘（断点续传可凭
 *   `content` 重新分段，不必重新拉取正文）。
 * - 任务 [PrefetchTask]：一次批量预制的编排状态，章节串行推进。
 *
 * 这些类直接经 Gson 序列化落盘，字段命名与 JSON 一致（camelCase）。
 */

/** 任务状态机：pending → processing → paused ⇄ processing → completed / partial / failed */
enum class PrefetchTaskStatus {
    PENDING, PROCESSING, PAUSED, COMPLETED, PARTIAL, FAILED;

    val isFinished: Boolean get() = this == COMPLETED || this == PARTIAL || this == FAILED
}

/** 任务内章节状态（章节粒度的推进记录） */
enum class PrefetchChapterStatus {
    PENDING, PROCESSING, COMPLETED, PARTIAL, FAILED
}

/** 章节索引的元状态：completed 才视为「整章已预制」 */
enum class PrefetchIndexStatus {
    PROCESSING, COMPLETED, PAUSED
}

/** index.json 中的单个段落条目 */
data class PrefetchSegment(
    /** `seg_` + 3 位零填充序号（seg_001 起，超过 999 自然进位） */
    val segmentId: String,
    /** 该段原文（预制与查询两阶段共用的匹配原文） */
    val text: String,
    /** 相对章节目录的音频路径（如 `audio/seg_001.mp3`）；失败为 null */
    val audioFile: String?,
    val fileSize: Long,
    val generatedAt: String?,
    val error: String?,
    /**
     * 该段音频实际使用的音色。
     *
     * 章级 [PrefetchChapterIndex.voiceId] 只记「建章时的音色」：换音色后选了「保留旧音频、
     * 只补没做过的段」，同一章里就会出现两种嗓音，章级字段回答不了「这章到底有几种声音」。
     * 旧索引缺此字段 → null，此时只能按章级音色兜底（历史上混进了哪种声音已无从追溯）。
     */
    val voiceId: String? = null,
)

/** index.json 元数据块 */
data class PrefetchIndexMetadata(
    val totalSegments: Int,
    val completedSegments: Int,
    val createdAt: String,
    val updatedAt: String,
    val status: String,
)

/**
 * 章节索引（index.json 反序列化目标）。
 *
 * [content] 存含标题的完整正文：章节标题固定拼为第一段（seg_001），
 * 断点续传/重试时凭它重新分段，无需重新请求正文接口。
 */
data class PrefetchChapterIndex(
    val bookId: String,
    val bookName: String,
    val chapterId: String,
    val chapterTitle: String,
    /** 预制时固化的音色（预制音频与音色绑定） */
    val voiceId: String,
    /** 段落音频的固化语速（恒为 10=原速；播放时按阅读请求的语速本地变速） */
    val speed: Int,
    /**
     * 该章在书籍章节列表中的序号（0 基）。
     *
     * 离线书架按它排序——bookId/chapterId 都是哈希，没有可靠顺序可言。
     * 旧版索引缺此字段 → null，回退按章节标题排序。
     */
    val chapterIndex: Int? = null,
    val content: String,
    val segments: List<PrefetchSegment>,
    val metadata: PrefetchIndexMetadata,
)

/** 任务关联的书籍信息 */
data class PrefetchBookInfo(
    val bookId: String,
    val bookName: String,
    /** 阅读 Web 服务侧的书籍地址（getChapterList/getBookContent 的 url 参数） */
    val bookUrl: String,
)

/** 任务内的章节引用（来自阅读章节列表） */
data class PrefetchChapterRef(
    val chapterId: String,
    val chapterTitle: String,
    val chapterIndex: Int,
)

/** 任务内章节的推进状态 */
data class PrefetchChapterState(
    val chapterId: String,
    val chapterTitle: String,
    val chapterIndex: Int,
    val status: PrefetchChapterStatus,
    val completedSegments: Int,
    val totalSegments: Int,
    val error: String?,
)

/** 任务进度（当前第 current/total 章） */
data class PrefetchTaskProgress(
    val current: Int,
    val total: Int,
)

/** 任务中止类别（见 [PrefetchTask.abortReason]）：决定 UI 给哪个出口 */
enum class PrefetchAbortKind {
    /** 本机配置问题（API Key 缺失/无效）→ 去设置页 */
    CONFIG,

    /** 阅读 Web 服务不可达 → 去看连接指引 */
    CONNECTION,

    /**
     * 本机内部错误（写盘失败 / 磁盘满 / 任务文件损坏等）：**没有对应的设置项可去**，
     * UI 只显示原因、不给「去处理」出口。用户释放空间后点「继续」即可从断点续跑。
     */
    INTERNAL,
}

/**
 * 一次批量预制任务。v1 全局同一时刻只允许一个活动任务（MiMo API 并发即 429，
 * 合成必须全局串行），因此任务文件只有最新一份。
 */
data class PrefetchTask(
    val taskId: String,
    val book: PrefetchBookInfo,
    val chapters: List<PrefetchChapterState>,
    /** 预制时固化的音色（预制音频与音色绑定；语速不固化——段落存原速，播放时本地变速） */
    val voiceId: String,
    val status: PrefetchTaskStatus,
    /**
     * 任务中止原因（非空 = 任务因致命错误提前停下，非「跑完」）。
     *
     * 两类原因，UI 要给的出口不同：
     * - 配置类（未配置 MiMo API Key）：每段合成必然秒失败，重试无意义，因此立即停任务
     *   并在此留下用户可读的原因，UI 据此显示「去设置」入口。断点已保留，配好 Key
     *   后「继续」即可从断点续跑，无需重新选章节。
     * - 连接类（阅读 Web 服务未开启/断网）：章节正文取不到，同样立即停任务断点保留，
     *   但用户要做的是去阅读里开 Web 服务，UI 给的是连接指引而不是设置页。
     * 旧任务文件（Gson 反序列化）缺此字段 → null，兼容。
     */
    val abortReason: String? = null,
    /**
     * [abortReason] 的类别，决定 UI 的「去处理」出口指向哪里：
     * null = 未中止；[ABORT_CONFIG] = 去设置页配 Key；[ABORT_CONNECTION] = 去看连接指引。
     *
     * 用枚举而非在 UI 里匹配原因文案：文案会改，匹配会静默失效。
     * 旧任务文件缺此字段 → CONFIG（那时只有配置类原因，UI 回退按配置类处理）。
     */
    val abortKind: PrefetchAbortKind = PrefetchAbortKind.CONFIG,
    val createdAt: String,
    val updatedAt: String,
    /**
     * 音色不一致的旧章节是否整章重做（用户在换音色时选了「重新预制」）。
     *
     * false（默认，也是用户首选语义）= 保留旧音色音频并计入进度，只补没做过的章节；
     * true = 删除旧音色章节的音频后按 [voiceId] 重新生成。
     * 旧任务文件（Gson 反序列化）缺此字段 → false，兼容。
     *
     * 放在参数表末尾：让 `regenerateAll` 之前的既有位置参数调用（taskId, book,
     * chapters, voiceId, status, abortReason, createdAt, updatedAt）继续有效。
     */
    val regenerateAll: Boolean = false,
    /**
     * 任务创建时固化的风格总开关（null = 旧任务，回退为逐段实时读配置）。
     *
     * 风格是持久配置却只在合成时实时读取：任务暂停后用户改风格再续跑，同一本书
     * 前后段会混用两种风格。所以与 [voiceId] 一样在任务创建时固化一份快照。
     */
    val styleControlEnabled: Boolean? = null,
    /**
     * 任务创建时固化的该音色风格快照（null = 旧任务，回退为逐段实时读配置）。
     *
     * 见 [styleControlEnabled]；两个字段一起快照、一起回退，避免只固化一半。
     */
    val styleSnapshot: PerVoiceStyleConfig.StyleSnapshot? = null,
) {
    val progress: PrefetchTaskProgress
        get() = PrefetchTaskProgress(
            current = chapters.count { it.status == PrefetchChapterStatus.COMPLETED || it.status == PrefetchChapterStatus.PARTIAL },
            total = chapters.size,
        )

    /** 全部章节累计已合成段落数（含部分完成的章节） */
    val completedSegments: Int get() = chapters.sumOf { it.completedSegments }

    /** 全部章节累计段落总数（未知正文的章节在首次拉取正文前计 0） */
    val totalSegments: Int get() = chapters.sumOf { it.totalSegments }
}

/** 文本 → 音频 的查表命中结果 */
data class PrefetchLookupResult(
    val bookId: String,
    val bookName: String,
    val chapterId: String,
    val chapterTitle: String,
    /** 该章预制时固化的音色：与当前生效音色不同即为「回退播放」（该章仍按原音色出声） */
    val voiceId: String,
    val segmentId: String,
    /** 相对章节目录的音频路径 */
    val audioFile: String,
    val score: Double,
)

/**
 * 书架快照的持久化载体（cache/shelf.json）。
 *
 * 一本书一条目：元数据 + 章节列表一起存——离线浏览章节只需要这两样，
 * 不再单独下载正文（预制音频本身已含整章全文，见 [PrefetchChapterIndex.content]）。
 */
data class BookshelfSnapshot(val books: List<CachedBookEntry> = emptyList())

data class CachedBookEntry(
    val book: LegadoWebClient.LegadoBook?,
    val chapters: List<LegadoWebClient.LegadoChapter> = emptyList(),
)

/**
 * 单书快照的**可移植**形态：书哈希 + 元数据 + 全量目录。
 *
 * 备份包里的 `book.json` 就是它的 JSON（[PrefetchBackup] 写出、恢复时并回快照）。
 * 与 [CachedBookEntry] 的区别是显式带 `bookId`：包的目录名即书哈希，但快照条目里
 * 元数据可能为 null（只有目录没有书对象），不能从 `book.bookUrl` 反推。
 */
data class BookSnapshotEntry(
    val bookId: String = "",
    val book: LegadoWebClient.LegadoBook? = null,
    val chapters: List<LegadoWebClient.LegadoChapter> = emptyList(),
)
