package com.mimotts.core

import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [VoiceRemovalCoordinator] 单元测试。
 *
 * 锁定契约：删除音色必须连风格配置一起删。风格 key 是 MD5(voiceId)，
 * 音色删除后无法反查归属，只在 VoiceCloneManager 里删音频会让 6 条 key 永久残留；
 * 而重建同名音色又是新 voiceId，旧配置既用不上也删不掉。
 */
class VoiceRemovalCoordinatorTest {

    @Test
    fun `删除音色 - 同时清理该音色的全部风格配置`() = runTest {
        val cloneManager = mockk<VoiceCloneManager>(relaxed = true)
        val styleConfig = InMemoryPerVoiceStyleConfig()
        styleConfig.setStyleInstruction("clone-1", "温柔")
        styleConfig.setStyleDirector("clone-1", "【角色】说书人")
        styleConfig.setStyleTag("clone-1", "治愈")
        styleConfig.setStyleMode("clone-1", PerVoiceStyleConfig.MODE_DIRECTOR)
        styleConfig.setStyleScope("clone-1", PerVoiceStyleConfig.SCOPE_APP_ONLY)

        VoiceRemovalCoordinator(cloneManager, styleConfig).remove("clone-1")

        verify { cloneManager.removeClone("clone-1") }
        val snap = styleConfig.styleSnapshot("clone-1")
        assertEquals("", snap.styleInstruction)
        assertEquals("", snap.styleDirector)
        assertEquals("", snap.styleTag)
        assertEquals(0, snap.styleMode)
        assertEquals(PerVoiceStyleConfig.SCOPE_ALL, snap.styleScope)
    }

    @Test
    fun `删除音色 - 不影响其他音色的风格配置`() = runTest {
        val cloneManager = mockk<VoiceCloneManager>(relaxed = true)
        val styleConfig = InMemoryPerVoiceStyleConfig()
        styleConfig.setStyleInstruction("clone-1", "温柔")
        styleConfig.setStyleInstruction("clone-2", "愤怒")

        VoiceRemovalCoordinator(cloneManager, styleConfig).remove("clone-1")

        assertEquals("", styleConfig.styleSnapshot("clone-1").styleInstruction)
        assertEquals("愤怒", styleConfig.styleSnapshot("clone-2").styleInstruction)
    }
}
