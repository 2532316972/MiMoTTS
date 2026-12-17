package com.mimotts.core

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * [AnnouncementClient.checkForceUpdate] 的「失败不覆盖」契约测试。
 *
 * 背景：公告拉取失败时旧实现返回 `forceUpdate=false, hasNewVersion=false` 的默认
 * 结果并写进 `lastResult`，读起来与「已是最新版本」完全一样，导致两个后果：
 * ① 关于页假阳性显示「已是最新版本」；
 * ② 服务侧用它覆盖上一次真实结果，把 forceUpdate 的版本门（拒绝合成）一次网络
 *    抖动静默拆除，且用户不会再收到任何提示。
 *
 * 本测试锁定修复后的契约：失败结果带 [UpdateCheckResult.fetchFailed]，且**不写** flow。
 */
class AnnouncementClientUpdateCheckTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
    }

    private fun makeClient(): AnnouncementClient {
        val context = mockk<android.content.Context>(relaxed = true)
        every { context.getSharedPreferences(any(), any()) } returns
            mockk(relaxed = true)
        return AnnouncementClient(
            context = context,
            config = AnnouncementConfig(
                url = server.url("/").toString().trimEnd('/'),
                cacheTime = 0, // 关缓存：每次检查都真的走网络
            ),
        )
    }

    @Test
    fun `拉取失败 - 结果带fetchFailed且不写flow`() = runBlocking {
        // 远端直接 500：fetchAnnouncement 返回 null（无缓存可用）
        server.enqueue(MockResponse().setResponseCode(500))
        val client = makeClient()

        val result = client.checkForceUpdate("1.0.0")

        assertTrue("失败必须显式标记，不能与已是最新版本混淆", result.fetchFailed)
        assertFalse("没拿到数据不能算作有新版本", result.hasNewVersion)
        assertFalse("没拿到数据绝不能宣称需要强制更新", result.forceUpdate)
        // 关键：flow 不被污染——消费者（版本门/弹窗）保留上一次真实结果
        assertNull("失败结果不应写入 lastResult", client.lastResult.value)
    }

    @Test
    fun `拉取成功后 - 真实结果写flow且不带失败位`() = runBlocking {
        // 远端只有一条低于当前版本的更新日志：没有新版本，但这是「真实的已是最新」
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "公告": [],
                  "更新日志": [
                    {"version": "1.0.0", "date": "2026-01-01", "forceUpdate": false,
                     "changes": {}, "quarkUrl": "", "baiduUrl": ""}
                  ]
                }
                """.trimIndent()
            )
        )
        val client = makeClient()

        val result = client.checkForceUpdate("1.0.0")

        assertFalse("真实成功不得标记 fetchFailed", result.fetchFailed)
        assertFalse(result.hasNewVersion)
        assertEquals("真实结果应写入 flow", result, client.lastResult.value)
    }

    @Test
    fun `版本门契约 - 失败检查不得改写已有拦截结果`() = runBlocking {
        val client = makeClient()

        // 第一次成功：远端有更高版本且 forceUpdate → 版本门应被置起
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "公告": [],
                  "更新日志": [
                    {"version": "9.9.9", "date": "2026-01-01", "forceUpdate": true,
                     "changes": {}, "quarkUrl": "", "baiduUrl": ""}
                  ]
                }
                """.trimIndent()
            )
        )
        val first = client.checkForceUpdate("1.0.0")
        assertTrue("首轮应判定需要强制更新", first.forceUpdate)

        // 第二次拉取失败**且无缓存可用**（cacheTime=0 已禁用缓存复用前先清掉：
        // 本客户端首次请求即失败，cache 从未被填充）
        val fresh = makeClient()
        server.enqueue(MockResponse().setResponseCode(503))
        val second = fresh.checkForceUpdate("1.0.0")
        assertTrue("无缓存时的失败必须显式标记", second.fetchFailed)
        assertNull("失败结果不应写入 lastResult", fresh.lastResult.value)

        // 原客户端的拦截结果仍在 flow 里：失败检查不会把它拆掉
        val inFlow = client.lastResult.value
        assertTrue("flow 里的拦截结果必须保留", inFlow!!.forceUpdate)
        assertEquals("9.9.9", inFlow.version)
    }

    @Test
    fun `有缓存时拉取失败 - 回退缓存不算失败`() = runBlocking {
        // 首次成功填充缓存；随后远端持续失败——这是有意的离线容错，
        // 用缓存数据得出真实结论，因此 fetchFailed 应为 false
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "公告": [],
                  "更新日志": [
                    {"version": "9.9.9", "date": "2026-01-01", "forceUpdate": true,
                     "changes": {}, "quarkUrl": "", "baiduUrl": ""}
                  ]
                }
                """.trimIndent()
            )
        )
        // cacheTime 给足够长，确保第二次一定命中缓存分支（不发请求）
        val context = mockk<android.content.Context>(relaxed = true)
        every { context.getSharedPreferences(any(), any()) } returns mockk(relaxed = true)
        val client = AnnouncementClient(
            context = context,
            config = AnnouncementConfig(
                url = server.url("/").toString().trimEnd('/'),
                cacheTime = 60_000,
            ),
        )

        val first = client.checkForceUpdate("1.0.0")
        assertTrue(first.forceUpdate)

        server.enqueue(MockResponse().setResponseCode(503))
        val second = client.checkForceUpdate("1.0.0")
        assertFalse("有缓存可用时的失败不算失败", second.fetchFailed)
        assertTrue("缓存里的真实结论应继续生效", second.forceUpdate)
    }
}
