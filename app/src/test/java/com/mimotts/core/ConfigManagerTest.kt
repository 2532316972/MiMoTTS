package com.mimotts.core

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import com.mimotts.data.VoiceCategory
import java.io.File

/**
 * ConfigManager 单元测试：基于 PreferenceDataStoreFactory + 临时文件，
 * 覆盖默认值、读写往返、snapshot 一致性。
 */
class ConfigManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private var dataStoreScope: CoroutineScope? = null

    @After
    fun tearDown() {
        // 关闭 DataStore 的协程作用域，避免文件句柄泄漏
        dataStoreScope?.cancel()
        dataStoreScope = null
    }

    /** 用临时文件构造注入式 ConfigManager（每个用例独立文件）。 */
    private fun createConfigManager(
        themeBootSnapshot: ThemeBootSnapshot = NoopThemeBootSnapshot,
    ): ConfigManager {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        dataStoreScope = scope
        val dataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { File(tempFolder.root, "test_settings.preferences_pb") },
        )
        return ConfigManager(dataStore, themeBootSnapshot = themeBootSnapshot)
    }

    /** 主题同步镜像的内存实现：只验证「写/读是否同步发生」，不碰 SharedPreferences。 */
    private class FakeThemeBootSnapshot(initial: Boolean? = null) : ThemeBootSnapshot {
        var value: Boolean? = initial
        override fun read(): Boolean? = value
        override fun write(dark: Boolean) { value = dark }
    }

    @Test
    fun `默认值 - 快照各字段返回默认值`() = runTest {
        val config = createConfigManager()

        val snapshot = config.snapshot()
        assertEquals("冰糖", snapshot.voice)
        assertFalse(snapshot.backgroundAudioEnabled)
        assertFalse(snapshot.historyContextEnabled)
        // 风格总开关默认必须开启：否则用户在风格页配的一切都不会下发，
        // 内置音色的预置风格也永远用不上
        assertTrue(config.styleControlEnabled.first())
    }

    @Test
    fun `API Key 清洗 - 去掉粘贴带进来的换行与首尾空白`() = runTest {
        val config = createConfigManager()

        // 真机日志：复制 Key 时连换行一起带走，OkHttp 抛
        // Unexpected char 0x0a at 51 in api-key value，界面只显示「请求失败」
        config.setApiKey("sk-abc123\n")
        assertEquals("sk-abc123", config.apiKey.first())

        config.setApiKey("  sk-abc123  ")
        assertEquals("sk-abc123", config.apiKey.first())

        config.setApiKey("sk-abc\r\n123")
        assertEquals("sk-abc123", config.apiKey.first())

        // 正常的 Key 不受影响
        config.setApiKey("sk-normal")
        assertEquals("sk-normal", config.apiKey.first())
    }

    @Test
    fun `API 地址清洗 - 去掉首尾空白`() = runTest {
        val config = createConfigManager()

        config.setApiUrl("  https://api.xiaomimimo.com/v1/chat/completions\n")
        assertEquals("https://api.xiaomimimo.com/v1/chat/completions", config.apiUrl.first())
    }

    @Test
    fun `读写往返 - 设置后快照可读回新值`() = runTest {
        val config = createConfigManager()

        config.setSelectedVoice("阿来")
        config.setBackgroundAudioEnabled(true)
        config.setStyleInstruction("读得慢一点，情感丰富")
        config.setStyleTag("沉稳")
        config.setHistoryContextEnabled(true)

        val snapshot = config.snapshot()
        assertEquals("阿来", snapshot.voice)
        assertTrue(snapshot.backgroundAudioEnabled)
        assertTrue(snapshot.historyContextEnabled)
        // 全局风格指令/标签属于历史遗留设置项（仅参与备份），不进请求快照
        assertEquals("读得慢一点，情感丰富", config.styleInstruction.first())
        assertEquals("沉稳", config.styleTag.first())
    }

    @Test
    fun `snapshot 一致性 - 一次取齐全部配置`() = runTest {
        val config = createConfigManager()

        config.setSelectedVoice("龙小葵")
        config.setBackgroundAudioEnabled(true)
        config.setHistoryContextEnabled(true)

        val expected = TtsRequestConfig.Snapshot(
            voice = "龙小葵",
            backgroundAudioEnabled = true,
            historyContextEnabled = true,
            styleControlEnabled = true,
        )
        assertEquals(expected, config.snapshot())
    }

    @Test
    fun `Flow 属性与窄读模型同步 - 写入后两条读取路径一致`() = runTest {
        val config = createConfigManager()

        config.setSelectedVoice("澎湃")

        assertEquals("澎湃", config.snapshot().voice)
        assertEquals("澎湃", config.selectedVoice.first())
    }

    @Test
    fun `段落间隔 - 读写往返与snapshot一致`() = runTest {
        val config = createConfigManager()

        // 默认值应该是300ms
        assertEquals(300, config.paragraphPauseDuration.first())
        assertEquals(300, config.snapshot().paragraphPauseDuration)

        // 设置新值
        config.setParagraphPauseDuration(1500)

        // Flow读取
        assertEquals(1500, config.paragraphPauseDuration.first())
        // snapshot读取
        assertEquals(1500, config.snapshot().paragraphPauseDuration)

        // 设置边界值
        config.setParagraphPauseDuration(0)
        assertEquals(0, config.paragraphPauseDuration.first())
        assertEquals(0, config.snapshot().paragraphPauseDuration)

        config.setParagraphPauseDuration(3000)
        assertEquals(3000, config.paragraphPauseDuration.first())
        assertEquals(3000, config.snapshot().paragraphPauseDuration)
    }

    @Test
    fun `预制正文缓存章数 - 默认10且读写往返与越界钳位`() = runTest {
        val config = createConfigManager()

        // 出厂默认 10 章
        assertEquals(10, config.prefetchContentCacheLimit.first())
        assertEquals(10, config.uiSnapshot.first { it.ready }.prefetchContentCacheLimit)

        config.setPrefetchContentCacheLimit(25)
        assertEquals(25, config.prefetchContentCacheLimit.first())
        assertEquals(25, config.uiSnapshot.first { it.ready }.prefetchContentCacheLimit)

        // setter 钳位到 0..99（UI 只收数字，这里是最后一道防线）
        config.setPrefetchContentCacheLimit(-3)
        assertEquals(0, config.prefetchContentCacheLimit.first())

        config.setPrefetchContentCacheLimit(500)
        assertEquals(99, config.prefetchContentCacheLimit.first())
    }

    @Test
    fun `删除音色引用清理 - 命中两项回落默认且不误伤其他值`() = runTest {
        val config = createConfigManager()
        config.setPrefetchVoice("clone-1")
        config.setSelectedVoice("clone-1")

        assertEquals(2, config.clearVoiceReferences("clone-1"))
        assertEquals("", config.prefetchVoice())
        assertEquals("冰糖", config.selectedVoice.first())

        // 再删一次 / 删不相关音色：没有命中项，不应改动任何配置
        config.setPrefetchVoice("clone-2")
        assertEquals(0, config.clearVoiceReferences("clone-1"))
        assertEquals("clone-2", config.prefetchVoice())
    }

    @Test
    fun `selectedVoiceCategory - 默认值为PRESET`() = runTest {
        val config = createConfigManager()
        assertEquals(VoiceCategory.PRESET, config.selectedVoiceCategory.first())
    }

    @Test
    fun `selectedVoiceCategory - 读写往返`() = runTest {
        val config = createConfigManager()

        config.setSelectedVoiceCategory(VoiceCategory.CLONE)
        assertEquals(VoiceCategory.CLONE, config.selectedVoiceCategory.first())

        config.setSelectedVoiceCategory(VoiceCategory.PRESET)
        assertEquals(VoiceCategory.PRESET, config.selectedVoiceCategory.first())
    }

    @Test
    fun `深色主题 - 默认浅色且读写往返`() = runTest {
        val config = createConfigManager()

        // 出厂默认浅色：不再跟随系统深色模式
        assertEquals(false, config.themeDark.first())

        config.setThemeDark(true)
        assertEquals(true, config.themeDark.first())

        config.setThemeDark(false)
        assertEquals(false, config.themeDark.first())
    }

    @Test
    fun `主题同步镜像 - 设置主题时同步写入镜像`() = runTest {
        val snapshot = FakeThemeBootSnapshot()
        val config = createConfigManager(snapshot)

        // 首装还没有镜像值：冷启动按出厂浅色上色
        assertNull(config.themeDarkBootSnapshot())

        config.setThemeDark(true)
        // DataStore 是异步的，但镜像必须立刻可读——下次冷启动的启动画面要用它
        assertEquals(true, config.themeDarkBootSnapshot())

        config.setThemeDark(false)
        assertEquals(false, config.themeDarkBootSnapshot())
    }

    @Test
    fun `主题同步镜像 - 冷启动回填 DataStore 权威值`() = runTest {
        val snapshot = FakeThemeBootSnapshot()
        val config = createConfigManager(snapshot)

        config.setThemeDark(true)
        // 模拟镜像过期（旧版本升级 / 备份恢复后没走过 setThemeDark）
        snapshot.value = false
        assertEquals(false, config.themeDarkBootSnapshot())

        config.syncThemeBootSnapshot()
        assertEquals(true, config.themeDarkBootSnapshot())
    }

    @Test
    fun `uiSnapshot - 分类与音色的真值与各字段 Flow 同源`() = runTest {
        val config = createConfigManager()

        config.setSelectedVoiceCategory(VoiceCategory.CLONE)
        config.setSelectedVoice("御姐-慵懒版")

        val snap = config.uiSnapshot.first { it.ready }
        assertEquals(VoiceCategory.CLONE, snap.selectedVoiceCategory)
        assertEquals("御姐-慵懒版", snap.selectedVoice)
        // 与同名字段 Flow 的读数必须一致：两处默认值漂移会直接表现为界面跳变
        assertEquals(config.selectedVoiceCategory.first(), snap.selectedVoiceCategory)
        assertEquals(config.selectedVoice.first(), snap.selectedVoice)
    }

    @Test
    fun `uiSnapshot - onboarding 标记按页同源`() = runTest {
        val config = createConfigManager()

        assertFalse(config.uiSnapshot.first { it.ready }.onboarding[OnboardingPage.HOME])

        config.setOnboardingShown(OnboardingPage.HOME)
        assertTrue(config.uiSnapshot.first { it.onboarding[OnboardingPage.HOME] }.onboarding[OnboardingPage.HOME])
    }

    @Test
    fun `uiSnapshot - 主题深浅与 themeDark 同源`() = runTest {
        val config = createConfigManager()

        assertEquals(config.themeDark.first(), config.uiSnapshot.first { it.ready }.themeDark)

        config.setThemeDark(true)
        assertEquals(true, config.uiSnapshot.first { it.themeDark == true }.themeDark)
    }
}