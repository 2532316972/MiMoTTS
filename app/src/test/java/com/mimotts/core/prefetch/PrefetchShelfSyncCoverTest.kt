package com.mimotts.core.prefetch

import com.mimotts.core.LogManager
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.atomic.AtomicInteger

/**
 * 封面获取回归测试（[PrefetchShelfSync.requestCover]）。
 *
 * 锁的是 2026-11 报障：离线派生书的 `coverUrl` 恒为空（见
 * [com.mimotts.ui.book.resolveDisplayBooks]），早期实现首行就
 * `if (coverUrl.isBlank()) return`，把备份恢复回来的 `covers/<hash>.img`
 * 一起挡住了——盘上明明有图，书架却只显示占位图标。
 *
 * 桩用 OkHttp Interceptor 而非 MockWebServer：本组测试一个 socket 都不需要
 * （多数用例压根不发请求），而 MockWebServer 的 dispatcher 队列在 JVM 单测里
 * 收不干净，`shutdown()` 会抛 "Gave up waiting for queue to shut down"，把
 * 断言结果全盖掉。
 */
class PrefetchShelfSyncCoverTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var store: PrefetchStore
    private lateinit var scope: CoroutineScope
    private lateinit var client: OkHttpClient

    /** 实际发到网络层的请求数（拦截器之前就计数，空 URL 路径不该有任何增长） */
    private val hits = AtomicInteger()

    /** true = 桩返回图片；false = 桩返回 404 */
    private var servesImage = true

    private val coverBytes = "png-bytes".toByteArray() + ByteArray(24)

    @Before
    fun setUp() {
        mockkObject(LogManager)
        every { LogManager.d(any(), any()) } returns Unit
        every { LogManager.i(any(), any()) } returns Unit
        every { LogManager.w(any(), any()) } returns Unit
        every { LogManager.e(any(), any()) } returns Unit

        store = PrefetchStore(tmp.newFolder())
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        client = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            hits.incrementAndGet()
            // 应用层拦截器造出来的 Response 不会自动带 Content-Type（真实链路由
            // BridgeInterceptor 补），而 downloadCover 要靠它判断是不是图片，必须显式给
            val body = if (servesImage) coverBytes else ByteArray(0)
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(if (servesImage) 200 else 404)
                .message(if (servesImage) "OK" else "Not Found")
                .header("Content-Type", "image/png")
                .body(body.toResponseBody("image/png".toMediaType()))
                .build()
        }).build()
    }

    @After
    fun tearDown() {
        scope.cancel()
        // 不停掉 OkHttp 的 dispatcher 线程池，Gradle 测试进程会挂到最后一次读超时才退出
        client.dispatcher.executorService.shutdown()
        unmockkObject(LogManager)
    }

    private fun sync(): PrefetchShelfSync = PrefetchShelfSync(
        store = store,
        legadoClient = LegadoWebClient(baseUrlProvider = { "stub:1122" }, client = client),
        scope = scope,
    )

    private fun awaitCover(sync: PrefetchShelfSync, bookId: String, timeoutMs: Long = 5_000): ByteArray? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            sync.covers.value[bookId]?.let { return it }
            Thread.sleep(20)
        }
        return null
    }

    @Test
    fun `无封面地址时仍能取到磁盘缓存`() {
        store.saveCover("book-1", coverBytes)
        val sync = sync()

        // coverUrl 为空 = 离线派生书；旧实现这里直接 return，永久拿不到封面
        sync.requestCover("book-1", "")

        assertArrayEquals(coverBytes, awaitCover(sync, "book-1"))
        assertEquals("纯磁盘命中不该回源", 0, hits.get())
    }

    @Test
    fun `内存缓存按_bookId_命中_同一本书不重复请求`() {
        val sync = sync()
        sync.requestCover("book-1", "https://img/1.png")
        assertArrayEquals(coverBytes, awaitCover(sync, "book-1"))

        sync.requestCover("book-1", "https://img/1.png")
        Thread.sleep(150)
        assertEquals("已缓存的书不该再发请求", 1, hits.get())
    }

    @Test
    fun `无地址且磁盘无缓存时不回源也不留脏状态`() = runBlocking {
        val sync = sync()
        sync.requestCover("book-1", "")
        withTimeout(2_000) {
            while (sync.covers.value.containsKey("book-1")) Thread.sleep(20)
        }
        assertNull(sync.covers.value["book-1"])
        assertEquals(0, hits.get())

        // 失败不占去重位：后来盘上有了图，再请求能补上（换机恢复后联网补封面）
        store.saveCover("book-1", coverBytes)
        sync.requestCover("book-1", "")
        assertArrayEquals(coverBytes, awaitCover(sync, "book-1"))
    }

    @Test
    fun `下载成功即落盘_下次冷启动直接读盘`() {
        val sync = sync()
        sync.requestCover("book-1", "https://img/1.png")
        assertArrayEquals(coverBytes, awaitCover(sync, "book-1"))

        assertArrayEquals(coverBytes, store.readCover("book-1"))
    }

    @Test
    fun `回源失败不留去重位_下次还能重试`() {
        servesImage = false
        val sync = sync()
        sync.requestCover("book-1", "https://img/1.png")
        // 404 → downloadCover 返回 null → 不写 covers
        Thread.sleep(300)
        assertNull(sync.covers.value["book-1"])
        assertEquals(1, hits.get())

        // 服务恢复后同一本书能再次请求（去重标记已释放）
        servesImage = true
        sync.requestCover("book-1", "https://img/1.png")
        assertArrayEquals(coverBytes, awaitCover(sync, "book-1"))
    }

    @Test
    fun `空_bookId_直接忽略`() {
        val sync = sync()
        sync.requestCover("", "https://img/1.png")
        Thread.sleep(150)
        assertEquals(0, hits.get())
        assertNull(sync.covers.value[""])
    }
}
