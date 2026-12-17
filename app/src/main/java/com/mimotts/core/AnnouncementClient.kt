package com.mimotts.core

import android.content.Context
import android.os.Build
import com.google.gson.Gson
import com.mimotts.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * 公告客户端类
 * 用于从远端获取公告数据并提供缓存和更新检查功能
 */
class AnnouncementClient(
    private val context: Context,
    private val config: AnnouncementConfig
) {
    private val gson = Gson()
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    private var cache: AnnouncementData? = null
    private var lastFetchTime: Long = 0
    private val fetchMutex = Mutex()

    /** 记录「已展示过更新内容的版本」，用于当前版本已是最新版时只弹一次 */
    private val prefs by lazy { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }

    private val _lastResult = MutableStateFlow<UpdateCheckResult?>(null)
    val lastResult: StateFlow<UpdateCheckResult?> = _lastResult.asStateFlow()

    suspend fun fetchAnnouncement(): AnnouncementData? = withContext(Dispatchers.IO) {
        if (config.url.isBlank()) {
            LogManager.d("AnnouncementClient", "未配置公告地址，跳过拉取")
            return@withContext cache
        }
        val now = System.currentTimeMillis()
        if (cache != null && (now - lastFetchTime) < config.cacheTime) {
            LogManager.d("AnnouncementClient", "使用缓存数据")
            return@withContext cache
        }
        fetchMutex.withLock {
            val now2 = System.currentTimeMillis()
            if (cache != null && (now2 - lastFetchTime) < config.cacheTime) {
                return@withContext cache
            }
            try {
                val request = Request.Builder()
                    .url(config.url)
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                    .build()
                val response = httpClient.newCall(request).execute()
                if (!response.isSuccessful) {
                    throw Exception("HTTP ${response.code}")
                }
                val body = response.body?.string() ?: throw Exception("Empty response")
                val data = gson.fromJson(body, AnnouncementData::class.java)
                // 一次拉取只记一行：早期拆成「请求 / 响应状态 / 内容长度 / 解析成功」4 条 D，
                // 每次更新检查刷 4 行，日志文件里四分之一是它——合并后信息一条不少。
                LogManager.d(
                    "AnnouncementClient",
                    "公告拉取成功: HTTP ${response.code}, ${body.length}B, " +
                        "公告=${data.`公告`.size}, 更新日志=${data.`更新日志`.size}"
                )
                cache = data
                lastFetchTime = System.currentTimeMillis()
                return@withContext data
            } catch (e: Exception) {
                LogManager.e("AnnouncementClient", "获取公告失败: ${e.message}", e)
                return@withContext cache
            }
        }
    }

    suspend fun checkForceUpdate(
        currentVersion: String,
        deviceFingerprint: String? = null,
        /**
         * 是否把结果写入 [lastResult]（主界面据此自动弹窗）。
         * 手动检查的场景（关于页）自己消费结果，传 false 可避免与自动弹窗重复弹出。
         */
        emitToFlow: Boolean = true
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        val data = fetchAnnouncement()
        val result = if (data == null) {
            // 没拿到远端数据（且无可用缓存）：**不是**「已是最新版本」。
            // 绝不能写进 flow——否则会覆盖上一次真实结果，把 forceUpdate 的
            // 版本门（拒绝合成）一次网络抖动静默拆除。
            LogManager.w("AnnouncementClient", "公告数据不可用，跳过更新检查（不覆盖既有结果）")
            UpdateCheckResult(currentVersion = currentVersion, fetchFailed = true)
        } else {
            val changelogs = data.`更新日志`
            if (changelogs.isEmpty()) {
                UpdateCheckResult(
                    forceUpdate = false,
                    hasNewVersion = false,
                    currentVersion = currentVersion
                )
            } else {
                val latest = changelogs[0]
                val promptKind = decideUpdatePrompt(
                    currentVersion = currentVersion,
                    latestVersion = latest.version,
                    forceShow = latest.forceShow,
                    shownVersion = prefs.getString(KEY_SHOWN_CHANGELOG_VERSION, null)
                )
                val needForceUpdate = promptKind == UpdatePromptKind.NEW_VERSION && latest.forceUpdate
                val excludedDevices = data.serviceStatus.excludedDevices
                val isExcluded = deviceFingerprint != null &&
                    excludedDevices.any { it.fingerprint == deviceFingerprint }
                val quarkUrl = if (latest.quarkUrl.isNullOrEmpty()) DEFAULT_QUARK_URL else latest.quarkUrl
                val baiduUrl = if (latest.baiduUrl.isNullOrEmpty()) DEFAULT_BAIDU_URL else latest.baiduUrl
                UpdateCheckResult(
                    forceUpdate = needForceUpdate && !isExcluded,
                    hasNewVersion = promptKind != UpdatePromptKind.NONE,
                    currentVersion = currentVersion,
                    version = latest.version,
                    date = latest.date,
                    changes = latest.changes,
                    message = latest.updateMessage,
                    quarkUrl = quarkUrl,
                    baiduUrl = baiduUrl,
                    isExcluded = isExcluded,
                    showChangesOnly = promptKind == UpdatePromptKind.CURRENT_CHANGELOG
                )
            }
        }
        // 失败结果只返回给调用方（关于页据此提示「检查失败」），不写 flow：
        // 写进去会覆盖上一次真实结果，可能顺带拆掉 forceUpdate 拦截
        if (emitToFlow && !result.fetchFailed) {
            _lastResult.value = result
        }
        return@withContext result
    }

    /**
     * 标记某个版本的更新内容已展示过。
     *
     * 仅用于「当前版本 == 远端最新版本」的场景：弹一次让用户看到本次更新内容，
     * 记录之后不再重复弹出。旧版本直接弹「有新版本」的情况不受影响（每次进入都弹）。
     */
    fun markChangelogShown(version: String) {
        if (version.isBlank()) return
        prefs.edit().putString(KEY_SHOWN_CHANGELOG_VERSION, version).apply()
    }

    fun generateDeviceFingerprint(): String {
        val data = listOf(
            Build.MODEL,
            Build.MANUFACTURER,
            Build.DEVICE,
            Build.BOARD,
            Build.BRAND
        ).joinToString("|")
        return md5(data)
    }

    suspend fun getServiceStatus(): ServiceStatus? = withContext(Dispatchers.IO) {
        val data = fetchAnnouncement()
        return@withContext data?.serviceStatus
    }

    suspend fun isServiceEnabled(): Boolean = withContext(Dispatchers.IO) {
        val status = getServiceStatus()
        return@withContext status?.enabled ?: true
    }

    suspend fun isCurrentDeviceExcluded(): Boolean = withContext(Dispatchers.IO) {
        val fingerprint = generateDeviceFingerprint()
        val status = getServiceStatus() ?: return@withContext false
        return@withContext status.excludedDevices.any { it.fingerprint == fingerprint }
    }

    private fun md5(input: String): String {
        val md = MessageDigest.getInstance("MD5")
        val digest = md.digest(input.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val PREFS_NAME = "announcement"
        private const val KEY_SHOWN_CHANGELOG_VERSION = "shown_changelog_version"
        val DEFAULT_URL = BuildConfig.ANNOUNCEMENT_URL
        val DEFAULT_QUARK_URL = BuildConfig.ANNOUNCEMENT_QUARK_URL
        val DEFAULT_BAIDU_URL = BuildConfig.ANNOUNCEMENT_BAIDU_URL
    }
}