package com.mimotts.ui.synthesis

import com.mimotts.data.VoiceClone
import com.mimotts.data.VoiceItem
import com.mimotts.data.presetVoices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [resolveStyleVoiceId] 单元测试：应用内合成按音色应用风格，先要拿到正确的音色 ID。
 */
class SynthesisStyleVoiceIdTest {

    private val voices: List<VoiceItem> = presetVoices
    private val clones = listOf(
        VoiceClone(id = "clone-1", name = "我的音色", audioPath = "", mimeType = ""),
        VoiceClone(id = "clone-2", name = "内置音色", audioPath = "", mimeType = "", builtIn = true),
    )

    @Test
    fun `预置音色 - 返回选中预置的ID`() {
        val id = resolveStyleVoiceId(
            mode = SynthesisMode.PRESET,
            voices = voices,
            voiceIndex = 1,
            cloneVoices = clones,
            cloneIndex = 0,
        )

        assertEquals(voices[1].id, id)
    }

    @Test
    fun `克隆音色 - 返回选中克隆的ID（含内置音色）`() {
        val id = resolveStyleVoiceId(
            mode = SynthesisMode.VOICE_CLONE,
            voices = voices,
            voiceIndex = 0,
            cloneVoices = clones,
            cloneIndex = 1,
        )

        assertEquals("clone-2", id)
    }

    @Test
    fun `文字设计 - 没有固定音色ID不参与风格控制`() {
        val id = resolveStyleVoiceId(
            mode = SynthesisMode.VOICE_DESIGN,
            voices = voices,
            voiceIndex = 0,
            cloneVoices = clones,
            cloneIndex = 0,
        )

        assertNull(id)
    }

    @Test
    fun `索引越界 - 返回null而不是崩溃`() {
        assertNull(
            resolveStyleVoiceId(
                mode = SynthesisMode.PRESET,
                voices = voices,
                voiceIndex = 99,
                cloneVoices = clones,
                cloneIndex = 0,
            )
        )
        assertNull(
            resolveStyleVoiceId(
                mode = SynthesisMode.VOICE_CLONE,
                voices = voices,
                voiceIndex = 0,
                cloneVoices = emptyList(),
                cloneIndex = 0,
            )
        )
    }
}
