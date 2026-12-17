package com.mimotts.text

/**
 * 预制书相关的全部界面文案：预制书主页、章节选择页、任务卡、弹窗、Toast。
 *
 * 来源：[com.mimotts.ui.book.PrefetchBookScreen]（2026-11-26 批次 1 迁移）。
 * 迁移只搬位置、不改一个字——全角空格（`　`）、`·` 分隔、`「」` 引号、
 * 行尾标点都逐字保留。要改措辞请单独提，别在搬家前后顺手改。
 *
 * 带插值的写成函数而不是 `%1$s` 占位符：本项目不做多语言，
 * 参数顺序在调用处一眼可见比资源表的编号更好读。
 *
 * 不在这里的：「连接阅读 Web 服务失败」「响应不是有效 JSON」这类
 * 与 [com.mimotts.core.prefetch.LegadoWebClient] 抛出的 message 做字符串比对的判断键，
 * 以及导入配置 JSON 里的 `"name": "MiMoTTS-预制"` —— 它们不是文案，改了会让逻辑失效。
 */
object PrefetchText {

    // ---- 引导占位书（只在引导演示里出现，不是真书）----

    /** 引导占位书的假章节标题；`　` 是全角空格，与阅读侧的标题样式一致。 */
    fun guidePlaceholderChapterTitle(number: Int): String = "第 $number 章　潮汐来信"

    const val guidePlaceholderBookName = "潮汐来信"
    const val guidePlaceholderBookAuthor = "林川"

    // ---- 页头 ----

    const val pageTitle = "预制书"
    const val pageSubtitle = "提前完成书籍音频合成过程"

    // ---- 连接状态胶囊 ----

    const val statusConnecting = "连接中"
    const val statusConnected = "已连接"
    const val statusLocal = "本地"
    const val statusDisconnected = "未连接"

    // ---- 连接失败 / 响应异常（由错误原文映射而来）----

    const val connectFailedTitle = "连不上阅读（127.0.0.1:1122）"
    const val connectFailedHint = "请确认已安装并打开阅读 APP，且阅读内已开启「我的 → Web 服务」"
    const val responseErrorTitle = "阅读 Web 服务响应异常"
    const val responseErrorHint = "请在阅读 APP 内重新开关一次 Web 服务后重试"

    /** 任务正在收尾时点操作按钮的 Toast。 */
    const val taskFinishing = "任务正在收尾，请稍候再点一次"

    /** 离线续跑被拦下：剩余章节没有正文缓存，必须联网。 */
    const val offlineResumeNeedConnection =
        "未连接阅读 Web 服务，剩余章节需要联网获取正文；" +
            "请在阅读内开启「我的 → Web 服务」后重试"

    // ---- 连接详情弹窗 ----

    /** 注意：文案与条件看着是反的（`connected` 时显示这一段），但这是原样保留的现有行为。 */
    const val dialogTitleNotConnected = "未连接阅读"
    const val dialogTitleLocalContent = "本地内容"

    const val connectDialogHintOnline =
        "书架来自阅读 APP 的 Web 服务（127.0.0.1:1122）。请确认已打开阅读，" +
            "且在阅读内开启「我的 → Web 服务」，然后点「重新连接」。"

    const val connectDialogHintLocal =
        "阅读当前未连接，展示的是本机已预制的内容。" +
            "预制新章节需要阅读的 Web 服务在线；有正文缓存的章离线也能预制。"

    // ---- 未连接面板 ----

    const val connectPanelTitle = "连接阅读 Web 服务"
    const val connectPanelSubtitle = "在阅读的「我的」页开启 Web 服务获取你的书架列表"

    const val connectStep1 = "阅读APP与本软件需在同一手机中运行"
    const val connectStep2 = "打开阅读APP，进入「我的」开启「Web 服务」"
    const val connectStep3 = "回到这里，点右上角的刷新图标，还是连接不上可尝试将阅读APP挂小窗口"

    /** 「书 → 声波」图形的无障碍描述。 */
    const val cdBookWave = "翻开的书，升起声波"

    // ---- 任务卡 ----

    /** 章序号（1-based）。 */
    fun chapterIndex(current: Int): String = "第 ${current + 1} 章"

