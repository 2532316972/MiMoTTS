package com.mimotts.ui.onboarding

import androidx.compose.ui.unit.dp
import com.mimotts.text.OnboardingText
import com.mimotts.ui.settings.EXPERIMENTAL_SETTINGS_ENABLED

/**
 * 各页面的引导步骤文案。
 *
 * 分三个档次，别混着写：
 *
 * 1. **整页说明**（[GuideStep.anchorKey] 为 null，气泡居中）：讲「这页是干什么的、
 *    你在这里要完成什么」。此前完全没有这层——用户被领着看完 24 个控件，
 *    依然不知道每页各自的目的。每页都以一步整页说明开头。
 * 2. **首次使用总流程**（同样无锚点，只挂在首页最前面）：讲「先填 Key、再挑音色、
 *    最后导入阅读」的先后顺序。顺序这件事不在任何单个页面上，分散讲等于没讲。
 * 3. **控件步骤**（有锚点）：铁律是**一个框只说一件事，标题不超过 12 字、
 *    正文不超过 56 字**（2026-11 从 40 放宽，见 `GuideControllerTest` 对应断言）。讲看不出来的设计意图（如「首页为什么没有语速开关」），
 *    和一两个关键动作的下一步去哪了；按钮上就写着的别再解释一遍。
 *    框的粒度 = 用户眼里的「一块东西」：首页的「分类 pill + 轮播卡片」是一个
 *    整体（HOME_VOICE_AREA），拆成两个 pill 各框一步，用户只会看到两个孤零零的
 *    标签，看不出它们管着下面那片区域。**不要按代码结构拆框，要按功能单元拆。**
 *
 * 标题是「这是什么」，正文是「一句怎么用 / 为什么」。
 *
 * ## 文案口径（完整标准见 docs/agent/onboarding.md「引导文案标准」）
 *
 * 基准是 [HOME_GUIDE_STEPS] 那 8 步（2026-11 用户逐句校订），其余页面照它对齐。
 * 五条最常用的：
 *
 * 1. **标题写功能，不写位置**：「进行实时请求合成」而不是「这里是首页」。
 * 2. **正文口语化，先机制后用途**：第一行讲它在干什么，第二行讲你能拿它干什么。
 * 3. **写清真实生效条件**：如「选中后需**拖动阅读语速条**后生效」——这类条件
 *    只能从实际链路读出来，不许凭印象写。
 * 4. **高亮 = 用户要动手的那个东西**：去哪页、按哪个按钮、在别处选哪个值、
 *    点哪个标签、做什么手势、**只有图标没有文字的入口**。判定是「不标它，
 *    用户会不会点错 / 漏做一步」；背景说明、内部术语、否定式安慰一律不标。
 *    正文支持 `**词**`（渲染为加粗 + 主题色，见 [renderGuideBody]），标记不计字数。
 * 5. **不写元叙述、不自我贬低**：「界面上没写，这里各演一遍」「这里只用来试听」
 *    这类话全部删掉。
 *
 * 多句并用的步骤（整页说明、枚举步）按句 `\n` 分行，一行一句：全挤成一段墙
 * 只会被扫一眼跳过，分行才有「逐条读」的节奏。行尾分号直接换成换行——
 * 一行一件事之后，行尾标点是多余的。控件步骤只说一句话，不需要分。
 *
 * **每一步都等用户点「下一步」**：没有自动播放、没有停留计时。曾经按字数估算
 * 「读多久」再自动翻页，结果是用户永远在读半句话——看清一句话要两三秒，
 * 而那个计时器一秒半就走。节奏交给用户，文案才可能被读完。
 *
 * 演示（[GuideStep.demo]）只描述「让哪个真实控件做什么」，动作由页面自己执行——
 * 会改真实状态的控件（开关、按钮、会发起请求的）一律 [GuideDemo.None]，
 * 只讲文案，不替用户做决定。气泡里**不写**「控件正在演示」这类提示：演示是否
 * 看得见取决于控件是否真的在动，不取决于气泡里多一句话。
 *
 * **演示必须改变被挖孔那块的内容**，否则等于没演。踩过的坑：合成页第 2 步原本演
 * 「切到文字设计」，音色区随之变成描述输入框，第 3 步的轮播滚动就没得滚了——动效
 * 静默失效。治本的做法是**删掉那个演示**：挖孔已经圈出三个 chip，用户看得见也能点，
 * 「这块能切换」不需要再演一遍；而它只挪滑块，讲的并不是「三种模式各是什么」。
 * 排步骤时要顺着状态推一遍：**前一步改过什么，后一步的演示还成不成立；
 * 演示换来的信息量，值不值得改掉用户的状态。**
 * 锚点 key 与页面内 `Modifier.guideAnchor(key)` 一一对应；锚点不存在时该步自动跳过，
 * 所以 release 包隐藏的设置卡片不会留下空遮罩。
 */

