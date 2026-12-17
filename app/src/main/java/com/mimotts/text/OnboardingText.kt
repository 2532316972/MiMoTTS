package com.mimotts.text

/** 引导页（欢迎 / 权限 / 后台运行 / API Key）+ 引导步骤的界面文案。 */
object OnboardingText {

    // ---- 公共 ----

    const val back = "上一步"
    fun skipConfirm(countdown: Int) = "确认 ($countdown)"
    const val confirm = "确认"

    // ---- 第 1 页 · 欢迎 ----

    const val appIcon = "MiMoTTS 图标"
    const val intro = "基于小米 MiMo 大模型的语音合成配置工具\n为阅读 APP 提供 AI 朗读能力"
    const val startSetup = "开始设置"
    const val next = "下一步"
    const val switchToLight = "切换到浅色主题"
    const val switchToDark = "切换到深色主题"

    // ---- 第 2 页 · 权限一览 ----

    const val permissionTitle = "权限申请"
    const val permissionSubtitle = "以下权限为应用正常运行所必需\n请逐一授权后继续"
    const val notificationPermission = "通知权限"
    const val notificationPermissionDesc = "维持前台服务运行，保证朗读不中断"
    const val overlayPermission = "悬浮窗权限"
    const val overlayPermissionDesc = "日志悬浮窗显示所需"
    const val granted = "已授权"
    const val grant = "授权"
    const val grantAll = "授予权限"

    // ---- 第 3 页 · 后台运行设置 ----

    const val backgroundTitle = "后台运行设置"
    const val backgroundSubtitle = "阅读中途退出后朗读易被系统中断\n允许本应用后台运行可显著改善"
    const val batteryItemTitle = "后台优化"
    const val batteryItemDesc = "为软件将耗电管理设为「无限制」"
    const val batteryGranted = "已开启"
    const val batteryAction = "去开启"
    const val batteryMissingHint = "请先在上方开启电池优化，或选择跳过"
    const val skipForNow = "跳过，稍后设置"

    const val skipDialogTitle = "跳过设置"
    const val skipDialogBody =
        "未开启电池优化，后台朗读可能被系统中断，将遇到无法播放或播放过程中报错暂停的问题。你确定吗？"

    // ---- 第 4 页 · 配置 API Key ----

    const val apiKeyTitle = "配置 API Key"
    const val apiKeySubtitle = "填入 MiMo API Key 后应用才能合成语音\n也可跳过，稍后在设置中配置"
    const val apiUrlLabel = "API 地址"
    const val saveAndStart = "保存并开始使用"
    const val apiKeyEmptyHint = "API Key 为空时无法保存，请先填写或选择跳过"
    const val skipConfig = "跳过，稍后配置"
    const val orSeparator = "或"
    const val importing = "正在恢复…"
    const val importFromBackup = "从备份文件导入"

    // ==================== 引导步骤（GuideSteps） ====================

    // ---- 首次使用总流程（无锚点，只挂在首页最前） ----

    const val firstRunTitle = "快速开始"
    const val firstRunBody = "① 到**设置页**填 MiMo API Key 并**保存**\n" +
        "② 回到**当前页面**挑选一个音色\n" +
        "③ 点「**一键导入到阅读 APP**」，**在阅读朗读引擎**里选 MiMoTTS就能听书了"

    // ---- 首页 ----

    const val homeIntroTitle = "实时页介绍"
    const val homeIntroBody = "**实时**向MIMO请求合成文本，现做现听\n此页面用于**切换音色、导入朗读引擎**"

    const val homeSwipeTitle = "在卡片上左右滑"
    const val homeSwipeBody = "**左右滑**换上一个 / 下一个音色\n选中后需**拖动阅读语速条**后生效，不用重新导入引擎"

    const val homeVoiceSourceTitle = "两个音色来源"
    const val homeVoiceSourceBody = "上面标签切「**预置音色 / 克隆音色**」\n预置是官方音色，克隆是你自己上传的声音"

    const val homeCardVerticalTitle = "卡还能上下滑"
    const val homeCardVerticalBody = "管理克隆音色只需要**上滑编辑**、**下滑删除**，方便高效"

    const val homeAddVoiceTitle = "这里添加克隆音色"
    const val homeAddVoiceBody = "上传一段**干净清晰**音频参考，就能复刻出你需要的声音"

    const val homeImportTitle = "一键导入引擎"
    const val homeImportBody = "此引擎与预制书引擎**相互独立**，在阅读的朗读引擎里选 MiMoTTS 即可"

    const val homeQuickTitle = "附加功能"
    const val homeQuickBody = "这些功能顾名思义，复制配置是用于**手动导入**引擎的"

    // ---- 合成页 ----

    const val synIntroTitle = "文字转语音"
    const val synIntroBody = "顾名思义，将文字转换为语音，提供下载到Download目录"

    const val synModesTitle = "三种合成模式"
    const val synModesBody = "**预置音色**是MIMO官方提供现成的声音\n" +
        "**文字设计**用文字描述你所需要的音色\n" +
        "**音色克隆**用音色库已有的克隆音色"

    const val synPickVoiceTitle = "这里挑音色"
    const val synPickVoiceBody = "无需多言，预置、克隆选择音色，文字描述你想要的音色"

    const val synInputTitle = "输入合成文本"
    const val synInputBody = "文字越长，合成等得越久，长段落用个十几秒很正常"
    const val synDemoText = "这是一段试听文字"

    const val synPlayTitle = "合成与下载"
    const val synPlayBody = "合成后播放条最右边的下载图标能**存到Download目录**"

    // ---- 预制书页 ----

