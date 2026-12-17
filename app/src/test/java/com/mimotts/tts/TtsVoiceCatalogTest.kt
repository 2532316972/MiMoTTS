package com.mimotts.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [TtsVoiceCatalog] 单元测试。
 *
 * Voice name 是第三方客户端音色选择器直接展示的句柄：预置音色必须用显示名，
 * 克隆音色必须带 id 前缀去重；默认音色解析链为
 * 应用内选中音色 → 预置兜底（系统 TTS 专属设置已随设置页一并删除）。
 */
class TtsVoiceCatalogTest {

    private val catalog = TtsVoiceCatalog(
        presets = listOf(
            TtsVoiceCatalog.PresetVoice("mimo_default", "默认", "zh-CN"),
            TtsVoiceCatalog.PresetVoice("冰糖", "冰糖", "zh-CN"),
            TtsVoiceCatalog.PresetVoice("Mia", "Mia", "en-US"),
        ),
        clonesProvider = { listOf("clone1" to "小芳") },
    )

    @Test
    fun `voices - 预置音色name为显示名 克隆音色name带id前缀`() {
        val voices = catalog.voices()

        val presetNames = voices.filter { !it.isClone }.map { it.name }
        assertEquals(listOf("默认", "冰糖", "Mia"), presetNames)

        val clone = voices.first { it.isClone }
        assertEquals("小芳·clone1", clone.name)
        assertEquals("clone1", clone.voiceId)
    }

    @Test
    fun `resolve - name到音色id映射 未知名返回null`() {
        assertEquals("mimo_default", catalog.resolve("默认"))
        assertEquals("冰糖", catalog.resolve("冰糖"))
        assertEquals("Mia", catalog.resolve("Mia"))
        assertEquals("clone1", catalog.resolve("小芳·clone1"))
        assertNull(catalog.resolve("不存在"))
        assertNull(catalog.resolve("mimo_default")) // 内部 id 不是 Voice name（预置 name = 显示名）
    }

    @Test
    fun `defaultVoiceId - 应用内选中音色生效 含克隆音色`() {
        assertEquals("冰糖", catalog.defaultVoiceId("冰糖"))
        assertEquals("clone1", catalog.defaultVoiceId("clone1"))
    }

    @Test
    fun `defaultVoiceId - 选中音色失效时回退预置兜底音色`() {
        // 兜底 id 是冰糖：mimo_default 的实际音色随部署集群变化，不能拿来做兜底
        assertEquals("冰糖", catalog.defaultVoiceId("已删除的音色"))
        assertEquals("冰糖", catalog.defaultVoiceId(""))
    }

    @Test
    fun `defaultVoiceName - 中文走默认链 英文回退英文音色`() {
        assertEquals("冰糖", catalog.defaultVoiceName("冰糖"))
        assertEquals("Mia", catalog.defaultVoiceNameFor("en", "冰糖"))
        assertEquals("冰糖", catalog.defaultVoiceName("ghost"))
    }

    @Test
    fun `defaultVoiceNameFor - 英文请求尊重用户设置`() {
        val cat = TtsVoiceCatalog(
            presets = listOf(
                TtsVoiceCatalog.PresetVoice("冰糖", "冰糖", "zh-CN"),
                TtsVoiceCatalog.PresetVoice("Chloe", "Chloe", "en-US"),
                TtsVoiceCatalog.PresetVoice("Mia", "Mia", "en-US"),
            ),
            clonesProvider = { emptyList() },
        )

        // 英文请求优先用户选中的英文音色
        assertEquals("Mia", cat.defaultVoiceNameFor("en", "Mia"))
        // 中文请求走默认链，不做语言过滤
        assertEquals("冰糖", cat.defaultVoiceNameFor("zh-CN", "冰糖"))
        // 用户在英文请求下没有选英文音色：回退目录第一个英文音色
        assertEquals("Chloe", cat.defaultVoiceNameFor("en", "冰糖"))
    }
}
