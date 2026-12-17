package com.mimotts.text

/**
 * 公告 / 历史更新 / 更新弹窗的界面文案（[com.mimotts.ui.announcement] 全部文件）。
 *
 * 迁移只搬位置、不改一个字。
 *
 * 不在这里的：公告**正文**与更新条目（来自远端 json，仓库里没有）、
 * `announcement.type` 的取值（`"warning"` / `"error"` 是与远端约定的判断键，不是文案）、
 * 以及 `LogManager.e("AnnouncementSheet", "加载公告数据失败", e)` 这类纯日志。
 */
object AnnouncementText {

    // ---- 弹窗（AnnouncementBottomSheet）----

    const val tabAnnouncement = "公告"
    const val tabChangelog = "历史更新"

    const val detailTitle = "公告详情"
    const val detailSubtitle = "查看完整内容"
    const val sheetTitle = "公告与更新"
    const val sheetSubtitle = "最新动态与版本记录"

    const val loadFailed = "加载失败"

    const val emptyAnnouncementTitle = "暂无公告"
    const val emptyAnnouncementSubtitle = "当前没有新的公告信息"
    const val emptyChangelogTitle = "暂无更新日志"
    const val emptyChangelogSubtitle = "还没有发布任何版本更新"

    const val forceUpdateBadge = "强制更新"

    // ---- 公告独立页（AnnouncementScreen）----

    const val screenTitle = "公告"
    fun loadAnnouncementFailed(message: String?) = "加载公告失败: $message"
    fun publishTime(time: String) = "发布时间: $time"

    // ---- 公告详情（MarkdownText）----

    const val typeWarning = "警告"
    const val typeError = "重要"
    const val typeNotice = "通知"

    // ---- 更新弹窗（UpdateDialog）----

    const val changesOnlyTitle = "本次更新内容"
    const val newVersionTitle = "发现新版本"
    fun currentVersion(version: String) = "当前版本: $version"
    fun newVersion(version: String) = "新版本: $version"
    fun releaseDate(date: String) = "发布日期: $date"

    const val hintChangesOnly = "你已更新到最新版本，以下是本次的更新内容。"
    const val hintForceUpdate = "为了获得更稳定、更流畅的体验，建议更新到最新版本后再继续使用。"
    const val hintNormal = "建议更新到最新版本，体验更稳定的服务。"

    const val changesHeader = "更新内容:"

    /** 更新条目前缀，条目正文来自远端 json。 */
    fun changeItem(item: String) = "• $item"

    const val gotIt = "知道了"
    const val quarkPan = "夸克网盘"
    const val baiduPan = "百度网盘"
    const val later = "稍后再说"
}
