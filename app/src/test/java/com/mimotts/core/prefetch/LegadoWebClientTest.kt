package com.mimotts.core.prefetch

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [LegadoWebClient] 单元测试（MockWebServer 模拟阅读 Web 服务）。
 *
 * 覆盖：书架/章节/正文解析、isSuccess=false 错误包装、纯文本错误容错、
 * HTTP 404、URL query 编码、封面下载。
 */
class LegadoWebClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: LegadoWebClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = LegadoWebClient(baseUrlProvider = { server.url("/").toString().trimEnd('/') })
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `获取书架 - 解析书目字段`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """{"isSuccess":true,"errorMsg":"","data":[
                    {"name":"遮天","author":"辰东","bookUrl":"https://example.com/books/106562/",
                     "coverUrl":"https://example.com/106562s.jpg","totalChapterNum":1821,
                     "durChapterIndex":1,"durChapterTitle":"第二章 素问","originName":"五五读书"},
                    {"name":"本地书","author":"","bookUrl":"","coverUrl":""}]
                }"""
            )
        )

        val books = client.getBookshelf()
        assertEquals(1, books.size) // bookUrl 为空的条目被过滤
        val book = books[0]
        assertEquals("遮天", book.name)
        assertEquals("辰东", book.author)
        assertEquals("https://example.com/books/106562/", book.bookUrl)
        assertEquals(1821, book.totalChapterNum)
        assertEquals("第二章 素问", book.durChapterTitle)

        val recorded = server.takeRequest()
        assertEquals("/getBookshelf", recorded.path)
    }

    @Test
    fun `获取章节列表 - bookUrl 整体编码进 query`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """{"isSuccess":true,"errorMsg":"","data":[
                    {"index":0,"title":"第一章 星空中的青铜巨棺","url":"/book/106/106562/21154947.html"},
                    {"index":1,"title":"第二章 素问","url":"/book/106/106562/21154948.html"}]
                }"""
            )
        )

        val chapters = client.getChapterList("https://example.com/books/106562/?page=1&order=asc")
        assertEquals(2, chapters.size)
        assertEquals("第一章 星空中的青铜巨棺", chapters[0].title)
        assertEquals(1, chapters[1].index)

        val recorded = server.takeRequest()
        assertEquals("/getChapterList", recorded.requestUrl!!.encodedPath)
        assertEquals("https://example.com/books/106562/?page=1&order=asc", recorded.requestUrl!!.queryParameter("url"))
    }

    @Test
    fun `获取正文 - data 为纯字符串`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """{"isSuccess":true,"errorMsg":"","data":"　　“上古之人，春秋皆度百岁。”\n　　关于上古时期……"}"""
            )
        )

        val content = client.getBookContent("https://example.com/books/106562/", 1)
        assertTrue(content.startsWith("　　“上古之人"))
        assertTrue(content.contains("\n"))

        val recorded = server.takeRequest()
        assertEquals("/getBookContent", recorded.requestUrl!!.encodedPath)
        assertEquals("1", recorded.requestUrl!!.queryParameter("index"))
    }

    @Test
    fun `isSuccess为false - 抛出携带errorMsg的异常`() = runTest {
        server.enqueue(MockResponse().setBody("""{"isSuccess":false,"errorMsg":"未找到","data":null}"""))
        try {
            client.getBookContent("https://example.com/x", 0)
            throw AssertionError("应当抛出 LegadoApiException")
        } catch (e: LegadoWebClient.LegadoApiException) {
            assertEquals("未找到", e.message)
        }
    }

    @Test
    fun `纯文本错误响应 - 容错为异常`() = runTest {
        // 阅读 Web 服务异常时会回退纯文本 e.message
        server.enqueue(MockResponse().setBody("书籍不存在"))
        try {
            client.getChapterList("https://example.com/x")
            throw AssertionError("应当抛出 LegadoApiException")
        } catch (e: LegadoWebClient.LegadoApiException) {
            assertTrue(e.message!!.contains("书籍不存在"))
        }
    }

    @Test
    fun `HTTP 404 - 容错为异常`() = runTest {
        server.enqueue(MockResponse().setResponseCode(404).setBody("Not Found"))
        try {
            client.getBookshelf()
            throw AssertionError("应当抛出 LegadoApiException")
        } catch (e: LegadoWebClient.LegadoApiException) {
            assertTrue(e.message!!.contains("404"))
        }
    }

    @Test
    fun `正文为空字符串 - 抛出异常`() = runTest {
        server.enqueue(MockResponse().setBody("""{"isSuccess":true,"errorMsg":"","data":""}"""))
        try {
            client.getBookContent("https://example.com/x", 0)
            throw AssertionError("应当抛出 LegadoApiException")
        } catch (e: LegadoWebClient.LegadoApiException) {
            assertEquals("章节正文为空", e.message)
        }
    }

    @Test
    fun `封面下载 - 图片字节返回非图片返回null`() = runTest {
        // 依次：无图片头 → 图片字节 → JSON 错误
        server.enqueue(MockResponse().setBody("not-an-image"))
        server.enqueue(MockResponse().addHeader("Content-Type", "image/png").setBody(okio.Buffer().write(byteArrayOf(9, 8, 7))))
        server.enqueue(MockResponse().addHeader("Content-Type", "application/json").setBody("""{"isSuccess":false}"""))

        assertNull(client.downloadCover("https://example.com/cover.jpg"))
        val bytes = client.downloadCover("https://example.com/cover.jpg")
        assertTrue(bytes contentEquals byteArrayOf(9, 8, 7))
        assertNull(client.downloadCover("https://example.com/cover.jpg"))

        val first = server.takeRequest()
        assertEquals("/cover", first.requestUrl!!.encodedPath)
        assertEquals("https://example.com/cover.jpg", first.requestUrl!!.queryParameter("path"))
    }

    @Test
    fun `未配置地址 - 抛出未配置异常`() = runTest {
        val blankClient = LegadoWebClient(baseUrlProvider = { "  " })
        try {
            blankClient.getBookshelf()
            throw AssertionError("应当抛出 LegadoApiException")
        } catch (e: LegadoWebClient.LegadoApiException) {
            assertTrue(e.message!!.contains("未配置"))
        }
    }
}
