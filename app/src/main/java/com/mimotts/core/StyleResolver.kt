package com.mimotts.core

/**
 * 风格应用决策（深模块）：决定一次合成最终使用的文本与风格指令。
 *
 * 外部朗读路径（HTTP 请求 / 系统 TTS 引擎，[StyleSource.EXTERNAL]）与应用内合成
 * （[StyleSource.APP]）共用同一套规则：
 * - 全局总开关关闭，或作用域与请求来源不匹配时，风格完全不生效（原文 + 空指令）；
 * - 作用域取值异常时退化为「全部生效」，并通过 [Decision.scopeWarning] 提示调用方记日志；
 * - 标签模式只在文本开头注入风格标签，不下发指令；
 * - 自然语言 / 导演模式只下发风格指令，文本保持原文；
 * - 命中唱歌标签时返回 [Decision.rejectedReason]（听书场景本应用不予支持）。
 *
 * 决策分两层，**都收在这里**：
 * - [resolve] 是纯函数：给定一份风格快照，算出决策（便于穷举测试）；
 * - [resolveForVoice] 负责取快照（按音色读配置；没有音色就用空快照）
 *   再调 [resolve]——「哪个音色用哪份配置」这条规则只此一处，
 *   外部路径与应用内路径不会各自实现一遍而漂移。
 */
object StyleResolver {

    /** 唱歌标签拒绝文案：说明是本应用取舍，与小米 API 能力无关 */
    const val REJECT_SINGING = "本应用不予支持唱歌模式"

    /**
     * 合成请求的来源。
     *
     * 取代早期的 `fromApp: Boolean` 布尔参数：布尔量在调用点读不出含义
     * （`resolve(..., fromApp = true)` 要翻文档才知道 true 是「应用内」），
     * 而且只有两个取值时编译器不阻止第三个取值出现。
     */
    enum class StyleSource {
        /** 外部朗读：HTTP API（阅读 App）与系统 TTS 引擎 */
        EXTERNAL,

        /** 应用内合成：App 自己的预览页 */
        APP,
    }

    data class Decision(
        val text: String,
        val styleInstruction: String,
        /** 非空表示本次合成应被拒绝 */
        val rejectedReason: String? = null,
        /** 作用域取值异常提示（已退化为全部生效），供调用方记日志 */
        val scopeWarning: String? = null,
    )

    /**
     * 按音色取配置并决策（推荐入口）。
     *
     * @param voiceId 本次合成使用的音色；null = 文字设计音色等没有固定 id 的场景，
     *   此时用空快照（不应用任何风格）。
     */
    suspend fun resolveForVoice(
        text: String,
        voiceId: String?,
        styleControlEnabled: Boolean,
        source: StyleSource,
        perVoiceStyle: PerVoiceStyleConfig,
    ): Decision {
        val snapshot = voiceId
            ?.let { perVoiceStyle.styleSnapshot(it) }
            ?: PerVoiceStyleConfig.StyleSnapshot()
        return resolve(text, snapshot, styleControlEnabled, source)
    }

    /** 纯函数决策：给定一份风格快照，算出本次合成的文本与指令 */
    fun resolve(
        text: String,
        snapshot: PerVoiceStyleConfig.StyleSnapshot,
        styleControlEnabled: Boolean,
        source: StyleSource,
    ): Decision {
        val warning = if (isKnownScope(snapshot.styleScope)) {
            null
        } else {
            "未知风格作用域: ${snapshot.styleScope}，按 ALL 处理"
        }

        // 全局总开关（设置页）+ 作用域：任一不满足即不应用风格。
        // 风格控制只有这一个开关，不存在每音色开关。
        if (!styleControlEnabled || !scopeMatches(snapshot.styleScope, source)) {
            return Decision(text = text, styleInstruction = "", scopeWarning = warning)
        }

        if (snapshot.styleMode == PerVoiceStyleConfig.MODE_TAG) {
            return when (val result = TextPreprocessor.applyStyleTag(text, snapshot.styleTag)) {
                is TextPreprocessor.TagApplyResult.Tagged ->
                    Decision(text = result.text, styleInstruction = "", scopeWarning = warning)

                TextPreprocessor.TagApplyResult.SingingNotSupported ->
                    Decision(
                        text = text,
                        styleInstruction = "",
                        rejectedReason = REJECT_SINGING,
                        scopeWarning = warning,
                    )
            }
        }

        // 自然语言与导演两种模式的指令分开存放：各取各的，切换模式不会串味
        val instruction = if (snapshot.styleMode == PerVoiceStyleConfig.MODE_DIRECTOR) {
            snapshot.styleDirector
        } else {
            snapshot.styleInstruction
        }

        return Decision(
            text = text,
            styleInstruction = instruction,
            scopeWarning = warning,
        )
    }

    private fun isKnownScope(scope: String): Boolean =
        scope == PerVoiceStyleConfig.SCOPE_ALL ||
            scope == PerVoiceStyleConfig.SCOPE_HTTP_ONLY ||
            scope == PerVoiceStyleConfig.SCOPE_APP_ONLY

    private fun scopeMatches(scope: String, source: StyleSource): Boolean = when (scope) {
        PerVoiceStyleConfig.SCOPE_ALL -> true
        PerVoiceStyleConfig.SCOPE_HTTP_ONLY -> source == StyleSource.EXTERNAL
        PerVoiceStyleConfig.SCOPE_APP_ONLY -> source == StyleSource.APP
        // 历史脏值或拼写错误：退化为全部生效，避免风格静默失效
        else -> true
    }
}