// ---- 锚点 key ----

object GuideAnchor {
    // ---- 首页 ----

    /** 首页：整块音色区（分类 pill + 轮播卡片 + 底部提示），一个框讲完「怎么选音色」 */
    const val HOME_VOICE_AREA = "home_voice_area"

    /** 首页：「+ 添加克隆音色」虚线卡 */
    const val HOME_ADD_VOICE = "home_add_voice"

    /** 首页：一键导入按钮 */
    const val HOME_IMPORT = "home_import"

    /** 首页：唤起阅读 / 复制配置 快捷行 */
    const val HOME_QUICK = "home_quick"

    // ---- 合成页 ----

    /**
     * 合成页：三个模式 chip 合起来的那一整排「合成模式」选择器。
     * 按 chip 拆框只能框住一个标签，用户看不出「这里有一排可选的东西」，所以整排共用一个锚点。
     */
    const val SYN_MODE_PRESET = "syn_mode_preset"

    /** 合成页：音色选择区 */
    const val SYN_VOICE = "syn_voice"

    /** 合成页：文本输入框 */
    const val SYN_TEXT = "syn_text"

    /** 合成页：底部合成按钮 */
    const val SYN_BUTTON = "syn_button"

    // ---- 预制书页 ----

    /** 预制书页：连接状态胶囊 */
    const val BOOK_CONNECTION = "book_connection"

    /** 预制书页：书架网格 */
    const val BOOK_SHELF = "book_shelf"

    /**
     * 预制书页：书架顶部的「找书条」（搜索框 + 分类标签行）。
     *
     * 挂**整行**而不是分别挂搜索框与标签行：标签行只在在线态且书架非空时才有内容
     * （离线态的书是盘上已有的，分类已无意义），单独挂它会在离线态登记不上、被跳过。
     * 搜索框则任何状态都在。两个都是「找书」这一个动作，合成一步讲。
     */
    const val BOOK_FILTER = "book_filter"

    /** 预制书页：书架上的第一本书封面（讲「点它进章节页」时挖孔框它） */
    const val BOOK_FIRST_COVER = "book_first_cover"

    /** 预制书页：右下角「一键导入」悬浮球 */
    const val BOOK_IMPORT = "book_import"

    // ---- 章节选择页（点书进入的二级页）----

    /** 章节页：批量装填行（整本 / 清空 / 跳到某章） */
    const val BOOK_PICKER_BATCH = "book_picker_batch"

    /** 章节页：章节列表（勾选章节的地方） */
    const val BOOK_PICKER_LIST = "book_picker_list"

    /** 章节页：底栏音色选择器 */
    const val BOOK_PICKER_VOICE = "book_picker_voice"

    /** 章节页：开始预制按钮 */
    const val BOOK_PICKER_START = "book_picker_start"

    // ---- 设置页 ----

    /** 设置页：MiMo API 配置卡 */
    const val SETTINGS_API = "settings_api"

    /** 设置页：风格控制卡 */
    const val SETTINGS_STYLE = "settings_style"

    /** 设置页：段落历史上下文卡 */
    const val SETTINGS_HISTORY = "settings_history"

    /** 设置页：合成结果缓存卡 */
    const val SETTINGS_RESULT_CACHE = "settings_result_cache"

    /** 设置页：段落间隔卡 */
    const val SETTINGS_PAUSE = "settings_pause"

