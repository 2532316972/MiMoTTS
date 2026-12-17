package com.mimotts.ui.book

import com.mimotts.core.prefetch.LegadoWebClient
import com.mimotts.core.prefetch.LocalBook
import com.mimotts.core.prefetch.PrefetchChapterStatus
import com.mimotts.core.prefetch.PrefetchGroupNames
import com.mimotts.core.prefetch.PrefetchTask
import com.mimotts.core.prefetch.PrefetchTextProcessor
import com.mimotts.core.prefetch.PrefetchVoiceDefaults
import com.mimotts.data.VoiceClone
import com.mimotts.data.presetVoices
import com.mimotts.text.PrefetchText

/**
 * 预制书界面的**纯逻辑**（无 Compose 依赖，便于单测）。
 *
 * 这里只放「算出来是什么」的规则：展示集合、删除目标、音色选项、音色说明、
 * 进度标签。界面怎么画、点了做什么不在这里。
 *
 * 之前这些函数散在 [PrefetchBookScreen] 这个 2700+ 行的 Compose 文件里，
 * 与组件代码混在一起：改动展示口径要在大文件里翻找，单测也只能整文件编译。
 * 抽到这里后，改口径 = 改一个小文件，回归保护直接跑纯 JVM 单测。
 */

// ---- 展示集合与删除目标 ----

/**
 * 书架网格展示集合：口径随连接状态切换。
 *
 * - **在线**（[connected]）：在线书架 ∪ 本地已预制书——盘上有音频、但已从阅读书架
 *   移除的书仍要能打开（离线派生的条目 `bookUrl` 就是 bookId 哈希，
 *   [PrefetchTextProcessor.safeDirName] 对其幂等，章节缓存照样对得上）；
 * - **未连接**：只保留**盘上确有预制内容**的书（`localLibrary` 里有键 = 至少有一条
 *   有效预制段落）。书架快照里一个段落都没预制的书不属于「本地已有」——否则离线视图
 *   会把整本书架冒充成本机内容，点进去还只能看到连接错误。
 *
 * 两态都优先用在线书架的元数据（封面 URL、总章数更准）；书架快照里没有这本书时，
 * 才拿本地预制索引兜底一份占位元数据。
 */
internal fun resolveDisplayBooks(
    books: List<LegadoWebClient.LegadoBook>,
    localLibrary: Map<String, LocalBook>,
    connected: Boolean,
): List<LegadoWebClient.LegadoBook> {
    val merged = LinkedHashMap<String, LegadoWebClient.LegadoBook>()
    // 在线书架先入：同一本书两边都有时保留书架那份
    books.forEach { merged[PrefetchTextProcessor.safeDirName(it.bookUrl)] = it }
    localLibrary.values.forEach { local ->
        if (!merged.containsKey(local.bookId)) {
            merged[local.bookId] = LegadoWebClient.LegadoBook(
                name = local.bookName,
                author = "",
                bookUrl = local.bookId,
                coverUrl = "",
                totalChapterNum = local.chapters.size,
                durChapterIndex = 0,
                durChapterTitle = "",
            )
        }
    }
    // 未连接：剔掉「在书架快照里、但盘上没有任何预制音频」的书
    return if (connected) {
        merged.values.toList()
    } else {
        merged.filterKeys { it in localLibrary }.values.toList()
    }
}

/**
 * 「盘上真有音频」的章节集合 = 完整章（在线 `completedIds` ∪ 离线派生 `localCompletedIds`）∪ 半成品章。
 *
 * **半成品章必须算进来**：它盘上确实有音频，`deleteChapterAudio` 也删得动（只在任务处理中才拒绝）。
 * 早期口径把「有音频」等同于「音频齐全」，结果「预制到一半暂停」的章（例如 49/50）永远选不中、
 * 删不掉——而它恰恰是最该删的：占着磁盘又听不完整。真机上表现为勾了 10 章、左下角不显示
 * 「已选 N 章」、删除按钮一直是灰的。
 *
 * 真正要排除的是「只有 index.json 条目、一段有效音频都没有」的章：它们根本不在
 * `localLibrary` 里（查表索引对零有效段落直接不收录），勾上也删不动。
 */
