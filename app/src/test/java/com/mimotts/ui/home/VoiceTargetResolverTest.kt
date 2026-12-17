package com.mimotts.ui.home

import com.mimotts.data.VoiceClone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceTargetResolverTest {

    private fun clone(id: String) = VoiceClone(id = id, name = "clone_$id", audioPath = "", mimeType = "")

    // ---- resolveCloneVoiceTarget ----

    @Test
    fun `克隆列表为空时返回null`() {
        assertNull(resolveCloneVoiceTarget(emptyList(), "any"))
    }

    @Test
    fun `上次使用的克隆音色存在时返回其ID`() {
        val clones = listOf(clone("a"), clone("b"), clone("c"))
        assertEquals("b", resolveCloneVoiceTarget(clones, "b"))
    }

    @Test
    fun `上次使用的克隆音色不存在时回退到第一个`() {
        val clones = listOf(clone("a"), clone("b"))
        assertEquals("a", resolveCloneVoiceTarget(clones, "nonexistent"))
    }

    @Test
    fun `上次使用的ID为空字符串时回退到第一个`() {
        val clones = listOf(clone("x"), clone("y"))
        assertEquals("x", resolveCloneVoiceTarget(clones, ""))
    }

    // ---- resolvePresetVoiceTarget ----

    @Test
    fun `上次使用的预置音色存在时返回其ID`() {
        assertEquals("冰糖", resolvePresetVoiceTarget("冰糖"))
    }

    @Test
    fun `上次使用的预置音色不存在时回退到预置首项`() {
        // 预置首项现在是冰糖（mimo_default 已下线，不再是首项）
        assertEquals("冰糖", resolvePresetVoiceTarget("nonexistent"))
    }

    @Test
    fun `上次使用的ID为空字符串时回退到预置首项`() {
        assertEquals("冰糖", resolvePresetVoiceTarget(""))
    }
}
