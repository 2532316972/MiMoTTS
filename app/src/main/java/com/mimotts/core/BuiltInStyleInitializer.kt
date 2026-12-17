package com.mimotts.core

import android.content.SharedPreferences
import kotlinx.coroutines.runBlocking

/**
 * 内置克隆音色的风格配置初始化。
 *
 * 内置风格的指令是「角色 / 场景 / 指导」三段导演格式，因此模式固定为
 * [PerVoiceStyleConfig.MODE_DIRECTOR]，作用域 [PerVoiceStyleConfig.SCOPE_ALL] 且默认开启。
 *
 * 仅在首次启动时写入一次（[KEY_INITIALIZED] 标记），之后用户如何修改都不再覆盖。
 */
class BuiltInStyleInitializer(
    private val prefs: SharedPreferences,
    private val cloneManager: VoiceCloneManager,
    private val styleConfig: PerVoiceStyleConfig,
) {

    companion object {
        /**
         * 内置风格写入标记；改动内置默认风格、或内置音色 voiceId 规则变化后递增，
         * 可让下次启动重新写入一次。
         *
         * v4：内置音色从随机 UUID 改为固定 id，老数据必须重写一次，
         * 否则老 id 下的风格配置会永远读不到。
         */
        const val KEY_INITIALIZED = "builtin_style_initialized_v4"
    }

    suspend fun initIfNeeded() {
        if (prefs.getBoolean(KEY_INITIALIZED, false)) return

        val configs = cloneManager.getBuiltInStyleConfigs()
        if (configs.isEmpty()) return

        val resetter = BuiltInStyleResetter(cloneManager, styleConfig)
        runBlocking {
            for ((voiceId, style) in configs) {
                resetter.apply(voiceId, style.first, style.second)
            }
        }

        prefs.edit().putBoolean(KEY_INITIALIZED, true).apply()
    }
}