internal fun chaptersWithAudioIds(
    completedIds: Set<String>,
    localCompletedIds: Set<String>,
    partialChapterIds: Set<String>,
): Set<String> = completedIds + localCompletedIds + partialChapterIds

/**
 * 批量删除的有效目标：勾选 ∩ 「盘上真有音频的章节」（见 [chaptersWithAudioIds]）。
 *
 * 计数必须只算删得动的，否则用户会以为「点了没反应」。
 * 离线/在线共用同一口径：删除动作本身与连接状态无关。
 */
internal fun prefetchDeleteTargets(
    selected: Set<String>,
    chaptersWithAudio: Set<String>,
): Set<String> = selected intersect chaptersWithAudio

// ---- 章节目录坏数据防御 ----

/**
 * 章节目录去重：按 [LegadoWebClient.LegadoChapter.url] 保首次出现。
 *
 * 为什么必须去重：章节页 LazyColumn 以 `url` 为 key（[PrefetchBookScreen] 的
 * itemsIndexed），同一份目录里只要混进两条相同 url，Compose 直接抛
 * 「key was already used」崩溃——用户感知是「这本书一点开就闪退，再也进不去」。
 * 重复 url 的来源是阅读侧书源/目录数据损坏（真机踩过），属于坏数据而非业务诉求，
 * 这里保首次出现即可（同一 url 的两条章节本来就指向同一个正文）。
 *
 * 放在纯逻辑层而不是 UI：`fetchChapters` 与离线快照两条路径都要过滤，
 * 且需要单测锁住口径。
 */
internal fun dedupeChaptersByUrl(
    chapters: List<LegadoWebClient.LegadoChapter>,
): List<LegadoWebClient.LegadoChapter> =
    if (chapters.size < 2) {
        chapters
    } else {
        buildList {
            val seen = HashSet<String>(chapters.size)
            chapters.forEach { chapter ->
                if (seen.add(chapter.url)) add(chapter)
            }
        }
    }

// ---- 书架筛选（分类 + 搜索） ----

/**
 * 书架顶部的分类筛选项。
 *
 * [bitIndex] 为 null 的是「全部」与「未分类」两个固定项；其余每项对应一个**实际出现在
 * 当前书架里的分组位**——空分组不出 chip，避免书架里冒出用户早就不用的分类。
 */
internal data class ShelfGroupFilter(
    /** 分组位下标；null = 「全部」或「未分类」 */
    val bitIndex: Int? = null,
    val label: String,
    /** 命中该筛选的书本数（chip 上显示，让用户知道筛完还剩几本） */
    val count: Int,
    /** 「全部」项：不做任何过滤 */
    val all: Boolean = false,
)

/**
 * 构建分类筛选 chip 列表（纯函数，便于单测）。
 *
 * 顺序固定：**全部 → 未分类 → 各分类（按位下标升序）**。「全部」恒存在（书架非空时），
 * 「未分类」只在真有 `group == 0` 的书时出现——一本都没有还留个空 chip 只会让人误点。
 *
 * 分组名走 [PrefetchGroupNames.labelOf]：用户命名过就用名字，否则是「分类 N」。
 */
internal fun buildShelfGroupFilters(
    books: List<LegadoWebClient.LegadoBook>,
    names: Map<Int, String>,
): List<ShelfGroupFilter> {
    if (books.isEmpty()) return emptyList()
    val countsByBit = mutableMapOf<Int, Int>()
    var ungrouped = 0
    books.forEach { book ->
        val bits = PrefetchGroupNames.bitIndices(book.group)
        if (bits.isEmpty()) ungrouped++ else bits.forEach { countsByBit[it] = (countsByBit[it] ?: 0) + 1 }
    }
    return buildList {
        add(ShelfGroupFilter(bitIndex = null, label = PrefetchText.groupAll, count = books.size, all = true))
        if (ungrouped > 0) add(ShelfGroupFilter(bitIndex = null, label = PrefetchText.groupUngrouped, count = ungrouped))
        countsByBit.entries.sortedBy { it.key }.forEach { (bit, count) ->
            add(
                ShelfGroupFilter(
                    bitIndex = bit,
                    label = PrefetchGroupNames.labelOf(bit, names),
                    count = count,
                )
            )
        }
    }
}

