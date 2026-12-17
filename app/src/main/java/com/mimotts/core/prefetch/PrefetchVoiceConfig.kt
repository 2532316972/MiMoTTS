package com.mimotts.core.prefetch

/**
 * 预制音色配置窄接口。
 *
 * 预制音色与语速不同：语速可本地变速（不固化），**音色烧进音频里**——
 * 生成、查表命中、回退合成三处必须使用同一个音色，否则听感混杂。
 * 返回空白表示「尚未亲手选过」，由 [PrefetchBookManager.effectiveVoice] 解析为
 * [PrefetchVoiceDefaults] 的默认音色（**不**跟随应用内选中音色）。
 */
interface PrefetchVoiceConfig {
    /** 预制音色（voiceId）；空白 = 尚未亲手选过，用 [PrefetchVoiceDefaults] 的默认音色 */
    suspend fun prefetchVoice(): String
}
