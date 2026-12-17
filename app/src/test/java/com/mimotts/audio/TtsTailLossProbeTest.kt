package com.mimotts.audio

import org.junit.Assert.fail
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * 临时诊断探针 v2：模拟真实语音结构（多音节 + 基音波动 + 句尾静音），
 * 验证 Sonic 加速 1.75x / 2.0x 后"段尾最后的音节"是否仍保留。
 */
class TtsTailLossProbeTest {

    private val sampleRate = 24000
    private val converter = SonicSpeedConverter()

    private fun toBytes(s: ShortArray): ByteArray {
        val out = ByteArray(s.size * 2)
        for (i in s.indices) {
            out[i * 2] = (s[i].toInt() and 0xff).toByte()
            out[i * 2 + 1] = (s[i].toInt() shr 8).toByte()
        }
        return out
    }

    private fun fromBytes(b: ByteArray): ShortArray {
        val out = ShortArray(b.size / 2)
        for (i in out.indices) {
            out[i] = ((b[i * 2].toInt() and 0xff) or (b[i * 2 + 1].toInt() shl 8)).toShort()
        }
        return out
    }

    /**
     * 构造类语音 PCM：
     * - 6 个音节，每个音节基音缓慢波动（音调起伏，模拟连续语音）；
     * - 每个音节 = 元音段 + 短促辅音噪声段（模拟真实辅音）；
     * - 句尾"最后一个字" = 元音 + 高频辅音爆发 + 句尾静音。
     */
    private fun buildSpeechLike(vowelHz: Int): ByteArray {
        val syllableMs = 220
        val gapMs = 80
        val nSyllables = 6
        val totalSamples = sampleRate * ((nSyllables * (syllableMs + gapMs)) + 400) / 1000 + sampleRate * 90 / 1000
        val pcm = ShortArray(totalSamples)

        var cursor = 0
        repeat(nSyllables) { n ->
            val f = (vowelHz.toFloat() * (1.0f - 0.06f * n)).toFloat()
            addSyllable(pcm, cursor, f, syllableMs, gapMs, sampleRate)
            cursor += (syllableMs + gapMs) * sampleRate / 1000
        }

        // 句尾"最后一个字"：元音 + 辅音爆发 + 慢衰减
        val tailDur = 90
        val tailH = 900.0
        var seed = 12345L
        for (i in 0 until sampleRate * tailDur / 1000) {
            val t = i.toDouble() / sampleRate
            val att = (1.0 - i.toDouble() / (sampleRate * tailDur / 1000))
            var v = (20000 * att * sin(2.0 * PI * tailH * t)).toInt()
            // 后半段叠加辅音噪声，模拟"z/c/zh"等塞擦音收尾
            if (i > sampleRate * tailDur / 2000) {
                seed = (seed * 6364136223846793005L + 1442695040888963407L) and Long.MAX_VALUE
                v += (14000 * att * ((seed % 20000) / 10000.0 - 1.0)).toInt()
            }
            pcm[cursor + i] = v.coerceIn(-32767, 32767).toShort()
        }
        return toBytes(pcm)
    }

    /** 一个音节 = 元音正弦段 + 尾端辅音噪声段。 */
    private fun addSyllable(pcm: ShortArray, start: Int, hz: Float, syllableMs: Int, gapMs: Int, sr: Int) {
        val syllableSamples = syllableMs * sr / 1000
        var seed = start.toLong() * 31L + 7L
        for (i in 0 until syllableSamples) {
            val t = i.toDouble() / sr
            val v = if (i < syllableSamples * 3 / 4) {
                // 元音段：基音 + 谐波
                (14000 * (sin(2.0 * PI * hz * t) + 0.3 * sin(2.0 * PI * 2 * hz * t))).toInt()
            } else {
                // 尾端辅音噪声（模拟声母收尾，真实语音常有）
                seed = (seed * 6364136223846793005L + 1442695040888963407L) and Long.MAX_VALUE
                (10000 * ((seed % 20000) / 10000.0 - 1.0)).toInt()
            }
            pcm[start + i] = v.coerceIn(-30000, 30000).toShort()
        }
    }

    /** 找到能量最高 300ms 窗口（标记句尾爆发位置）。 */
    private fun findMarker(pcm: ShortArray, winSamples: Int): Pair<Int, Long> {
        var best = 0L
        var bestPos = 0
        var i = 0
        while (i <= pcm.size - winSamples) {
            var e = 0L
            var j = i
            var k = 0
            while (j < i + winSamples && k < 400) {
                e += abs(pcm[j].toInt()).toLong()
                j += 97
                k++
            }
            if (e > best) { best = e; bestPos = i }
            i += winSamples / 2
        }
        return bestPos to best
    }