    /** 进度读数后面那个「/N 章」。 */
    fun chapterTotal(total: Int): String = "/$total 章"

    fun retryingWithError(chapterTitle: String, error: String): String =
        "正在补跑 · $chapterTitle · $error"

    fun synthesizingWithEta(chapterTitle: String, eta: String): String =
        "正在合成 · $chapterTitle · 约剩 $eta"

    fun synthesizing(chapterTitle: String): String = "正在合成 · $chapterTitle"

    /** 阅读断开时追加在进度副行后面的提示。 */
    fun disconnectedSuffix(base: String): String = "$base · 阅读已断开，缺正文的章会暂停"

    const val pausedOffline = "已暂停，未连接阅读，连接后可继续"
    const val paused = "已暂停，随时可继续"

    fun partialWithNote(note: String): String = "部分完成 · $note · 可继续补完"

    const val partialOffline = "部分完成，未连接阅读，连接后可继续"
    const val partial = "部分完成，可继续补完"

    fun failedWithNote(note: String): String = "上次没跑完 · $note · 可继续重试"

    const val failedOffline = "上次没跑完，未连接阅读，有正文缓存的章可离线重试"
    const val failed = "上次没跑完，可继续重试"

    const val goConnect = "去连接"
    const val goSettings = "去设置"

    const val cdPausePrefetch = "暂停预制"
    const val cdResumePrefetch = "继续预制"
    const val cdClearTask = "清除任务记录（音频保留）"

    // ---- 一键导入阅读 ----

    const val cannotOpenLegado = "无法唤起阅读APP"
    const val importConfigClipLabel = "TTS预制配置"
    const val importConfigCopied = "预制引擎配置已复制"
    const val cdImportConfig = "一键导入：把预制引擎配置送进阅读"

    // ---- 封面 / 统计 ----

    fun bookCover(bookName: String): String = "《$bookName》封面"

    fun pausedAt(chapterTitle: String): String = "已暂停 · $chapterTitle"

    /** 「已预制 」+ 滚动数字 + 「 章」：两头空格是原有排版，分开两截保留。 */
    const val statsPrefix = "已预制 "
    const val statsChapterSuffix = " 章"

    fun progressRingLabel(completed: Int, total: Int, percent: Int): String =
        "已预制 $completed / $total 章，$percent%"

    /** 段级进度里「还在跑」的占位词。 */
    const val synthesizingShort = "合成中"

    const val chaptersLoadFailed = "获取章节失败"

    // ---- 章节选择页 ----

    const val pickerHintOffline = "离线：可浏览全部章节，删除已预制的章节，预制新章节需连接阅读 Web 服务。"
    const val pickerHintOnline = "已连接阅读 Web 服务"

    const val emptyToc = "目录为空（阅读侧刷新目录失败会清空目录），请回到阅读打开这本书刷新后再试。"

    fun partialToc(got: Int, total: Int): String =
        "目录只拿到 $got / $total 章（阅读 Web 服务没返回完整目录），可能少选前面的章节。"

    const val reloadToc = "重新拉取"

    const val selectExisting = "全选已有"
    const val wholeBook = "整本"

    fun selectedCount(count: Int): String = "已选 $count 章"

    const val jumpToChapter = "跳到某章"

    /** 音色选择器的无障碍描述，同时也是音色弹窗的标题。 */
    const val selectPrefetchVoice = "选择预制音色"

    const val startPrefetch = "开始预制"
    const val updateTask = "更新任务"

    const val rangeHint = "点结尾章节完成成段选择"

    const val voiceBurnNotice = "音色会烧进音频里：改完只影响之后新合成的章节。" +
        "已有旧音色章节仍能照旧播放，下次点「开始预制」时会先问你是保留还是整章重做。"

    // ---- 换音色确认弹窗 ----

    const val staleVoiceTitle = "有旧音色的章节"

    fun staleVoiceSummary(staleCount: Int, voiceNames: String): String = "「$staleCount 章」是「$voiceNames」旧音色"

    fun stalePending(pending: Int): String = "另 $pending 章还没预制，两种选择都会补做"

