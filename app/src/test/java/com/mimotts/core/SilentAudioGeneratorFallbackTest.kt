package com.mimotts.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 静音帧编码失败的降级测试（针对**有参重载**——段落间隔静音的唯一动态生成路径）。
 *
 * LAME 是 JNI 库，native 库不可用时抛出的是 [UnsatisfiedLinkError]——它是 Error 而不是
 * Exception。若这里兜不住，Error 会穿透 TtsRequestHandler 与 TtsNanoHttpd 的
 * `catch (Exception)`，导致 HTTP 响应断连、朗读整体中断，违背「失败也要返回可播放静音」的设计。
 *
 * 无参重载（失败兜底）已改为内置 2160 字节常量、完全不经编码器，其契约见
 * [SilentAudioGeneratorTest]。
 */
class SilentAudioGeneratorFallbackTest {

    private fun generator(encoder: SilentFrameEncoder) = SilentAudioGenerator(frameEncoder = encoder)

    private val frameBytes = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x04.toByte()) +
        ByteArray(380)

    // ---- 降级：Error ----

    @Test
    fun `编码器抛出Error时降级为最小静音帧`() {
        val mp3 = generator(SilentFrameEncoder { throw UnsatisfiedLinkError("no lame in jvm") })
            .generateSilentMp3(1000)

        assertTrue("降级后不应为空", mp3.isNotEmpty())
        assertEquals("降级帧应以 MP3 同步字开头", 0xFF.toByte(), mp3[0])
    }

    @Test
    fun `编码器抛出Error时不会向外传播`() {
        val silent = generator(SilentFrameEncoder { throw UnsatisfiedLinkError("no lame in jvm") })
        // 未抛出异常即通过（无参重载为内置常量，同样不应受编码器影响）
        silent.generateSilentMp3()
        silent.generateSilentMp3(1000)
    }

    // ---- 降级：Exception ----

    @Test
    fun `编码器抛出Exception时降级为最小静音帧`() {
        val mp3 = generator(SilentFrameEncoder { throw IllegalStateException("lame encode failed") })
            .generateSilentMp3(1000)

        assertTrue("降级后不应为空", mp3.isNotEmpty())
        assertEquals("降级帧应以 MP3 同步字开头", 0xFF.toByte(), mp3[0])
    }

    // ---- 正常路径 ----

    @Test
    fun `编码器正常时采用其输出`() {
        val mp3 = generator(SilentFrameEncoder { frameBytes }).generateSilentMp3(1000)
        assertEquals("应逐字采用编码结果", frameBytes.toList(), mp3.take(frameBytes.size).toList())
    }

    @Test
    fun `输出中的ID3v2头会被剥离`() {
        // 拼接多帧时若每帧都带 ID3v2 头，播放器会在拼接点解码失败
        val withId3 = byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 3, 0, 0, 0, 0, 0, 0) +
            frameBytes
        val mp3 = generator(SilentFrameEncoder { withId3 }).generateSilentMp3(1000)

        assertEquals("输出应从 MP3 帧开始而非 ID3v2 头", 0xFF.toByte(), mp3[0])
        assertEquals("不应残留 ID3v2 标识", false, mp3[0] == 'I'.code.toByte())
    }

    // ---- 降级后的产物仍可用 ----

    @Test
    fun `降级后的静音仍按时长线性拼接`() {
        val silent = generator(SilentFrameEncoder { throw UnsatisfiedLinkError("no lame in jvm") })
        val half = silent.generateSilentMp3(500)
        val full = silent.generateSilentMp3(1000)

        assertTrue("1 秒静音应长于 0.5 秒", full.size > half.size)
        assertEquals("2 倍时长应对应 2 倍帧数", half.size * 2, full.size)
    }
}
