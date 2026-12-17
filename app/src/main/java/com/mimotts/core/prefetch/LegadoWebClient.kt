package com.mimotts.core.prefetch

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 阅读（Legado）Web 服务客户端：预制书正文来源。
 *
 * 接口契约来自 vendored 阅读源码（web/KtorServer.kt、api/controller/BookController.kt）：
 * - 统一包装 `{isSuccess, errorMsg, data}`；正文 `data` 为**纯字符串**，
 *   段落以 `\n` 分隔、段首默认带全角空格缩进、不含章节标题；
 * - `url` 类参数（bookUrl 等）本身常含 `?&`，经 OkHttp query 编码整体转义；
 * - 异常时可能返回纯文本错误信息（非 JSON）或 HTTP 404，一律容错为 [LegadoApiException]；
 * - 服务默认端口 1122、无鉴权，需用户在阅读 App 内手动开启 Web 服务。
 */
class LegadoWebClient(
    private val baseUrlProvider: suspend () -> String,
    private val client: OkHttpClient = defaultClient(),
) {

    companion object {
        /**
         * 本机阅读 Web 服务地址（默认端口 1122）。
         *
         * 阅读与本项目通常安装在同一台手机（TTS 服务本身就是本机服务），
         * 固定走回环地址、不做自定义输入；未连接时 UI 给出开启 Web 服务的指引。
         */
        const val LOCAL_BASE_URL = "127.0.0.1:1122"

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            // 阅读侧取未缓存章节最长等 30 秒，读超时必须覆盖它
            .readTimeout(60, TimeUnit.SECONDS)
            .callTimeout(90, TimeUnit.SECONDS)
            .build()

        private fun JsonObject.str(key: String): String =
            get(key)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()

        private fun JsonObject.intOr(key: String, fallback: Int): Int =
            get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt ?: fallback

        /** 取 Long：`group` 是位掩码，超出 Int 范围的分组 id 也照收（不截断、不报错） */
        private fun JsonObject.longOr(key: String, fallback: Long): Long =
            get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asLong ?: fallback
    }

    /** 阅读接口调用失败（网络错误 / 非 JSON 响应 / isSuccess=false） */
    class LegadoApiException(message: String, cause: Throwable? = null) : Exception(message, cause)

    /** 书架书目（只保留预制流程用到的字段） */
    data class LegadoBook(
        val name: String,
        val author: String,
        /** 阅读数据库主键，后续章节/正文接口的 url 参数 */
        val bookUrl: String,
        val coverUrl: String,
        val totalChapterNum: Int,
        val durChapterIndex: Int,
        val durChapterTitle: String,
        /**
         * 所属分组：**位掩码**，第 n 位为 1 表示这本书在第 n 号分组里（一本书可属多个分组）。
         *
         * 阅读侧没有「分组名」接口（Web 服务路由清单里没有读 `book_groups` 表的入口，
         * 上游最新版同样没有），所以这里只拿得到编号，分组名由本机
         * [com.mimotts.core.prefetch.PrefetchGroupNames] 让用户命名一次后长期生效。
         *
         * 默认 0 兼容旧快照（`cache/shelf.json` 里没有这个字段时 Gson 会留默认值）。
         */
        val group: Long = 0,
    )

    /** 章节条目 */
    data class LegadoChapter(
        val index: Int,
        val title: String,
        /** 章节地址（safeDirName 哈希前的原始 chapterId） */
        val url: String,
    )

    /** 获取书架列表（同时充当连接测试） */
    suspend fun getBookshelf(): List<LegadoBook> {
        val data = getReturnData("/getBookshelf")?.data
            ?: throw LegadoApiException("书架响应缺少 data 字段")
        return parseDataArray(data, "书架") { obj ->
            LegadoBook(
                name = obj.str("name"),
                author = obj.str("author"),
                bookUrl = obj.str("bookUrl"),
                coverUrl = obj.str("coverUrl"),
                totalChapterNum = obj.intOr("totalChapterNum", 0),
                durChapterIndex = obj.intOr("durChapterIndex", 0),
                durChapterTitle = obj.str("durChapterTitle"),
                group = obj.longOr("group", 0L),
            )
        }.filter { it.bookUrl.isNotBlank() }
    }

    /** 获取章节列表（bookUrl 整体作为 query 参数编码） */
    suspend fun getChapterList(bookUrl: String): List<LegadoChapter> {
        val data = getReturnData("/getChapterList", mapOf("url" to bookUrl))?.data
            ?: throw LegadoApiException("章节列表响应缺少 data 字段")
        return parseDataArray(data, "章节列表") { obj ->
            LegadoChapter(
                index = obj.intOr("index", 0),
                title = obj.str("title"),
                url = obj.str("url"),
            )
        }
    }

    /** 获取章节正文（纯字符串，段落以 \n 分隔、段首带全角空格缩进） */
    suspend fun getBookContent(bookUrl: String, index: Int): String {
        val data = getReturnData("/getBookContent", mapOf("url" to bookUrl, "index" to index.toString()))?.data
            ?: throw LegadoApiException("正文响应缺少 data 字段")
        val content = if (data.isJsonPrimitive && data.asJsonPrimitive.isString) {
            data.asString
        } else {
            throw LegadoApiException("正文响应格式异常")
        }
        if (content.isBlank()) throw LegadoApiException("章节正文为空")
        return content
    }

    /** 下载封面（返回图片字节；失败/非图片响应返回 null，不抛异常） */
    suspend fun downloadCover(coverUrl: String): ByteArray? = withContext(Dispatchers.IO) {
        if (coverUrl.isBlank()) return@withContext null
        runCatching {
            val base = normalizedBaseUrl() ?: return@runCatching null
            val url = "$base/cover".toHttpUrlOrNull() ?: return@runCatching null
            val request = Request.Builder()
                .url(url.newBuilder().addQueryParameter("path", coverUrl).build())
                .build()
            executeSuspending(request).use { resp ->
                val contentType = resp.header("Content-Type").orEmpty()
                if (!resp.isSuccessful || !contentType.startsWith("image/")) return@use null
                resp.body?.bytes()
            }
        }.getOrNull()
    }

    // ---- 内部 ----

    private data class ReturnPayload(val data: JsonElement?)

    /**
     * 可取消的同步执行：协程被取消（任务暂停/抢占）时立即 cancel OkHttp 调用，
     * 不必等读超时——正文接口在阅读侧未缓存章节时最长等 30 秒，不能让暂停卡在这里。
     */
    private suspend fun executeSuspending(request: Request): okhttp3.Response =
        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            val call = client.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : okhttp3.Callback {
                override fun onFailure(call: okhttp3.Call, e: java.io.IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                    if (cont.isActive) cont.resume(response)
                }
            })
        }

    /** 统一 GET + ReturnData 解析；任何失败都归一为 [LegadoApiException] */
    private suspend fun getReturnData(path: String, params: Map<String, String> = emptyMap()): ReturnPayload =
        withContext(Dispatchers.IO) {
            val base = normalizedBaseUrl()
                ?: throw LegadoApiException("未配置阅读 Web 服务地址")
            val httpUrl = "$base$path".toHttpUrlOrNull()
                ?: throw LegadoApiException("阅读 Web 服务地址无效: $base$path")
            val url = httpUrl.newBuilder().apply {
                params.forEach { (k, v) -> addQueryParameter(k, v) }
            }.build()

            val body = try {
                executeSuspending(Request.Builder().url(url).build()).use { resp ->
                    val text = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw LegadoApiException("HTTP ${resp.code}: ${text.take(120)}")
                    }
                    text
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: LegadoApiException) {
                throw e
            } catch (e: Exception) {
                throw LegadoApiException("连接阅读 Web 服务失败: ${e.message}", e)
            }

            val json = try {
                JsonParser.parseString(body).takeIf { it.isJsonObject }?.asJsonObject
            } catch (_: Exception) {
                null
            }
            if (json == null) {
                // 阅读 Web 服务异常时可能回退纯文本错误信息
                throw LegadoApiException("响应不是有效 JSON: ${body.take(120)}")
            }
            val success = json.get("isSuccess")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: true
            if (!success) {
                throw LegadoApiException(json.str("errorMsg").ifBlank { "阅读 Web 服务返回失败" })
            }
            ReturnPayload(json.get("data"))
        }

    private inline fun <T> parseDataArray(
        data: JsonElement,
        what: String,
        map: (JsonObject) -> T,
    ): List<T> {
        if (!data.isJsonArray) throw LegadoApiException("${what}响应格式异常：data 不是数组")
        return data.asJsonArray.mapNotNull { element ->
            runCatching { map(element.asJsonObject) }.getOrNull()
        }
    }

    /** 归一化用户输入的地址：补协议头、去尾斜杠；空白返回 null */
    private suspend fun normalizedBaseUrl(): String? {
        val raw = baseUrlProvider().trim().trimEnd('/')
        if (raw.isEmpty()) return null
        return if (raw.startsWith("http://") || raw.startsWith("https://")) raw else "http://$raw"
    }
}