/**
 * 按分类筛选书目（纯函数）。
 *
 * - [filter] 为 null / 「全部」项：原样返回；
 * - 「未分类」项（`bitIndex == null` 且非全部）：只留 `group == 0` 的书；
 * - 具体分类：位掩码包含该位即命中——**一本书可以同时出现在多个分类下**，
 *   这正是阅读用位掩码而不是单一 id 的含义。
 */
internal fun filterBooksByGroup(
    books: List<LegadoWebClient.LegadoBook>,
    filter: ShelfGroupFilter?,
): List<LegadoWebClient.LegadoBook> = when {
    filter == null || filter.all -> books
    filter.bitIndex == null -> books.filter { it.group <= 0L }
    else -> books.filter { it.group and (1L shl filter.bitIndex) != 0L }
}

/**
 * 按关键词搜索书目（纯函数）：书名或作者包含关键词即命中，大小写不敏感。
 *
 * 关键词空白（含只有空格）时原样返回——搜索框清空必须立刻回到完整列表，
 * 而不是筛出「所有书名里不含空字符串的书」这种空操作。
 */
internal fun searchBooks(
    books: List<LegadoWebClient.LegadoBook>,
    keyword: String,
): List<LegadoWebClient.LegadoBook> {
    val query = keyword.trim()
    if (query.isEmpty()) return books
    return books.filter {
        it.name.contains(query, ignoreCase = true) || it.author.contains(query, ignoreCase = true)
    }
}

// ---- 音色 ----

/** 音色可选项（预置或克隆，由所属分组标签区分） */
internal data class VoiceOption(val id: String, val name: String, val subtitle: String)

/** 音色分组标签：预置音色 / 克隆音色 */
internal enum class VoiceGroupTab(val title: String) {
    PRESET(PrefetchText.voiceTabPreset),
    CLONE(PrefetchText.voiceTabClone),
}

/** 预置音色中作为预制默认值的音色 id（不存在时退回预置首项），与 core 同源 */
internal const val PREFETCH_DEFAULT_VOICE_ID = PrefetchVoiceDefaults.VOICE_ID

/**
 * 预制音色的当前取值（纯函数，便于单测）。
 *
 * 设置项为空（首次使用 / 旧用户存量）时给出默认音色，只作为**界面当前值**参与勾选与展示，
 * 不写盘——用户点选后才固化为自己的选择。
 *
 * 默认值取自 core 的 [PrefetchVoiceDefaults]，与
 * [com.mimotts.core.prefetch.PrefetchBookManager.effectiveVoice]（任务创建 / 查表过滤 /
 * 回退合成）**同一个来源**：音色烧进音频，界面显示的音色必须就是实际请求的音色，
 * 否则会出现「窗口显示冰糖、请求发的是别的音色」而用户无从察觉。
 */
internal fun resolvePrefetchVoice(savedVoice: String): String =
    savedVoice.ifBlank { PrefetchVoiceDefaults.resolvedVoiceId }

/**
 * 构建某个分组标签下的音色选项（纯函数，便于单测）。
 *
 * 不再提供「跟随应用音色」项——音色会烧进音频，让用户明确指定一个具体音色，
 * 避免「跟随」与「跟随目标本身」同时打勾的歧义。
 */
internal fun buildVoiceOptions(tab: VoiceGroupTab, clones: List<VoiceClone>): List<VoiceOption> =
    when (tab) {
        VoiceGroupTab.PRESET -> presetVoices.map { VoiceOption(it.id, it.displayName, it.subtitle) }
        VoiceGroupTab.CLONE -> clones.map {
            VoiceOption(it.id, it.name, if (it.builtIn) PrefetchText.voiceSubtitleBuiltIn else PrefetchText.voiceTabClone)
        }
    }

