package com.mimotts.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * SilentAudioGenerator 单元测试：验证静音 MP3 生成的边界条件、字节输出合法性。
 */
class SilentAudioGeneratorTest {

    private lateinit var generator: SilentAudioGenerator

    @Before
    fun setUp() {
        generator = SilentAudioGenerator()
    }

    @Test
    fun `无参重载 - 恰好返回 2160 字节（阅读App无条件清理标记）`() {
        // 阅读 App 的 removeCacheFile 对 length()==2160 的缓存文件无条件删除（不看 TTL、
        // 不看是否当前章节）；兜底静音必须对齐该标记，失败段落的静音缓存才能在其服务
        // 下次正常销毁时被清除并重新合成，而不是静音到缓存过期
        val mp3 = generator.generateSilentMp3()
        assertEquals("兜底静音必须是 2160 字节", 2160, mp3.size)
    }

    @Test
    fun `无参重载 - 产物与阅读App自带静音样本同源`() {
        // 首帧头 4 字节锁定：FF E3 48 C4（与 Legado res/raw/silent_sound.mp3 一致），
        // 防止常量被无意改动或替换成别的 2160 字节文件
        val mp3 = generator.generateSilentMp3()
        assertEquals(0xFF, mp3[0].toInt() and 0xFF)
        assertEquals(0xE3, mp3[1].toInt() and 0xFF)
        assertEquals("同步字 + MPEG 版本/Layer 位", 0xE0, mp3[1].toInt() and 0xE0)
        assertEquals(0x48, mp3[2].toInt() and 0xFF)
        assertEquals(0xC4, mp3[3].toInt() and 0xFF)
    }

    @Test
    fun `无参重载 - 重复调用命中缓存`() {
        val first = generator.generateSilentMp3()
        assertSame("应命中 lazy 缓存返回同一实例", first, generator.generateSilentMp3())
    }

    @Test
    fun `有参重载 - durationMs 小于等于 0 返回空数组（修正原先把 0ms 静音映射成 500ms 的缺陷）`() {
        // 修复前：0 / 负时长会返回 500ms 兜底静音，语义错误——0 时长的段落间隔不应产生任何音频。
        // 修复后：0 时长 = 0 字节；调用方 TtsRequestHandler 已有 pauseMs > 0 守卫，线上行为不变。
        assertEquals("durationMs=0 应返回空数组", 0, generator.generateSilentMp3(0).size)
        assertEquals("durationMs<0 应返回空数组", 0, generator.generateSilentMp3(-100).size)
    }

    @Test
    fun `有参重载 - durationMs 较小时返回原始静音`() {
        // 单帧时长约 48ms (1152/24000*1000)，10ms 向下取整后 coerceAtLeast(1) 得到 1 帧
        val mp3Short = generator.generateSilentMp3(10)
        assertTrue("短时长静音不应为空", mp3Short.isNotEmpty())
    }

    @Test
    fun `有参重载 - durationMs=1000 生成多帧静音`() {
        val mp3 = generator.generateSilentMp3(1000)
        val fallback = generator.generateSilentMp3()
        assertTrue("1秒间隔静音应比 2160 字节兜底静音更大", mp3.size > fallback.size)
    }

    @Test
    fun `有参重载 - durationMs=3000 生成更长静音`() {
        val mp3OneSec = generator.generateSilentMp3(1000)
        val mp3ThreeSec = generator.generateSilentMp3(3000)
        assertTrue("3秒静音应比1秒静音更大", mp3ThreeSec.size > mp3OneSec.size)
    }

    @Test
    fun `有参重载 - 时长递增对应字节数递增`() {
        val mp3_100 = generator.generateSilentMp3(100)
        val mp3_500 = generator.generateSilentMp3(500)
        val mp3_1000 = generator.generateSilentMp3(1000)
        val mp3_2000 = generator.generateSilentMp3(2000)
        val mp3_3000 = generator.generateSilentMp3(3000)
        assertTrue("100ms < 500ms", mp3_100.size <= mp3_500.size)
        assertTrue("500ms < 1000ms", mp3_500.size <= mp3_1000.size)
        assertTrue("1000ms < 2000ms", mp3_1000.size <= mp3_2000.size)
        assertTrue("2000ms < 3000ms", mp3_2000.size <= mp3_3000.size)
    }
}
