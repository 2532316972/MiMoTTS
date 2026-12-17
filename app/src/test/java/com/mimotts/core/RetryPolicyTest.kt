package com.mimotts.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RetryPolicyTest {

    private val policy = RetryPolicy()

    // ===== shouldRetry =====

    @Test
    fun `429 should be retried`() {
        assertTrue(policy.shouldRetry(429, attempt = 0))
    }

    @Test
    fun `500 should not be retried`() {
        assertFalse(policy.shouldRetry(500, attempt = 0))
    }

    @Test
    fun `200 should not be retried`() {
        assertFalse(policy.shouldRetry(200, attempt = 0))
    }

    @Test
    fun `429 should not be retried after max attempts`() {
        assertFalse(policy.shouldRetry(429, attempt = 3))
    }

    @Test
    fun `network error should be retried`() {
        assertTrue(policy.shouldRetry(null, attempt = 0))
    }

    @Test
    fun `网络类异常只重试一次`() {
        assertTrue("首次重试应允许", policy.shouldRetry(null, attempt = 0))
        assertFalse(
            "网络类异常（含超时）不能像 429 那样连试 3 次，否则会把 120s 级等待放大成分钟级",
            policy.shouldRetry(null, attempt = 1)
        )
    }

    @Test
    fun `网络类退避基数大于 429 退避基数`() {
        assertEquals(5000L, policy.networkBackoffMs(attempt = 0))
        assertEquals(10000L, policy.networkBackoffMs(attempt = 1))
        assertTrue(policy.networkBackoffMs(attempt = 10) <= RetryPolicy.MAX_BACKOFF_MS)
    }

    @Test
    fun `最坏总耗时小于阅读App的300秒上限`() {
        val callTimeoutMs = 120_000L
        val worst = callTimeoutMs * (RetryPolicy.MAX_NETWORK_RETRIES + 1) +
            (0 until RetryPolicy.MAX_NETWORK_RETRIES).sumOf { policy.networkBackoffMs(it) }
        assertTrue(
            "最坏 $worst ms 必须小于阅读 App 的 300s readTimeout，否则会触发它自己的超时重试并暂停朗读",
            worst < 300_000L
        )
    }

    // ===== backoffMs =====

    @Test
    fun `first retry should wait base delay`() {
        assertEquals(2000L, policy.backoffMs(attempt = 0))
    }

    @Test
    fun `second retry should double the delay`() {
        assertEquals(4000L, policy.backoffMs(attempt = 1))
    }

    @Test
    fun `third retry should quadruple the delay`() {
        assertEquals(8000L, policy.backoffMs(attempt = 2))
    }

    @Test
    fun `backoff should cap at max delay`() {
        val delay = policy.backoffMs(attempt = 10)
        assertTrue("backoff should not exceed max", delay <= RetryPolicy.MAX_BACKOFF_MS)
    }

    // ===== parseRetryAfter =====

    @Test
    fun `parseRetryAfter with seconds should return milliseconds`() {
        val headers = mapOf("Retry-After" to "5")
        assertEquals(5000L, policy.parseRetryAfter(headers))
    }

    @Test
    fun `parseRetryAfter with missing header should return null`() {
        val headers = emptyMap<String, String>()
        assertEquals(null, policy.parseRetryAfter(headers))
    }

    @Test
    fun `parseRetryAfter with invalid value should return null`() {
        val headers = mapOf("Retry-After" to "invalid")
        assertEquals(null, policy.parseRetryAfter(headers))
    }

    @Test
    fun `parseRetryAfter should cap at max delay`() {
        val headers = mapOf("Retry-After" to "999")
        assertEquals(RetryPolicy.MAX_BACKOFF_MS, policy.parseRetryAfter(headers))
    }

    // ===== shouldUseRetryAfter =====

    @Test
    fun `should use Retry-After when value is valid and within range`() {
        val headers = mapOf("Retry-After" to "3")
        assertTrue(policy.shouldUseRetryAfter(headers))
    }

    @Test
    fun `should not use Retry-After when missing`() {
        val headers = emptyMap<String, String>()
        assertFalse(policy.shouldUseRetryAfter(headers))
    }

    @Test
    fun `should not use Retry-After when too large`() {
        val headers = mapOf("Retry-After" to "999")
        assertFalse(policy.shouldUseRetryAfter(headers))
    }

    // ===== delayMs =====

    @Test
    fun `delayMs should use Retry-After when available and valid`() {
        val headers = mapOf("Retry-After" to "3")
        assertEquals(3000L, policy.delayMs(attempt = 0, responseHeaders = headers))
    }

    @Test
    fun `delayMs should fall back to exponential backoff when Retry-After missing`() {
        val headers = emptyMap<String, String>()
        assertEquals(2000L, policy.delayMs(attempt = 0, responseHeaders = headers))
    }

    @Test
    fun `delayMs should fall back to backoff when Retry-After too large`() {
        val headers = mapOf("Retry-After" to "999")
        assertEquals(2000L, policy.delayMs(attempt = 0, responseHeaders = headers))
    }

    // ===== config =====

    @Test
    fun `custom config should be respected`() {
        val custom = RetryPolicy(maxRetries = 5, baseBackoffMs = 1000L, maxBackoffMs = 10000L)
        assertTrue(custom.shouldRetry(429, attempt = 4))
        assertFalse(custom.shouldRetry(429, attempt = 5))
        assertEquals(1000L, custom.backoffMs(attempt = 0))
        assertEquals(10000L, custom.backoffMs(attempt = 10))
    }
}
