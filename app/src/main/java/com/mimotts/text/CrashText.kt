package com.mimotts.text

/**
 * 崩溃提示弹窗（[com.mimotts.ui.crash.CrashDialog]）的界面文案。
 *
 * 迁移只搬位置、不改一个字。
 */
object CrashText {

    /** 没采集到崩溃日志时的占位正文（被系统回收 / 内存不足）。 */
    const val noLogPlaceholder = "（本次没有采集到崩溃日志，通常是被系统回收或内存不足）"

    const val unknownTime = "未知时间"

    const val title = "应用异常退出"
    const val subtitle = "检测到应用在上次运行时发生异常"

    fun time(crashTime: String) = "时间: $crashTime"

    /** 崩溃次数后缀，只在次数大于 0 时拼上。 */
    fun crashCountSuffix(count: Int) = "（累计崩溃 $count 次）"

    const val logHeader = "错误日志:"

    /** 剪贴板里那一行的标签。 */
    const val clipboardLabel = "Crash Log"
    const val copiedToast = "崩溃日志已复制"

    const val copyLog = "复制日志"
}
