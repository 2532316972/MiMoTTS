package com.mimotts.text

/** 首页：顶栏、音色卡片、导入区。 */
object HomeText {

    // ---- 顶栏图标 ----

    const val cdLog = "日志"
    const val cdAnnouncement = "公告"
    const val cdSettings = "设置"

    // ---- 分类标签 ----

    /** 首页音色分类标签；预制书的音色选择器另有 PrefetchText.voiceTabPreset（不同界面位置）。 */
    const val voiceTabPreset = "预置音色"
    const val voiceTabClone = "克隆音色"

    // ---- 音色卡片 ----

    /** 克隆音色列表里内置音色的副标题。 */
    const val subtitleBuiltIn = "内置音色"
    const val subtitleClone = "克隆音色"

    const val emptyVoices = "暂无可用音色"
    const val swipeHint = "滑动卡片选择音色"

    /** 上滑露出编辑动作层的提示；armed = 已过阈值，松手即触发。 */
    const val swipeEditArmed = "松手编辑"
    const val swipeEditIdle = "上滑编辑"
    const val swipeDeleteArmed = "松手删除"
    const val swipeDeleteIdle = "下滑删除"

    const val addCloneVoice = "添加克隆音色"

    // ---- 导入区 ----

    const val selectedLabel = "已选择"
    const val importToReader = "一键导入到阅读 APP"

    /** 与 SynthesisException.ApiKeyMissing 措辞一致，但两者不比对，各改各的。 */
    const val apiKeyMissing = "请先在设置中配置 MiMo API Key"
    const val readerLaunchFailed = "无法唤起阅读APP，请确认已安装"
    const val readerNotInstalled = "未安装阅读APP"

    const val quickLaunchReader = "唤起阅读"
    const val quickCopyConfig = "复制配置"
    const val copyConfigLabel = "TTS配置"
    const val copyConfigDone = "配置已复制"
}
