package com.mimotts.core

/**
 * 新手引导的页面身份。
 *
 * 这里曾经是一串裸字符串（`"home"` / `"synthesis"` …），三处各存一份：页面侧的
 * `GuidePage` 常量、`ConfigManager.onboardingKeys` 的落盘键、设置页重播卡片里另抄的清单。
 * 三者靠人肉对齐，拼错一个字母不会有任何编译错误，表现是「这一页的引导每次进都重播」
 * 或者「点重播没反应」——而且从代码上看不出问题，只能靠复现。
 *
 * 收成枚举之后：页面、落盘键、重播清单共用同一组值，拼错在编译期就报错；
 * 「新增一页引导」也不再是「记住去改三个地方」。
 *
 * @param label 界面上的叫法，设置页重播 chip 直接用
 */
enum class OnboardingPage(val label: String) {
    /** 首次启动的欢迎引导（带权限申请），不受 [com.mimotts.ui.onboarding.ONBOARDING_GUIDE_ENABLED] 控制。 */
    WELCOME("欢迎引导"),

    /** 首页：音色选择与导入。 */
    HOME("首页"),

    /** 合成页：试听文本与合成。 */
    SYNTHESIS("合成页"),

    /** 预制书：书架与章节页。 */
    BOOK("预制书"),

    /** 设置页：各项配置与重播入口。 */
    SETTINGS("设置页"),

    /** 日志页。 */
    LOG("日志页");

    companion object {
        /**
         * 设置页「新手引导」卡里可重放的页面。
         *
         * 欢迎引导不在其中：它带权限申请，重来一次没必要。
         */
        val replayable: List<OnboardingPage> = entries.filter { it != WELCOME }
    }
}

/**
 * 各页「是否已经引导过」的集合。
 *
 * 用固定字段而不是 `Map<String, Boolean>`：后者取值是 `Boolean?`，页面侧被迫写
 * `shown == true`，而「键不存在」与「值为 false」两种含义被压成同一个 null；
 * 这里每个页面都有确定的值，问一页永远是 Boolean。
 */
data class OnboardingState(
    val welcome: Boolean = false,
    val home: Boolean = false,
    val synthesis: Boolean = false,
    val book: Boolean = false,
    val settings: Boolean = false,
    val log: Boolean = false
) {
    /** 按页面取值；枚举齐全，不需要兜底。 */
    operator fun get(page: OnboardingPage): Boolean = when (page) {
        OnboardingPage.WELCOME -> welcome
        OnboardingPage.HOME -> home
        OnboardingPage.SYNTHESIS -> synthesis
        OnboardingPage.BOOK -> book
        OnboardingPage.SETTINGS -> settings
        OnboardingPage.LOG -> log
    }
}
