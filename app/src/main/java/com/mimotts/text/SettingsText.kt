package com.mimotts.text

/**
 * 设置相关的全部界面文案：设置主页、存储管理、备份恢复、风格控制、听书背景音、关于。
 *
 * 来源：`com.mimotts.ui.settings.*`（2026-11-26 起按批次迁移）。
 * 迁移只搬位置、不改一个字——标点、「/」、「」、空格都逐字保留。
 * 要改措辞请单独提，别在搬家前后顺手改。
 *
 * 带插值的写成函数而不是 `%1$s` 占位符：本项目不做多语言，
 * 参数顺序在调用处一眼可见比资源表的编号更好读。
 */
object SettingsText {

    // ---- 设置主页 · 页头 ----

    const val pageTitle = "设置"

    /** 顶栏右上角主题按钮：图标显示的是「点下去会变成什么」。 */
    const val themeSwitchToLight = "切换到浅色主题"
    const val themeSwitchToDark = "切换到深色主题"

    // ---- 设置主页 · MiMo API 配置 ----

    const val apiCardTitle = "MiMo API 配置"
    const val apiUrlLabel = "API 地址"
    const val apiSaved = "已保存"
    const val apiSave = "保存设置"

    // ---- 设置主页 · 功能卡片 ----

    const val debugTitle = "调试模式"
    const val debugDescription = "开启后将记录日志并显示调试日志入口"

    const val styleTitle = "风格控制"
    const val styleDescriptionOn = "点击本卡片可进入当前音色控制方案的配置页面"
    const val styleDescriptionOff = "让朗读效果可控，可用于抑制朗读莫名变调、变速"

    const val historyTitle = "段落历史上下文"
    const val historyDescriptionOn = "理论上可让情绪更自然，但模型将可能出现幻读情况"
    const val historyDescriptionOff = "开启后将携带部分段落作为上下文提供给模型"

    const val resultCacheTitle = "合成结果缓存"
    const val resultCacheDescriptionOn = "拖语速滑条将不再重新向MIMO进行请求合成"
    const val resultCacheDescriptionOff = "开启此项将不再进行重新合成，复用同段落旧音频"

    const val bgAudioTitle = "听书背景音"
    const val bgAudioDescriptionOn = "点击本卡片可管理背景音曲目与跟随设置"
    const val bgAudioDescriptionOff = "朗读时叠加白噪音/音乐，可跟随朗读自动起停"

    const val pauseTitle = "段落间隔"
    const val pauseDescription = "调整朗读时的每个段落之间的间隔时长"

    const val contentCacheTitle = "预制正文缓存"

    fun contentCacheDescriptionOn(chapters: Int): String = "自动缓存 $chapters 章正文用于离线预制"

    const val contentCacheDescriptionOff = "自动缓存处于关闭状态，已有的正文缓存会清除"

    /** 数值输入框后的单位。 */
    const val unitChapter = "章"

    // ---- 设置主页 · 二级页入口 ----

    const val storageTitle = "存储占用"
    const val storageDescription = "管理预制音频与缓存的磁盘空间，可按书删除或清空全部"

    const val backupTitle = "备份与恢复"
    const val backupDescription = "导出/导入应用设置与音色库，换机迁移配置"

    const val aboutTitle = "关于"
    const val aboutDescription = "有关软件信息与更新检查、群聊交流"

    // ---- 存储占用页 ----

    const val storageEmptyTitle = "还没有预制内容"
    const val storageEmptyHint = "在书籍章节页开始预制后，这里会按书统计占用"

    /** 台账里查不到书名时的兜底；参数是 bookId 前 8 位。 */
    fun unknownBook(shortId: String): String = "未知书籍 · $shortId"

    /** 抬头右上角的手机可用空间参照。 */
    fun freeSpaceLabel(size: String): String = "手机剩余 $size"

    /** 抬头下方的构成拆分，三个分项名（数值另行拼接）。 */
    const val composeAudio = "音频"
    const val composeCover = "封面"
    const val composeContent = "正文缓存"

    // 明细行元信息片段，调用方用「 · 」连接

    fun bookMetaAudio(chapters: Int): String = "$chapters 章音频"
    fun bookMetaContent(chapters: Int): String = "正文缓存 $chapters 章"
    fun bookMetaCover(size: String): String = "封面 $size"
    fun bookMetaPercent(percent: String): String = "占 $percent"
    const val bookMetaProcessing = "处理中"