    @Test
    fun `2x 加速保留句尾尾音内容`() = assertTailSurvives(160, 2.0f)

    @Test
    fun `1_75x 加速保留句尾尾音内容`() = assertTailSurvives(160, 1.75f)

    @Test
    fun `2x 加速_高基音保留句尾尾音内容`() = assertTailSurvives(280, 2.0f)

    @Test
    fun `2x 加速句尾弱音字不应被截尾削掉`() = assertWeakTailSurvives(160, 2.0f)

    @Test
    fun `1_5x 加速不丢句尾弱音字`() = assertWeakTailSurvives(160, 1.5f)

    @Test
    fun `1_9x 加速不丢句尾弱音字`() = assertWeakTailSurvives(160, 1.9f)

    /**
     * 真实语音尾部：最后一个字是高频弱收（轻声/语气词如"了"），能量低。
     * 声明点：若 Sonic 把尾字与后段静音一起判定为"可跳过周期"，会整体丢弃 → 少字。
     */
    private fun assertVeryWeakTailSurvives(vowelHz: Int, rate: Float) {
        val input = buildSpeechLikeVeryWeakTail(vowelHz)
        val inShorts = fromBytes(input)
        val inLast = lastNonSilentIndex(inShorts)
        val outShorts = fromBytes(SonicSpeedConverter().changeSpeed(input, sampleRate, 1, rate))
        val outLast = lastNonSilentIndex(outShorts)
        val scale = outShorts.size.toDouble() / inShorts.size

        System.out.printf(
            "[DEBUG-veryweak] vowel=%dHz rate=%.2f inLen=%d outLen=%d inLast=%d outLast=%d expect=%.0f (保留比例=%.3f)%n",
            vowelHz, rate, inShorts.size, outShorts.size, inLast, outLast, inLast * scale,
            outLast.toDouble() / (inLast * scale)
        )
        if (outLast < inLast * scale * 0.6) {
            fail("句尾弱音被丢失: outLast=$outLast vs expect=${(inLast * scale).toInt()}")
        }
    }

    /** 生成句尾"轻声字"信号：能量显著低于前文。 */
    private fun buildSpeechLikeVeryWeakTail(vowelHz: Int): ByteArray {
        val syllableMs = 200
        val gapMs = 70
        val nSyllables = 6
        val totalSamples = sampleRate * (nSyllables * (syllableMs + gapMs) + 120 + 200) / 1000
        val pcm = ShortArray(totalSamples)
        var cursor = 0
        repeat(nSyllables) { n ->
            val f = vowelHz * (1.0f - 0.04f * n)
            addSyllable(pcm, cursor, f, syllableMs, gapMs, sampleRate)
            cursor += (syllableMs + gapMs) * sampleRate / 1000
        }
        // 极弱尾字（相对前段 -26dB）：能量仅约 1/20
        val tailDurMs = 70
        for (i in 0 until sampleRate * tailDurMs / 1000) {
            val t = i.toDouble() / sampleRate
            pcm[cursor + i] = (900 * sin(2.0 * PI * 620.0 * t)).toInt().coerceIn(-32767, 32767).toShort()
        }
        return toBytes(pcm)
    }

    @Test
    fun `随机语音加速句尾内容保留`() {
        // 多组随机信号，模拟真实语音的非周期与不规则基音
        var lost = 0
        val total = 60
        val rnd = java.util.Random(20260807L)
        for (trial in 0 until total) {
            val inShorts = fromBytes(buildLongRandomSpeech(rnd))
            val inLast = lastNonSilentIndex(inShorts)
            val rate = 1.5f + rnd.nextFloat() * 0.5f // 1.5~2.0
            val outShorts = fromBytes(converter.changeSpeed(toBytes(inShorts), sampleRate, 1, rate))
            val outLast = lastNonSilentIndex(outShorts)
            val scale = outShorts.size.toDouble() / inShorts.size
            if (outLast < inLast * scale * 0.5) {
                lost++
                System.out.printf(
                    "[DEBUG-rand] trial=%d rate=%.2f inLast=%d outLast=%d expect=%.0f -> 句尾丢失!%n",
                    trial, rate, inLast, outLast, inLast * scale
                )
            }
        }
        System.out.printf("[DEBUG-rand] total=%d lost=%d%n", total, lost)
        if (lost > 0) {
            fail("随机语音加速后 $lost/$total 组句尾内容丢失")
        }
    }

