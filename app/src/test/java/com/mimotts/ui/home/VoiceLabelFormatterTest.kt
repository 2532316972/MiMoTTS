package com.mimotts.ui.home

import com.mimotts.data.VoiceCategory
import com.mimotts.data.VoiceItem
import com.mimotts.data.presetVoices
import org.junit.Assert.assertEquals
import org.junit.Test

/** 首页选中音色标签格式化测试。 */
class VoiceLabelFormatterTest {

    private val avatarColor = presetVoices.first().avatarColor

    private fun voice(
        id: String,
        displayName: String,
        subtitle: String,
        category: VoiceCategory
    ) = VoiceItem(id, displayName, subtitle, displayName.first().toString(), avatarColor, category)

    @Test
    fun `预置音色显示名称与副标题`() {
        assertEquals("冰糖 (中文女声)", formatSelectedVoiceLabel(presetVoices.first { it.id == "冰糖" }))
    }

    @Test
    fun `预置音色目录不含已下线的默认音色`() {
        // mimo_default 的实际音色随部署集群变化（中国集群 冰糖 / 其他集群 Mia），
        // 不能作为可选项暴露；默认直接就是冰糖。
        assertEquals(null, presetVoices.firstOrNull { it.id == "mimo_default" })
        assertEquals("冰糖", presetVoices.first().id)
    }

    @Test
    fun `克隆音色显示名称与截断的ID`() {
        val clone = voice("0123456789abcdefghij", "我的声音", "克隆音色", VoiceCategory.CLONE)
        assertEquals("我的声音 (0123456789abcd...)", formatSelectedVoiceLabel(clone))
    }

    @Test
    fun `克隆音色ID不足14位时不补位`() {
        val clone = voice("abc", "短ID", "克隆音色", VoiceCategory.CLONE)
        assertEquals("短ID (abc...)", formatSelectedVoiceLabel(clone))
    }

    @Test
    fun `克隆音色不显示副标题`() {
        val clone = voice("clone-1", "我的声音", "克隆音色", VoiceCategory.CLONE)
        assertEquals(false, formatSelectedVoiceLabel(clone).contains("克隆音色"))
    }
}
