package com.mimotts.tts

import android.speech.tts.TextToSpeech
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 系统 TTS 引擎标准握手契约的纯函数判定（设置页初始化依赖）。 */
class TtsEngineContractTest {

    @Test
    fun `可用语音列表包含中文与英文`() {
        val voices = TtsEngineContract.availableVoices()
        assertTrue("voices=$voices", voices.contains("zho-CHN"))
        assertTrue(voices.contains("eng"))
        // 不报裸语言 zho：设置页会把 zho 与 zho-CHN 显示成两个「中文」（真机反馈）
        assertTrue("不应包含裸语言 zho", !voices.contains("zho"))
    }

    @Test
    fun `中文请求返回可用并带中文试听文本`() {
        val (code, sample) = TtsEngineContract.sampleResult("zh")
        assertEquals(TextToSpeech.LANG_AVAILABLE, code)
        assertTrue("sample=$sample", !sample.isNullOrBlank())
    }

    @Test
    fun `未指定语言按中文兜底`() {
        val (code, sample) = TtsEngineContract.sampleResult(null)
        assertEquals(TextToSpeech.LANG_AVAILABLE, code)
        assertEquals(TtsEngineContract.SAMPLE_TEXT, sample)
    }

    @Test
    fun `非中文请求不带试听文本`() {
        val (_, sample) = TtsEngineContract.sampleResult("en")
        assertEquals(null, sample)
    }
}
