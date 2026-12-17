package com.mimotts.core

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * [PerVoiceStyleManager]（DataStore 版）单元测试。
 *
 * 与 [PerVoiceStyleConfigTest]（内存版）分工：内存版锁定**语义**，
 * 这里锁定**落盘形状**——尤其是「一次编辑 = 一次事务」这条约定：
 * 风格页一次编辑涉及 5 个字段，分多次写在中途失败会留下半截状态
 * （模式已切、指令没跟上），用户看不见却会改变实际朗读效果。
 */
class PerVoiceStyleManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private var dataStoreScope: CoroutineScope? = null

    @After
    fun tearDown() {
        dataStoreScope?.cancel()
        dataStoreScope = null
    }

    private fun createManager(): PerVoiceStyleManager {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        dataStoreScope = scope
        val dataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { File(tempFolder.root, "style.preferences_pb") },
        )
        return PerVoiceStyleManager(dataStore)
    }

    @Test
    fun `saveStyle - 五个字段一次落盘全部写进去`() = runTest {
        val manager = createManager()

        manager.saveStyle(
            "冰糖",
            PerVoiceStyleConfig.StyleSnapshot(
                styleInstruction = "用温柔的声音读",
                styleDirector = "【角色】说书人",
                styleTag = "治愈",
                styleScope = PerVoiceStyleConfig.SCOPE_APP_ONLY,
                styleMode = PerVoiceStyleConfig.MODE_DIRECTOR,
            )
        )

        val snap = manager.styleSnapshot("冰糖")
        assertEquals("用温柔的声音读", snap.styleInstruction)
        assertEquals("【角色】说书人", snap.styleDirector)
        assertEquals("治愈", snap.styleTag)
        assertEquals(PerVoiceStyleConfig.SCOPE_APP_ONLY, snap.styleScope)
        assertEquals(PerVoiceStyleConfig.MODE_DIRECTOR, snap.styleMode)
    }

    @Test
    fun `saveStyle - 覆盖式写入不留旧字段残留`() = runTest {
        val manager = createManager()
        manager.saveStyle(
            "冰糖",
            PerVoiceStyleConfig.StyleSnapshot(
                styleInstruction = "旧指令",
                styleTag = "旧标签",
                styleMode = PerVoiceStyleConfig.MODE_TAG,
            )
        )

        manager.saveStyle("冰糖", PerVoiceStyleConfig.StyleSnapshot())

        val snap = manager.styleSnapshot("冰糖")
        assertEquals("", snap.styleInstruction)
        assertEquals("", snap.styleTag)
        assertEquals(0, snap.styleMode)
    }

    @Test
    fun `updateStyle - 只改一个字段且其余字段不受影响`() = runTest {
        val manager = createManager()
        manager.saveStyle(
            "冰糖",
            PerVoiceStyleConfig.StyleSnapshot(
                styleInstruction = "用温柔的声音读",
                styleTag = "治愈",
            )
        )

        manager.updateStyle("冰糖") { copy(styleMode = PerVoiceStyleConfig.MODE_DIRECTOR) }

        val snap = manager.styleSnapshot("冰糖")
        assertEquals(PerVoiceStyleConfig.MODE_DIRECTOR, snap.styleMode)
        assertEquals("用温柔的声音读", snap.styleInstruction)
        assertEquals("治愈", snap.styleTag)
    }

    @Test
    fun `不同音色互不影响`() = runTest {
        val manager = createManager()

        manager.saveStyle("冰糖", PerVoiceStyleConfig.StyleSnapshot(styleInstruction = "温柔"))
        manager.saveStyle("阿来", PerVoiceStyleConfig.StyleSnapshot(styleInstruction = "愤怒"))

        assertEquals("温柔", manager.styleSnapshot("冰糖").styleInstruction)
        assertEquals("愤怒", manager.styleSnapshot("阿来").styleInstruction)
    }

    @Test
    fun `removeVoice - 清空该音色的全部风格配置且不影响其它音色`() = runTest {
        val manager = createManager()
        manager.saveStyle(
            "冰糖",
            PerVoiceStyleConfig.StyleSnapshot(
                styleInstruction = "温柔",
                styleDirector = "【角色】说书人",
                styleTag = "治愈",
                styleScope = PerVoiceStyleConfig.SCOPE_APP_ONLY,
                styleMode = PerVoiceStyleConfig.MODE_DIRECTOR,
            )
        )
        manager.saveStyle("阿来", PerVoiceStyleConfig.StyleSnapshot(styleInstruction = "愤怒"))

        manager.removeVoice("冰糖")

        val snap = manager.styleSnapshot("冰糖")
        assertEquals("", snap.styleInstruction)
        assertEquals("", snap.styleDirector)
        assertEquals("", snap.styleTag)
        assertEquals(PerVoiceStyleConfig.SCOPE_ALL, snap.styleScope)
        assertEquals(0, snap.styleMode)
        assertEquals("愤怒", manager.styleSnapshot("阿来").styleInstruction)
    }
}
