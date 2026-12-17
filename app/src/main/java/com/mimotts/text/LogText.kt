package com.mimotts.text

/**
 * 日志页（[com.mimotts.ui.log.LogScreen]）的界面文案。
 *
 * 迁移只搬位置、不改一个字。
 *
 * 不在这里的：等级筛选 chip 上的 `I+` / `W+` / `E`（等级缩写，不是中文文案），
 * 以及日志条目正文本身（来自 LogManager，属于运行时数据）。
 */
object LogText {

    // ---- 顶栏 ----

    const val pageTitle = "调试日志"
    fun selectedCount(count: Int) = "已选 $count 条"
    const val cancelSelection = "取消选择"

    // ---- 顶栏动作 ----

    const val overlayWindow = "日志悬浮窗"
    const val copySelected = "复制选中日志"
    const val copyAll = "复制全部日志"
    const val clearLogs = "清空日志"

    /** 剪贴板里那一行的标签（复制到聊天软件时显示为「MiMoTTS Logs 已复制」）。 */
    const val clipboardLabel = "MiMoTTS Logs"

    // ---- Toast ----

    fun copiedCount(count: Int) = "已复制 $count 条日志"
    const val copiedAll = "日志已复制"
    const val overlayPermissionRequired = "请先允许悬浮窗权限"
    const val overlayOpened = "日志悬浮窗已开启"

    // ---- 等级筛选 ----

    const val filterAll = "全部"

    // ---- 空态 ----

    const val debugModeRequired = "请在设置中开启调试模式"
    const val loadingSystemLogs = "正在加载系统日志..."
    const val emptyLogs = "暂无调试日志"
}
