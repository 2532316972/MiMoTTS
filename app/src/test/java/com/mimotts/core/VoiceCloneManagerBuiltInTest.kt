package com.mimotts.core

import android.content.Context
import android.content.SharedPreferences
import android.content.res.AssetManager
import io.mockk.clearAllMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File

/**
 * 内置音色注册专项测试。
 *
 * 锁定契约：内置音色的 voiceId 必须稳定。风格配置按 voiceId 存储，
 * 随机 UUID 会导致「重新注册 / 重新初始化」后的内置音色永远拿不到已写入的默认风格。
 */
class VoiceCloneManagerBuiltInTest {

    private lateinit var context: Context
    private lateinit var sharedPreferences: SharedPreferences
    private lateinit var editor: SharedPreferences.Editor
    private lateinit var tmpDir: File

    /** 模拟 SharedPreferences 的真实读写，才能验证「删除后能否重新注册」 */
    private val boolStore = mutableMapOf<String, Boolean>()
    private val stringStore = mutableMapOf<String, String>()

    @Before
    fun setUp() {
        mockkObject(LogManager)
        every { LogManager.d(any(), any()) } returns Unit
        every { LogManager.i(any(), any()) } returns Unit
        every { LogManager.e(any(), any(), any<Throwable>()) } returns Unit

        tmpDir = File(System.getProperty("java.io.tmpdir"), "voice_clone_builtin_test_${System.nanoTime()}")
        tmpDir.mkdirs()

        editor = mockk(relaxed = true)
        sharedPreferences = mockk {
            every { edit() } returns editor
            every { editor.putString(any(), any()) } answers {
                stringStore[firstArg<String>()] = secondArg<String>()
                editor
            }
            every { editor.putBoolean(any(), any()) } answers {
                boolStore[firstArg<String>()] = secondArg<Boolean>()
                editor
            }
            every { editor.apply() } answers { }
            every { getString(any(), any()) } answers { stringStore[firstArg<String>()] }
            every { getBoolean(any(), any()) } answers {
                boolStore[firstArg<String>()] ?: secondArg<Boolean>()
            }
        }

        val mockAssets = mockk<AssetManager> {
            every { open(any()) } answers { ByteArrayInputStream("fake builtin audio".toByteArray()) }
        }

        context = mockk {
            every { applicationContext } returns this@mockk
            every { getSharedPreferences(any(), any()) } returns sharedPreferences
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

    @Test
    fun `内置音色 - 使用固定 voiceId 而非随机 UUID`() {
        val manager = createManager()

        runBlocking { manager.registerBuiltInClonesIfNeeded() }

        val builtIn = manager.clones.value.single { it.builtIn }
        assertEquals(VoiceCloneManager.BUILTIN_YUJIE_VOICE_ID, builtIn.id)
    }

    @Test
    fun `内置音色被删除后 - 重新注册沿用同一 voiceId`() {
        val first = createManager()
        runBlocking { first.registerBuiltInClonesIfNeeded() }
        val oldId = first.clones.value.single { it.builtIn }.id
        first.removeClone(oldId)
        assertTrue(first.clones.value.none { it.builtIn })

        // 模拟重启：新实例从 SharedPreferences 恢复，此时列表里已没有内置音色
        val restarted = createManager()
        runBlocking { restarted.registerBuiltInClonesIfNeeded() }

        val reborn = restarted.clones.value.single { it.builtIn }
        assertEquals(
            "重建后必须沿用同一 voiceId，否则已写入的默认风格永远读不到",
            oldId,
            reborn.id
        )
    }

    @Test
    fun `内置音色 - mimeType 由文件头判定而非写死的 audio mpeg`() {
        // 内置样本 yujie_lazy.mp3 实际是 RIFF/WAVE；声明成 audio/mpeg 会违反
        // 小米文档「MIME 必须与音频真实格式一致」的要求
        every { context.assets.open(any()) } answers {
            ByteArrayInputStream(
                ByteArray(64).also {
                    "RIFF".toByteArray().copyInto(it, 0)
                    it[4] = 60
                    "WAVE".toByteArray().copyInto(it, 8)
                }
            )
        }

        val manager = createManager()
        runBlocking { manager.registerBuiltInClonesIfNeeded() }

        assertEquals("audio/wav", manager.clones.value.single { it.builtIn }.mimeType)
    }

    @Test
    fun `已注册且音色仍在 - 不重复注册`() {
        val manager = createManager()

        runBlocking { manager.registerBuiltInClonesIfNeeded() }
        runBlocking { manager.registerBuiltInClonesIfNeeded() }

        assertEquals(1, manager.clones.value.count { it.builtIn })
    }
}
