package com.mimotts.core

import android.content.Context

/**
 * 主题的**同步**快照存储。
 *
 * 主题真值存在 DataStore（异步 Flow），但冷启动时「系统启动画面」和「Compose 首帧之前的
 * 窗口背景」必须在 `Activity.onCreate` 最早期就确定深浅——那时 DataStore 还没读出来。
 * 所以主题额外镜像一份到 SharedPreferences（同步、小文件），只服务于「启动那一刻上色」；
 * 业务读取一律走 [ConfigManager.themeDark]。
 */
interface ThemeBootSnapshot {
    /** 上次保存的主题；null = 还没有镜像值（首装 / 从旧版本升级上来）。 */
    fun read(): Boolean?

    fun write(dark: Boolean)
}

/** 不做持久化的实现：注入式构造（单元测试）的默认值。 */
object NoopThemeBootSnapshot : ThemeBootSnapshot {
    override fun read(): Boolean? = null
    override fun write(dark: Boolean) = Unit
}

/** SharedPreferences 实现：写入即落盘，下次冷启动可同步读到。 */
class SharedPreferencesThemeBootSnapshot(context: Context) : ThemeBootSnapshot {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun read(): Boolean? =
        if (prefs.contains(KEY_THEME_DARK)) prefs.getBoolean(KEY_THEME_DARK, false) else null

    override fun write(dark: Boolean) {
        prefs.edit().putBoolean(KEY_THEME_DARK, dark).apply()
    }

    private companion object {
        const val PREFS_NAME = "theme_boot"
        const val KEY_THEME_DARK = "theme_dark"
    }
}
