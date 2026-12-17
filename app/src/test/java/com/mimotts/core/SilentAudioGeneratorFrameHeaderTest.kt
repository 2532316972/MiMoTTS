package com.mimotts.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 降级静音帧（LAME 不可用时 [SilentAudioGenerator] 的兜底产物）的 MP3 帧头合法性测试。
 *
 * 背景：项目音频全链路是 24000Hz 单声道（[AudioConverter.SAMPLE_RATE] = 24000，
 * 小米官方开发文档亦明确 "24kHz PCM16LE mono audio"）。
 * 而 24000Hz 在 MPEG-1 中根本无法表达（MPEG-1 只支持 32/44.1/48kHz），
 * 因此兜底帧必须声明为 MPEG-2 Layer III，且帧头声明的帧长必须等于实际写入的帧长，
 * 否则解码器会在拼接点失步（爆音）。
 *
 * 为避免「用被测试代码的公式复算被测试代码」，本测试在测试内按 MP3 帧头 spec
 * 独立实现解析器与逐帧时长累加器，断言均来自 spec 查表，不引用生产代码的任何常量。
 */
private enum class MpegVersion { MPEG1, MPEG2, MPEG25 }

private enum class ChannelMode { STEREO, JOINT_STEREO, DUAL_CHANNEL, MONO }

/** Layer III 比特率表（kbps），索引 0 = free、15 = 非法 */
private val MPEG1_L3_BITRATES =
    intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0)
private val MPEG2_L3_BITRATES =
    intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0)

private val MPEG1_SAMPLE_RATES = intArrayOf(44100, 48000, 32000, 0)
private val MPEG2_SAMPLE_RATES = intArrayOf(22050, 24000, 16000, 0)
private val MPEG25_SAMPLE_RATES = intArrayOf(11025, 12000, 8000, 0)

/** 按 spec 解析出的帧信息（测试内独立实现） */
private data class FrameHeader(
    val version: MpegVersion,
    val bitRateKbps: Int,
    val sampleRateHz: Int,
    val channelMode: ChannelMode,
    val frameLengthBytes: Int,
    val samplesPerFrame: Int,
) {
    /** 单帧播放时长（毫秒） */
    val durationMs: Double get() = samplesPerFrame.toDouble() / sampleRateHz * 1000.0
}

class SilentAudioGeneratorFrameHeaderTest {

    /** 注入抛 [UnsatisfiedLinkError] 的假编码器，强制走降级路径（JVM 单测无 native LAME） */
    private fun fallbackGenerator() = SilentAudioGenerator(
        frameEncoder = SilentFrameEncoder { throw UnsatisfiedLinkError("no lame in jvm") }
    )

    /** 单份降级静音帧：1ms 经向下取整后 coerceAtLeast(1)，正好取到 1 份静音帧 */
    private fun minimalSilentFrame(): ByteArray = fallbackGenerator().generateSilentMp3(1)

    // ---------- 测试内独立实现的帧头解析（严格按 spec 取位） ----------

    private fun hasSyncWord(data: ByteArray, offset: Int): Boolean {
        if (offset + 4 > data.size) return false
        val b1 = data[offset].toInt() and 0xFF
        val b2 = data[offset + 1].toInt() and 0xFF
        return b1 == 0xFF && (b2 and 0xE0) == 0xE0
    }

    private fun parseFrameHeader(data: ByteArray, offset: Int): FrameHeader {
        assertTrue("offset=$offset 处缺少 MP3 同步字", hasSyncWord(data, offset))
        val b2 = data[offset + 1].toInt() and 0xFF
        val b3 = data[offset + 2].toInt() and 0xFF
        val b4 = data[offset + 3].toInt() and 0xFF

        // byte[1]: bit4~bit3 = 版本（掩码 0x18），bit2~bit1 = Layer，bit0 = CRC
        val version = when ((b2 shr 3) and 0x03) {
            3 -> MpegVersion.MPEG1   // 11
            2 -> MpegVersion.MPEG2   // 10
            0 -> MpegVersion.MPEG25  // 00
            else -> error("保留的版本位")
        }
        assertEquals("兜底帧必须是 Layer III", 1, (b2 shr 1) and 0x03)

        // byte[2]: bit7~bit4 = 比特率索引，bit3~bit2 = 采样率索引，bit1 = padding，bit0 = private
        val bitRateIndex = (b3 shr 4) and 0x0F
        val sampleRateIndex = (b3 shr 2) and 0x03
        val padding = (b3 shr 1) and 0x01

        val bitRateKbps = when (version) {
            MpegVersion.MPEG1 -> MPEG1_L3_BITRATES[bitRateIndex]
            else -> MPEG2_L3_BITRATES[bitRateIndex]
        }
        val sampleRateHz = when (version) {
            MpegVersion.MPEG1 -> MPEG1_SAMPLE_RATES[sampleRateIndex]
            MpegVersion.MPEG2 -> MPEG2_SAMPLE_RATES[sampleRateIndex]
            MpegVersion.MPEG25 -> MPEG25_SAMPLE_RATES[sampleRateIndex]
        }

        // byte[3]: bit7~bit6 = 声道模式（11 = 单声道）
        val channelMode = when ((b4 shr 6) and 0x03) {
            0 -> ChannelMode.STEREO
            1 -> ChannelMode.JOINT_STEREO
            2 -> ChannelMode.DUAL_CHANNEL
            else -> ChannelMode.MONO
        }

        // Layer III：MPEG-1 每帧 1152 采样（系数 144），MPEG-2/2.5 每帧 576 采样（系数 72）
        val samplesPerFrame = if (version == MpegVersion.MPEG1) 1152 else 576
        val coefficient = if (version == MpegVersion.MPEG1) 144 else 72
        val frameLengthBytes = coefficient * bitRateKbps * 1000 / sampleRateHz + padding

        return FrameHeader(
            version = version,
            bitRateKbps = bitRateKbps,
            sampleRateHz = sampleRateHz,
            channelMode = channelMode,
            frameLengthBytes = frameLengthBytes,
            samplesPerFrame = samplesPerFrame,
        )
    }

