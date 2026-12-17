package com.mimotts.core

import android.util.Base64
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.mimotts.text.SynthesisText
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class MiMoApiClient(
    private val apiConfig: TtsCoreConfig,
    private val voiceCloneManager: VoiceCloneManager? = null,
    /**
     * HTTP 客户端（可注入用于测试）。
     *
     * 超时上限取 120s：实测克隆请求的耗时分布为 p50 7.2s / p90 11.1s / max 37.6s，
     * 且 24 次里出现过 1 次打满 60s。旧值（read 30s / call 60s）低于真实尾延迟，
     * 会把正常的长请求判成超时并重试，实测可放大成 107s（最坏 4×60+14≈254s）。
     * 120s 覆盖尾延迟 3 倍余量，同时保证最坏一次重试后 120+5+120=245s 仍小于
     * 阅读 App 的 300s readTimeout。
     */
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS)
        .build(),
    /** JSON 序列化器（可注入用于测试） */
    private val gson: Gson = Gson(),
) : TtsSynthesizer {

    companion object {
        /**
         * 合成请求日志里的正文预览：压平空白后截断到前 [maxChars] 个字。
         *
         * 只有「指令长度/历史段数」的日志在连续段落里全是同一句话，看不出这次请求
         * 到底合成了什么内容；30 字口径与 PrefetchServe / TtsServer 的 `text.take(30)` 一致。
         */
        internal fun textPreview(text: String, maxChars: Int = 30): String {
            val flat = text.replace(Regex("\\s+"), " ").trim()
            return if (flat.length > maxChars) "${flat.take(maxChars)}…" else flat
        }

        /**
         * 带重试的请求执行器。
         *
         * [httpCall] 抛出 [HttpException] 表示 HTTP 错误（含 429），
         * 抛出其他 [Exception] 表示网络错误。
         * 成功时返回响应体 [ByteArray]。
         *
         * @param onRetry 可选回调，每次重试时调用（用于日志/UI 提示）
         * @param onError 可选错误映射函数，将 [HttpException] 映射为 [SynthesisException]
         */
        internal suspend fun executeWithRetry(
            httpCall: suspend () -> ByteArray,
            policy: RetryPolicy,
            onRetry: ((String) -> Unit)? = null,
            onError: ((HttpException) -> SynthesisException)? = null
        ): ByteArray {
            var lastException: Exception? = null

            for (attempt in 0..policy.maxRetries) {
                try {
                    return httpCall()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    // 取消不是网络错误：原样抛出，绝不重试、不包装成 SynthesisException
                    throw e
                } catch (e: HttpException) {
                    lastException = e
                    if (!policy.shouldRetry(e.code, attempt)) {
                        break
                    }
                    val waitMs = policy.delayMs(attempt, e.headers)
                    onRetry?.invoke("HTTP ${e.code}，${waitMs}ms 后重试 (${attempt + 1}/${policy.maxRetries})")
                    delay(waitMs)
                } catch (e: Exception) {
                    lastException = e
                    if (!policy.shouldRetry(null, attempt)) {
                        break
                    }
                    val waitMs = policy.networkBackoffMs(attempt)
                    onRetry?.invoke("网络错误，${waitMs}ms 后重试 (${attempt + 1}/${RetryPolicy.MAX_NETWORK_RETRIES})")
                    delay(waitMs)
                }
            }

            throw when {
                lastException is HttpException && onError != null -> onError(lastException)
                lastException is HttpException ->
                    SynthesisException.UnknownError(SynthesisText.httpError(lastException.code, lastException.message))
                else -> SynthesisException.UnknownError(SynthesisText.requestFailedDetail(lastException?.message))
            }
        }

        /** 每秒输出音频的合成耗时阈值：超过判定为服务端相对产出明显变慢。
         *
         * 线上实测（克隆 + 1020 字指令，正文约 90 字）：正常样本 0.25~0.32 秒/秒，
         * 长尾样本 0.68~1.62 秒/秒，分离度很好。
         */
        private const val SLOW_RATIO_SECONDS_PER_AUDIO_SECOND = 0.6

        /** 比例告警的绝对下限（毫秒）：短音频的固定开销占比高，
         *  例如 2.9s 耗时产出 2.6s 音频即为 1.15 秒/秒，但那是首次请求的固定开销而非服务端变慢。
         */
        private const val SLOW_MIN_ELAPSED_MS = 15_000L

        /** 无法解析出音频时长时的绝对告警阈值（毫秒） */
        private const val SLOW_UNKNOWN_AUDIO_MS = 30_000L

        /** 串行锁排队时长的记日志阈值：短等待不留痕（正常串行间隔是毫秒级） */
        private const val LOCK_WAIT_LOG_THRESHOLD_MS = 1_000L

        /**
         * 服务端「内容安全审核拒绝」的 `finish_reason` 取值。
         *
         * 实测线上取 `content_filter`；`safety`/`sensitive` 是同类拒绝的其他常见拼写，
         * 一并按「该段文本硬拒、重试无意义」处理，避免又把它们当成解析失败去撞重试。
         */
        private val CONTENT_FILTER_REASONS = setOf("content_filter", "safety", "sensitive")

        /**
         * 解析 WAV 时长（毫秒）。按 RIFF 块遍历定位 `fmt ` 与 `data`，
         * 因此额外块（LIST/fact 等）不会导致解析失败。非 WAV 或头异常返回 -1。
         *
         * 用于把「响应耗时」换算成「每秒音频耗时」——只看绝对耗时会把所有长段落都误报成故障。
         */
        internal fun wavDurationMs(wav: ByteArray): Long {
            if (wav.size < 44) return -1
            if (!matchesAscii(wav, 0, "RIFF") || !matchesAscii(wav, 8, "WAVE")) return -1

            var pos = 12
            var byteRate = -1
            var dataSize = -1L
            var dataStart = -1
            while (pos + 8 <= wav.size) {
                val id = String(wav, pos, 4, Charsets.US_ASCII)
                val size = readLe32(wav, pos + 4)
                if (size < 0) break
                val body = pos + 8
                when {
                    id == "fmt " && size >= 16 && body + 16 <= wav.size ->
                        byteRate = readLe32(wav, body + 8)
                    id == "data" -> {
                        dataSize = size.toLong()
                        dataStart = body
                        break
                    }
                }
                pos = body + size + (size and 1) // RIFF 块按偶数字节对齐
            }

            if (byteRate <= 0 || dataSize <= 0 || dataStart < 0) return -1
            // 流式/截断的响应里 data 声明长度可能大于实际缓冲，按实际可用字节截断
            val available = (wav.size - dataStart).toLong()
            val usable = dataSize.coerceAtMost(available).coerceAtLeast(0)
            if (usable <= 0) return -1
            return usable * 1000 / byteRate
        }

        /**
         * 判定是否值得告警：正常返回 null。
         *
         * 只看绝对耗时会把「长段落本来就慢」误报成故障（线上 54.9s 音频耗 15.4s 属正常），
         * 因此主判据是「每秒音频耗时」；短音频与音频时长未知时退回绝对阈值。
         */
        internal fun buildSlowResponseWarning(elapsedMs: Long, audioMs: Long): String? {
            if (audioMs <= 0) {
                return if (elapsedMs >= SLOW_UNKNOWN_AUDIO_MS) {
                    SynthesisText.slowResponseUnknownAudio(elapsedMs / 1000)
                } else {
                    null
                }
            }
            if (elapsedMs <= SLOW_MIN_ELAPSED_MS) return null

            val ratio = elapsedMs.toDouble() / audioMs
            return if (ratio > SLOW_RATIO_SECONDS_PER_AUDIO_SECOND) {
                SynthesisText.slowResponseRatio(
                    elapsedSeconds = elapsedMs / 1000,
                    audioSeconds = audioMs / 1000,
                    ratio = ratio,
                    threshold = SLOW_RATIO_SECONDS_PER_AUDIO_SECOND,
                )
            } else {
                null
            }
        }

        private fun matchesAscii(bytes: ByteArray, offset: Int, ascii: String): Boolean =
            offset + ascii.length <= bytes.size &&
                ascii.indices.all { bytes[offset + it] == ascii[it].code.toByte() }

        private fun readLe32(bytes: ByteArray, offset: Int): Int {
            if (offset + 4 > bytes.size) return -1
            return (bytes[offset].toInt() and 0xFF) or
                ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
                ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
                ((bytes[offset + 3].toInt() and 0xFF) shl 24)
        }
    }

    /** 模拟 HTTP 异常，携带状态码和响应头（仅用于测试） */
    class HttpException(
        val code: Int,
        val headers: Map<String, String> = emptyMap(),
        message: String = "HTTP $code",
        /**
         * 服务端内容安全审核拒绝（`finish_reason=content_filter`）。
         *
         * 单独标记的原因：它与「网络抖动」「服务端 5xx」不是一类——同一段文本重试多少次
         * 都会被判，必须映射成可读提示而不是笼统的 `HTTP 0`。
         */
        val contentRejected: Boolean = false
    ) : RuntimeException(message)

    private val _lastError = MutableStateFlow<SynthesisException?>(null)
    val lastError: StateFlow<SynthesisException?> = _lastError.asStateFlow()

    /**
     * 最近一次合成失败（含发生时间），供 UI 展示「刚才为什么没声音」。
     *
     * 与 [lastError] 同源，但带时间戳且**成功合成即清除**——没有这个状态时，
     * 系统 TTS 与 HTTP 两条路径的失败只进日志（Key 类例外有一次通知），
     * 用户在 Legado 里听到「跳段/静音」却在本应用内看不到任何痕迹。
     * null = 最近一次合成成功（或无失败发生过）。
     */
    private val _lastFailure = MutableStateFlow<LastFailure?>(null)
    val lastFailure: StateFlow<LastFailure?> = _lastFailure.asStateFlow()

    /** 一次合成失败的可读快照（时间戳用于 UI 显示「x 秒前」） */
    data class LastFailure(val reason: String, val atMillis: Long)

    /** 耗时警告：服务器响应过慢时的警告信息 */
    private val _slowResponseWarning = MutableStateFlow<String?>(null)
    val slowResponseWarning: StateFlow<String?> = _slowResponseWarning.asStateFlow()

    /** 清除耗时警告 */
    fun clearSlowResponseWarning() {
        _slowResponseWarning.value = null
    }

    /** 记录一次失败（[lastError] 与带时间戳的 [lastFailure] 同步写，供 UI 消费） */
    private fun recordFailure(ex: SynthesisException) {
        _lastError.value = ex
        _lastFailure.value = LastFailure(ex.message ?: SynthesisText.failureFallback, System.currentTimeMillis())
    }

    /** 合成成功：清掉失败痕迹，UI 的「最近一次失败」随之消失 */
    private fun clearFailure() {
        _lastError.value = null
        _lastFailure.value = null
    }

    /** 429 重试策略 */
    private val retryPolicy = RetryPolicy()

    /**
     * 合成结果短期缓存（设置页「合成结果缓存」开关，默认关闭）。
     *
     * 阅读 App 的缓存键含语速，语速一变整章 + 预下载章节全部重下，
     * 而语速是本地变速、不在请求体里 —— 那些重发请求体完全相同，不该重新推理。
     */
    @Volatile
    private var resultCache: AudioResultCache? = null

    // ------------------------------------------------------------------ 防抖丢弃

    /**
     * 防抖序号：**计数器本身就是「最新请求」的序号**。
     *
     * 早期实现用「AtomicLong 递增 + 另一个 @Volatile 字段写回」两步，两个线程同时登记时
     * 先递增的那个可能后写，把序号回退成更小的值——于是更新的请求被判成过期而丢弃、
     * 旧请求反而胜出（连发场景下语义完全反了）。现在只保留一个原子计数器，
     * 取号即「成为最新」，没有中间态。
     */
    private val latestRequestSeq = AtomicLong(0)

    /** 防抖延迟（毫秒）：收到请求后等待此时间，期间有新请求则放弃当前请求 */
    private val debounceDelay: Long = 300L

    /** 正在等待串行锁或正在跑的请求数（背景音自动暂停判定用） */
    private val pendingCount = AtomicInteger(0)

    /**
     * 防抖等待：登记自己的序号后等待 [debounceDelay]，
     * 期间若有新请求到达（[latestRequestSeq] 变化）则放弃当前请求。
     *
     * 阅读 App 翻页/改语速会快速连续发多个请求，防抖确保只有最后一个真正发到
     * MiMo 服务器，从根源上避免服务器侧并发触发 429。
     */
    private suspend fun debounceAwait(): Long {
        val mine = latestRequestSeq.incrementAndGet()
        delay(debounceDelay)
        if (latestRequestSeq.get() != mine) {
            throw DebounceDropException("防抖：已被更新的请求取代")
        }
        return mine
    }

    /** 获取锁后再次检查是否仍为最新请求（等锁期间可能有新请求到达） */
    private fun checkLatest(mine: Long) {
        if (latestRequestSeq.get() != mine) {
            throw DebounceDropException("防抖：等锁期间被更新请求取代")
        }
    }

    /**
     * 获取串行化锁，带日志；拿到锁后（若 [mine] 非空）再确认一次自己还是最新的。
     *
     * [mine] 为 null = 该请求没有登记防抖序号（预制书批量合成，见 [BatchSynthesisMode]），
     * 此时不做「被更新请求取代」判定——批量的每个请求都该跑完，不能互相顶掉。
     */
    private suspend fun <T> withApiLock(mine: Long?, block: suspend () -> T): T {
        val lockWaitStart = System.currentTimeMillis()
        return serialMutex.withLock {
            // 排队时长单独留一条（阈值滤掉毫秒级短等待）：段落墙钟 ≈ 这段排队 +
            // 请求耗时（「请求完成」日志），两条对差值定位「慢在服务端还是慢在排队」
            val lockWaitMs = System.currentTimeMillis() - lockWaitStart
            if (lockWaitMs >= LOCK_WAIT_LOG_THRESHOLD_MS) {
                LogManager.d("MiMoApiClient", "串行锁排队${lockWaitMs}ms 后取得（实时朗读在跑时整段等它）")
            }
            if (mine != null) checkLatest(mine)
            block()
        }
    }

    /** 串行化：同一时间只有一个请求发往 MiMo（实测 2 路并发会立刻 429） */
    private val serialMutex = Mutex()

    private fun checkApiKey(apiKey: String) {
        if (apiKey.isBlank()) {
            // 用局部变量而不是 _lastError.value!!：后者依赖「recordFailure 一定写进了这个字段」，
            // 一旦哪天 recordFailure 加了过滤就会变成无信息的 NPE
            val ex = SynthesisException.ApiKeyMissing()
            recordFailure(ex)
            throw ex
        }
    }

    /**
     * 构造统一的请求体（model + messages + audio + stream）。
     *
     * @param voice 音色标识，null 时不传 audio.voice（文字设计模式）
     */
    private fun buildRequestBody(
        model: String,
        userContent: String,
        assistantText: String,
        format: String,
        voice: String? = null
    ): JsonObject = JsonObject().apply {
        addProperty("model", model)
        add("messages", gson.toJsonTree(listOf(
            mapOf("role" to "user", "content" to userContent),
            mapOf("role" to "assistant", "content" to assistantText)
        )))
        val audio = mutableMapOf("format" to format)
        if (voice != null) audio["voice"] = voice
        add("audio", gson.toJsonTree(audio))
        addProperty("stream", false)
    }

    /**
     * 请求指纹：请求体 JSON 的 SHA-256（十六进制）。
     *
     * 请求体已经包含 model / messages / audio.voice / format / stream 全部可影响结果的字段，
     * 因此「指纹相同」等价于「会得到同一份音频」，可以安全合并。
     * 用摘要而非原串做 key：克隆请求的 voice 字段是约 610 KB 的 base64。
     */
    private fun fingerprint(requestBody: JsonObject): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(requestBody.toString().toByteArray())
        return bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    /**
     * 提交一次合成：命中短期缓存直接返回 → 防抖等待 → 串行执行。
     *
     * 防抖是唯一回收「已被阅读 App 放弃的请求」的手段：抢串行锁之前（[debounceAwait]）
     * 和拿到锁之后（[checkLatest]）各检查一次自己是否还是最新的，不是就放弃。
     * 放弃的请求抛 [DebounceDropException]，由调用方兜底为静音。
     *
     * **预制书批量合成跳过防抖**（协程上下文带 [BatchSynthesisMode]）：防抖治的是「阅读器
     * 翻页/改语速连发同一段」，预制是自己一段一段排着发的，相邻请求根本不是同一段，
     * 不该互相顶掉；而且预制每段都要多等 300ms，一章几十段就是白白多等十几秒。
     * 串行锁照旧——它才是防 429 的根本。
     */
    private suspend fun dispatch(requestBody: JsonObject, logPrefix: String): ByteArray {
        val key = fingerprint(requestBody)
        resultCache?.get(key)?.let { return it }

        val apiKey = apiConfig.apiKey.first()
        checkApiKey(apiKey)
        val apiUrl = apiConfig.apiUrl.first()

        // 只有实时请求参与防抖竞争；批量请求不登记序号，也不被别人的序号判定影响
        val batchMode = currentCoroutineContext()[BatchSynthesisMode] != null

        pendingCount.incrementAndGet()
        return try {
            val mine = if (batchMode) null else debounceAwait()
            val bytes = withApiLock(mine) { executeRequest(apiUrl, apiKey, requestBody, logPrefix) }
            resultCache?.put(key, bytes)
            bytes
        } finally {
            pendingCount.decrementAndGet()
        }
    }

    /**
     * 是否有已提交的合成任务（含正在防抖等待 / 排队等串行锁的）。
     *
     * 背景音自动方式用它区分「段落间隙」与「真正停止」：HTTP 逐段下载、系统 TTS 逐段
     * 合成，段落间隙里阅读器停播但下一段正在本服务合成，朗读会话仍在继续。
     */
    fun isSynthesizing(): Boolean = pendingCount.get() > 0

    /**
     * 启用/关闭合成结果短期缓存（设置页开关）。
     *
     * 开启后，指纹相同的请求在 10 分钟内复用上次音频。阅读 App 的缓存键含语速，
     * 语速一变整章 + 预下载章节全部重下，而语速是本地变速、不进请求体 ——
     * 那些重发请求指纹完全相同，开启可省掉整章重新推理。
     *
     * 请求路径不读配置：开关由应用层收集后在这里生效，避免每个请求都去读 DataStore。
     */
    fun setResultCacheEnabled(enabled: Boolean) {
        resultCache = if (enabled) AudioResultCache() else null
    }

    /**
     * 通用请求执行路径（发请求、错误映射、音频解析只此一份）：
     * 拼接请求 → OkHttp 发送 → 状态码映射 → parseAudioResponse 解析。
     *
     * 包含 429 重试逻辑：收到 429 时指数退避重试，支持 Retry-After header。
     */
    private suspend fun executeRequest(
        apiUrl: String,
        apiKey: String,
        requestBody: JsonObject,
        logPrefix: String
    ): ByteArray {
        val startTime = System.currentTimeMillis()

        val httpCall: suspend () -> ByteArray = {
            val request = Request.Builder()
                .url(apiUrl)
                .addHeader("api-key", apiKey)
                .addHeader("Content-Type", "application/json")
                .post(requestBody.toString().toRequestBody("application/json".toMediaType()))
                .build()

            // 必须走 enqueue + 可取消挂起：调用方取消（阅读 App 停止/断连）时要能立刻
            // 停止本地等待，阻塞式 execute() 没有取消点，只能干等到整次推理结束。
            val response = httpClient.newCall(request).awaitResponse()
            // 取消可能就发生在等响应头期间：取到头之后先认一次取消，别再去读注定被丢的响应体
            coroutineContext.ensureActive()

            if (!response.isSuccessful) {
                val errorBody = response.body?.string()
                val headers = response.headers.toMap()
                response.close()
                LogManager.e("MiMoApiClient", "$logPrefix ${response.code}: $errorBody")
                throw HttpException(
                    response.code,
                    headers,
                    SynthesisText.httpError(response.code, errorBody ?: SynthesisText.requestFailed),
                )
            }

            val contentType = response.header("Content-Type")
            val body = response.body?.string()
            response.close()
            if (body == null) {
                throw HttpException(0, emptyMap(), "响应体为空")
            }
            when (val parsed = parseAudioResponse(body)) {
                is AudioParseResult.Ok -> parsed.bytes
                is AudioParseResult.ContentRejected -> {
                    // 内容审核拒绝：不是程序/网络故障，日志降到 WARN（ERROR 会把它和真 bug 混在一起），
                    // 仍留下响应痕迹便于对照是哪段文本触发的
                    LogManager.w(
                        "MiMoApiClient",
                        "$logPrefix ${parsed.reason}; Content-Type=$contentType; ${responsePreview(body)}"
                    )
                    throw HttpException(
                        0,
                        emptyMap(),
                        parsed.reason,
                        contentRejected = true,
                    )
                }
                is AudioParseResult.Failed -> {
                    // 「HTTP 200 但取不到音频」必须留下响应痕迹：只抛一句「音频解析失败」
                    // 等于把服务端回了什么永远丢掉，线上无法定位（实测复现过一次）。
                    LogManager.e(
                        "MiMoApiClient",
                        "$logPrefix 音频解析失败: ${parsed.reason}; " +
                            "Content-Type=$contentType; ${responsePreview(body)}"
                    )
                    throw HttpException(0, emptyMap(), "音频解析失败: ${parsed.reason}")
                }
            }
        }

        val result = executeWithRetry(httpCall, retryPolicy, onRetry = { msg ->
            LogManager.w("MiMoApiClient", "$logPrefix $msg")
        }, onError = { e ->
            val ex = when {
                // 审核拒绝优先判定：状态码是 0，落到 else 分支会变成「HTTP 0: …」这种没人看得懂的提示
                e.contentRejected -> SynthesisException.ContentRejected()
                e.code == 401 || e.code == 403 -> SynthesisException.ApiKeyInvalid()
                e.code == 429 -> SynthesisException.UnknownError(SynthesisText.serverBusy)
                else -> SynthesisException.UnknownError(SynthesisText.httpError(e.code, e.message))
            }
            // 记入 lastError/lastFailure：此前 HTTP 路径从不更新它，该状态对外永远是初始值
            recordFailure(ex)
            ex
        })

        // 走到这里说明这一次真的拿到了音频：清掉失败痕迹，
        // UI 的「最近一次失败」随之消失（不清的话旧错误会一直挂在页面上）
        clearFailure()

        val elapsed = System.currentTimeMillis() - startTime
        // 每次真实请求留一条耗时基线（慢响应另有 WARN）：排查「慢」用它和调用方的
        // 段落墙钟时间对差值——差值大说明时间花在串行锁排队（实时朗读占用通道）；
        // 「秒/秒」超出实测正常区间 0.23–0.32 才是服务端变慢（docs/agent/mimo-api.md）。
        // 这里的耗时含重试退避；命中结果缓存的请求不走这里（dispatch 直接返回）。
        val audioMs = wavDurationMs(result)
        val audioNote = if (audioMs > 0) {
            ", 音频${audioMs / 1000.0}秒(${"%.2f".format(elapsed / audioMs.toDouble())}秒/秒)"
        } else {
            ""
        }
        LogManager.d("MiMoApiClient", "$logPrefix 请求完成: 耗时${elapsed}ms$audioNote")
        buildSlowResponseWarning(elapsed, audioMs)?.let { warning ->
            LogManager.w("MiMoApiClient", warning)
            _slowResponseWarning.value = warning
        }

        return result
    }

    override suspend fun synthesize(
        text: String,
        voice: String,
        format: String,
        styleInstruction: String?,
        historyParagraphs: List<String>
    ): ByteArray = withContext(Dispatchers.IO) {
        // 与克隆路径同款的一条请求画像：风格指令（约 1020 字，实测每段多 ~1 秒）与
        // 历史段数直接放大每段请求的固定开销，排查「为什么每句都慢」先看这两个值
        LogManager.d(
            "MiMoApiClient",
            "预置音色请求: 内容=${textPreview(text)}, 指令长度=${styleInstruction?.length ?: 0}, 历史段数=${historyParagraphs.size}"
        )
        val requestBody = buildRequestBody(
            model = "mimo-v2.5-tts",
            userContent = TextPreprocessor.buildUserContent(
                styleInstruction = styleInstruction,
                historyParagraphs = historyParagraphs
            ),
            assistantText = text,
            format = format,
            voice = voice
        )

        dispatch(requestBody, logPrefix = "HTTP")
    }

    override suspend fun synthesizeWithVoiceDesign(text: String, voiceDescription: String, format: String): ByteArray = withContext(Dispatchers.IO) {
        val requestBody = buildRequestBody(
            model = "mimo-v2.5-tts-voicedesign",
            userContent = voiceDescription,
            assistantText = text,
            format = format
        )

        LogManager.d("MiMoApiClient", "文字设计请求: 内容=${textPreview(text)}")

        dispatch(requestBody, logPrefix = "文字设计")
    }

    override suspend fun synthesizeWithClone(
        text: String,
        cloneId: String,
        styleInstruction: String?,
        historyParagraphs: List<String>
    ): ByteArray = withContext(Dispatchers.IO) {
        val manager = voiceCloneManager ?: run {
            val ex = SynthesisException.UnknownError(SynthesisText.voiceCloneNotReady)
            recordFailure(ex)
            throw ex
        }

        val audioBase64 = manager.getAudioBase64(cloneId) ?: run {
            // 音色已删除 / 音频文件丢失 / 超 Base64 10MB：每个段落都会在这里必败，
            // 必须标成致命错误（重试无意义），否则预制循环会逐段空转刷满整本 FAILED
            val ex = SynthesisException.CloneAudioMissing()
            recordFailure(ex)
            throw ex
        }

        val userContent = TextPreprocessor.buildCloneUserContent(styleInstruction, historyParagraphs)
        LogManager.d(
            "MiMoApiClient",
            "克隆请求: 内容=${textPreview(text)}, 指令长度=${userContent.length}, 历史段数=${historyParagraphs.size}"
        )

        val requestBody = buildRequestBody(
            model = "mimo-v2.5-tts-voiceclone",
            userContent = userContent,
            assistantText = text,
            format = "wav",
            voice = audioBase64
        )

        dispatch(requestBody, logPrefix = "克隆")
    }

    /**
     * 音频响应解析结果。
     *
     * 失败必须携带 [reason]：线上出现过「HTTP 200 但取不到音频」，
     * 抛一句笼统的「音频解析失败」会把服务端回了什么永久丢掉，无法定位。
     */
    private sealed interface AudioParseResult {
        data class Ok(val bytes: ByteArray) : AudioParseResult
        data class Failed(val reason: String) : AudioParseResult

        /**
         * 服务端内容安全审核拒绝：HTTP 200、结构完整、`finish_reason=content_filter`、没有音频。
         *
         * 与 [Failed] 分开是因为排查口径完全不同：这不是「服务端回了看不懂的东西」，
         * 而是服务端明确拒绝了这段文本，日志该记 WARN 而不是 ERROR，也不该重试。
         */
        data class ContentRejected(val reason: String) : AudioParseResult
    }

    /**
     * 从响应体里取出音频字节，失败时给出可定位的原因。
     *
     * 「HTTP 200 但没有音频」的形态不止一种，必须分清楚再上报：
     * - 服务端在 200 里带 error（OpenAI 兼容接口常见，如文本超长、内容审核）→ 透出服务端消息
     * - `finish_reason=content_filter`：内容安全审核硬拒，无音频，**重试也无用** → [AudioParseResult.ContentRejected]
     * - 响应是 SSE 帧：文档说明 voicedesign/voiceclone 的流式已降级为「推理完成后一次性返回」，
     *   服务端若忽略 stream=false 就会回 SSE，此时逐帧提取仍可取到音频
     * - 合法 JSON 但结构不同（缺 choices / 缺 audio.data / 只有 delta）→ 指出缺哪个字段
     * - audio.data 不是合法 base64（或带 data URI 前缀）→ 与「结构缺失」区分开
     *
     * @param response 完整响应体（调用方负责在失败时记录 [responsePreview]）
     */
    private fun parseAudioResponse(response: String): AudioParseResult {
        if (response.isBlank()) return AudioParseResult.Failed("响应体为空")

        val json = try {
            JsonParser.parseString(response).asJsonObject
        } catch (e: Exception) {
            return parseSseFrames(response)
                ?: AudioParseResult.Failed("响应不是合法 JSON（${e.javaClass.simpleName}）")
        }

        serverErrorMessage(json)?.let { return AudioParseResult.Failed("服务端返回错误: $it") }
        return audioFromJson(json)
    }

    /** 从一个「choices 形态」的 JSON 里取音频：兼容 message.audio.data 与流式 delta.audio.data */
    private fun audioFromJson(json: JsonObject): AudioParseResult {
        // 字段类型不对时 Gson 会抛（如 choices 不是数组），必须就地捕获：
        // 逃逸出去会被 executeWithRetry 当成网络错误并触发退避重试，白等一轮
        return try {
            val choices = json.getAsJsonArray("choices")
            if (choices == null || choices.size() == 0) {
                return AudioParseResult.Failed("响应缺少 choices（顶层字段: ${json.keySet()}）")
            }
            val first = choices[0].takeIf { it.isJsonObject }?.asJsonObject
                ?: return AudioParseResult.Failed("choices[0] 不是 JSON 对象")

            // 内容安全审核拒绝：服务端正常回 200，但 finish_reason 标 content_filter 且不带音频。
            // 线上预制书里反复出现的就是这一形态（某几段必然失败、其余全好），
            // 常见诱因是正文行里夹了图片/网址这类非自然语言。
            first.strOrNull("finish_reason")?.let { reason ->
                if (reason in CONTENT_FILTER_REASONS) {
                    return AudioParseResult.ContentRejected(
                        "服务端内容安全审核拒绝（finish_reason=$reason）：该段被判为不宜合成，" +
                            "正文里可能夹了图片、网址或敏感内容"
                    )
                }
            }

            val message = first.objOrNull("message")
            val delta = first.objOrNull("delta")
            val data = message?.audioDataOrNull() ?: delta?.audioDataOrNull()
                ?: return AudioParseResult.Failed(
                    "响应缺少 audio.data（message 字段: ${message?.keySet()}, delta 字段: ${delta?.keySet()}）"
                )

            if (data.isBlank()) return AudioParseResult.Failed("audio.data 为空")
            // 容忍 data URI 前缀：data:audio/wav;base64,xxxx（纯 base64 时 substringAfter 原样返回）
            val payload = data.substringAfter("base64,")
            try {
                val bytes = Base64.decode(payload, Base64.NO_WRAP)
                if (bytes == null || bytes.isEmpty()) {
                    AudioParseResult.Failed("audio.data 解码结果为空（base64 长度 ${payload.length}）")
                } else {
                    AudioParseResult.Ok(bytes)
                }
            } catch (e: Exception) {
                AudioParseResult.Failed("audio.data base64 解码失败（${e.javaClass.simpleName}）")
            }
        } catch (e: Exception) {
            AudioParseResult.Failed("响应结构异常（${e.javaClass.simpleName}: ${e.message}）")
        }
    }

    /** 服务端在 200 响应里携带的 error（OpenAI 兼容形态），无则 null */
    private fun serverErrorMessage(json: JsonObject): String? {
        val error = json.get("error")?.takeIf { !it.isJsonNull } ?: return null
        if (!error.isJsonObject) return error.takeIf { it.isJsonPrimitive }?.asString ?: error.toString()
        val obj = error.asJsonObject
        val code = obj.strOrNull("code") ?: obj.strOrNull("type")
        val message = obj.strOrNull("message") ?: obj.strOrNull("msg")
        return listOfNotNull(code, message).joinToString(": ").ifBlank { null }
    }

    /**
     * SSE 帧容错：从 `data: {...}` 行里找音频，取最后一个能解析出音频的帧。
     *
     * 非 SSE 响应直接返回 null（不做逐行扫描，避免几 MB 响应体的无谓开销）。
     */
    private fun parseSseFrames(body: String): AudioParseResult? {
        if (!body.contains("data:")) return null
        var lastFailure: AudioParseResult? = null
        for (line in body.lineSequence()) {
            val payload = line.trim().removePrefix("data:").trim()
            if (payload.isEmpty() || payload == "[DONE]") continue
            val json = try {
                JsonParser.parseString(payload).asJsonObject
            } catch (e: Exception) {
                continue
            }
            when (val parsed = audioFromJson(json)) {
                is AudioParseResult.Ok -> return parsed
                // 失败与审核拒绝都记下来：整段都没有音频时，后者才是要报给用户的那条原因
                is AudioParseResult.Failed -> lastFailure = parsed
                is AudioParseResult.ContentRejected -> lastFailure = parsed
            }
        }
        return lastFailure
    }

    /** 响应体预览：只取开头并压平空白，几 MB 的音频 base64 不能灌进日志 */
    private fun responsePreview(body: String, maxChars: Int = 300): String {
        val head = body.take(maxChars).replace(Regex("\\s+"), " ").trim()
        val total = if (body.length > maxChars) "，共 ${body.length} 字符" else ""
        return "响应预览[$head]$total"
    }

    private fun JsonObject.objOrNull(name: String): JsonObject? =
        get(name)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.strOrNull(name: String): String? =
        get(name)?.takeIf { it.isJsonPrimitive }?.asString

    private fun JsonObject.audioDataOrNull(): String? =
        objOrNull("audio")?.get("data")?.takeIf { it.isJsonPrimitive && !it.isJsonNull }?.asString
}

/**
 * 可取消地发起一次 OkHttp 请求。
 *
 * 阻塞式 [Call.execute] 没有取消点：调用方取消（阅读 App 停止/断连）时只能干等到整次
 * 推理结束才生效。取消会立刻 `Call.cancel()` —— 已发出的请求不会撤回，但不再等待它的响应。
 * 注意这**不是**「抢占」：小米服务器那边的推理照旧跑完，所以并发限额不会被让出来。
 */
private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) {
            if (cont.isActive) {
                cont.resumeWith(Result.success(response))
            } else {
                // 协程已被取消（阅读 App 断连 / 被更新的请求挤掉）：没有人会读这个响应体，
                // 不关就漏一条连接和整块缓冲，只能等 GC 回收
                response.close()
            }
        }

        override fun onFailure(call: Call, e: IOException) {
            if (cont.isActive) cont.resumeWith(Result.failure(e))
        }
    })
}