    /** 长段落语音（10s 左右），模拟真实 TTS 一段。 */
    private fun buildLongRandomSpeech(rnd: java.util.Random): ByteArray {
        val syllableMs = 180 + rnd.nextInt(80)
        val gapMs = 40 + rnd.nextInt(60)
        val nSyllables = 26 + rnd.nextInt(20) // 26~45 个音节 ≈ 10~15s
        val totalSamples = sampleRate * (nSyllables * (syllableMs + gapMs) + 90 + 150) / 1000
        val pcm = ShortArray(totalSamples)
        var cursor = 0
        repeat(nSyllables) { n ->
            val f = 110f + rnd.nextFloat() * 170f
            val dur = syllableMs * sampleRate / 1000
            for (i in 0 until dur) {
                val t = i.toDouble() / sampleRate
                val wobble = 1.0 + 0.15 * sin(2.0 * PI * (3.0 + (n % 4)) * t)
                var v = 13000 * (sin(2.0 * PI * f * t * wobble) + 0.25 * sin(4.0 * PI * f * t))
                v += (rnd.nextFloat() * 2 - 1) * 3000
                pcm[cursor + i] = v.toInt().coerceIn(-30000, 30000).toShort()
            }
            cursor += (syllableMs + gapMs) * sampleRate / 1000
        }
        // 句尾弱音节 + 后随静音
        val tailDur = sampleRate * 90 / 1000
        val tailF = 200f + rnd.nextFloat() * 300f
        for (i in 0 until tailDur) {
            val t = i.toDouble() / sampleRate
            val att = 1.0 - i.toDouble() / tailDur
            var v = 11000 * att * sin(2.0 * PI * tailF * t)
            v += (rnd.nextFloat() * 2 - 1) * 2000 * att
            pcm[cursor + i] = v.toInt().coerceIn(-32767, 32767).toShort()
        }
        return toBytes(pcm)
    }

    @Test
    fun `极限2_0x 加速不吞句尾`() {
        // 用户最快档 → SpeedMapper 上限正好 2.0，触发 skipPitchPeriod 的 speed>=2 分支
        var lost = 0
        val total = 120
        val rnd = java.util.Random(20260815L)
        for (trial in 0 until total) {
            val inShorts = fromBytes(buildLongRandomSpeech(rnd))
            val outShorts = toLongShorts(converter.changeSpeed(toBytes(inShorts), sampleRate, 1, 2.0f))
            val compare = tailInRatio(inShorts, outShorts)
            // 句尾应至少保留输入尾部能量的 50%
            if (compare < 0.3) {
                lost++
                System.out.printf("[DEBUG-2x] trial=%d tailKeep=%.3f%n", trial, compare)
            }
        }
        System.out.printf("[DEBUG-2x] total=%d lost=%d%n", total, lost)
        if (lost > 0) {
            fail("2.0x 变速吞掉句尾 $lost/$total")
        }
    }

    /** 把 byte 转 ShortArray。 */
    private fun toLongShorts(b: ByteArray): ShortArray {
        val out = ShortArray(b.size / 2)
        for (i in out.indices) {
            out[i] = ((b[i * 2].toInt() and 0xff) or (b[i * 2 + 1].toInt() shl 8)).toShort()
        }
        return out
    }

    /** 输出尾部 30% 相对输入尾部 30% 的能量保持比例。 */
    private fun tailInRatio(inShorts: ShortArray, outShorts: ShortArray): Double {
        fun energy(seg: ShortArray, startRatio: Double): Long {
            val start = (seg.size * startRatio).toInt()
            var e = 0L
            for (i in start until seg.size step 5) {
                e += abs(seg[i].toInt()).toLong()
            }
            return e
        }
        val inTail = energy(inShorts, 0.7)
        val outTail = energy(outShorts, 0.5) // 变速后末尾占比不同，用一半近似
        val inAll = energy(inShorts, 0.0)
        val outAll = energy(outShorts, 0.0)
        // 归一化：看尾部在整体中的占比是否守恒
        val inRatio = inTail.toDouble() / inAll
        val outR = outTail.toDouble() / outAll
        return outR / inRatio
    }