    const val preIntroTitle = "对书籍提前合成"
    const val preIntroBody = "书籍章节段落预合成，保障流畅的听书体验\n使用前需连上阅读的 Web 服务获取阅读书架"

    const val preShelfTitle = "获取阅读书架"
    const val preShelfBody = "在阅读里打开「**我的 → Web 服务**」\n未连接只能预制本地已缓存正文的章节"

    const val preBooksTitle = "书架上的书"
    const val preBooksBody = "连接后自动获取阅读中已有的书籍，每本书封面下角显示已预制多少章"

    const val preSearchTitle = "搜索和分类"
    const val preSearchBody = "顶部搜**书名或作者**\n连上阅读后自动读取**分类**筛选，长按可改名"

    const val preImportEngineTitle = "导入预制朗读引擎"
    const val preImportEngineBody = "与实时引擎**相互独立**\n唤起失败可**长按**复制配置手动导入"

    const val preOpenBookTitle = "点封面进章节页"
    const val preOpenBookBody = "点书籍的封面进行挑章节、选音色预制准备工作"

    const val preRangeTitle = "圈定范围"
    const val preRangeBody = "**不建议**直接将整本做完，将占用较多的存储空间"

    const val preSelectChaptersTitle = "勾选要预制的章节"
    const val preSelectChaptersBody = "点一行勾一章，**长按**标记起点**再点**结尾\n能一次选中多个章节"

    const val preVoiceTitle = "选预制音色"
    const val preVoiceBody = "音色会烧进音频，换音色需要**重新预制**\n和实时页挑的音色**互不影响**"

    const val preStartTitle = "开始预制"
    const val preStartBody = "选好章节和音色后点这里开工\n中途可以暂停，下次接着干"

    // ---- 设置页 ----

    const val setIntroTitle = "设置页面"
    const val setIntroBody = "用于填写API Key、修改朗读风格、段落间隔、存储与备份"

    const val setApiKeyTitle = "填 API Key"
    const val setApiKeyBody = "一切合成的前置条件，必填项"

    const val setDebugTitle = "调试模式"
    const val setDebugBody = "开启后开始记日志，顶栏会多出日志入口"

    const val setStyleTitle = "控制朗读风格"
    const val setStyleBody = "可点击进入给每个音色定语气方向，缓解朗读莫名变调、变速"

    const val setHistoryTitle = "段落历史上下文"
    const val setHistoryBody = "开启后把前几段一起发给模型，理论**语气更连贯，情绪更合理**，代价是可能**幻读**"

    const val setCacheTitle = "合成结果缓存"
    const val setCacheBody = "开启后同一段不再重新请求，直接复用旧音频。\n拖语速条也不会重合成，避免重复合成等待，"

    const val setPauseTitle = "段落间隔"
    const val setPauseBody = "每段读完的停顿间隔，单位毫秒"

    const val setContentCacheTitle = "离线预制用的正文"
    const val setContentCacheBody = "朗读时缓存后面的章节正文\n用于未连接Web服务时进行离线章节预制，0 = 关闭"

    const val setClearPrefetchTitle = "存储管理"
    const val setClearPrefetchBody = "正在预制的书要**先暂停**才能删除"

    const val setBackupTitle = "导出与恢复"
    const val setBackupBody = "注意：备份文件里 Key 是**明文**，别乱传"

    const val setBgAudioTitle = "朗读时放背景音"
    const val setBgAudioBody = "在朗读时播放背景音乐"

    const val setAboutTitle = "关于与更新"
    const val setAboutBody = "应用基本信息，加入交流群"

    // ---- 日志页 ----

    const val logIntroTitle = "排查问题"
    const val logIntroBody = "记录合成失败、请求耗时、异常堆栈\n" +
        "遇到问题时复制或截图日志给开发者，否则谁也没法帮你猜出问题"

    const val logOverlayTitle = "日志悬浮窗"
    const val logOverlayBody = "把日志悬浮在屏幕上，便于在其它应用上观察情况"

    const val logCopyTitle = "复制日志给作者"
    const val logCopyBody = "点一下复制全部\n想只复制几条可**长按**某条进入多选复制"

    const val logClearTitle = "清空日志"
    const val logClearBody = "清空当前所有日志记录"

    // ---- 设置页 · 新手引导重播卡 ----

    const val replayTitle = "新手引导"
    const val replayDesc = "重新查看各页面的功能说明"
    const val replayResetAll = "全部恢复为首次进入"
    const val replayResetTitle = "恢复新手引导"
    const val replayResetBody =
        "各页面的功能说明将重新出现（下次进入该页面时自动播放）。应用配置的其它部分不受影响。"
    const val replayResetConfirm = "恢复"

    // ---- 重播被拒的提示 ----
    //
    // 重播原来是「点了没反应」：请求被静默消费，遮罩不出现，用户不知道发生了什么。
    // 现在每种失败都有一句话，见 GuideHost.replayVerdict。

    /** 页面此刻没有值得讲的内容（目前只有日志页：未开调试模式时整页是占位文案）。 */
    fun replayPageDisabled(label: String) = "「$label」现在没有可讲的内容（日志页需先打开调试模式）"

    /** 导航一直没走到目标页（被别的二级页盖着 / 页面没打开）。 */
    const val replayNavigationTimeout = "没能切换到目标页面，重播已取消"

    /** 开播瞬间一个锚点都没登记：遮罩会是空的，不如不播。 */
    const val replayNoAnchor = "这一页的控件还没准备好，请稍后再试"

    // ---- 引导气泡（上一步 / 下一步复用公共的 back / next） ----

    const val guideSkip = "跳过"
}