    /** 行首 `\n` 是原有的空行占位，保留。 */
    const val staleDoneNote = "\n已完成的内容需要「重新预制」才会换成当前选择的音色"

    const val regenerate = "重新预制"
    const val keepOldVoice = "保留旧音色"

    // ---- 开始确认弹窗 ----

    const val startConfirmTitle = "确认开始预制"

    fun startConfirmMessage(
        selectedCount: Int,
        estimateAll: String?,
        batchSize: Int,
        estimateBatch: String?,
    ): String =
        "已选择 $selectedCount 章，按当前速度预计约需 ${estimateAll ?: "数小时"}" +
            "（每章约数分钟，视音色与网络而定）。\n\n" +
            "可以先做前 $batchSize 章" +
            (estimateBatch?.let { "（约 $it）" } ?: "") +
            "，听过效果满意再继续；\n\n" +
            "预制在前台服务里跑：可以锁屏、切到别的应用，进度和断点都不会丢，" +
            "随时能在本页暂停/继续。"

    const val startAll = "全部开始"

    fun startFirstBatch(batchSize: Int): String = "先做前 $batchSize 章"

    // ---- 存储预估 ----

    /** 预制前体积写法：KB 向上取整、MB 取整、GB 两位小数（与存储管理页同一量级口径）。 */
    fun formatStorage(bytes: Long): String {
        if (bytes <= 0) return "0 KB"
        val kb = 1024L
        val mb = kb * 1024
        val gb = mb * 1024
        return when {
            bytes < mb -> "${(bytes + kb - 1) / kb} KB"
            bytes < gb -> "${bytes / mb} MB"
            else -> String.format(java.util.Locale.ROOT, "%.2f GB", bytes.toDouble() / gb)
        }
    }

    fun storageEstimateOnly(bytes: Long): String = "预计新增约 ${formatStorage(bytes)}"

    fun storageSummary(bytes: Long, freeBytes: Long): String =
        "预计新增约 ${formatStorage(bytes)} · 设备剩余 ${formatStorage(freeBytes)}"

    fun storageInsufficient(bytes: Long, freeBytes: Long): String =
        "预计新增约 ${formatStorage(bytes)}，超过设备剩余 ${formatStorage(freeBytes)}"

    const val storageNoExtra = "所选章节均已预制，无需新增存储"

    const val storageEstimateNote = "按每章约 3000 字估算，实际以生成为准"

    // ---- 跳章弹窗 ----

    const val jumpDialogTitle = "跳到章"

    fun jumpFieldLabel(totalChapters: Int): String = "章号（1 - $totalChapters）"

    fun readingProgress(chapter: Int): String = "阅读进度：第 $chapter 章"

    const val jump = "跳转"

    // ---- 删除弹窗 ----

    const val deleteDialogTitle = "删除预制音频"

    fun deleteMessageOffline(bookName: String, count: Int): String =
        "将删除《$bookName》这 $count 章的预制音频。\n" +
            "未连接阅读，有正文缓存的章仍可离线重新预制。"

    fun deleteMessage(bookName: String, count: Int): String =
        "将删除《$bookName》这 $count 章的预制音频。\n" +
            "删除后可重新预制。"

    // ---- 章节行 ----

    const val cdClearRangeStart = "取消起点标记"
    const val rangeStart = "起点"

    /** 完整章没有记录音色时的徽标（有记录时显示音色名）。 */
    const val badgePrefetched = "已预制"

    fun cdChapterProcessing(progress: String): String = "本章正在合成，已完成 $progress 段"

    const val chapterVoicePrefix = "本章音色："
    const val voiceNotRecorded = "未记录"
    const val chapterSegmentsPrefix = "本章已预制段数："

    // ---- 更新标记 ----

    const val markQueued = "在预制任务队列中等待"
    const val markAdded = "本次更新新增预制这一章"
    const val markRemoved = "本次更新取消这一章的预制"

    // ---- Toast ----

    fun prefetchStarted(bookName: String): String = "已开始预制《$bookName》"
    const val startFailed = "启动失败"
    const val deleteBlockedByTask = "该书任务处理中，请先暂停后再删除"

    fun deletedChapters(count: Int): String = "已删除 $count 章预制音频"

