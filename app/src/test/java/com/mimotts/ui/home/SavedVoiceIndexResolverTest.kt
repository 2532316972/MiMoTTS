package com.mimotts.ui.home

import com.mimotts.data.VoiceCategory
import com.mimotts.data.VoiceItem
import com.mimotts.data.presetVoices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 首页音色选中下标解析测试。
 *
 * 覆盖「已保存音色 → 上次使用音色」的两级回退，以及克隆音色被删除后的退化路径：
 * 返回 null 表示不应改动当前下标（保持现状），而不是把它重置为 0。
 */
class SavedVoiceIndexResolverTest {

    private val avatarColor = presetVoices.first().avatarColor

    private fun cloneItem(id: String) =
        VoiceItem(id, id, "克隆音色", id.first().toString(), avatarColor, VoiceCategory.CLONE)

    private val cloneVoices = listOf(cloneItem("clone-a"), cloneItem("clone-b"))

    @Test
    fun `已保存音色为空时保持现状`() {
        assertNull(resolveSavedVoiceIndex(presetVoices, "", VoiceCategory.PRESET, "冰糖", ""))
    }

    @Test
    fun `已保存音色为空白时保持现状`() {
        assertNull(resolveSavedVoiceIndex(presetVoices, "   ", VoiceCategory.PRESET, "冰糖", ""))
    }

    @Test
    fun `已保存音色命中时返回其下标`() {
        // 茉莉在去掉 mimo_default 后位于下标 1
        assertEquals(1, resolveSavedVoiceIndex(presetVoices, "茉莉", VoiceCategory.PRESET, "", ""))
    }

    @Test
    fun `已保存音色不存在时回退到上次使用的预置音色`() {
        // 冰糖是预置首项，下标 0
        assertEquals(0, resolveSavedVoiceIndex(presetVoices, "已删除的声音", VoiceCategory.PRESET, "冰糖", ""))
    }

    @Test
    fun `已保存音色不存在且上次使用为空时保持现状`() {
        assertNull(resolveSavedVoiceIndex(presetVoices, "已删除的声音", VoiceCategory.PRESET, "", ""))
    }

    @Test
    fun `已保存音色不存在且回退目标也不在列表时保持现状`() {
        assertNull(resolveSavedVoiceIndex(presetVoices, "已删除的声音", VoiceCategory.PRESET, "也不存在", ""))
    }

    @Test
    fun `克隆分类下回退到上次使用的克隆音色`() {
        assertEquals(1, resolveSavedVoiceIndex(cloneVoices, "已删除的克隆", VoiceCategory.CLONE, "", "clone-b"))
    }

    @Test
    fun `克隆分类下不使用预置音色的回退值`() {
        // 分类必须隔离：否则从克隆页切回来会被预置音色的记忆值带偏
        assertNull(resolveSavedVoiceIndex(cloneVoices, "已删除的克隆", VoiceCategory.CLONE, "冰糖", ""))
    }

    @Test
    fun `预置分类下不使用克隆音色的回退值`() {
        assertNull(resolveSavedVoiceIndex(presetVoices, "已删除的声音", VoiceCategory.PRESET, "", "clone-a"))
    }

    @Test
    fun `音色列表为空时保持现状`() {
        assertNull(resolveSavedVoiceIndex(emptyList(), "冰糖", VoiceCategory.PRESET, "冰糖", ""))
    }

    @Test
    fun `列表变短后旧下标不再命中则保持现状`() {
        // 模拟用户删掉了 clone-b，此时既不命中已保存项也不命中回退项
        val shrunk = listOf(cloneItem("clone-a"))
        assertNull(resolveSavedVoiceIndex(shrunk, "clone-b", VoiceCategory.CLONE, "clone-b", ""))
    }
}
