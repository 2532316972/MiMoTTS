package com.mimotts.core

import android.content.ContentResolver
import android.content.Context
import android.content.res.AssetManager
import android.net.Uri
import io.mockk.clearAllMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream

/**
 * [VoiceCloneManager] 的健壮性测试：覆盖「数据被写坏 / IO 中途失败 / 注册失败 / 并发写入」四类场景。
 *
 * 与 [VoiceCloneManagerTest]（覆盖 CRUD 正常路径）互补，这里专门盯异常路径：
 * - 损坏或为 null 的持久化数据不应让 App 崩溃（历史上有过「一打开就闪退」）
 * - 内置音色解压失败不能留下「已安装」标记，否则该功能永久不可用
 * - 读取上传音频失败时必须关闭输入流，否则会泄漏文件描述符
 * - 列表的读-改-写必须是原子的，否则并发增删会丢条目
 */
class VoiceCloneManagerRobustnessTest {

    private lateinit var contentResolver: ContentResolver
    private lateinit var tmpDir: File

    @Before
    fun setUp() {
        mockkObject(LogManager)
        every { LogManager.d(any(), any()) } returns Unit
        every { LogManager.i(any(), any()) } returns Unit
        every { LogManager.w(any(), any()) } returns Unit
        every { LogManager.e(any(), any(), any<Throwable>()) } returns Unit

        tmpDir = File(System.getProperty("java.io.tmpdir"), "vcm_robust_${System.nanoTime()}")
        tmpDir.mkdirs()

        contentResolver = mockk {
            every { getType(any()) } returns "audio/mpeg"
        }
    }

    @After
    fun tearDown() {
        clearAllMocks()
        tmpDir.deleteRecursively()
    }

    /** 解压必然失败的 assets（单元测试默认场景） */
    private fun failingAssets(): AssetManager = mockk {
        every { open(any()) } throws FileNotFoundException("磁盘已满 / 被系统打断")
    }

    /** 解压成功的 assets：返回一段可作为克隆样本的音频字节 */
    private fun workingAssets(audioBytes: ByteArray = ByteArray(2048) { 1 }): AssetManager = mockk {
        every { open(any()) } returns ByteArrayInputStream(audioBytes)
    }

    private fun createManager(
        prefs: android.content.SharedPreferences = FakeSharedPreferences(),
        assetMgr: AssetManager = failingAssets(),
    ): VoiceCloneManager {
        // 通过反射重置单例，确保每次测试干净
        val instanceField = VoiceCloneManager::class.java.getDeclaredField("instance")
        instanceField.isAccessible = true
        instanceField.set(null, null)

        val resolver = contentResolver
        val context: Context = mockk {
            every { applicationContext } returns this@mockk
            every { getSharedPreferences(any(), any()) } returns prefs
            every { contentResolver } returns resolver
            every { filesDir } returns tmpDir
            every { assets } returns assetMgr
        }
        return VoiceCloneManager.getInstance(context)
    }

    /**
     * 构造并完成内置音色注册。
     * 注册已从构造函数剥离为 suspend 方法（改在 IO 线程执行），因此测试需显式触发。
     */
    private fun createAndRegister(
        prefs: android.content.SharedPreferences = FakeSharedPreferences(),
        assetMgr: AssetManager = failingAssets(),
    ): VoiceCloneManager = createManager(prefs, assetMgr).also {
        runBlocking { it.registerBuiltInClonesIfNeeded() }
    }

    private fun mockAudioUri(audioBytes: ByteArray, mimeType: String = "audio/mpeg"): Uri {
        val uri = mockk<Uri>()
        every { contentResolver.openInputStream(uri) } returns ByteArrayInputStream(audioBytes)
        every { contentResolver.getType(uri) } returns mimeType
        return uri
    }

    // ========== 持久化数据被写坏：不应崩溃 ==========

    @Test
    fun `loadClones - 损坏的JSON不崩溃且回退为空列表`() {
        val prefs = FakeSharedPreferences()
        // 模拟异常关机 / 磁盘错误导致的截断 JSON
        prefs.edit().putString("clones", "{这不是合法JSON").apply()

        val manager = createManager(prefs = prefs)

        assertEquals("解析失败应回退为空列表而不是崩溃", 0, manager.clones.value.size)
    }