    /** 设置页：预制正文缓存卡（两种包恒显，不经功能开关） */
    const val SETTINGS_CONTENT_CACHE = "settings_content_cache"

    /** 设置页：存储占用卡 */
    const val SETTINGS_STORAGE = "settings_storage"

    /** 设置页：备份与恢复卡 */
    const val SETTINGS_BACKUP = "settings_backup"

    /** 设置页：听书背景音卡（debug 包可见） */
    const val SETTINGS_BG_AUDIO = "settings_bg_audio"

    /** 设置页：调试模式卡（两种包可见） */
    const val SETTINGS_DEBUG = "settings_debug"

    /** 设置页：关于卡 */
    const val SETTINGS_ABOUT = "settings_about"

    // ---- 日志页 ----

    /** 日志页：悬浮窗开关 */
    const val LOG_FLOAT = "log_float"

    /** 日志页：复制全部 */
    const val LOG_COPY = "log_copy"

    /** 日志页：清空 */
    const val LOG_CLEAR = "log_clear"
}

// ---- 首次使用总流程 ----

/**
 * 首次使用总流程：无锚点的整页说明步骤，只挂在首页第一轮引导的最前面。
 *
 * 每个页面各自只讲自己那一块，但新手真正卡住的是「先后顺序」——先填 Key、再挑音色、
 * 最后导入阅读，这个依赖链不在任何单个页面上。放在首页是因为欢迎引导结束就落在首页，
 * 是唯一保证每个新用户都会看到的位置。
 */
val FIRST_RUN_GUIDE_STEPS = listOf(
    GuideStep(
        anchorKey = null,
        title = OnboardingText.firstRunTitle,
        body = OnboardingText.firstRunBody
    )
)

// ---- 首页 ----

/**
 * 首页（实时页面）的引导步骤。
 *
 * 这是本轮打磨的**标准样板**：自动播放已删，每步都等用户点「下一步」；
 * 文案只说「是什么 / 怎么用 / 为什么」，「看上面，控件正在演示」这类话术已清空——
 * 演示能不能被看见，取决于控件是否真的在动，而不是气泡里多写一句话。
 */
val HOME_GUIDE_STEPS = FIRST_RUN_GUIDE_STEPS + listOf(
    GuideStep(
        anchorKey = null,
        title = OnboardingText.homeIntroTitle,
        body = OnboardingText.homeIntroBody
    ),
    GuideStep(
        anchorKey = GuideAnchor.HOME_VOICE_AREA,
        title = OnboardingText.homeSwipeTitle,
        // 字数红线是测试锁的（剔除 ** 后计数）：这里只留动作本身（左右滑挑音色），
        // 代价说明压到最短的「不用重新导入阅读」，多一个字就得删别的。
        body = OnboardingText.homeSwipeBody,
        // 一步只演一个动作：右一下、左一下，不换页、不切分类
        demo = GuideDemo.SwipeHorizontal
    ),
    GuideStep(
        anchorKey = GuideAnchor.HOME_VOICE_AREA,
        title = OnboardingText.homeVoiceSourceTitle,
        body = OnboardingText.homeVoiceSourceBody,
        // 一步只演一个动作：切到克隆分类，看清「上面两个标签是干这个的」
        demo = GuideDemo.SelectTab("克隆音色")
    ),
    GuideStep(
        anchorKey = GuideAnchor.HOME_VOICE_AREA,
        title = OnboardingText.homeCardVerticalTitle,
        body = OnboardingText.homeCardVerticalBody,
        // 一步只演一件手势：上下各一次。仅非内置克隆音色有这个手势，
        // 没有可滑卡片时不演，文案照讲
        demo = GuideDemo.SwipeVertical
    ),
    GuideStep(
        anchorKey = GuideAnchor.HOME_ADD_VOICE,
        title = OnboardingText.homeAddVoiceTitle,
        body = OnboardingText.homeAddVoiceBody
    ),
    GuideStep(
        anchorKey = GuideAnchor.HOME_IMPORT,
        title = OnboardingText.homeImportTitle,
        body = OnboardingText.homeImportBody
    ),
    GuideStep(
        anchorKey = GuideAnchor.HOME_QUICK,
        title = OnboardingText.homeQuickTitle,
        body = OnboardingText.homeQuickBody
    )
)

