package com.mimotts.core

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [MiMoApiClient] 单元测试。
 *
 * 覆盖 executeWithRetry、buildUserContent、applyStyleTag、buildCloneUserContent。
 */
class MiMoApiClientTest {

    // ========== executeWithRetry ==========

    @Test
    fun `executeWithRetry 成功时返回结果且只调用一次`() = runTest {
        var callCount = 0
        val result = MiMoApiClient.executeWithRetry(
            httpCall = {
                callCount++
                "ok".toByteArray()
            },
            policy = RetryPolicy()
        )
        assertEquals("ok", String(result))
        assertEquals(1, callCount)
    }

    @Test
    fun `executeWithRetry 遇到 429 时重试成功`() = runTest {
        var callCount = 0
        val result = MiMoApiClient.executeWithRetry(
            httpCall = {
                callCount++
                if (callCount == 1) throw MiMoApiClient.HttpException(429, mapOf("Retry-After" to "0"))
                "ok".toByteArray()
            },
            policy = RetryPolicy(maxRetries = 3, baseBackoffMs = 1)
        )
        assertEquals("ok", String(result))
        assertEquals(2, callCount)
    }

    @Test
    fun `executeWithRetry 遇到 500 时立即失败`() = runTest {
        var callCount = 0
        try {
            MiMoApiClient.executeWithRetry(
                httpCall = {
                    callCount++
                    throw MiMoApiClient.HttpException(500)
                },
                policy = RetryPolicy(maxRetries = 3)
            )
        } catch (e: SynthesisException) {
            assertTrue(e is SynthesisException.UnknownError)
        }
        assertEquals(1, callCount)
    }

    @Test
    fun `executeWithRetry 在超过最大重试次数后抛出异常`() = runTest {
        val policy = RetryPolicy(maxRetries = 2)
        var callCount = 0

        try {
            MiMoApiClient.executeWithRetry(
                httpCall = {
                    callCount++
                    throw MiMoApiClient.HttpException(429, mapOf("Retry-After" to "0"))
                },
                policy = policy
            )
        } catch (e: SynthesisException) {
            assertTrue(e is SynthesisException.UnknownError)
        }

        // 初始调用 + 2次重试 = 3次
        assertEquals(3, callCount)
    }

    @Test
    fun `executeWithRetry 遇到非 429 网络错误时也会重试`() = runTest {
        var callCount = 0
        try {
            MiMoApiClient.executeWithRetry(
                httpCall = {
                    callCount++
                    throw RuntimeException("dns failed")
                },
                policy = RetryPolicy(maxRetries = 3)
            )
        } catch (e: SynthesisException) {
            assertTrue(e is SynthesisException.UnknownError)
        }
        // 网络类异常（含超时）单独预算：初始调用 + 1 次重试 = 2 次。
        // 不能像 429 那样连试 4 次：单次请求最长可耗时 120s，重试会把等待放大成分钟级。
        assertEquals(2, callCount)
    }

    // ========== wavDurationMs ==========

    /** 构造一个 WAV：byteRate 字节/秒，dataBytes 字节的音频数据；extraChunk 时在 fmt 后插入一个 LIST 块 */
    private fun wavOf(dataBytes: Int, byteRate: Int, extraChunk: Boolean = false): ByteArray {
        val extraSize = if (extraChunk) 8 + 12 else 0
        val out = ByteArray(44 + extraSize + dataBytes)
        fun ascii(at: Int, s: String) {
            s.forEachIndexed { i, c -> out[at + i] = c.code.toByte() }
        }
        fun le16(at: Int, v: Int) {
            out[at] = (v and 0xFF).toByte()
            out[at + 1] = ((v shr 8) and 0xFF).toByte()
        }
        fun le32(at: Int, v: Int) {
            out[at] = (v and 0xFF).toByte()
            out[at + 1] = ((v shr 8) and 0xFF).toByte()
            out[at + 2] = ((v shr 16) and 0xFF).toByte()
            out[at + 3] = ((v shr 24) and 0xFF).toByte()
        }
        ascii(0, "RIFF"); le32(4, out.size - 8); ascii(8, "WAVE")
        ascii(12, "fmt "); le32(16, 16)
        le16(20, 1); le16(22, 1); le32(24, 24000); le32(28, byteRate); le16(32, 2); le16(34, 16)
        var pos = 36
        if (extraChunk) {
            ascii(pos, "LIST"); le32(pos + 4, 12); pos += 8 + 12
        }
        ascii(pos, "data"); le32(pos + 4, dataBytes)
        return out
    }

    @Test
    fun `wavDurationMs 解析标准 WAV 头`() {
        val wav = wavOf(dataBytes = 48000 * 3, byteRate = 48000)
        assertEquals(3000L, MiMoApiClient.wavDurationMs(wav))
    }

    @Test
    fun `wavDurationMs 跳过 fmt 与 data 之间的额外数据块`() {
        val wav = wavOf(dataBytes = 48000 * 3, byteRate = 48000, extraChunk = true)
        assertEquals(3000L, MiMoApiClient.wavDurationMs(wav))
    }

    @Test
    fun `wavDurationMs 数据块声明长度超过实际缓冲时按实际截断`() {
        val wav = wavOf(dataBytes = 48000, byteRate = 48000)
        // 把 data 块声明长度改成 10 秒，但缓冲里只有 1 秒
        wav[40] = (48000 * 10 and 0xFF).toByte()
        wav[41] = ((48000 * 10 shr 8) and 0xFF).toByte()
        wav[42] = ((48000 * 10 shr 16) and 0xFF).toByte()
        wav[43] = ((48000 * 10 shr 24) and 0xFF).toByte()
        assertEquals(1000L, MiMoApiClient.wavDurationMs(wav))
    }

