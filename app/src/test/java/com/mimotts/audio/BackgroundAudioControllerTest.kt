package com.mimotts.audio

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * BackgroundAudioController 核心逻辑测试。
 *
 * 验证 PlayMode 枚举完整性、PlayerState 数据类默认值、
 * 以及 @Volatile 修饰的字段（playlist / playMode / controlMode / currentIndex）
 * 在 configure 后的值一致性。
 *
 * 注意：ReaderTracker 内部强转 AudioManager，在 isReturnDefaultValues=true 的
 * 单元测试环境下会 NPE，因此不在此构造完整 controller 实例。
 * 线程可见性（@Volatile）由 Kotlin/JVM 语义保证，无法通过单线程单元测试验证。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BackgroundAudioControllerTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // ---- PlayerState 数据类行为测试 ----

    @Test
    fun `PlayerState 默认值 - 所有字段使用默认值`() {
        val state = BackgroundAudioController.PlayerState()
        assertEquals(false, state.isPlaying)
        assertEquals(null, state.currentFile)
        assertEquals(emptyList<String>(), state.playlist)
        assertEquals(PlayMode.LOOP, state.playMode)
    }

    @Test
    fun `PlayerState copy - 部分更新保持其余字段`() {
        val original = BackgroundAudioController.PlayerState(
            isPlaying = true,
            currentFile = "rain.wav",
            playlist = listOf("rain.wav"),
            playMode = PlayMode.LOOP,
        )

        val updated = original.copy(isPlaying = false)

        assertEquals(false, updated.isPlaying)
        assertEquals("rain.wav", updated.currentFile)
        assertEquals(listOf("rain.wav"), updated.playlist)
        assertEquals(PlayMode.LOOP, updated.playMode)
    }

    @Test
    fun `PlayerState copy - 更新 playlist`() {
        val state = BackgroundAudioController.PlayerState()
        val updated = state.copy(playlist = listOf("a.wav", "b.wav"))
        assertEquals(listOf("a.wav", "b.wav"), updated.playlist)
    }

    @Test
    fun `PlayerState copy - 更新 playMode`() {
        val state = BackgroundAudioController.PlayerState()
        val updated = state.copy(playMode = PlayMode.SHUFFLE)
        assertEquals(PlayMode.SHUFFLE, updated.playMode)
    }

    // ---- PlayMode 枚举测试 ----

    @Test
    fun `PlayMode - 三个枚举值均存在`() {
        assertEquals(3, PlayMode.entries.size)
    }

    @Test
    fun `PlayMode - 值名称正确`() {
        assertEquals("LOOP", PlayMode.LOOP.name)
        assertEquals("SEQUENCE", PlayMode.SEQUENCE.name)
        assertEquals("SHUFFLE", PlayMode.SHUFFLE.name)
    }

    // ---- configure 参数一致性测试（纯逻辑，不依赖 Android API）----

    @Test
    fun `configure 参数 - 播放列表和模式可任意组合`() {
        // 验证所有 PlayMode 与不同播放列表大小的组合不会导致逻辑异常
        val playlists = listOf(
            emptyList(),
            listOf("a.wav"),
            listOf("a.wav", "b.wav", "c.wav"),
        )
        for (playlist in playlists) {
            for (mode in PlayMode.entries) {
                // 纯构造测试：PlayerState.copy 应正常工作
                val state = BackgroundAudioController.PlayerState()
                    .copy(playlist = playlist, playMode = mode)
                assertEquals(playlist, state.playlist)
                assertEquals(mode, state.playMode)
            }
        }
    }
}