    const val clearAllTitle = "清空全部预制音频"
    const val clearAllSubtitle = "删除所有书的音频、封面与正文缓存"

    const val clearContentsTitle = "清空正文缓存"

    fun clearContentsSubtitle(size: String): String = "$size · 不影响已合成音频"

    const val deleteBookDialogTitle = "删除整书预制音频"

    fun deleteBookDialogMessage(name: String): String =
        "将删除《$name》已生成的全部章节音频、封面与正文缓存，任务进度会重置为未预制；之后可在章节页重新预制。"

    const val toastDeleteBookBusy = "该书任务处理中，请先暂停或清除记录"

    const val clearAllDialogMessage =
        "将删除所有书籍的预制音频、封面与正文缓存，任务进度会重置为未预制；删除后对应章节需重新预制。此操作不可撤销。"

    const val toastClearAllBusy = "有处理中的任务，请先暂停或清除记录"

    const val clearContentsDialogMessage =
        "将删除所有书籍已缓存的章节正文；离线预制需要联网重新获取。已合成的预制音频与任务进度不受影响。"

    const val toastContentsCleared = "正文缓存已清空"

    /** 台账抬头的大数字说明。 */
    const val ledgerTitle = "预制书占用"

    fun ledgerBooks(count: Int): String = "$count 本书"
    fun ledgerAudioChapters(count: Int): String = " · $count 章音频"

    /** 各书占用列表的分区标题。 */
    const val sectionBooksTitle = "各书占用"

    fun sectionBookCount(count: Int): String = "$count 本"

    const val cdDeleteBookAudio = "删除该书的预制音频"

    /** 书脊的可访问性描述：书脊上只有竖排书名，点它切换下方明细。 */
    fun cdBookSpine(name: String): String = "查看《$name》的占用明细"

    // ---- 备份与恢复页 · 分流 Tab ----

    /**
     * 恢复结果 Toast 的前缀；[prefetchRestoreResultMessage] 里靠它 `startsWith`/`removePrefix`
     * 把内层结论拆出来拼进外层，改文案时两边一起动。
     */
    const val restoredPrefix = "已恢复"

    const val tabExport = "导出"
    const val tabImport = "导入"

    const val cdExportToFile = "从本机到文件"
    const val cdFileToDevice = "从文件到本机"

    // ---- 备份与恢复页 · 导出 ----

    const val exportTitle = "导出备份"
    const val exportSubtitle = "勾选要带走的内容，保存为一份备份文件"

    const val itemSettingsTitle = "应用设置"
    const val itemSettingsDescription = "API 配置、朗读与合成参数、风格配置、背景音等"

    const val itemVoicesTitle = "音色库"
    const val itemVoicesDescription = "克隆音色，含参考音频与各自风格配置"

    const val itemPrefetchTitle = "预制书"
    const val itemPrefetchDescription = "已预制章节的正文索引与音频，整本动辄数百 MB，默认不勾选"

    const val estimatedSizeLabel = "预计文件大小"
    const val exportButton = "导出到文件"

    const val toastSelectAtLeastOne = "请至少勾选一项"
    const val toastExportBlockedByTask = "预制任务进行中，请先暂停后再导出"

    // ---- 备份与恢复页 · 导入 ----

    const val importTitle = "导入恢复"
    const val importSubtitleFull = "从备份文件恢复，预制书按章合并、已完整章节跳过"
    const val importSubtitleBasic = "从备份文件恢复"

    const val pickFileTitle = "选择备份文件"
    const val pickFileHint = "支持本机导出的 JSON / ZIP 备份文件"

    const val sectionNotesTitle = "备份说明"
    const val exportNoteFull = "普通备份不含预制书音频与日志；勾选「预制书」则导出 ZIP（含音频）"
    const val exportNoteBasic = "备份不含日志与预制的章节音频"
    const val noteBuiltinVoices = "内置音色不随备份导出，恢复端会自动重建"
    const val noteVoiceSelection = "音色选择设置只在对应音色存在（本机或备份内）时生效"

    const val overwriteWarningCard = "恢复会覆盖现有配置，且不可撤销"
    const val overwriteWarningDialog = "恢复将覆盖现有配置，且不可撤销。"
    const val keyWarning = "备份文件包含 API Key（明文），请妥善保管"