    /**
     * 模拟解码器逐帧遍历：从 offset 0 起按帧头给出的帧长前进并累计时长。
     * 一旦某帧边界处没有合法同步字就停止 —— 帧长与实际字节不自洽时会在这里暴露。
     */
    private fun decodeTotalDurationMs(data: ByteArray): Double {
        var offset = 0
        var totalMs = 0.0
        while (hasSyncWord(data, offset)) {
            val header = parseFrameHeader(data, offset)
            if (header.frameLengthBytes <= 4 || offset + header.frameLengthBytes > data.size) break
            totalMs += header.durationMs
            offset += header.frameLengthBytes
        }
        return totalMs
    }

    // ---------- 缺陷：帧头参数必须与 24000Hz 单声道一致 ----------

    @Test
    fun `降级帧头声明的采样率应为 24000Hz`() {
        val header = parseFrameHeader(minimalSilentFrame(), 0)
        assertEquals(
            "全链路是 24kHz 单声道，降级帧必须声明 24000Hz",
            24000, header.sampleRateHz
        )
    }

    @Test
    fun `降级帧头声明的声道模式应为单声道`() {
        val header = parseFrameHeader(minimalSilentFrame(), 0)
        assertEquals("全链路是单声道，降级帧必须声明单声道", ChannelMode.MONO, header.channelMode)
    }

    @Test
    fun `降级帧头的版本位应为 MPEG-2`() {
        val frame = minimalSilentFrame()
        // 版本位是 byte[1] 的 bit4~bit3（掩码 0x18）；0x06 取到的是 Layer 位，无法区分版本
        assertEquals(
            "24000Hz 在 MPEG-1 中无法表达，版本位必须是 MPEG-2(0x10)",
            0x10, frame[1].toInt() and 0x18
        )
        assertEquals(MpegVersion.MPEG2, parseFrameHeader(frame, 0).version)
    }

    @Test
    fun `帧头解析出的帧长必须等于实际写入的帧长`() {
        val frame = minimalSilentFrame()
        val header = parseFrameHeader(frame, 0)

        assertEquals("MPEG-2 Layer III 64kbps@24000Hz 的帧长应为 192 字节", 192, header.frameLengthBytes)
        assertEquals(
            "帧头声明的帧长必须整除实际字节数，否则解码器读下一帧会失步（爆音）",
            0, frame.size % header.frameLengthBytes
        )
        assertEquals(
            "MPEG-2 每帧仅 576 采样(24ms)，需 2 帧才对齐 FRAME_DURATION_MS=48ms",
            2, frame.size / header.frameLengthBytes
        )
    }

    @Test
    fun `降级后 1000ms 静音解码出的总时长应接近 1000ms`() {
        val mp3 = fallbackGenerator().generateSilentMp3(1000)
        val totalMs = decodeTotalDurationMs(mp3)

        // 帧数公式向下取整，误差上限为 1 个 LAME 帧 = 1152 采样 @24000Hz = 48ms
        val toleranceMs = 1152.0 / 24000.0 * 1000.0
        assertEquals(
            "1000ms 静音解码后应约为 1000ms（实测 ${totalMs}ms，${mp3.size} 字节）",
            1000.0, totalMs, toleranceMs
        )
    }

    // ---------- 0 时长语义 ----------

    @Test
    fun `零时长与负时长应返回空数组`() {
        val silent = fallbackGenerator()
        assertEquals("0ms 静音应为空数组", 0, silent.generateSilentMp3(0).size)
        assertEquals("-1ms 静音应为空数组", 0, silent.generateSilentMp3(-1).size)
    }
}
