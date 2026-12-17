package com.mimotts.core

data class AnnouncementData(
    val version: String = "1.0.0",
    val lastUpdated: String = "",
    val `公告`: List<Announcement> = emptyList(),
    val `更新日志`: List<Changelog> = emptyList(),
    val serviceStatus: ServiceStatus = ServiceStatus()
)

data class Announcement(
    val id: String = "",
    val title: String = "",
    val content: String = "",
    val type: String = "info",
    val publishTime: String = "",
    val expireTime: String? = null
)

data class Changelog(
    val version: String = "",
    val date: String = "",
    val forceUpdate: Boolean = false,
    val forceShow: Boolean = false,
    val changes: Map<String, List<String>> = emptyMap(),
    val quarkUrl: String? = null,
    val baiduUrl: String? = null,
    val updateMessage: String? = null
)

data class ServiceStatus(
    val enabled: Boolean = true,
    val disabledAt: String? = null,
    val disabledBy: String? = null,
    val message: String = "服务维护中，请稍后再试",
    val excludedDevices: List<ExcludedDevice> = emptyList()
)

data class ExcludedDevice(
    val fingerprint: String = "",
    val hostname: String = "",
    val username: String = "",
    val platform: String = "",
    val note: String? = null,
    val addedAt: String = ""
)

data class UpdateCheckResult(
    val forceUpdate: Boolean = false,
    val hasNewVersion: Boolean = false,
    val currentVersion: String = "",
    val version: String = "",
    val date: String = "",
    val changes: Map<String, List<String>> = emptyMap(),
    val message: String? = null,
    val quarkUrl: String? = null,
    val baiduUrl: String? = null,
    val isExcluded: Boolean = false,
    /**
     * 当前版本已是远端最新版本，本次弹窗仅为「展示本次更新内容」。
     *
     * 与 [hasNewVersion] 为真但本值为 false 的区别：后者是有可下载的新版本，
     * 弹窗要给网盘链接；前者没有新包可下，只展示更新内容，不显示下载按钮。
     */
    val showChangesOnly: Boolean = false,
    /**
     * 本次检查**没拿到远端数据**（网络失败/服务端异常，且无缓存可用）。
     *
     * 没有这个位时，失败会返回一份 `forceUpdate=false, hasNewVersion=false` 的
     * 默认结果，读起来与「已是最新版本」完全一样，于是：① 关于页假阳性显示
     * 「已是最新版本」；② 服务侧把它写进 [AnnouncementClient.lastResult] 后
     * **覆盖掉上一次真实结果**——若那次结果带着 forceUpdate，版本门（拒绝
     * 合成）就被一次网络抖动静默拆除了。
     * 因此消费方必须：emitToFlow 的失败**不写** flow；UI 显式报告「检查失败」。
     */
    val fetchFailed: Boolean = false
)

data class AnnouncementConfig(
    val url: String,
    val cacheTime: Long = 5 * 60 * 1000L
)

object VersionComparator {
    fun compare(v1: String, v2: String): Int {
        val ver1 = v1.removePrefix("v").removePrefix("V").split(".").map { it.toIntOrNull() ?: 0 }
        val ver2 = v2.removePrefix("v").removePrefix("V").split(".").map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(ver1.size, ver2.size)
        for (i in 0 until maxLen) {
            val num1 = ver1.getOrElse(i) { 0 }
            val num2 = ver2.getOrElse(i) { 0 }
            if (num1 > num2) return 1
            if (num1 < num2) return -1
        }
        return 0
    }
}
