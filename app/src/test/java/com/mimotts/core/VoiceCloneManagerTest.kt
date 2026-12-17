package com.mimotts.core

import android.content.ContentResolver
import android.content.Context
import android.content.SharedPreferences
import android.content.res.AssetManager
import android.net.Uri
import com.mimotts.data.VoiceClone
import io.mockk.clearAllMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException

/**
 * [VoiceCloneManager] 单元测试。
 *
 * 使用 Mockk 模拟 Android Context / SharedPreferences / ContentResolver，
 * 覆盖 CRUD、Base64 编码、文件大小限制。
 */
class VoiceCloneManagerTest {

    private lateinit var context: Context
    private lateinit var sharedPreferences: SharedPreferences
    private lateinit var editor: SharedPreferences.Editor
    private lateinit var contentResolver: ContentResolver
    private lateinit var tmpDir: File

    @Before
    fun setUp() {
        mockkObject(LogManager)
        every { LogManager.d(any(), any()) } returns Unit
        every { LogManager.i(any(), any()) } returns Unit
        every { LogManager.e(any(), any(), any<Throwable>()) } returns Unit

        tmpDir = File(System.getProperty("java.io.tmpdir"), "voice_clone_test_${System.nanoTime()}")
        tmpDir.mkdirs()

        editor = mockk(relaxed = true)
        sharedPreferences = mockk {
            every { edit() } returns editor
            every { editor.putString(any(), any()) } returns editor
            every { editor.putBoolean(any(), any()) } returns editor
            every { editor.apply() } answers { }
            every { getString(any(), any()) } returns null
            every { getBoolean(any(), any()) } returns false
        }

        contentResolver = mockk {
            every { getType(any()) } returns "audio/mpeg"
        }

        val mockAssets = mockk<AssetManager> {
            every { open(any()) } throws FileNotFoundException("no assets in test")
        }

        context = mockk {
            every { applicationContext } returns this@mockk
            every { getSharedPreferences(any(), any()) } returns sharedPreferences
            every { contentResolver } returns this@VoiceCloneManagerTest.contentResolver
            every { filesDir } returns tmpDir
            every { assets } returns mockAssets
        }
    }

    @After
    fun tearDown() {
        clearAllMocks()
        tmpDir.deleteRecursively()
    }

    private fun createManager(): VoiceCloneManager {
        // 通过反射重置单例，确保每次测试干净
        val instanceField = VoiceCloneManager::class.java.getDeclaredField("instance")
        instanceField.isAccessible = true
        instanceField.set(null, null)
        return VoiceCloneManager.getInstance(context)
    }

    private fun mockAudioUri(audioBytes: ByteArray, mimeType: String = "audio/mpeg"): Uri {
        val uri = mockk<Uri>()
        every { contentResolver.openInputStream(uri) } returns ByteArrayInputStream(audioBytes)
        every { contentResolver.getType(uri) } returns mimeType
        return uri
    }

    /** 带 RIFF/WAVE 文件头的字节数组（真实容器为 wav） */
    private fun riffWaveBytes(): ByteArray = ByteArray(64).also {
        "RIFF".toByteArray().copyInto(it, 0)
        it[4] = 60
        "WAVE".toByteArray().copyInto(it, 8)
    }

