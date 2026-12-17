package com.mimotts.core.prefetch

import java.io.File

/**
 * 预制音频查表抽象：解耦 HTTP 预制端点与任务编排器（测试可注入 fake）。
 *
 * 命中返回该段**原速** MP3 文件（播放端点按请求语速本地变速：speed=10 直接
 * 返回字节，≠10 经 [com.mimotts.audio.AudioDecoder] 解码 + Sonic 变速重编）；
 * 未命中 / 命中但文件缺失返回 null（由调用方决定回退语义）。
 *
 * [effectiveVoice] 是查表侧的音色策略：预制音色设置，空白（尚未亲手选过）时用
 * [PrefetchVoiceDefaults] 的默认音色——与界面弹窗同一来源。回退实时合成必须用它：
 * 音色烧进预制音频，查表过滤与回退合成共用同一解析，否则会出现「查得到但音色不一致」
 * 或「查不到却用了别的音色合成」。
 */
interface PrefetchLookup {
    suspend fun lookupSegment(text: String): File?

    /** 当前生效的预制音色（查表过滤与回退合成同源） */
    suspend fun effectiveVoice(): String
}
