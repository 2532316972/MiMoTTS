package com.mimotts.text

/**
 * 通知、前台服务、日志悬浮窗里给用户看的文字（[com.mimotts.service] 包）。
 *
 * 迁移只搬位置、不改一个字——通知渠道名与描述会出现在系统「应用通知设置」页，
 * 用户能直接读到，所以和界面文案同等对待。
 *
 * 不在这里的：`LogManager.*` 的纯日志文本（调试模式才可见，不是产品文案）、
 * 通知 channel id / notification id 这类标识符。
 */
object ServiceText {

    // ---- TtsNotificationManager：常驻服务通知 ----

    const val ttsChannelName = "TTS服务器"
    const val ttsChannelDesc = "MiMoTTS 语音合成服务运行状态"

    // ---- TtsNotificationManager：错误渠道（API Key / 启动失败共用）----

    const val errorChannelName = "TTS错误提示"
    const val errorChannelDesc = "API Key 缺失或失效等需要处理的错误"
    const val apiKeyErrorTitle = "MiMoTTS 配置提示"
    const val startupFailedTitle = "MiMoTTS 服务启动失败"

    // ---- TtsNotificationManager：版本更新通知 ----

    const val updateChannelName = "版本更新提示"
    const val updateNotificationTitle = "MiMoTTS 发现新版本"

    /** 远端没给 message 时的兜底文案。 */
    fun updateNotificationText(version: String) = "建议更新到 $version，体验更稳定的服务"

    // ---- TtsForegroundService：通知内容 ----

    const val serviceStarting = "服务启动中..."
    fun serviceRunning(port: Int) = "服务运行中 - 端口 $port"

    // ---- TtsForegroundService：错误通知（用户侧配置问题）----

    /** 只进日志页，不弹通知。 */
    const val apiKeyMissingLog = "API Key未配置"
    const val apiKeyMissingNotify = "请先配置API Key"
    const val apiKeyInvalidLog = "API Key无效"
    const val apiKeyInvalidNotify = "API Key无效"

    fun cloneAudioMissingLog(message: String?) = "克隆音色音频不可用: $message"
    const val cloneAudioMissingNotify = "克隆音色音频不可用"

    // ---- TtsForegroundService：启动失败自救提示 ----

    /** FGS specialUse 权限授予状态与清单不同步时的自救步骤。 */
    const val fgsPermissionFailed = "系统未授予前台服务权限，请重启手机后重试；若仍失败请卸载重装应用"

    fun portBindFailed(port: Int) = "服务启动失败（端口 $port），阅读将无法合成语音。\n" +
        "常见原因：端口被其它应用占用，或服务正在启动中。请关闭重试，" +
        "若持续失败可重启手机。"

    /** 端口已监听、只是状态没能落盘：朗读不受影响，别让用户以为服务挂了。 */
    fun stateSaveFailed(port: Int) = "端口 $port 已在监听，但存储空间不足，服务状态未能保存。\n" +
        "朗读仍可继续使用。"

    fun startupFinalizeFailed(port: Int) = "服务启动收尾失败（端口 $port），阅读可能无法合成语音。\n" +
        "请关闭服务后重试，若持续失败可重启手机。"

    // ---- PrefetchForegroundService：预制进度通知 ----

    const val prefetchChannelName = "预制书任务"
    const val prefetchChannelDesc = "预制（离线合成）期间的常驻进度通知"

    /** start/stop 竞态窗口里的占位通知，通常一闪而过。 */
    const val prefetchFinishingTitle = "预制收尾中"
    const val prefetchFinishingText = "没有进行中的预制任务"

    fun prefetchTitle(bookName: String) = "《$bookName》预制中"

    /** 章进度：下标从 0 开始，展示时 +1。 */
    fun chapterProgress(current: Int, total: Int) = "第 ${current + 1}/$total 章"
    fun segmentProgress(done: Int, total: Int) = "本章 $done/$total 段"
    fun etaRemaining(duration: String) = "约剩 $duration"

    const val synthesizing = "正在合成"

    /** 副文案各段之间的分隔符。 */
    const val progressSeparator = " · "

    // ---- 系统 TTS 引擎对设置页的对外文字（TtsEngineContractActivities） ----

    /** GetSampleText 握手返回的试听句（系统「文字转语音」设置页点试听时朗读）。 */
    const val ttsSample = "你好，这里是米墨语音，正在为你朗读试听文本。"

    // ---- 日志悬浮窗 ----

    fun debugLogTitle(count: Int) = "调试日志 ($count)"
    const val minimize = "最小化"
}