/**
 * 当前音色所属的分组标签（纯函数，便于单测）。
 *
 * 弹窗打开时默认停在这一组，避免用户看不到「已勾了谁」。
 * 设置指向已被删除的克隆音色时退回预置组，否则弹窗会停在一个空列表里。
 */
internal fun voiceGroupTabOf(voiceId: String, clones: List<VoiceClone>): VoiceGroupTab =
    if (clones.any { it.id == voiceId }) VoiceGroupTab.CLONE else VoiceGroupTab.PRESET

/**
 * 音色名列表的收敛显示：1~2 个全列（" / " 连接），3 个起一律「多种」（用户指定口径——
 * 音色名拼在一起在 104dp 徽标里几乎必然截断，索性不列）。弹窗文案共用同一函数，
 * 两处口径一致。
 *
 * **每个名字先各自收敛**（超长名截到 4 字加省略号）：徽标只有 104dp 宽，
 * 长名吃满宽度会把第二个名字挤没，看起来就像只有一个音色——两个名字都得露脸。
 */
internal fun summarizeVoiceNames(
    voiceIds: List<String>,
    nameOf: (String) -> String,
): String {
    val names = voiceIds.filter { it.isNotBlank() }.map(nameOf).filter { it.isNotBlank() }.distinct()
    return when {
        names.isEmpty() -> ""
        names.size <= 2 -> names.joinToString(" / ") { truncateVoiceName(it) }
        else -> PrefetchText.voiceMany
    }
}

/**
 * 音色名收敛：超过 4 个字就截到 4 字加省略号。
 *
 * 恰好 4 字（含 4 字）不截——短名不该被无谓地加省略号。
 */
private fun truncateVoiceName(name: String): String =
    if (name.length <= VOICE_NAME_MAX_LENGTH) name
    else name.take(VOICE_NAME_MAX_LENGTH) + "…"

/** 音色名在徽标里的最大字数（超出截断加省略号） */
private const val VOICE_NAME_MAX_LENGTH = 4

/**
 * 旧音色章：盘上已有完整音频（[completedIds] 里的章），但固化音色与当前生效音色不同
 * （音色烧进音频，换音色后这些章仍是旧声音）。
 *
 * 这些章节的音频照旧会被查表命中播放（[com.mimotts.core.prefetch.PrefetchBookManager.lookupSegment]
 * 未命中时放开音色回退匹配），所以**不能删、也不必重做**——只需要在 UI 上标出「这一章
 * 是谁的声音」，并在开始预制前问一句「保留还是重新预制」。
 *
 * 音色为空串 / 索引里没有的章不挑出来：无从判断就不打扰用户。
 */
internal fun staleVoiceChapterIds(
    completedIds: Set<String>,
    chapterVoices: Map<String, String>,
    effectiveVoice: String,
): Set<String> = completedIds.filterTo(mutableSetOf()) { chapterId ->
    val voice = chapterVoices[chapterId]
    !voice.isNullOrBlank() && voice != effectiveVoice
}

/**
 * 本次勾选章里的旧音色章 = 全书旧音色章 ∩ 当前勾选章。
 *
 * 「保留 / 重新预制」只作用于本次任务要处理的勾选章（startAction 的 refs 来自
 * selectedIds），所以弹窗判定必须按勾选章。不能拿全书旧音色章去打扰用户：
 * 否则选中章明明没有旧音色，却弹出「有旧音色的章节」，还配一句「0 章是冰糖旧音色」
 * 这种自相矛盾的话（真机 bug）。
 */
internal fun selectedStaleVoiceIds(
    selectedIds: Set<String>,
    completedIds: Set<String>,
    chapterVoices: Map<String, String>,
    effectiveVoice: String,
): Set<String> = staleVoiceChapterIds(completedIds, chapterVoices, effectiveVoice)
    .intersect(selectedIds)

/**
 * 本地预制内容的音色说明（纯函数）：单个音色时报名字，多个必须标「混音色」。
 * 换音色后保留旧音色会让同一本书里存在两种音色，只说其中一个就是在骗人
 * ——用户听到的不是他选的那个（尤其是他当时是自建克隆）。
 */