// ---- 合成页 ----

val SYNTHESIS_GUIDE_STEPS = listOf(
    GuideStep(
        anchorKey = null,
        title = OnboardingText.synIntroTitle,
        body = OnboardingText.synIntroBody
    ),
    GuideStep(
        anchorKey = GuideAnchor.SYN_MODE_PRESET,
        title = OnboardingText.synModesTitle,
        body = OnboardingText.synModesBody,
        // 不演「切模式」：挖孔已经圈出这三个 chip，用户看得见也能点；演示只把滑块
        // 挪一格，讲的并不是「三种模式各是什么」。更关键的是它会改掉用户状态，
        // 还会把下一步的音色区变成描述输入框（第 3 步的滚动演示因此失效）。
        holeCorner = 999.dp
    ),
    GuideStep(
        anchorKey = GuideAnchor.SYN_VOICE,
        title = OnboardingText.synPickVoiceTitle,
        body = OnboardingText.synPickVoiceBody,
        // 上一步不再切模式，这里就停在「预置音色」，音色区是一排音色 chip，
        // 滚动演示成立（用户报障的「上一步切到文字设计、这一步动效没了」随上一步
        // 的演示删除而消失）。演到第 1 张，与默认选中位置一致，不改变用户选择。
        demo = GuideDemo.ScrollCarousel(1)
    ),
    GuideStep(
        anchorKey = GuideAnchor.SYN_TEXT,
        title = OnboardingText.synInputTitle,
        body = OnboardingText.synInputBody,
        demo = GuideDemo.TypeText(OnboardingText.synDemoText)
    ),
    GuideStep(
        anchorKey = GuideAnchor.SYN_BUTTON,
        title = OnboardingText.synPlayTitle,
        body = OnboardingText.synPlayBody,
    )
)

// ---- 预制书页 ----

/**
 * 预制书页（含章节选择二级页）的引导。
 *
 * 重点不在书架本身，而在**点进书之后怎么干活**：勾章节 → 选音色 → 开始预制。
 *
 * 顺序按「界面层级」排，不按逻辑重要性排——**先把一级页的事讲完，再进二级页**；
 * 同一层级内部再按**控件在屏幕上的上下位置**排（从上往下讲）：
 * 一级页：书籍提前合成 → 连接阅读 → 找书条 → 书架 → 点封面 → **导入球**；
 * 二级页：勾章节 → 整本/清空 → 选音色 → 开始预制（`subpage = true`）。
 *
 * 导入球曾经排在最后一步，那时引导已经在章节页里，突然退回一级页去框一个悬浮球，
 * 用户不知道「我怎么又出来了」（真机反馈）。**同一层级的步骤必须连着讲完。**
 */