    /** 带 MPEG 帧同步（0xFFEx）的字节数组（真实容器为 mp3） */
    private fun mpegFrameBytes(): ByteArray = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00)

    // ========== getClone ==========

    @Test
    fun `getClone - 不存在的 ID 返回 null`() {
        val manager = createManager()
        assertNull(manager.getClone("nonexistent"))
    }

    // ========== addClone ==========

    @Test
    fun `addClone - 正常音频添加成功`() {
        val manager = createManager()
        val audioBytes = "fake audio content".toByteArray()
        val uri = mockAudioUri(audioBytes)

        val result = manager.addClone("测试音色", uri)

        assertTrue(result)
        assertEquals(1, manager.clones.value.size)
        assertEquals("测试音色", manager.clones.value[0].name)
        assertEquals("audio/mpeg", manager.clones.value[0].mimeType)
    }

    @Test
    fun `addClone - 音频文件过大返回 false`() {
        val manager = createManager()
        // 10MB = 10 * 1024 * 1024 = 10485760 字节
        // base64Length(7864321) = (7864321 + 2) / 3 * 4 = 10485764 > 10485760
        val largeBytes = ByteArray(7864321) { it.toByte() }
        val uri = mockAudioUri(largeBytes)

        val result = manager.addClone("大文件", uri)

        assertFalse(result)
        assertEquals(0, manager.clones.value.size)
    }

    @Test
    fun `addClone - ContentResolver 返回 null 流时返回 false`() {
        val manager = createManager()
        val uri = mockk<Uri>()
        every { contentResolver.openInputStream(uri) } returns null

        val result = manager.addClone("失败", uri)

        assertFalse(result)
    }

    @Test
    fun `addClone - wav 音频 MIME 类型正确`() {
        val manager = createManager()
        val audioBytes = "fake wav".toByteArray()
        val uri = mockAudioUri(audioBytes, "audio/wav")

        val result = manager.addClone("WAV音色", uri)

        assertTrue(result)
        assertEquals("audio/wav", manager.clones.value[0].mimeType)
    }

    @Test
    fun `addClone - 文件头为 WAV 时忽略声明成 audio mpeg 的 MIME`() {
        val manager = createManager()
        val uri = mockAudioUri(riffWaveBytes(), "audio/mpeg")

        val result = manager.addClone("内置样本同款", uri)

        assertTrue(result)
        assertEquals("audio/wav", manager.clones.value[0].mimeType)
    }

    @Test
    fun `addClone - 文件头为 MP3 时忽略声明成 audio wav 的 MIME`() {
        val manager = createManager()
        val uri = mockAudioUri(mpegFrameBytes(), "audio/wav")

        val result = manager.addClone("MP3音色", uri)

        assertTrue(result)
        assertEquals("audio/mpeg", manager.clones.value[0].mimeType)
    }

    // ========== detectAudioMime ==========

    @Test
    fun `detectAudioMime - RIFF_WAVE 判定为 wav`() {
        assertEquals("audio/wav", VoiceCloneManager.detectAudioMime(riffWaveBytes(), "audio/mpeg"))
    }

    @Test
    fun `detectAudioMime - ID3 标签头判定为 mpeg`() {
        assertEquals(
            "audio/mpeg",
            VoiceCloneManager.detectAudioMime(byteArrayOf(0x49, 0x44, 0x33, 0x04), "audio/wav")
        )
    }

    @Test
    fun `detectAudioMime - MPEG 帧同步判定为 mpeg`() {
        assertEquals("audio/mpeg", VoiceCloneManager.detectAudioMime(mpegFrameBytes(), "audio/wav"))
    }

    @Test
    fun `detectAudioMime - 无法识别时回退声明值`() {
        assertEquals("audio/wav", VoiceCloneManager.detectAudioMime("unknown".toByteArray(), "audio/wav"))
    }

    @Test
    fun `detectAudioMime - 内置样本真实容器是 wav 而非 mpeg`() {
        val bytes = builtinSampleFile().readBytes()
        assertEquals("audio/wav", VoiceCloneManager.detectAudioMime(bytes, "audio/mpeg"))
    }

    /** 定位仓库内内置样本（兼容 Gradle 不同的测试工作目录：模块目录或仓库根目录） */
    private fun builtinSampleFile(): File {
        val userDir = checkNotNull(System.getProperty("user.dir"))
        var dir: File? = File(userDir)
        while (dir != null) {
            val candidate = File(dir, "app/src/main/assets/yujie_lazy.mp3")
            if (candidate.exists()) return candidate
            dir = dir.parentFile
        }
        error("找不到内置样本 app/src/main/assets/yujie_lazy.mp3")
    }

    // ========== removeClone ==========

    @Test
    fun `removeClone - 存在的 clone 被移除`() {
        val manager = createManager()
        val audioBytes = "fake".toByteArray()
        val uri = mockAudioUri(audioBytes)
        manager.addClone("待删除", uri)

        assertEquals(1, manager.clones.value.size)
        val cloneId = manager.clones.value[0].id

        manager.removeClone(cloneId)

        assertEquals(0, manager.clones.value.size)
    }

    @Test
    fun `removeClone - 不存在的 ID 静默忽略`() {
        val manager = createManager()
        manager.removeClone("nonexistent")
        assertEquals(0, manager.clones.value.size)
    }

    // ========== updateClone ==========

    @Test
    fun `updateClone - 改名成功`() {
        val manager = createManager()
        val uri = mockAudioUri("audio".toByteArray())
        manager.addClone("旧名", uri)
        val cloneId = manager.clones.value[0].id

        val newUri = mockAudioUri("new audio".toByteArray())
        val result = manager.updateClone(cloneId, "新名", newUri)

        assertTrue(result)
        assertEquals("新名", manager.getClone(cloneId)?.name)
    }

    @Test
    fun `updateClone - 不存在的 ID 返回 false`() {
        val manager = createManager()
        val uri = mockAudioUri("audio".toByteArray())
        val result = manager.updateClone("nonexistent", "新名", uri)
        assertFalse(result)
    }

    // ========== getAudioBase64 ==========

    @Test
    fun `getAudioBase64 - 正常返回 data URI`() {
        val manager = createManager()
        val audioBytes = "hello audio".toByteArray()
        val uri = mockAudioUri(audioBytes)
        manager.addClone("测试", uri)
        val cloneId = manager.clones.value[0].id

        // 替换为可读的音频文件
        val clone = manager.getClone(cloneId)!!
        File(clone.audioPath).writeBytes(audioBytes)

        val result = manager.getAudioBase64(cloneId)

        assertNotNull(result)
        assertTrue(result!!.startsWith("data:audio/mpeg;base64,"))
    }

    @Test
    fun `getAudioBase64 - 不存在的 ID 返回 null`() {
        val manager = createManager()
        assertNull(manager.getAudioBase64("nonexistent"))
    }

    // ========== 文件大小限制（通过 addClone 间接验证 base64Length） ==========

    @Test
    fun `addClone - 接近限制边界的大文件拒绝`() {
        val manager = createManager()
        // base64Length(7864321) = 10485764 > 10485760 (10MB)
        val largeBytes = ByteArray(7864321) { it.toByte() }
        val uri = mockAudioUri(largeBytes)

        val result = manager.addClone("超大文件", uri)

        assertFalse(result)
        assertEquals(0, manager.clones.value.size)
    }

    @Test
    fun `addClone - 刚好在限制内的文件接受`() {
        val manager = createManager()
        // base64Length(7864320) = 10485760 == 10MB，刚好不超限
        val bytes = ByteArray(7864320) { it.toByte() }
        val uri = mockAudioUri(bytes)

        val result = manager.addClone("边界文件", uri)

        assertTrue(result)
        assertEquals(1, manager.clones.value.size)
    }

    // ========== 内置克隆音色注册 ==========

    @Test
    fun `注册内置音色 - assets不可用时跳过注册且不污染列表`() {
        // 单元测试环境无 assets，内置音色注册必然失败
        val manager = createManager()
        runBlocking { manager.registerBuiltInClonesIfNeeded() }

        // 注册失败不得写入「已注册」标记，否则内置音色会永久丢失。
        // 注：这里的 sharedPreferences 是 mock，getBoolean 恒为 false；
        //     成功/失败两种路径的精确断言见 VoiceCloneManagerRobustnessTest。
        assertFalse(
            "注册失败不应写入已注册标记",
            sharedPreferences.getBoolean("builtin_clones_registered", false)
        )
        assertTrue("注册失败不应往列表塞半成品条目", manager.clones.value.isEmpty())
    }

    @Test
    fun `getBuiltInStyleConfigs - 未注册时返回空`() {
        val manager = createManager()
        val configs = manager.getBuiltInStyleConfigs()
        // 单元测试环境无 assets，未注册内置克隆，应返回空
        assertTrue(configs.isEmpty())
    }

    @Test
    fun `内置风格常量 - 御姐指令包含三段导演格式`() {
        val instruction = VoiceCloneManager.BUILTIN_YUJIE_STYLE_INSTRUCTION
        assertTrue(instruction.contains("【角色】"))
        assertTrue(instruction.contains("【场景】"))
        assertTrue(instruction.contains("【指导】"))
    }

    @Test
    fun `内置风格常量 - 御姐标签默认为空`() {
        assertEquals("", VoiceCloneManager.BUILTIN_YUJIE_STYLE_TAG)
    }

    @Test
    fun `内置风格常量 - 可被导演字段解析器拆出三段内容`() {
        val fields = DirectorFieldsParser.parse(VoiceCloneManager.BUILTIN_YUJIE_STYLE_INSTRUCTION)

        assertNotNull("内置指令应为导演格式", fields)
        assertFalse(fields!!.character.isBlank())
        assertFalse(fields.scene.isBlank())
        assertFalse(fields.direction.isBlank())
        // 解析后重建不得丢内容（指导段内含多个子条目）
        assertTrue(fields.buildInstruction().contains("【指导】"))
        assertTrue(fields.buildInstruction().contains("音色锁定"))
    }

    @Test
    fun `builtIn标记 - 未知音色既非内置也没有内置风格配置`() {
        val manager = createManager()

        assertFalse(manager.isBuiltInVoice("unknown-voice"))
        assertNull(manager.builtInStyleConfig("unknown-voice"))
    }

    @Test
    fun `VoiceClone - builtIn默认false`() {
        assertFalse(VoiceClone(id = "1", name = "n", audioPath = "p", mimeType = "m").builtIn)
    }
}