    // ---- 空态 ----

    fun emptyNoMatch(keyword: String): String = "没有匹配「$keyword」的书"
    const val emptyNoBooksInGroup = "这个分类下还没有书"
    const val emptyShelf = "书架是空的"

    const val emptyHintBoth = "换个关键词，或点下面的按钮清除筛选"
    const val emptyHintKeyword = "试试书名或作者里的别的字"
    const val emptyHintGroup = "在阅读 APP 里给书改分类，或切到「全部」"
    const val emptyHintShelf = "去阅读 APP 里添加书籍，或稍后刷新"

    const val clearFilter = "清除筛选"

    // ---- 搜索 ----

    const val searchPlaceholder = "搜索书名或作者"
    const val cdClearSearch = "清空搜索"

    // ---- 分类重命名弹窗 ----

    const val renameGroupTitle = "给分类起个名"
    const val groupNameLabel = "分类名称"

    fun renameGroupHint(defaultLabel: String): String =
        "阅读 APP 里的分组名拿不到（它没开放这个接口），" +
            "这里起的名字只保存在本机，用来给书架分类筛选显示。留空则显示「$defaultLabel」。"

    // ---- 书架分类筛选 ----

    /** 分类筛选的第一项。 */
    const val groupAll = "全部"

    /** 阅读侧没给分类的书汇总成的一组。 */
    const val groupUngrouped = "未分类"

    // ---- 音色选择（预制书） ----

    /** 音色弹窗的两个分组；克隆这一组也是克隆音色的副标题。 */
    const val voiceTabPreset = "预置音色"
    const val voiceTabClone = "克隆音色"

    /** 随包提供的内置克隆音色，副标题用来区别于用户自建。 */
    const val voiceSubtitleBuiltIn = "内置音色"

    /** 徽标一行放不下三个以上音色名时的收敛说法。 */
    const val voiceMany = "多种"

    fun voiceSummarySingle(name: String): String = "预制音色：$name"

    fun voiceSummaryMixed(names: String): String = "预制音色：$names（混音色）"

    /** 预制默认音色的角标。 */
    const val voiceDefaultBadge = "默认"
    const val cdVoiceSelected = "已选中"

    fun voiceEmptyInGroup(tabTitle: String): String = "还没有$tabTitle"
    const val voiceEmptyHint = "可在「设置 → 克隆音色库」录制或导入"

    /** 头像字：预置音色没有配置时的兜底。 */
    const val voiceAvatarFallback = "音"

    // ---- 任务条与章节失败原因（core/prefetch 透到界面） ----

    const val rejectTaskRunning = "已有预制任务进行中"
    const val rejectNoChapters = "未选择任何章节"
    const val rejectAllCompleted = "所选章节均已预制完成，无需重复预制"

    fun voiceMissing(voiceId: String): String = "预制音色不存在或已删除：$voiceId，请重新选择音色"

    fun voiceRemoved(voiceId: String): String = "预制音色已删除：$voiceId，请重新选择音色"

    const val abortOffline = "未连接阅读 Web 服务，无法获取章节正文"

    fun taskAborted(detail: String): String = "任务异常中止：$detail"

    fun failedChapterNote(chapterTitle: String, error: String): String = "$chapterTitle $error"

    fun failedChaptersNote(count: Int, firstError: String): String = "$count 章有失败段（$firstError）"

    fun segmentRetryNote(failed: Int, round: Int, maxRounds: Int): String =
        "$failed 段合成失败，第 $round/$maxRounds 轮补跑中"

    fun chapterFailedNote(failed: Int, firstError: String): String = "$failed 段合成失败（$firstError）"

    fun synthesizeRejected(reason: String): String = "策略性拒绝: $reason"

    const val synthesizeFailed = "合成失败"
    const val chapterFailed = "章节处理失败"
    const val contentRejected = "内容审核拒绝"
    const val segmentSkippedRealtime = "实时朗读持续占用，本段已跳过（可稍后续跑）"
    const val mp3EncodeFailed = "MP3 编码失败"

    /** 正文切段后一个段落都没有：写进章节失败原因。 */
    const val chapterEmptySegments = "章节分段后为空"
}