val BOOK_GUIDE_STEPS = listOf(
    GuideStep(
        anchorKey = null,
        title = OnboardingText.preIntroTitle,
        body = OnboardingText.preIntroBody
    ),
    GuideStep(
        anchorKey = GuideAnchor.BOOK_CONNECTION,
        title = OnboardingText.preShelfTitle,
        body = OnboardingText.preShelfBody,
        holeCorner = 999.dp
    ),
    // 找书条排在书架**之前**：页面从上到下就是「搜索框 → 书架网格」（见 PrefetchBookScreen
    // 的 ShelfFilterRow 与 LazyVerticalGrid），讲的时候也得跟着这个方向走。
    // 曾经排在书架之后，用户的眼睛已经落到书上、引导又折回上方去框搜索框（报障「顺序是乱的」）。
    // 它不讲演示——搜索会真的把网格筛空、把下面几步要看的书藏起来，而演示状态
    // 只在前进一步时不会还原（见 GuideDemoRunner 的 dirty 语义），会连带弄坏后面几步。
    GuideStep(
        anchorKey = GuideAnchor.BOOK_FILTER,
        title = OnboardingText.preSearchTitle,
        // 分类行只在「连上阅读 + 书架非空」时才有内容（离线态的书是盘上已有的），
        // 首次使用没连阅读就只有搜索框——文案必须把这个真实条件写出来，
        // 否则用户照着找分类会找不到（onboarding.md 第 4 条）。
        body = OnboardingText.preSearchBody
    ),
    GuideStep(
        anchorKey = GuideAnchor.BOOK_SHELF,
        title = OnboardingText.preBooksTitle,
        body = OnboardingText.preBooksBody,
        // 书架为空时先摆一本占位书，让这块有东西可指（见 PrefetchBookContent 的 guideRunner）
        demo = GuideDemo.ScrollList(rows = 160)
    ),
    GuideStep(
        anchorKey = GuideAnchor.BOOK_FIRST_COVER,
        title = OnboardingText.preOpenBookTitle,
        body = OnboardingText.preOpenBookBody
    ),
    // 导入球浮在**一级书架页**右下角（比封面更低），所以排在封面之后、进二级页之前。
    // 它曾经排在最后一步——那时引导已经进到章节页里，突然退回一级页去框一个悬浮球，
    // 用户不知道「我怎么又出来了」（真机反馈「突然跳到外面去讲这个按键」）。
    // 同一层级的步骤必须连着讲完。
    GuideStep(
        anchorKey = GuideAnchor.BOOK_IMPORT,
        title = OnboardingText.preImportEngineTitle,
        body = OnboardingText.preImportEngineBody
    ),
    // 章节列表排在控制卡**之前**：列表占屏幕上半、控制卡浮在底部压住列表下沿，
    // 从上往下讲就得先讲列表。曾经反过来（先讲整本/清空那排按钮），
    // 用户刚被框到屏幕底部、下一步又跳回上方去框列表（报障「顺序是乱的」）。
    GuideStep(
        anchorKey = GuideAnchor.BOOK_PICKER_LIST,
        title = OnboardingText.preSelectChaptersTitle,
        body = OnboardingText.preSelectChaptersBody,
        // 演「勾选」而不是「滚动」：文案讲的是这些行可以勾，那就得让人看见它们被勾上
        // （序号徽标变实心）。光滚动一遍，用户看到的仍是一排没反应的行。
        demo = GuideDemo.SelectChapters(count = 3),
        subpage = true
    ),
    GuideStep(
        anchorKey = GuideAnchor.BOOK_PICKER_BATCH,
        title = OnboardingText.preRangeTitle,
        body = OnboardingText.preRangeBody,
        subpage = true
    ),
    GuideStep(
        anchorKey = GuideAnchor.BOOK_PICKER_VOICE,
        title = OnboardingText.preVoiceTitle,
        body = OnboardingText.preVoiceBody,
        subpage = true
    ),
    // 最后一步收在「开始预制」：前面讲了勾章节、选音色，却没说最后要按哪个键开工，
    // 用户会停在控制卡前不知道下一步（锚点 BOOK_PICKER_START 从引导引擎上线起就挂在
    // 按钮上，却一直没有步骤消费它，文档步序表写着 10 步、代码只有 9 步）。
    GuideStep(
        anchorKey = GuideAnchor.BOOK_PICKER_START,
        title = OnboardingText.preStartTitle,
        body = OnboardingText.preStartBody,
        subpage = true
    ),
)

// ---- 设置页 ----

/**
 * 设置页的引导。
 *
 * **顺序必须与页面上卡片的实际排列一致**（从上往下讲），不能按「重要性」重排——
 * 用户的眼睛是跟着滚动走的，跳着讲等于让他来回找。卡片顺序见
 * `SettingsScreen.kt` 里 AppCard 的出现次序：
 *
 * API Key → 调试模式 → 风格控制 → 段落历史上下文 → 合成结果缓存 →
 * 听书背景音（debug）→ 段落间隔 → 预制正文缓存 → 存储占用 → 备份与恢复 → 关于
 *
 * 曾经漏了「段落历史上下文」「合成结果缓存」「关于」三张卡，还把「调试模式」
 * 排到了最后，用户反馈「缺内容，顺序也不对」。
 */
