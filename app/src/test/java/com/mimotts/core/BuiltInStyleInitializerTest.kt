package com.mimotts.core

import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [BuiltInStyleInitializer] 单元测试。
 *
 * 覆盖：首次启动写入内置风格（导演模式）、重复启动不覆盖、内置音色未注册时不落标记。
 */
class BuiltInStyleInitializerTest {

    private lateinit var prefs: SharedPreferences
    private lateinit var editor: SharedPreferences.Editor
    private lateinit var cloneManager: VoiceCloneManager
    private lateinit var styleConfig: RecordingStyleConfig

    private val instruction = VoiceCloneManager.BUILTIN_YUJIE_STYLE_INSTRUCTION
    private val tag = VoiceCloneManager.BUILTIN_YUJIE_STYLE_TAG
    private val voiceId = "builtin-yujie"

    @Before
    fun setUp() {
        editor = mockk(relaxed = true)
        prefs = mockk {
            every { edit() } returns editor
            every { editor.putBoolean(any(), any()) } returns editor
            every { editor.apply() } answers { }
            every { getBoolean(any(), any()) } returns false
        }

        cloneManager = mockk {
            every { getBuiltInStyleConfigs() } returns mapOf(voiceId to (instruction to tag))
        }

        styleConfig = RecordingStyleConfig()
    }

    private fun initializer() = BuiltInStyleInitializer(prefs, cloneManager, styleConfig)

    @Test
    fun `首次初始化 - 写入内置指令并默认导演模式`() {
        runBlocking { initializer().initIfNeeded() }

        val snap = styleConfig.snapshot(voiceId)
        // 内置指令是「角色/场景/指导」三段导演格式，写入导演字段
        assertEquals(instruction, snap.styleDirector)
        assertEquals(tag, snap.styleTag)
        assertEquals(PerVoiceStyleConfig.MODE_DIRECTOR, snap.styleMode)
        assertEquals(PerVoiceStyleConfig.SCOPE_ALL, snap.styleScope)
    }

    @Test
    fun `已初始化过 - 不重复写入`() {
        every { prefs.getBoolean(BuiltInStyleInitializer.KEY_INITIALIZED, false) } returns true

        runBlocking { initializer().initIfNeeded() }

        assertEquals(0, styleConfig.writeCount)
        assertTrue(styleConfig.snapshot(voiceId).styleDirector.isEmpty())
    }

    @Test
    fun `内置音色尚未注册 - 不写标记以便下次重试`() {
        every { cloneManager.getBuiltInStyleConfigs() } returns emptyMap()

        runBlocking { initializer().initIfNeeded() }

        assertFalse(styleConfig.has(voiceId))
        assertEquals(0, styleConfig.writeCount)
    }

    /** 记录写入次数的内存版 [PerVoiceStyleConfig]。 */
    private class RecordingStyleConfig : PerVoiceStyleConfig {

        private val store = mutableMapOf<String, PerVoiceStyleConfig.StyleSnapshot>()
        var writeCount = 0
            private set

        fun has(voiceId: String) = store.containsKey(voiceId)

        fun snapshot(voiceId: String): PerVoiceStyleConfig.StyleSnapshot =
            store[voiceId] ?: PerVoiceStyleConfig.StyleSnapshot()

        override suspend fun styleSnapshot(voiceId: String): PerVoiceStyleConfig.StyleSnapshot =
            snapshot(voiceId)

        override suspend fun saveStyle(voiceId: String, snapshot: PerVoiceStyleConfig.StyleSnapshot) {
            writeCount++
            store[voiceId] = snapshot
        }

        override suspend fun updateStyle(
            voiceId: String,
            transform: PerVoiceStyleConfig.StyleSnapshot.() -> PerVoiceStyleConfig.StyleSnapshot,
        ) {
            writeCount++
            store[voiceId] = snapshot(voiceId).transform()
        }

        override suspend fun removeVoice(voiceId: String) {
            store.remove(voiceId)
        }
    }
}