    /** 预制书恢复的正文口径提示：三段拼成一段，句间没有空格，原样保留。 */
    const val prefetchMismatchWarning =
        "预制的音频按备份时的正文对齐，书源改过章节会对不上。" +
            "朗读会自动改用实时合成，不会放错内容，但那批预制等于白做。" +
            "恢复后建议先播几章确认。"

    // ---- 备份与恢复页 · 恢复确认 ----

    const val restoreDialogTitle = "恢复备份"
    const val restoreConfirm = "恢复"
    const val toastRestoreBlockedByTask = "预制任务进行中，请先暂停后再恢复"

    // ---- 备份与恢复页 · 体积文案 ----

    const val nothingBackup = "无可备份"

    /** 备份文件的默认文件名前缀，两个重载（json / zip）共用。 */
    const val backupFileNamePrefix = "MiMoTTS备份_"

    const val approxSizeUnder1K = "约 1 KB"

    fun approxSizeKb(kb: Double): String = "约 %.1f KB".format(kb)
    fun approxSizeMb(mb: Double): String = "约 %.2f MB".format(mb)

    const val sizeExcludesContentCache = "（不含正文缓存）"

    // ---- 备份与恢复页 · 读写异常（会随 Toast 弹给用户）----

    const val openExportTargetFailed = "无法打开导出目标"
    const val readSelectedFileFailed = "无法读取所选文件"
    const val rereadBackupFailed = "无法重新读取备份文件"

    fun exportFailed(message: String?): String = "导出失败: $message"
    fun readFailed(message: String?): String = "读取失败: $message"
    fun restoreFailed(message: String?): String = "恢复失败: $message"

    fun exportedWithBookMeta(count: Int): String = "（含 $count 本书目录）"
    fun exportedWithMeta(meta: String): String = "备份已导出$meta"
    const val exported = "备份已导出"

    // ---- 备份与恢复页 · 恢复结果摘要 ----

    const val noRestoreNeeded = "备份内容与本机一致，无需恢复"
    const val noConfigChange = "备份内容与当前配置一致，无需恢复"

    const val sectionFileTitle = "文件"
    const val sectionContentTitle = "应用内容"
    const val unknownTime = "未知时间"
    const val noNewItems = "无新增"

    fun clonedVoiceCount(count: Int): String = "$count 个克隆音色"
    fun appliedSettingsCount(count: Int): String = "$count 项设置"
    fun importedVoicesCount(count: Int): String = "$count 个音色"
    fun skippedSettingsNote(count: Int): String = "；$count 项设置因音色不存在已跳过"
    fun restoreVoicesFailed(count: Int): String = "恢复完成，但 $count 个音色失败（参考音频损坏或超限）"

    fun chapterAudioCount(count: Int): String = "$count 章音频"
    fun importedChapterAudio(count: Int): String = "$count 章预制音频"
    fun bookMetaCount(count: Int): String = "$count 本书目录"
    fun coverCount(count: Int): String = "$count 张封面"
    fun prefetchTaskCount(count: Int): String = "$count 个预制任务"

    fun chaptersSkippedNote(count: Int): String = "$count 章本机已完整，将跳过"
    fun tasksKeptNote(count: Int): String = "保留本机较新的预制任务 $count 个"
    fun taskVoiceMissingNote(count: Int): String = "$count 个任务的音色本机不存在，恢复后需重新选择"

    const val contentCacheFootnote = "正文缓存不在备份包内，恢复后需联网重新生成"

    fun chaptersSkippedSuffix(count: Int): String = "，$count 章本机已完整跳过"
    fun tasksKeptSuffix(count: Int): String = "，保留 $count 个本机较新任务"
    fun voiceMissingSuffix(count: Int): String = "，$count 个任务音色缺失"

    // ---- 风格控制页 ----

    const val sectionControlMode = "控制方式"
    const val sectionScope = "生效范围"

    const val styleModeNatural = "自然语言"
    const val styleModeNaturalTagline = "一句话描述你想要的声音"
    const val styleModeTag = "标签控制"
    const val styleModeTagTagline = "在文本开头注入风格标记"
    const val styleModeDirector = "导演模式"
    const val styleModeDirectorTagline = "像导演一样刻画角色与声线"