val SETTINGS_GUIDE_STEPS = buildList {
    add(
        GuideStep(
            anchorKey = null,
            title = OnboardingText.setIntroTitle,
            body = OnboardingText.setIntroBody
        )
    )
    // ① API Key（页面第一张卡）
    add(
        GuideStep(
            anchorKey = GuideAnchor.SETTINGS_API,
            title = OnboardingText.setApiKeyTitle,
            body = OnboardingText.setApiKeyBody,
            demo = GuideDemo.TypeText("sk-xxxx")
        )
    )
    // ② 调试模式（第二张卡）
    add(
        GuideStep(
            anchorKey = GuideAnchor.SETTINGS_DEBUG,
            title = OnboardingText.setDebugTitle,
            body = OnboardingText.setDebugBody
        )
    )
    // ③ 风格控制
    add(
        GuideStep(
            anchorKey = GuideAnchor.SETTINGS_STYLE,
            title = OnboardingText.setStyleTitle,
            body = OnboardingText.setStyleBody
        )
    )
    // ④ 段落历史上下文
    add(
        GuideStep(
            anchorKey = GuideAnchor.SETTINGS_HISTORY,
            title = OnboardingText.setHistoryTitle,
            body = OnboardingText.setHistoryBody
        )
    )
    // ⑤ 合成结果缓存
    add(
        GuideStep(
            anchorKey = GuideAnchor.SETTINGS_RESULT_CACHE,
            title = OnboardingText.setCacheTitle,
            body = OnboardingText.setCacheBody
        )
    )
    // ⑥ 听书背景音（仅 debug 包可见，步骤与卡片显隐同源；页面里它紧跟在
    // 「合成结果缓存」后面，属于同一排开关卡，引导必须跟着页面走）
    if (EXPERIMENTAL_SETTINGS_ENABLED) {
        add(
            GuideStep(
                anchorKey = GuideAnchor.SETTINGS_BG_AUDIO,
                title = OnboardingText.setBgAudioTitle,
                body = OnboardingText.setBgAudioBody
            )
        )
    }
    // ⑦ 段落间隔
    add(
        GuideStep(
            anchorKey = GuideAnchor.SETTINGS_PAUSE,
            title = OnboardingText.setPauseTitle,
            body = OnboardingText.setPauseBody
        )
    )
    // ⑧ 预制正文缓存
    add(
        GuideStep(
            anchorKey = GuideAnchor.SETTINGS_CONTENT_CACHE,
            title = OnboardingText.setContentCacheTitle,
            body = OnboardingText.setContentCacheBody
        )
    )
    // ⑨ 存储占用
    add(
        GuideStep(
            anchorKey = GuideAnchor.SETTINGS_STORAGE,
            title = OnboardingText.setClearPrefetchTitle,
            body = OnboardingText.setClearPrefetchBody
        )
    )
    // ⑩ 备份与恢复
    add(
        GuideStep(
            anchorKey = GuideAnchor.SETTINGS_BACKUP,
            title = OnboardingText.setBackupTitle,
            body = OnboardingText.setBackupBody
        )
    )
    // ⑪ 关于
    add(
        GuideStep(
            anchorKey = GuideAnchor.SETTINGS_ABOUT,
            title = OnboardingText.setAboutTitle,
            body = OnboardingText.setAboutBody
        )
    )
}

// ---- 日志页 ----

val LOG_GUIDE_STEPS = listOf(
    GuideStep(
        anchorKey = null,
        title = OnboardingText.logIntroTitle,
        body = OnboardingText.logIntroBody
    ),
    GuideStep(
        anchorKey = GuideAnchor.LOG_FLOAT,
        title = OnboardingText.logOverlayTitle,
        body = OnboardingText.logOverlayBody,
        holeCorner = 999.dp
    ),
    GuideStep(
        anchorKey = GuideAnchor.LOG_COPY,
        title = OnboardingText.logCopyTitle,
        body = OnboardingText.logCopyBody,
        holeCorner = 999.dp
    ),
    GuideStep(
        anchorKey = GuideAnchor.LOG_CLEAR,
        title = OnboardingText.logClearTitle,
        body = OnboardingText.logClearBody,
        holeCorner = 999.dp
    )
)