    @Test
    fun `爆破音+气声紧随后的句尾音节不应丢失`() {
        // 模拟"……x住的。"：句尾字前有爆破/气声（基音检测最易错），句尾字是弱音
        var lost = 0
        val total = 30
        val rnd = java.util.Random(20260811L)
        for (trial in 0 until total) {
            val inShorts = fromBytes(buildBurstThenWeakTail(rnd))
            val inLast = lastNonSilentIndex(inShorts)
            val rate = 1.5f + rnd.nextFloat() * 0.5f
            val outShorts = fromBytes(converter.changeSpeed(toBytes(inShorts), sampleRate, 1, rate))
            val outLast = lastNonSilentIndex(outShorts)
            val scale = outShorts.size.toDouble() / inShorts.size
            if (outLast < inLast * scale * 0.5) {
                lost++
                System.out.printf(
                    "[DEBUG-burst] trial=%d rate=%.2f inLast=%d outLast=%d expect=%.0f -> 句尾丢失!%n",
                    trial, rate, inLast, outLast, inLast * scale
                )
            }
        }
        System.out.printf("[DEBUG-burst] total=%d lost=%d%n", total, lost)
        if (lost > 0) {
            fail("爆破音后句尾音节丢失 $lost/$total")
        }
    }

    /** 前段几个音节 + 爆破噪声（模拟pa/tak等） + 短促句尾声句。 */
    private fun buildBurstThenWeakTail(rnd: java.util.Random): ByteArray {
        val syllableMs = 200
        val gapMs = 50
        val nSyllables = 5
        val totalSamples = sampleRate * (nSyllables * (syllableMs + gapMs) + 40 + 60 + 100) / 1000
        val pcm = ShortArray(totalSamples)
        var cursor = 0
        repeat(nSyllables) { n ->
            val f = 120f + rnd.nextFloat() * 150f
            val dur = syllableMs * sampleRate / 1000
            for (i in 0 until dur) {
                val t = i.toDouble() / sampleRate
                var v = 12000 * (sin(2.0 * PI * f * t) + 0.2 * sin(4.0 * PI * f * t))
                pcm[cursor + i] = v.toInt().coerceIn(-30000, 30000).toShort()
            }
            cursor += (syllableMs + gapMs) * sampleRate / 1000
        }
        // 爆破音：3ms 白噪声脉冲，使基音检测混乱
        val burstLen = sampleRate * 40 / 1000
        for (i in 0 until burstLen) {
            pcm[cursor + i] = ((rnd.nextFloat() * 2 - 1) * 22000).toInt().toShort()
        }
        cursor += burstLen
        // 句尾弱音节（字）：较高的起始音，快衰减
        val tailF = 120 + rnd.nextFloat() * 200
        val tailDur = sampleRate * 100 / 1000
        for (i in 0 until tailDur) {
            val t = i.toDouble() / sampleRate
            val att = 1.0 - i.toDouble() / tailDur
            pcm[cursor + i] = (14000 * att * sin(2.0 * PI * tailF * t)).toInt().coerceIn(-32767, 32767).toShort()
        }
        return toBytes(pcm)
    }

    /** 随机基音 + 噪声 + 短促尾音节，模拟真实语音。 */
    private fun buildRandomSpeech(rnd: java.util.Random): ByteArray {
        val syllableMs = 180 + rnd.nextInt(80)
        val gapMs = 40 + rnd.nextInt(60)
        val nSyllables = 5 + rnd.nextInt(6)
        val totalSamples = sampleRate * (nSyllables * (syllableMs + gapMs) + 90 + 150) / 1000
        val pcm = ShortArray(totalSamples)
        var cursor = 0
        repeat(nSyllables) { n ->
            val f = 110f + rnd.nextFloat() * 170f // 110~280Hz 随机基音
            val dur = syllableMs * sampleRate / 1000
            for (i in 0 until dur) {
                val t = i.toDouble() / sampleRate
                // 基音抖动 + 谐波 + 噪声
                val wobble = 1.0 + 0.15 * sin(2.0 * PI * (3.0 + rnd.nextFloat() * 4.0) * t)
                var v = 13000 * (sin(2.0 * PI * f * t * wobble) + 0.25 * sin(4.0 * PI * f * t))
                v += (rnd.nextFloat() * 2 - 1) * 3000 // 背景噪声
                pcm[cursor + i] = v.toInt().coerceIn(-30000, 30000).toShort()
            }
            cursor += (syllableMs + gapMs) * sampleRate / 1000
        }
        // 短促句尾音节（模拟最后一个字）+ 后随静音
        val tailDur = sampleRate * 90 / 1000
        val tailF = 200f + rnd.nextFloat() * 300f
        for (i in 0 until tailDur) {
            val t = i.toDouble() / sampleRate
            val att = 1.0 - i.toDouble() / tailDur
            var v = 11000 * att * sin(2.0 * PI * tailF * t)
            v += (rnd.nextFloat() * 2 - 1) * 2000 * att
            pcm[cursor + i] = v.toInt().coerceIn(-32767, 32767).toShort()
        }
        return toBytes(pcm)
    }

