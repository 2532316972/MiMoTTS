package com.mimotts.core

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PerVoiceStyleConfigTest {

    private val config = InMemoryPerVoiceStyleConfig()

    @Test
    fun `未配置的音色读回默认值`() = runTest {
        val snap = config.styleSnapshot("冰糖")
        assertEquals("", snap.styleInstruction)
        assertEquals("", snap.styleDirector)
        assertEquals("", snap.styleTag)
        assertEquals("ALL", snap.styleScope)
    }

    @Test
    fun `写入后读回一致`() = runTest {
        config.setStyleInstruction("冰糖", "温柔朗读")
        config.setStyleDirector("冰糖", "【角色】说书人")
        config.setStyleTag("冰糖", "治愈")
        config.setStyleScope("冰糖", "HTTP_ONLY")

        val snap = config.styleSnapshot("冰糖")
        assertEquals("温柔朗读", snap.styleInstruction)
        assertEquals("【角色】说书人", snap.styleDirector)
        assertEquals("治愈", snap.styleTag)
        assertEquals("HTTP_ONLY", snap.styleScope)
    }

    @Test
    fun `不同音色互不影响`() = runTest {
        config.setStyleInstruction("冰糖", "温柔")
        config.setStyleInstruction("阿来", "愤怒")

        assertEquals("温柔", config.styleSnapshot("冰糖").styleInstruction)
        assertEquals("愤怒", config.styleSnapshot("阿来").styleInstruction)
    }

    @Test
    fun `覆写已有配置`() = runTest {
        config.setStyleInstruction("冰糖", "温柔")
        config.setStyleInstruction("冰糖", "愤怒")

        assertEquals("愤怒", config.styleSnapshot("冰糖").styleInstruction)
    }

    @Test
    fun `部分字段覆写不影响其他字段`() = runTest {
        config.setStyleInstruction("冰糖", "温柔")
        config.setStyleTag("冰糖", "治愈")

        config.setStyleInstruction("冰糖", "愤怒")

        val snap = config.styleSnapshot("冰糖")
        assertEquals("愤怒", snap.styleInstruction)
        assertEquals("治愈", snap.styleTag)
    }

    @Test
    fun `UUID 格式 voiceId 正常工作`() = runTest {
        val uuid = "550e8400-e29b-41d4-a716-446655440000"
        config.setStyleInstruction(uuid, "枕边说书人")
        assertEquals("枕边说书人", config.styleSnapshot(uuid).styleInstruction)
    }

    @Test
    fun `StyleSnapshot 默认值正确`() {
        val snap = PerVoiceStyleConfig.StyleSnapshot()
        assertEquals("", snap.styleInstruction)
        assertEquals("", snap.styleDirector)
        assertEquals("", snap.styleTag)
        assertEquals("ALL", snap.styleScope)
        assertEquals(0, snap.styleMode)
    }

    @Test
    fun `模式写入后读回一致`() = runTest {
        config.setStyleMode("冰糖", 2)
        assertEquals(2, config.styleSnapshot("冰糖").styleMode)
    }

    @Test
    fun `不同音色模式互不影响`() = runTest {
        config.setStyleMode("冰糖", 2)
        config.setStyleMode("阿来", 0)

        assertEquals(2, config.styleSnapshot("冰糖").styleMode)
        assertEquals(0, config.styleSnapshot("阿来").styleMode)
    }

    // ── 自然语言 / 导演 双字段 ──

    @Test
    fun `自然语言与导演指令分开存储互不覆盖`() = runTest {
        config.setStyleInstruction("冰糖", "用温柔的声音读")
        config.setStyleDirector("冰糖", "【角色】说书人\n\n【场景】深夜")

        val snap = config.styleSnapshot("冰糖")
        assertEquals("用温柔的声音读", snap.styleInstruction)
        assertEquals("【角色】说书人\n\n【场景】深夜", snap.styleDirector)
    }

    @Test
    fun `切换模式不会擦掉另一模式的内容`() = runTest {
        config.setStyleInstruction("冰糖", "用温柔的声音读")
        config.setStyleDirector("冰糖", "【角色】说书人")
        config.setStyleMode("冰糖", PerVoiceStyleConfig.MODE_DIRECTOR)

        val snap = config.styleSnapshot("冰糖")
        assertEquals(PerVoiceStyleConfig.MODE_DIRECTOR, snap.styleMode)
        assertEquals("用温柔的声音读", snap.styleInstruction)
        assertEquals("【角色】说书人", snap.styleDirector)
    }

    // ── removeVoice ──

    @Test
    fun `removeVoice - 清空该音色的全部风格配置`() = runTest {
        config.setStyleInstruction("冰糖", "温柔")
        config.setStyleDirector("冰糖", "【角色】说书人")
        config.setStyleTag("冰糖", "治愈")
        config.setStyleScope("冰糖", "APP_ONLY")
        config.setStyleMode("冰糖", 2)

        config.removeVoice("冰糖")

        val snap = config.styleSnapshot("冰糖")
        assertEquals("", snap.styleInstruction)
        assertEquals("", snap.styleDirector)
        assertEquals("", snap.styleTag)
        assertEquals("ALL", snap.styleScope)
        assertEquals(0, snap.styleMode)
    }

    @Test
    fun `removeVoice - 不影响其他音色`() = runTest {
        config.setStyleInstruction("冰糖", "温柔")
        config.setStyleInstruction("阿来", "愤怒")

        config.removeVoice("冰糖")

        assertEquals("", config.styleSnapshot("冰糖").styleInstruction)
        assertEquals("愤怒", config.styleSnapshot("阿来").styleInstruction)
    }
}