    /** 输入卡的方括号标记，也用作全屏编辑对话框标题的一半。 */
    const val markerInstruction = "指令"
    const val markerTag = "标签"

    const val placeholderInstruction = "用轻快上扬的语调朗读，语速稍快，带着压抑不住的激动"
    const val placeholderTag = "温柔"

    const val directorCharacter = "角色"
    const val directorCharacterHint = "身份、性格底色、外形气质与说话习惯"
    const val directorScene = "场景"
    const val directorSceneHint = "此刻发生了什么、和谁说话、情绪处在什么位置"
    const val directorDirection = "指导"
    const val directorDirectionHint = "语速、气息、停顿、重音、共鸣位置、情绪起伏"

    fun cardMarker(marker: String): String = "【$marker】"
    fun editTitle(marker: String): String = "编辑【$marker】"

    const val toastBuiltInStyleRestored = "已恢复内置风格"
    const val cdResetBuiltInStyle = "重置为内置风格"
    const val cdUsageHelp = "使用帮助"
    const val cdFullscreenEdit = "全屏编辑"

    const val globalSwitchOffHint =
        "风格总开关已关闭，下面的配置在朗读时不会生效。请到「设置 → 风格控制」打开总开关。"

    /** 生效范围分段控件的显示名；实际取值仍引用 PerVoiceStyleConfig 的常量。 */
    const val scopeAll = "全部"
    const val scopeHttpOnly = "外部调用"
    const val scopeAppOnly = "应用内"

    // ---- 听书背景音页 ----

    /** 播放顺序的三档显示名（与 PlayMode 枚举一一对应）。 */
    const val playModeSequence = "顺序"
    const val playModeShuffle = "随机"
    const val playModeLoop = "循环"

    /** 来源格在未选任何 App 时的占位。 */
    const val sourceNotSelected = "未选择"

    const val labelSource = "来源"
    const val labelNotificationAccess = "通知使用权"
    const val valueGranted = "已开启"
    const val valueNotGranted = "未开启"
    const val labelPlayOrder = "播放顺序"
    const val labelVolume = "音量"

    const val sectionTracks = "曲目"
    /** 曲目区右上角的导入按钮（备份页的 tabImport 是另一个界面位置的同形词）。 */
    const val trackImport = "导入"

    const val snackFileMissing = "文件不存在"
    fun previewFailed(reason: String): String = "试听失败：$reason"
    fun trackImported(fileName: String): String = "已导入：$fileName"
    const val snackUnsupportedFormat = "文件格式不支持"
    const val snackFileTooLarge = "文件过大，无法导入"
    const val snackImportFailed = "文件导入失败"
    fun trackDeleted(name: String): String = "已删除：$name"

    const val autoPlayHint = "朗读开始自动播放，暂停或停止后静音；只在所选 App 真在播放朗读时出声。"

    const val cdPreview = "试听"
    const val cdStopPreview = "停止试听"

    const val emptyTracksTitle = "还没有音频"
    const val emptyTracksHint = "点上方「导入」添加音频文件"

    const val pickerTitle = "选择阅读 App"
    const val pickerHint = "自动模式只跟随所选 App 的朗读启停，其它应用出声不会触发。"
    const val pickerSearchPlaceholder = "搜索应用名或包名"
    fun pickerClearSelection(currentLabel: String): String = "清除当前选择（$currentLabel）"
    const val pickerNoMatch = "没有匹配的应用"

    // ---- 关于页 ----

    /** 应用名下方的一句话标语。 */
    const val aboutSlogan = "聆听 AI，感受声音的温度"

    const val aboutIntroTitle = "软件介绍"
    const val aboutIntroDescription = "基于小米 MiMo 大模型的语音合成配置工具"

    const val aboutAuthorTitle = "维护者"
    const val aboutAuthorName = "@夜雨扰心弦"

    const val aboutCommunityTitle = "交流"
    const val aboutCommunityDescription = "加入 QQ 群交流反馈"

    const val aboutCopyright = "© 2026 MiMoTTS Contributors"

    /** 版本号芯片右侧图标的无障碍描述。 */
    const val cdCheckUpdate = "检查更新"
    const val checkUpdateFailed = "检查失败，请检查网络"
    const val updateUpToDate = "已是最新版本"
}