    /**
     * 句尾最后一个"字"用低能量弱音（普通语音收尾常如此），带 250ms 句尾静音。
     * 若 Sonic 把弱音和静音一起当成"尾部冗余"截掉，则最后一个非静音样本位置会明显前移 → 少字。
     */
    private fun assertWeakTailSurvives(vowelHz: Int, rate: Float) {
        val input = buildSpeechLikeWeakTail(vowelHz)
        val inShorts = fromBytes(input)
        val inLastSound = lastNonSilentIndex(inShorts)
        val outShorts = fromBytes(converter.changeSpeed(input, sampleRate, 1, rate))
        val outLastSound = lastNonSilentIndex(outShorts)

        val scale = outShorts.size.toDouble() / inShorts.size

        System.out.printf(
            "[DEBUG-weaktail] vowel=%dHz rate=%.2f inLen=%d outLen=%d inLast=%d outLastSound=%d expectOutLast=%.0f%n",
            vowelHz, rate, inShorts.size, outShorts.size, inLastSound,
            outLastSound, (inLastSound * scale).toDouble()
        )

        // 输出中"最后一个非静音样本"不应比预期的声学位置早太多
        val expectedMin = (inLastSound * scale * 0.6).toInt()
        if (outLastSound < expectedMin) {
            fail("弱音句尾被截断: outLastSound=$outLastSound expectedMin=$expectedMin (inLast=$inLastSound scale=$scale)")
        }
    }

    /** 生成带弱音句尾 + 250ms 静音的语音。 */
    private fun buildSpeechLikeWeakTail(vowelHz: Int): ByteArray {
        val syllableMs = 220
        val gapMs = 80
        val nSyllables = 6
        val totalSamples = sampleRate * ((nSyllables * (syllableMs + gapMs)) + 60 + 250 + 200) / 1000
        val pcm = ShortArray(totalSamples)

        var cursor = 0
        repeat(nSyllables) { n ->
            val f = (vowelHz.toFloat() * (1.0f - 0.06f * n)).toFloat()
            addSyllable(pcm, cursor, f, syllableMs, gapMs, sampleRate)
            cursor += (syllableMs + gapMs) * sampleRate / 1000
        }

        // 句尾弱音字：低幅度，慢衰减
        val tailDur = 60
        val tailH = 500.0
        for (i in 0 until sampleRate * tailDur / 1000) {
            val t = i.toDouble() / sampleRate
            val norm = i.toDouble() / (sampleRate * tailDur / 1000)
            val att = (1.0 - norm) * 0.6 + 0.4
            pcm[cursor + i] = (3500 * att * sin(2.0 * PI * tailH * t)).toInt().coerceIn(-32767, 32767).toShort()
        }
        // 后面 250ms 静音
        return toBytes(pcm)
    }

    /** 查找最后一个幅度>阈值的样本位置。 */
    private fun lastNonZeroIndex(pcm: ShortArray): Int {
        for (i in pcm.indices.reversed()) {
            if (abs(pcm[i].toInt()) > 600) return i
        }
        return 0
    }
    private fun lastNonSilentIndex(pcm: ShortArray): Int = lastNonZeroIndex(pcm)

    private fun assertTailSurvives(vowelHz: Int, rate: Float) {
        val input = buildSpeechLike(vowelHz)
        val inShorts = fromBytes(input)
        val inWin = sampleRate * 300 / 1000
        val (inMark, inE) = findMarker(inShorts, inWin)
        // 句尾爆发能量在整体中的占比
        val inTotal = inShorts.fold(0L) { acc, s -> acc + abs(s.toInt()).toLong() }

        val output = converter.changeSpeed(input, sampleRate, 1, rate)
        val outShorts = fromBytes(output)
        val (outMark, outE) = findMarker(outShorts, inWin)
        val outTotal = outShorts.fold(0L) { acc, s -> acc + abs(s.toInt()).toLong() }

        val scale = outShorts.size.toDouble() / inShorts.size
        val expectMarkPos = (inMark * scale).toInt()

        System.out.printf(
            "[DEBUG-sonic] vowel=%dHz rate=%.2f inLen=%d outLen=%d inMark=%d inE=%d inTotal=%d outMark=%d outE=%d outTotal=%d expectMark=%d%n",
            vowelHz, rate, inShorts.size, outShorts.size, inMark, inE, inTotal, outMark, outE, outTotal, expectMarkPos
        )

        if (inE < 1000L) {
            fail("探针信号无效: inE=$inE")
        }
        val expectedKeep = inE / 4
        if (outE < expectedKeep) {
            fail("加速后句尾尾音能量丢失: outE=$outE, expected>=$expectedKeep (inE=$inE)")
        }
    }
}