package com.mimotts.core

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [BuiltInStyleResetter] 单元测试。
 *
 * 覆盖：内置音色重置为默认值、用户改动被覆盖、非内置音色不重置。
 */
class BuiltInStyleResetterTest {

    private lateinit var cloneManager: VoiceCloneManager
    private lateinit var styleConfig: InMemoryPerVoiceStyleConfig

    private val voiceId = "builtin-yujie"
    private val instruction = VoiceCloneManager.BUILTIN_YUJIE_STYLE_INSTRUCTION
    private val tag = VoiceCloneManager.BUILTIN_YUJIE_STYLE_TAG

    @Before
    fun setUp() {
        cloneManager = mockk {
            every { builtInStyleConfig(voiceId) } returns (instruction to tag)
            every { builtInStyleConfig("custom-voice") } returns null
        }
        styleConfig = InMemoryPerVoiceStyleConfig()
    }

    private fun resetter() = BuiltInStyleResetter(cloneManager, styleConfig)

    private fun snapshotOf(id: String) = runBlocking { styleConfig.styleSnapshot(id) }

    @Test
    fun `内置音色 - 重置为内置默认并回到导演模式`() = runBlocking {
        val ok = resetter().reset(voiceId)

        assertTrue(ok)
        val snap = snapshotOf(voiceId)
        // 内置指令是导演格式，应写入导演字段
        assertEquals(instruction, snap.styleDirector)
        assertEquals("", snap.styleInstruction)
        assertEquals(tag, snap.styleTag)
        assertEquals(PerVoiceStyleConfig.MODE_DIRECTOR, snap.styleMode)
        assertEquals(PerVoiceStyleConfig.SCOPE_ALL, snap.styleScope)
    }

    @Test
    fun `内置音色 - 重置会覆盖用户的自定义改动`() = runBlocking {
        styleConfig.setStyleInstruction(voiceId, "我自己写的指令")
        styleConfig.setStyleDirector(voiceId, "我自己写的导演")
        styleConfig.setStyleTag(voiceId, "自定义标签")
        styleConfig.setStyleMode(voiceId, PerVoiceStyleConfig.MODE_NATURAL)

        resetter().reset(voiceId)

        val snap = snapshotOf(voiceId)
        assertEquals(instruction, snap.styleDirector)
        assertEquals("", snap.styleInstruction)
        assertEquals(tag, snap.styleTag)
        assertEquals(PerVoiceStyleConfig.MODE_DIRECTOR, snap.styleMode)
    }

    @Test
    fun `非内置音色 - 不重置且配置保持不变`() = runBlocking {
        styleConfig.setStyleInstruction("custom-voice", "我自己的指令")

        val ok = resetter().reset("custom-voice")

        assertFalse(ok)
        assertEquals("我自己的指令", snapshotOf("custom-voice").styleInstruction)
    }
}