    @Test
    fun `wavDurationMs 非 RIFF 返回 -1`() {
        assertEquals(-1L, MiMoApiClient.wavDurationMs("not a wav file".toByteArray()))
    }

    @Test
    fun `wavDurationMs 头部不完整返回 -1`() {
        assertEquals(-1L, MiMoApiClient.wavDurationMs(ByteArray(10)))
    }

    @Test
    fun `wavDurationMs 空字节数组返回 -1`() {
        assertEquals(-1L, MiMoApiClient.wavDurationMs(ByteArray(0)))
    }

    // ========== buildSlowResponseWarning（按每秒音频耗时判定） ==========

    @Test
    fun `耗时报警 长段落但比例正常时不告警`() {
        // 线上实测：15.4s 耗时产出 54.9s 音频（0.28 秒/秒），属于长文本的正常耗时
        assertNull(MiMoApiClient.buildSlowResponseWarning(elapsedMs = 15_400, audioMs = 54_900))
    }

    @Test
    fun `耗时报警 典型段落不告警`() {
        assertEquals(
            null, MiMoApiClient.buildSlowResponseWarning(elapsedMs = 7_150, audioMs = 25_600)
        )
    }

    @Test
    fun `耗时报警 短音频固定开销占比高时不告警`() {
        // 2.9s 耗时 / 2.6s 音频 = 1.15 秒/秒，但绝对耗时很短，属于固定开销而非服务端变慢
        assertNull(MiMoApiClient.buildSlowResponseWarning(elapsedMs = 2_900, audioMs = 2_600))
    }

    @Test
    fun `耗时报警 长尾请求告警并给出比例`() {
        // 实测长尾样本：37.6s 耗时产出 23.2s 音频（1.62 秒/秒）
        val warning = MiMoApiClient.buildSlowResponseWarning(elapsedMs = 37_613, audioMs = 23_200)
        assertNotNull(warning)
        assertTrue("应给出每秒音频耗时：$warning", warning!!.contains("1.62"))
    }

    @Test
    fun `耗时报警 服务端偏慢告警`() {
        // 线上告警样本：17.5s 耗时产出 25.1s 音频（0.70 秒/秒）
        assertNotNull(MiMoApiClient.buildSlowResponseWarning(elapsedMs = 17_500, audioMs = 25_100))
    }

    @Test
    fun `耗时报警 音频时长未知但耗时很长时告警`() {
        assertNotNull(MiMoApiClient.buildSlowResponseWarning(elapsedMs = 60_003, audioMs = -1))
    }

    @Test
    fun `耗时报警 音频时长未知且耗时不长时不告警`() {
        assertNull(MiMoApiClient.buildSlowResponseWarning(elapsedMs = 5_000, audioMs = -1))
    }

    // ========== buildUserContent ==========

    @Test
    fun `buildUserContent 无风格指令无历史段落时返回空串`() {
        val content = TextPreprocessor.buildUserContent(null, emptyList())
        assertEquals("", content)
    }

    @Test
    fun `buildUserContent 有风格指令无历史段落时只返回指令`() {
        val content = TextPreprocessor.buildUserContent("温柔", emptyList())
        assertEquals("温柔", content)
    }

    @Test
    fun `buildUserContent 无风格指令有历史段落时包含历史上下文`() {
        val content = TextPreprocessor.buildUserContent(null, listOf("段落一", "段落二"))
        assertTrue(content.contains("段落一"))
        assertTrue(content.contains("段落二"))
        assertTrue(content.contains("历史段落"))
    }

    // ========== buildCloneUserContent ==========

    @Test
    fun `buildCloneUserContent 无风格指令无历史段落时返回空串`() {
        val content = TextPreprocessor.buildCloneUserContent(null, emptyList())
        assertEquals("", content)
    }

    // ========== applyStyleTag ==========

    @Test
    fun `applyStyleTag 空全局标签时返回原始文本`() {
        val result = TextPreprocessor.applyStyleTag("你好", "")
        assertTrue(result is TextPreprocessor.TagApplyResult.Tagged)
        assertEquals("你好", (result as TextPreprocessor.TagApplyResult.Tagged).text)
    }

    @Test
    fun `applyStyleTag 有全局标签时包装标签`() {
        val result = TextPreprocessor.applyStyleTag("你好", "温柔")
        assertTrue(result is TextPreprocessor.TagApplyResult.Tagged)
        val tagged = result as TextPreprocessor.TagApplyResult.Tagged
        assertTrue(tagged.text.contains("温柔"))
        assertTrue(tagged.text.contains("你好"))
    }

    @Test
    fun `applyStyleTag 文本已是标签开头时不重复注入`() {
        val result = TextPreprocessor.applyStyleTag("(温柔)你好", "开心")
        assertTrue(result is TextPreprocessor.TagApplyResult.Tagged)
        assertEquals("(温柔)你好", (result as TextPreprocessor.TagApplyResult.Tagged).text)
    }

    @Test
    fun `applyStyleTag 唱歌标签时返回不支持`() {
        val result = TextPreprocessor.applyStyleTag("[唱歌]啦啦啦", "")
        assertTrue(result is TextPreprocessor.TagApplyResult.SingingNotSupported)
    }
}
