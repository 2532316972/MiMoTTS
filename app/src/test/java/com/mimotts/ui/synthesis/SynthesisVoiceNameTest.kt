package com.mimotts.ui.synthesis

import com.mimotts.data.VoiceClone
import com.mimotts.data.presetVoices
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 合成页当前音色名解析测试。
 *
 * 期望值来自音色列表本身（预置音色的 displayName、克隆音色的 name），
 * 而不是把实现里的表达式再抄一遍。
 */
class SynthesisVoiceNameTest {

    private fun clone(id: String, name: String) = VoiceClone(id = id, name = name, audioPath = "", mimeType = "")

    private val cloneVoices = listOf(clone("c1", "我的声音"), clone("c2", "旁白"))
    private val cloneLookup: (String) -> VoiceClone? = { id -> cloneVoices.find { it.id == id } }

    // ---- 预置音色 ----

    @Test
    fun `预置音色返回其显示名`() {
        assertEquals(
            "冰糖",
            resolveCurrentVoiceName(
                mode = SynthesisMode.PRESET,
                voices = presetVoices,
                voiceIndex = presetVoices.indexOfFirst { it.id == "冰糖" },
                cloneVoices = cloneVoices,
                cloneIndex = 0,
                voiceDesignText = ""
            )
        )
    }

    @Test
    fun `预置音色下标越界时回退到第一个`() {
        // 上次使用的音色被移除后，下标可能仍指向旧位置，不能崩溃
        assertEquals(
            "冰糖",
            resolveCurrentVoiceName(
                mode = SynthesisMode.PRESET,
                voices = presetVoices,
                voiceIndex = 99,
                cloneVoices = cloneVoices,
                cloneIndex = 0,
                voiceDesignText = ""
            )
        )
    }

    @Test
    fun `预置音色下标为负数时回退到第一个`() {
        assertEquals(
            "冰糖",
            resolveCurrentVoiceName(
                mode = SynthesisMode.PRESET,
                voices = presetVoices,
                voiceIndex = -1,
                cloneVoices = cloneVoices,
                cloneIndex = 0,
                voiceDesignText = ""
            )
        )
    }

    // ---- 音色克隆 ----

    @Test
    fun `克隆音色返回克隆名`() {
        assertEquals(
            "旁白",
            resolveCurrentVoiceName(
                mode = SynthesisMode.VOICE_CLONE,
                voices = presetVoices,
                voiceIndex = 0,
                cloneVoices = cloneVoices,
                cloneIndex = 1,
                voiceDesignText = "",
                cloneLookup = cloneLookup
            )
        )
    }

    @Test
    fun `克隆下标越界时返回未知`() {
        assertEquals(
            "未知",
            resolveCurrentVoiceName(
                mode = SynthesisMode.VOICE_CLONE,
                voices = presetVoices,
                voiceIndex = 0,
                cloneVoices = cloneVoices,
                cloneIndex = 5,
                voiceDesignText = "",
                cloneLookup = cloneLookup
            )
        )
    }

    @Test
    fun `克隆列表为空时返回未知`() {
        // 用户在验证通过后删除了克隆音色，属于 TOCTOU 场景
        assertEquals(
            "未知",
            resolveCurrentVoiceName(
                mode = SynthesisMode.VOICE_CLONE,
                voices = presetVoices,
                voiceIndex = 0,
                cloneVoices = emptyList(),
                cloneIndex = 0,
                voiceDesignText = "",
                cloneLookup = cloneLookup
            )
        )
    }

    @Test
    fun `克隆音色查不到名字时回退为原始ID`() {
        assertEquals(
            "c1",
            resolveCurrentVoiceName(
                mode = SynthesisMode.VOICE_CLONE,
                voices = presetVoices,
                voiceIndex = 0,
                cloneVoices = cloneVoices,
                cloneIndex = 0,
                voiceDesignText = ""
            )
        )
    }

    // ---- 文字设计 ----

    @Test
    fun `文字设计返回用户输入的描述`() {
        assertEquals(
            "温柔的年轻女声",
            resolveCurrentVoiceName(
                mode = SynthesisMode.VOICE_DESIGN,
                voices = presetVoices,
                voiceIndex = 0,
                cloneVoices = cloneVoices,
                cloneIndex = 0,
                voiceDesignText = "温柔的年轻女声"
            )
        )
    }

    @Test
    fun `文字设计未填写时返回默认名`() {
        assertEquals(
            "文字设计",
            resolveCurrentVoiceName(
                mode = SynthesisMode.VOICE_DESIGN,
                voices = presetVoices,
                voiceIndex = 0,
                cloneVoices = cloneVoices,
                cloneIndex = 0,
                voiceDesignText = ""
            )
        )
    }

    @Test
    fun `文字设计只输入空白时返回默认名`() {
        assertEquals(
            "文字设计",
            resolveCurrentVoiceName(
                mode = SynthesisMode.VOICE_DESIGN,
                voices = presetVoices,
                voiceIndex = 0,
                cloneVoices = cloneVoices,
                cloneIndex = 0,
                voiceDesignText = "   "
            )
        )
    }
}