internal fun prefetchVoiceSummary(
    voiceIds: List<String>,
    nameOf: (String) -> String,
): String? = when {
    voiceIds.isEmpty() -> null
    voiceIds.size == 1 -> PrefetchText.voiceSummarySingle(nameOf(voiceIds.first()))
    else -> PrefetchText.voiceSummaryMixed(voiceIds.joinToString(" / ") { nameOf(it) })
}

/**
 * 半成品章节的进度标签（纯函数）：只在「已经有一段以上、但盘上还不齐」时返回，例如 `49/50`。
 *
 * 为什么需要它：「已预制」徽标的判据是**盘上音频齐全**，而预制中途暂停、磁盘被系统清理
 * 都会留下「几十段在盘上、就差一段」的章节。这类章节以前既没有徽标、页头进度环也算 0 章，
 * 用户看到的结论是「这一章根本没预制过」——比原来那句「已预制」更离谱。章节行只有一个
 * 徽标位，所以半成品只报数字，音色放 contentDescription。
 */
internal fun partialPrefetchLabel(completedSegments: Int, totalSegments: Int): String? =
    if (totalSegments > 0 && completedSegments in 1 until totalSegments) {
        "$completedSegments/$totalSegments"
    } else {
        null
    }

// ---- 预制前存储预估 ----

/**
 * 本次真正会新合成的「等效章数」，供 [com.mimotts.core.prefetch.PrefetchStorageEstimate] 乘默认章字数。
 *
 * 口径必须回答「还要新占多少」而不是「所选章节一共多大」：
 * - 盘上已完整预制的章不会再合成（startTask 的断点续传会跳过），计 0；
 * - 半成品章只补缺的段，按剩余段数比例折算（例如 40/50 段只剩 20%）；
 * - 没有索引进度的章按整章 1.0 保守估算。
 *
 * @param partialSegments 章 id → (completedSegments to totalSegments)；应为所选章里
 * 本地索引或活动任务已知的部分进度。完整章放进来也不会被重复计算（先按完成集合过滤）。
 */
internal fun pendingStorageChapterUnits(
    selectedIds: Set<String>,
    completedIds: Set<String>,
    localCompletedIds: Set<String>,
    partialSegments: Map<String, Pair<Int, Int>>,
): Double {
    if (selectedIds.isEmpty()) return 0.0
    var units = 0.0
    selectedIds.forEach { chapterId ->
        if (chapterId in completedIds || chapterId in localCompletedIds) return@forEach
        val progress = partialSegments[chapterId]
        units += if (progress != null && progress.second > 0) {
            val remaining = (progress.second - progress.first).coerceIn(0, progress.second)
            remaining.toDouble() / progress.second
        } else {
            1.0
        }
    }
    return units
}

// ---- 任务条的失败摘要 ----

/**
 * 任务条副行的「段失败」摘要（纯函数）：PARTIAL/FAILED 任务把「哪些章没做完、为什么」
 * 收成一句文案，没有失败原因时返回 null（调用方退回通用文案）。
 *
 * 为什么需要它：章末未完成时 [com.mimotts.core.prefetch.PrefetchBookManager] 会把
 * 「N 段合成失败（原因）」写进章节状态 `error`，但任务条此前只显示「部分完成 · 断点已保留」
 * ——用户只看得到数字（101/108），不知道为什么。这里把原因接出来：
 * 一章失败就点名章节，多章失败报章数并取第一条原因做样本（副行只有两行宽，全列必截断）。
 */
internal fun unfinishedChapterFailureNote(task: PrefetchTask): String? {
    val failed = task.chapters.filter {
        it.status != PrefetchChapterStatus.COMPLETED && !it.error.isNullOrBlank()
    }
    return when {
        failed.isEmpty() -> null
        failed.size == 1 -> PrefetchText.failedChapterNote(failed[0].chapterTitle, failed[0].error.orEmpty())
        else -> PrefetchText.failedChaptersNote(failed.size, failed[0].error.orEmpty())
    }
}
