package com.mimotts.core

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.google.gson.Gson
import com.mimotts.core.PerVoiceStyleConfig.StyleSnapshot
import com.mimotts.data.VoiceCategory
import com.mimotts.data.VoiceClone
import com.mimotts.data.presetVoices
import io.mockk.clearAllMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileNotFoundException
import java.util.Base64

/**
 * [BackupManager] 单元测试：备份收集、序列化往返、导入恢复。
 *
 * DataStore 用真实 PreferenceDataStoreFactory（临时文件），设置项经 ConfigManager 验证；
 * VoiceCloneManager 经反射重置单例后用 FakeSharedPreferences + 临时目录承载文件 IO。
 */
class BackupManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private var dataStoreScope: CoroutineScope? = null

    @Before
    fun setUp() {
        mockkObject(LogManager)
        every { LogManager.d(any(), any()) } returns Unit
        every { LogManager.i(any(), any()) } returns Unit
        every { LogManager.w(any(), any()) } returns Unit
        every { LogManager.e(any(), any(), any<Throwable>()) } returns Unit
    }

    @After
    fun tearDown() {
        resetVoiceCloneManagerSingleton()
        clearAllMocks()
        dataStoreScope?.cancel()
        dataStoreScope = null
    }

    private fun resetVoiceCloneManagerSingleton() {
        val field = VoiceCloneManager::class.java.getDeclaredField("instance")
        field.isAccessible = true
        field.set(null, null)
    }

    /** 测试环境：BackupManager 与验证用 ConfigManager 共享同一 DataStore 文件。 */
    private class Env(
        val backup: BackupManager,
        val config: ConfigManager,
        val clones: VoiceCloneManager,
        val style: PerVoiceStyleManager,
        val dataStore: DataStore<Preferences>,
    )

    private fun createEnv(clonesJson: String? = null): Env {
        resetVoiceCloneManagerSingleton()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        dataStoreScope = scope
        val dataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { File(tempFolder.root, "test_settings.preferences_pb") },
        )
        val prefs = FakeSharedPreferences()
        clonesJson?.let { prefs.edit().putString("clones", it).commit() }
        val context = mockk<Context> {
            every { applicationContext } returns this@mockk
            every { getSharedPreferences(any(), any()) } returns prefs
            every { filesDir } returns tempFolder.root
            every { assets } returns mockk {
                every { open(any()) } throws FileNotFoundException("no assets in test")
            }
        }
        val clones = VoiceCloneManager.getInstance(context)
        val style = PerVoiceStyleManager(dataStore)
        val config = ConfigManager(dataStore)
        val backup = BackupManager(
            dataStore = dataStore,
            cloneManager = clones,
            styleManager = style,
            appVersionName = "test-1.0",
        )
        return Env(backup, config, clones, style, dataStore)
    }

    /** 构造 voice_clones prefs 里的克隆列表条目（经 Gson 序列化，audioPath 的反斜杠等由 Gson 转义） */
    private fun cloneJson(
        id: String,
        name: String,
        audioPath: String,
        builtIn: Boolean,
        mimeType: String = "audio/wav",
        createdAt: Long = 1L,
    ): String =
        Gson().toJson(VoiceClone(id = id, name = name, audioPath = audioPath, mimeType = mimeType, createdAt = createdAt, builtIn = builtIn))

    private fun clonesJsonOf(vararg entries: String): String = "[${entries.joinToString(",")}]"

    /** 通过公开导入 API 注册一个克隆音色（保留 id，音频落在临时目录） */
    private suspend fun Env.seedClone(id: String, name: String, audioBytes: ByteArray) {
        check(clones.importClone(id, name, audioBytes, "audio/wav")) { "seedClone 失败: $id" }
    }

    /** 清空全部用户数据（模拟换机后的新环境）：设置 DataStore + 克隆音色及其风格 */
    private suspend fun Env.wipeAll() {
        val voiceIds = clones.clones.value.map { it.id } + presetVoices.map { it.id } + "builtin_yujie_lazy"
        dataStore.edit { it.clear() }
        clones.clones.value.forEach { clones.removeClone(it.id) }
        voiceIds.forEach { style.removeVoice(it) }
    }

    // ---- 序列化与解析 ----

    /** 在 voice_clones 目录写一个假音频文件并返回其路径 */
    private fun writeCloneAudio(id: String, bytes: ByteArray): String {
        val dir = File(tempFolder.root, "voice_clones").apply { mkdirs() }
        return File(dir, "$id.audio").apply { writeBytes(bytes) }.absolutePath
    }

    @Test
    fun `序列化往返 - 完整备份 serialize 后 parse 等值还原`() = runTest {
        val env = createEnv()
        val audio = byteArrayOf(0x52, 0x49, 0x46, 0x46, 1, 2, 3, 4, 5)
        val data = BackupData(
            version = BackupManager.CURRENT_VERSION,
            exportedAt = 1697000000000L,
            appVersion = "1.1.1",
            settings = BackupSettings(
                apiKey = "sk-test-key",
                apiUrl = "https://api.example.com/v1",
                selectedVoice = "冰糖",
                paragraphPauseDuration = 500,
                debugMode = true,
                backgroundAudioVolume = 0.4f,
                prefetchContentCacheLimit = 7,
            ),
            presetStyles = mapOf("mimo_default" to StyleSnapshot(styleInstruction = "读慢一点", styleMode = 2)),
            voices = listOf(
                VoiceCloneBackup(
                    id = "clone-uuid-1",
                    name = "我的音色",
                    mimeType = "audio/wav",
                    createdAt = 1234567890L,
                    audioBase64 = Base64.getEncoder().encodeToString(audio),
                    style = StyleSnapshot(styleInstruction = "指令A", styleMode = 1),
                ),
            ),
        )

        val parsed = env.backup.parse(env.backup.serialize(data))

        assertEquals(data, parsed)
    }

    @Test
    fun `parse - 缺少版本信息的文件被拒绝`() {
        val env = createEnv()

        assertThrows(BackupFormatException::class.java) {
            env.backup.parse("""{"exportedAt":1697000000000,"appVersion":"1.1.1"}""")
        }
    }

    @Test
    fun `parse - 版本更新的文件被拒绝`() {
        val env = createEnv()

        assertThrows(BackupFormatException::class.java) {
            env.backup.parse("""{"version":99,"exportedAt":1,"appVersion":"9.9.9"}""")
        }
    }

    @Test
    fun `parse - 非 JSON 内容被拒绝`() {
        val env = createEnv()

        assertThrows(BackupFormatException::class.java) {
            env.backup.parse("这不是一个备份文件")
        }
    }

    @Test
    fun `parse - 空内容被拒绝`() {
        val env = createEnv()

        assertThrows(BackupFormatException::class.java) {
            env.backup.parse("")
        }
    }

    // ---- collect：应用设置 ----

    @Test
    fun `collect - 应用设置 - 已设置的配置项被收集且类型正确`() = runTest {
        val env = createEnv()
        env.config.setApiKey("sk-abc")
        env.config.setApiUrl("https://api.example.com/v1")
        env.config.setParagraphPauseDuration(500)
        env.config.setDebugMode(true)
        env.config.setBackgroundAudioVolume(0.4f)
        env.config.setBackgroundAudioEnabled(true)
        env.config.setPrefetchVoice("user-clone-1")

        val data = env.backup.collect(includeSettings = true, includeVoices = false)

        val s = data.settings
        assertEquals("sk-abc", s?.apiKey)
        assertEquals("https://api.example.com/v1", s?.apiUrl)
        assertEquals(500, s?.paragraphPauseDuration)
        assertEquals(true, s?.debugMode)
        assertEquals(0.4f, s?.backgroundAudioVolume)
        assertEquals(true, s?.backgroundAudioEnabled)
        assertEquals("user-clone-1", s?.prefetchVoice)
        // 未勾选的部分不出现
        assertEquals(null, data.voices)
        // 备份元信息
        assertEquals(BackupManager.CURRENT_VERSION, data.version)
        assertEquals("test-1.0", data.appVersion)
        check(data.exportedAt > 0)
    }

    @Test
    fun `collect - 从未修改过的设置项不进备份`() = runTest {
        val env = createEnv()

        val data = env.backup.collect(includeSettings = true, includeVoices = false)

        val s = data.settings
        assertEquals(null, s?.apiKey)
        assertEquals(null, s?.paragraphPauseDuration)
        assertEquals(null, s?.debugMode)
        assertEquals(null, s?.backgroundAudioVolume)
    }

    @Test
    fun `collect - 预置音色与内置克隆音色的风格归入应用设置`() = runTest {
        val env = createEnv(
            clonesJson = clonesJsonOf(
                cloneJson("builtin_yujie_lazy", name = "御姐-慵懒版", audioPath = "/nonexistent/builtin.audio", builtIn = true),
            ),
        )
        env.style.updateStyle("mimo_default") { copy(styleInstruction = "预置指令") }
        env.style.updateStyle("builtin_yujie_lazy") { copy(styleMode = 2) }
        env.style.updateStyle("builtin_yujie_lazy") { copy(styleDirector = "三段指令") }

        val data = env.backup.collect(includeSettings = true, includeVoices = false)

        val styles = data.presetStyles.orEmpty()
        assertEquals(2, styles.size)
        assertEquals("预置指令", styles["mimo_default"]?.styleInstruction)
        assertEquals("三段指令", styles["builtin_yujie_lazy"]?.styleDirector)
        assertEquals(2, styles["builtin_yujie_lazy"]?.styleMode)
    }

    @Test
    fun `collect - 全默认的风格不进备份`() = runTest {
        val env = createEnv()
        env.style.updateStyle("mimo_default") { copy(styleInstruction = "预置指令") }

        val data = env.backup.collect(includeSettings = true, includeVoices = false)

        // 只有 mimo_default 一条非默认；其余预置音色的空风格被过滤
        assertEquals(1, data.presetStyles?.size)
    }

    // ---- collect：音色库 ----

    @Test
    fun `collect - 音色库 - 克隆音色导出元数据音频与风格且排除内置`() = runTest {
        val audio = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val audioPath = writeCloneAudio("user-clone-1", audio)
        val env = createEnv(
            clonesJson = clonesJsonOf(
                cloneJson("builtin_yujie_lazy", name = "御姐-慵懒版", audioPath = "/nonexistent/builtin.audio", builtIn = true),
                cloneJson("user-clone-1", name = "我的克隆", audioPath = audioPath, builtIn = false, createdAt = 1697000000000L),
            ),
        )
        env.style.updateStyle("user-clone-1") { copy(styleTag = "沉稳") }

        val data = env.backup.collect(includeSettings = false, includeVoices = true)

        assertEquals(null, data.settings)
        val voices = data.voices.orEmpty()
        assertEquals(1, voices.size)
        val v = voices[0]
        assertEquals("user-clone-1", v.id)
        assertEquals("我的克隆", v.name)
        assertEquals("audio/wav", v.mimeType)
        assertEquals(1697000000000L, v.createdAt)
        assertArrayEquals(audio, Base64.getDecoder().decode(v.audioBase64))
        assertEquals("沉稳", v.style?.styleTag)
    }

    @Test
    fun `collect - 音频文件缺失的克隆音色被跳过`() = runTest {
        val env = createEnv(
            clonesJson = clonesJsonOf(
                cloneJson("v-orphan", name = "孤儿音色", audioPath = "/nonexistent/miss.audio", builtIn = false),
            ),
        )

        val data = env.backup.collect(includeSettings = false, includeVoices = true)

        // 勾选了音色库但可导出的为空（而非 null）
        assertEquals(0, data.voices?.size)
    }

    // ---- apply：导入恢复 ----

    @Test
    fun `apply - 应用设置写回且经 ConfigManager 读回验证`() = runTest {
        val env = createEnv()
        val data = BackupData(
            version = BackupManager.CURRENT_VERSION,
            exportedAt = 1697000000000L,
            appVersion = "1.1.1",
            settings = BackupSettings(
                apiKey = "sk-restored",
                apiUrl = "https://restored.example.com/v1",
                paragraphPauseDuration = 700,
                debugMode = true,
                backgroundAudioVolume = 0.6f,
                backgroundAudioEnabled = true,
                styleControlEnabled = false,
                prefetchContentCacheLimit = 0,
            ),
        )

        val result = env.backup.apply(data)

        assertEquals(8, result.settingsApplied)
        assertEquals(0, result.settingsSkipped)
        assertEquals(0, result.voicesImported)
        assertEquals(0, result.voicesFailed)
        assertEquals("sk-restored", env.config.apiKey.first())
        assertEquals("https://restored.example.com/v1", env.config.apiUrl.first())
        assertEquals(700, env.config.paragraphPauseDuration.first())
        assertEquals(true, env.config.debugMode.first())
        assertEquals(0.6f, env.config.backgroundAudioVolume.first())
        assertEquals(true, env.config.backgroundAudioEnabled.first())
        assertEquals(false, env.config.styleControlEnabled.first())
        // 0 = 关闭正文缓存，属于合法值，不能被当成 null 跳过
        assertEquals(0, env.config.prefetchContentCacheLimit.first())
    }

    @Test
    fun `apply - 备份中 null 的设置项不动当前值`() = runTest {
        val env = createEnv()
        env.config.setApiKey("sk-keep-me")

        env.backup.apply(
            BackupData(
                version = BackupManager.CURRENT_VERSION,
                exportedAt = 1L,
                appVersion = "1.1.1",
                settings = BackupSettings(apiKey = null, paragraphPauseDuration = 500),
            ),
        )

        assertEquals("sk-keep-me", env.config.apiKey.first())
        assertEquals(500, env.config.paragraphPauseDuration.first())
    }

    @Test
    fun `apply - 克隆音色导入保留原 id 且风格接上`() = runTest {
        val env = createEnv()
        val audio = byteArrayOf(9, 8, 7, 6, 5, 4, 3, 2, 1)
        val data = BackupData(
            version = BackupManager.CURRENT_VERSION,
            exportedAt = 1L,
            appVersion = "1.1.1",
            voices = listOf(
                VoiceCloneBackup(
                    id = "imported-uuid",
                    name = "导入音色",
                    mimeType = "audio/wav",
                    createdAt = 1697000000000L,
                    audioBase64 = Base64.getEncoder().encodeToString(audio),
                    style = StyleSnapshot(styleTag = "标签A", styleMode = 1),
                ),
            ),
        )

        val result = env.backup.apply(data)

        assertEquals(1, result.voicesImported)
        assertEquals(0, result.voicesFailed)
        // 保留原 id：风格配置按 MD5(voiceId) 存 key，换 id 就断链
        val imported = env.clones.getClone("imported-uuid")
        assertEquals("导入音色", imported?.name)
        assertArrayEquals(audio, env.clones.getAudioBytes("imported-uuid"))
        val style = env.style.styleSnapshot("imported-uuid")
        assertEquals("标签A", style.styleTag)
        assertEquals(1, style.styleMode)
    }

    @Test
    fun `apply - 同 id 克隆音色覆盖旧条目`() = runTest {
        val env = createEnv()
        env.seedClone(id = "same-id", name = "旧名字", audioBytes = byteArrayOf(1, 1, 1))
        env.style.updateStyle("same-id") { copy(styleTag = "旧标签") }

        env.backup.apply(
            BackupData(
                version = BackupManager.CURRENT_VERSION,
                exportedAt = 1L,
                appVersion = "1.1.1",
                voices = listOf(
                    VoiceCloneBackup(
                        id = "same-id",
                        name = "新名字",
                        mimeType = "audio/wav",
                        createdAt = 2L,
                        audioBase64 = Base64.getEncoder().encodeToString(byteArrayOf(2, 2, 2, 2)),
                        style = StyleSnapshot(styleTag = "新标签"),
                    ),
                ),
            ),
        )

        // 只剩一条且是新内容、新音频
        val clones = env.clones.clones.value.filter { it.id == "same-id" }
        assertEquals(1, clones.size)
        assertEquals("新名字", clones[0].name)
        assertEquals("新标签", env.style.styleSnapshot("same-id").styleTag)
        assertArrayEquals(byteArrayOf(2, 2, 2, 2), env.clones.getAudioBytes("same-id"))
    }

    @Test
    fun `apply - 引用不存在音色的设置项被跳过`() = runTest {
        val env = createEnv()
        val data = BackupData(
            version = BackupManager.CURRENT_VERSION,
            exportedAt = 1L,
            appVersion = "1.1.1",
            settings = BackupSettings(
                selectedVoice = "ghost-voice",
                lastUsedCloneVoice = "ghost-voice",
                prefetchVoice = "ghost-voice",
                apiKey = "sk-ok",
            ),
        )

        val result = env.backup.apply(data)

        assertEquals(1, result.settingsApplied)
        assertEquals(3, result.settingsSkipped)
        assertEquals("sk-ok", env.config.apiKey.first())
        // 引用类 key 未写入，ConfigManager 仍持默认值
        assertEquals("冰糖", env.config.selectedVoice.first())
    }

    @Test
    fun `apply - 跟随应用内的空串音色引用直接写回不被跳过`() = runTest {
        val env = createEnv()
        env.config.setPrefetchVoice("clone-b")
        val data = BackupData(
            version = BackupManager.CURRENT_VERSION,
            exportedAt = 1L,
            appVersion = "1.1.1",
            settings = BackupSettings(
                // 空串 = 「跟随应用内音色」，是合法持久值不是悬空引用
                prefetchVoice = "",
            ),
        )

        val result = env.backup.apply(data)

        assertEquals(1, result.settingsApplied)
        assertEquals(0, result.settingsSkipped)
        assertEquals("", env.config.prefetchVoice())
    }

    @Test
    fun `apply - 引用存在音色的设置项正常写回`() = runTest {
        val env = createEnv()
        env.seedClone(id = "real-clone", name = "真实克隆", audioBytes = byteArrayOf(1, 2, 3))
        val data = BackupData(
            version = BackupManager.CURRENT_VERSION,
            exportedAt = 1L,
            appVersion = "1.1.1",
            settings = BackupSettings(
                selectedVoice = "real-clone",
                selectedVoiceCategory = "CLONE",
                prefetchVoice = "冰糖",
            ),
        )

        val result = env.backup.apply(data)

        assertEquals(3, result.settingsApplied)
        assertEquals(0, result.settingsSkipped)
        assertEquals("real-clone", env.config.selectedVoice.first())
        assertEquals("CLONE", env.config.selectedVoiceCategory.first().name)
        assertEquals("冰糖", env.config.prefetchVoice.first())
    }

    @Test
    fun `apply - 非法枚举值跳过对应设置项`() = runTest {
        val env = createEnv()
        val data = BackupData(
            version = BackupManager.CURRENT_VERSION,
            exportedAt = 1L,
            appVersion = "1.1.1",
            settings = BackupSettings(
                selectedVoiceCategory = "NOT_A_CATEGORY",
                styleScope = "HACKED_SCOPE",
                selectedVoice = "Mia",
            ),
        )

        val result = env.backup.apply(data)

        assertEquals(1, result.settingsApplied)
        assertEquals(2, result.settingsSkipped)
        assertEquals("Mia", env.config.selectedVoice.first())
        assertEquals(VoiceCategory.PRESET, env.config.selectedVoiceCategory.first())
        assertEquals("ALL", env.config.styleScope.first())
    }

    @Test
    fun `apply - 旧备份里的下线音色迁移为冰糖后写回`() = runTest {
        // 旧备份文件可能存着 mimo_default；直接校验会被当成「引用不存在的音色」静默跳过，
        // 用户恢复后音色悄悄变回默认。必须先迁移再校验，才算真正写回。
        val env = createEnv()
        val data = BackupData(
            version = BackupManager.CURRENT_VERSION,
            exportedAt = 1L,
            appVersion = "1.1.1",
            settings = BackupSettings(
                selectedVoice = "mimo_default",
                prefetchVoice = "mimo_default",
            ),
        )

        val result = env.backup.apply(data)

        assertEquals(2, result.settingsApplied)
        assertEquals(0, result.settingsSkipped)
        assertEquals("冰糖", env.config.selectedVoice.first())
        assertEquals("冰糖", env.config.prefetchVoice.first())
    }

    @Test
    fun `apply - 音色与风格同时导入的完整往返`() = runTest {
        val env = createEnv()
        // 先造出一份真实状态：设置 + 克隆音色 + 各类风格
        env.config.setApiKey("sk-round-trip")
        env.config.setParagraphPauseDuration(450)
        env.config.setSelectedVoice("user-rt-1")
        env.config.setSelectedVoiceCategory(VoiceCategory.CLONE)
        env.config.setPrefetchVoice("user-rt-1")
        val audio = byteArrayOf(0x52, 0x49, 0x46, 0x46, 0x57, 0x41, 0x56, 0x45)
        env.seedClone(id = "user-rt-1", name = "往返克隆", audioBytes = audio)
        env.style.updateStyle("user-rt-1") { copy(styleInstruction = "往返指令") }
        env.style.updateStyle("user-rt-1") { copy(styleDirector = "往返导演") }
        env.style.updateStyle("user-rt-1") { copy(styleMode = 2) }
        env.style.updateStyle("mimo_default") { copy(styleTag = "预置往返标签") }

        val exported = env.backup.serialize(
            env.backup.collect(includeSettings = true, includeVoices = true),
        )

        // 模拟换机：清空所有用户数据后从备份恢复
        env.wipeAll()
        val restored = env.backup.parse(exported)
        val result = env.backup.apply(restored)

        // apiKey / paragraphPauseDuration / selectedVoice / selectedVoiceCategory / prefetchVoice
        assertEquals(5, result.settingsApplied)
        assertEquals(0, result.settingsSkipped)
        assertEquals(1, result.voicesImported)
        // 设置读回
        assertEquals("sk-round-trip", env.config.apiKey.first())
        assertEquals(450, env.config.paragraphPauseDuration.first())
        assertEquals("user-rt-1", env.config.selectedVoice.first())
        assertEquals("user-rt-1", env.config.prefetchVoice.first())
        // 音色读回（id 保留、音频一致）
        assertEquals("往返克隆", env.clones.getClone("user-rt-1")?.name)
        assertArrayEquals(audio, env.clones.getAudioBytes("user-rt-1"))
        // 克隆音色风格读回
        val style = env.style.styleSnapshot("user-rt-1")
        assertEquals("往返指令", style.styleInstruction)
        assertEquals("往返导演", style.styleDirector)
        assertEquals(2, style.styleMode)
        // 预置音色风格读回
        assertEquals("预置往返标签", env.style.styleSnapshot("mimo_default").styleTag)
    }
}
