package com.mimotts.core

/**
 * 更新弹窗的展示时机（纯函数决策，便于单测）。
 *
 * - [NEW_VERSION]：当前版本低于远端最新版本 → 每次进入都弹（提示有可下载的新版本）
 * - [CURRENT_CHANGELOG]：当前版本等于远端最新版本 → 只弹一次
 *   （旧版本更新上来时展示本次更新内容，记录后不再重复打扰）
 * - [NONE]：不弹（已是最新且展示过，或当前版本高于远端）
 */
enum class UpdatePromptKind {
    NONE,
    NEW_VERSION,
    CURRENT_CHANGELOG
}

/**
 * 决策是否弹更新弹窗。
 *
 * @param currentVersion 当前 App 版本（如 1.1.0）
 * @param latestVersion 远端更新日志中的最新版本（如 v1.1.0）
 * @param forceShow 该条更新日志是否允许在「已是最新版」时展示一次
 * @param shownVersion 已展示过更新内容的版本号（null = 从未展示）
 */
internal fun decideUpdatePrompt(
    currentVersion: String,
    latestVersion: String,
    forceShow: Boolean,
    shownVersion: String?
): UpdatePromptKind {
    val cmp = VersionComparator.compare(latestVersion, currentVersion)
    if (cmp > 0) return UpdatePromptKind.NEW_VERSION
    if (cmp == 0 && forceShow && shownVersion != latestVersion) {
        return UpdatePromptKind.CURRENT_CHANGELOG
    }
    return UpdatePromptKind.NONE
}