    @Test
    fun `loadClones - JSON为null字面量不崩溃且回退为空列表`() {
        val prefs = FakeSharedPreferences()
        // Gson 对字面量 "null" 会返回 null，经由平台类型逃逸进非空 StateFlow
        prefs.edit().putString("clones", "null").apply()

        val manager = createManager(prefs = prefs)

        assertEquals("null 字面量应回退为空列表而不是崩溃", 0, manager.clones.value.size)
    }

    @Test
    fun `loadClones - 结构不匹配的JSON不崩溃且回退为空列表`() {
        val prefs = FakeSharedPreferences()
        // 结构合法但与 VoiceClone 不匹配（被其他工具改写过）
        prefs.edit().putString("clones", """[{"unexpected": 1}]""").apply()

        val manager = createManager(prefs = prefs)

        assertEquals("结构不匹配时应丢弃脏数据", 0, manager.clones.value.size)
    }

    // ========== 内置音色注册：失败不能留下「已安装」标记 ==========

    @Test
    fun `构造时 - 不触发内置音色注册（注册须在IO线程显式执行）`() {
        val prefs = FakeSharedPreferences()

        // 仅构造，不调用 registerBuiltInClonesIfNeeded()
        val manager = createManager(prefs = prefs, assetMgr = workingAssets())

        assertTrue(
            "构造阶段不应解压 assets：那会让首次启动在主线程做磁盘 IO",
            manager.clones.value.isEmpty()
        )
        assertFalse(
            "构造阶段不应写入注册标记",
            prefs.getBoolean("builtin_clones_registered", false)
        )
    }

    @Test
    fun `内置音色注册成功 - 写入已注册标记并出现在列表中`() {
        val prefs = FakeSharedPreferences()

        val manager = createAndRegister(prefs = prefs, assetMgr = workingAssets())

        assertTrue(
            "注册成功后应能看到内置音色",
            manager.clones.value.any { it.name == "御姐-慵懒版" }
        )
        assertTrue("注册成功应写入已注册标记", prefs.getBoolean("builtin_clones_registered", false))
    }

    @Test
    fun `内置音色注册失败 - 不写入标记以便下次启动重试`() {
        val prefs = FakeSharedPreferences()

        createAndRegister(prefs = prefs, assetMgr = failingAssets())

        assertFalse(
            "解压失败却写入了「已注册」标记，会导致内置音色永久丢失",
            prefs.getBoolean("builtin_clones_registered", false)
        )
    }

    @Test
    fun `内置音色注册失败 - 不污染克隆列表`() {
        val prefs = FakeSharedPreferences()

        val manager = createAndRegister(prefs = prefs, assetMgr = failingAssets())

        assertEquals("解压失败不应往列表里塞半成品条目", 0, manager.clones.value.size)
    }

    // ========== 上传音频读取失败：必须关闭输入流 ==========

    /** 读取中途抛异常的流（模拟文件已被删除 / 云盘文件没下载完），并记录是否被关闭 */
    private class ExplodingInputStream : InputStream() {
        var closed = false
            private set

        override fun read(): Int = throw IOException("读取中断：文件已被删除")

        override fun read(b: ByteArray): Int = throw IOException("读取中断：文件已被删除")

        override fun read(b: ByteArray, off: Int, len: Int): Int =
            throw IOException("读取中断：文件已被删除")

        override fun close() {
            closed = true
            super.close()
        }
    }

    @Test
    fun `保存上传音频 - 读取抛异常时输入流仍被关闭`() {
        val manager = createManager()
        val stream = ExplodingInputStream()
        val uri = mockk<Uri>()
        every { contentResolver.openInputStream(uri) } returns stream
        every { contentResolver.getType(uri) } returns "audio/mpeg"

        val result = manager.addClone("读取会失败的音色", uri)

        assertFalse(result)
        assertTrue("读取失败时必须关闭输入流，否则会泄漏文件描述符", stream.closed)
    }

    // ========== 并发增删：读-改-写必须原子 ==========

    @Test
    fun `并发添加 - 不丢失条目`() {
        val manager = createManager()
        val threadCount = 4
        val perThread = 25
        // 预先备好每个线程自己的 Uri，避免并发调用 mockk 录制
        val urisPerThread = (0 until threadCount).map {
            (0 until perThread).map { mockAudioUri("audio".toByteArray()) }
        }

        val threads = (0 until threadCount).map { t ->
            Thread {
                urisPerThread[t].forEachIndexed { i, uri ->
                    manager.addClone("音色-$t-$i", uri)
                }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }

        assertEquals(
            "并发写入丢失了条目：列表的读-改-写不是原子的",
            threadCount * perThread,
            manager.clones.value.size
        )
    }
}
