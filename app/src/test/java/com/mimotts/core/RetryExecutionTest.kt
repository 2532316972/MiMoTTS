package com.mimotts.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 验证 429 重试逻辑。
 *
 * 使用 fake httpCall 函数模拟不同 HTTP 响应，
 * 验证重试行为、退避计算、Retry-After 解析。
 */
class RetryExecutionTest {

    private val policy = RetryPolicy()

    @Test
    fun `successful response should return immediately`() = runBlocking {
        var callCount = 0
        val httpCall: suspend () -> ByteArray = {
            callCount++
            byteArrayOf(1, 2, 3)
        }

        val result = MiMoApiClient.executeWithRetry(httpCall, policy)

        assertEquals(1, callCount)
        assertEquals(3, result.size)
    }

    @Test
    fun `single 429 should retry once and succeed`() = runBlocking {
        var callCount = 0
        val httpCall: suspend () -> ByteArray = {
            callCount++
            if (callCount == 1) {
                throw MiMoApiClient.HttpException(429, mapOf("Retry-After" to "1"))
            }
            byteArrayOf(1, 2, 3)
        }

        val result = MiMoApiClient.executeWithRetry(httpCall, policy)

        assertEquals(2, callCount)
        assertEquals(3, result.size)
    }

    @Test
    fun `max retries exceeded should throw`() = runBlocking {
        var callCount = 0
        val httpCall: suspend () -> ByteArray = {
            callCount++
            throw MiMoApiClient.HttpException(429, emptyMap())
        }

        val ex = assertThrows(SynthesisException.UnknownError::class.java) {
            runBlocking { MiMoApiClient.executeWithRetry(httpCall, policy) }
        }

        // 1 initial + 3 retries = 4 total calls
        assertEquals(4, callCount)
    }

    @Test
    fun `non-429 error should not retry`() = runBlocking {
        var callCount = 0
        val httpCall: suspend () -> ByteArray = {
            callCount++
            throw MiMoApiClient.HttpException(500, emptyMap())
        }

        val ex = assertThrows(SynthesisException.UnknownError::class.java) {
            runBlocking { MiMoApiClient.executeWithRetry(httpCall, policy) }
        }

        assertEquals(1, callCount)
    }

    @Test
    fun `network error should retry`() = runBlocking {
        var callCount = 0
        val httpCall: suspend () -> ByteArray = {
            callCount++
            if (callCount == 1) {
                throw java.io.IOException("network")
            }
            byteArrayOf(1, 2, 3)
        }

        val result = MiMoApiClient.executeWithRetry(httpCall, policy)

        assertEquals(2, callCount)
    }

    @Test
    fun `should log retry attempts`() = runBlocking {
        var callCount = 0
        val logs = mutableListOf<String>()
        val httpCall: suspend () -> ByteArray = {
            callCount++
        if (callCount <= 2) {
                throw MiMoApiClient.HttpException(429, emptyMap())
            }
            byteArrayOf(1, 2, 3)
        }

        val result = MiMoApiClient.executeWithRetry(httpCall, policy, onRetry = { msg ->
            logs.add(msg)
        })

        assertEquals(3, callCount)
        assertEquals(2, logs.size)
    }

    @Test
    fun `cancellation should not retry and should propagate`() {
        // 退避设为 1ms：修复前会真的走完 3 次重试，修复后一次都不会重试
        val fastPolicy = RetryPolicy(maxRetries = 3, baseBackoffMs = 1L, maxBackoffMs = 1L)
        var callCount = 0
        val retryLogs = mutableListOf<String>()
        val httpCall: suspend () -> ByteArray = {
            callCount++
            throw CancellationException("阅读App翻页取消")
        }

        assertThrows(CancellationException::class.java) {
            runBlocking {
                MiMoApiClient.executeWithRetry(httpCall, fastPolicy, onRetry = { retryLogs.add(it) })
            }
        }

        // 取消不是网络错误：绝不重试、不包装成 SynthesisException
        assertEquals("取消不应重试", 1, callCount)
        assertTrue("取消不应触发 onRetry，实际: $retryLogs", retryLogs.isEmpty())
    }

}
