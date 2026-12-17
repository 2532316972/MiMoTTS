package com.mimotts.core.prefetch

import com.mimotts.data.presetVoices

/**
 * 预制音色的默认值：`prefetch_voice` 设置为空（没亲手选过）时生效。
 *
 * **界面与请求必须解析出同一个音色。** 音色烧进音频里，用户只能靠界面上显示的音色
 * 判断「已预制的内容该不该重跑」；一旦两处解析不同源，就会出现「窗口显示冰糖、
 * 实际请求的是别的音色」这种无从察觉的错配（真机出现过：请求侧回退到应用内选中的
 * 自建克隆音色，而窗口显示默认音色）。
 *
 * 因此这里是**唯一**的默认值来源：`PrefetchBookManager.effectiveVoice()`（查表过滤 +
 * 任务创建 + 回退合成）与章节选择页的音色弹窗都从这里取，不要各自写一份默认值。
 */
object PrefetchVoiceDefaults {
    /** 默认预制音色 id（预置音色之一） */
    const val VOICE_ID = "冰糖"

    /** 空设置的解析结果；`VOICE_ID` 不在预置列表时退回预置首项 */
    val resolvedVoiceId: String =
        presetVoices.firstOrNull { it.id == VOICE_ID }?.id ?: presetVoices.first().id
}
