package com.mimotts.core

/**
 * 429 重试策略：指数退避 + Retry-After 解析。
 *
 * 纯逻辑类，不依赖 OkHttp 或 Android API，可独立单元测试。
 */
class RetryPolicy(
    internal val maxRetries: Int = MAX_RETRIES,
    private val maxNetworkRetries: Int = MAX_NETWORK_RETRIES,
    private val baseBackoffMs: Long = BASE_BACKOFF_MS,
    private val networkBaseBackoffMs: Long = NETWORK_BASE_BACKOFF_MS,
    private val maxBackoffMs: Long = MAX_BACKOFF_MS,
) {

    /**
     * 判断是否应重试该状态码。
     *
     * 429 与「网络类异常」（statusCode 为 null）用**不同的预算**：
     * 429 被服务端立刻拒绝，重试很便宜；而网络类异常里包含超时，
     * 一次超时可能已经等满 120s，再连试 3 次会把等待放大到分钟级。
     */
    fun shouldRetry(statusCode: Int?, attempt: Int): Boolean {
        val limit = if (statusCode == null) maxNetworkRetries else maxRetries
        if (attempt >= limit) return false
        return statusCode == 429 || statusCode == null
    }

    /** 指数退避计算：base * 2^attempt，上限 maxBackoffMs */
    fun backoffMs(attempt: Int): Long {
        val delay = baseBackoffMs * (1L shl attempt)
        return delay.coerceAtMost(maxBackoffMs)
    }

    /**
     * 网络类异常（含超时）的退避：基数更大。
     *
     * 能走到这里通常意味着上一次请求已经耗掉很长时间（超时上限 120s），
     * 紧接着重发 610 KB 请求体并让服务端再跑一次完整推理，对已经拥塞的服务端只会更糟。
     */
    fun networkBackoffMs(attempt: Int): Long {
        val delay = networkBaseBackoffMs * (1L shl attempt)
        return delay.coerceAtMost(maxBackoffMs)
    }

    /** 解析 Retry-After header（秒 → 毫秒），无效返回 null，超限则截断到 maxBackoffMs */
    fun parseRetryAfter(headers: Map<String, String>): Long? {
        val raw = headers["Retry-After"] ?: return null
        val seconds = raw.toIntOrNull() ?: return null
        val ms = seconds * 1000L
        return if (ms > 0) ms.coerceAtMost(maxBackoffMs) else null
    }

    /** 是否应使用 Retry-After（存在且在合理范围内：不超过 maxBackoffMs） */
    fun shouldUseRetryAfter(headers: Map<String, String>): Boolean {
        val raw = headers["Retry-After"] ?: return false
        val seconds = raw.toIntOrNull() ?: return false
        val ms = seconds * 1000L
        return ms in 1..maxBackoffMs
    }

    /** 计算实际等待时间：Retry-After 有效时优先使用，否则指数退避 */
    fun delayMs(attempt: Int, responseHeaders: Map<String, String>): Long {
        return if (shouldUseRetryAfter(responseHeaders)) {
            parseRetryAfter(responseHeaders)!!
        } else {
            backoffMs(attempt)
        }
    }

    companion object {
        const val MAX_RETRIES = 3

        /**
         * 网络类异常（含超时）的重试次数上限。
         *
         * 只重试 1 次：超时上限已提到 120s，最坏 120+5+120=245s 仍小于阅读 App 的 300s
         * readTimeout；若沿用 3 次，最坏会到 4×120+14≈494s，既拖垮朗读又会触发阅读 App
         * 自己的超时重试链（那会直接暂停朗读）。
         */
        const val MAX_NETWORK_RETRIES = 1

        const val BASE_BACKOFF_MS = 2000L
        const val NETWORK_BASE_BACKOFF_MS = 5000L
        const val MAX_BACKOFF_MS = 30000L
    }
}
