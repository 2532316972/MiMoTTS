package com.mimotts.tts

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.speech.tts.TextToSpeech
import com.mimotts.text.ServiceText

/**
 * 系统 TTS 引擎标准契约的两个辅助 Activity（对应 AOSP `com.svox.pico`/Google TTS 的同名实现）。
 *
 * 设置页（`TextToSpeechSettings`）在 bind 引擎 Service 之后，还会用
 * `startActivityForResult` 依次发起两个握手，缺一个初始化就不完整：
 *
 *  1. [ACTION_CHECK_TTS_DATA]（`android.speech.tts.engine.CheckVoiceData`）：
 *     问引擎「支持哪些语言」。必须返回 [TextToSpeech.Engine.CHECK_VOICE_DATA_PASS]，
 *     并用 [TextToSpeech.Engine.EXTRA_AVAILABLE_VOICES] 带回 ISO3 语言串列表
 *     （如 `zho` / `zho-CHN`）。设置页用它填充「语言」下拉框并判定默认语言可用性；
 *     没实现这个 Activity → 列表为空 → 语言下拉框禁用、试听按钮灰。
 *  2. [ACTION_GET_SAMPLE_TEXT]（`android.speech.tts.engine.GetSampleText`）：
 *     要一段试听文本。返回 [TextToSpeech.LANG_AVAILABLE] 并带 `sampleText` extra；
 *     没实现 → 设置页退回内置英文兜底句（中文环境下体验差）。
 *
 * 两者都是无 UI 的轻量 Activity（finish 自己、setResult），不进入用户视线；
 * `noHistory + excludeFromRecents` 兜底，保证即使被拉到前台也不留痕迹。
 *
 * 判定逻辑抽成纯函数（[availableVoices] / [sampleResult]）便于 JVM 单测，
 * Activity 的 onCreate 只做「调用纯函数 + setResult + finish」。
 */
object TtsEngineContract {

    /**
     * CheckVoiceData 应报告的可用语音列表（ISO3 语言串）。
     * 与 [MimoTtsEngineService.onIsLanguageAvailable] 同一口径：中文（含 CN）全支持、英文可用。
     * 只报「语言-地区」全量形式（zho-CHN / eng），不报裸语言（zho）——设置页会把每条解析成
     * 一个下拉项，裸语言与全量形式会显示成两个几乎相同的「中文」，徒增困惑（真机反馈）。
     */
    fun availableVoices(): ArrayList<String> = arrayListOf("zho-CHN", "eng")

    /**
     * GetSampleText 的返回：中文（或未指定语言）→ 带中文试听句；
     * 其它语言 → 不带 sampleText（设置页退回自己的兜底句）。
     * 返回 (resultCode, sampleText?)。
     */
    fun sampleResult(language: String?): Pair<Int, String?> {
        val isChinese = language == null || language.lowercase() in setOf("zh", "chi", "zho")
        return if (isChinese) TextToSpeech.LANG_AVAILABLE to SAMPLE_TEXT
        else TextToSpeech.LANG_AVAILABLE to null
    }

    const val SAMPLE_TEXT = ServiceText.ttsSample
}

/** 「检查语音数据」握手：报告引擎支持的语音（语言）列表。 */
class CheckVoiceData : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val result = Intent()
        result.putStringArrayListExtra(
            TextToSpeech.Engine.EXTRA_AVAILABLE_VOICES,
            TtsEngineContract.availableVoices(),
        )
        result.putStringArrayListExtra(TextToSpeech.Engine.EXTRA_UNAVAILABLE_VOICES, ArrayList())
        setResult(TextToSpeech.Engine.CHECK_VOICE_DATA_PASS, result)
        finish()
    }
}

/** 「获取试听文本」握手：给设置页一段中文试听句子。 */
class GetSampleText : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val (code, sample) = TtsEngineContract.sampleResult(intent?.getStringExtra("language"))
        val result = Intent()
        if (sample != null) result.putExtra("sampleText", sample)
        setResult(code, result)
        finish()
    }
}
