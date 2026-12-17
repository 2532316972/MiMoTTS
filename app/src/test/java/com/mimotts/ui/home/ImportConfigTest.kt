package com.mimotts.ui.home

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 阅读 APP httpTTS 导入配置生成测试。
 *
 * 期望值来自 docs/功能设计.md 6.1 节的接口约定，以及 HomeScreen 中
 * [generateImportConfig] 的 KDoc 声明：音色由服务端控制，URL 不带 voice 参数。
 */
class ImportConfigTest {

    private val config by lazy { JsonParser.parseString(generateImportConfig()).asJsonObject }

    private val url: String get() = config.get("url").asString

    @Test
    fun `生成的配置包含且仅包含httpTTS约定的五个字段`() {
        assertEquals(setOf("concurrentRate", "contentType", "header", "name", "url"), config.keySet())
    }

    @Test
    fun `引擎名称为MiMoTTS`() {
        assertEquals("MiMoTTS", config.get("name").asString)
    }

    @Test
    fun `响应类型为mp3`() {
        assertEquals("audio/mpeg", config.get("contentType").asString)
    }

    @Test
    fun `并发率为0（阅读App语义为不限速）`() {
        // concurrentRate 是时间窗限速而非并发数："0"=不限，纯数字=每 N 毫秒 1 次。
        // Legado 下载循环本身串行，服务端另有串行化锁，任何限速值只会徒增等待
        assertEquals("0", config.get("concurrentRate").asString)
    }

    @Test
    fun `请求头为空`() {
        assertEquals("", config.get("header").asString)
    }

    @Test
    fun `URL指向本机4000端口的tts接口`() {
        assertTrue(url.startsWith("http://127.0.0.1:4000/api/tts?"))
    }

    @Test
    fun `URL携带编码后的朗读文本`() {
        assertTrue(url.contains("text={{java.encodeURI(speakText)}}"))
    }

    @Test
    fun `文本必须经过encodeURI编码`() {
        // 未经编码的 {{speakText}} 会让中文与标点破坏 URL
        assertFalse(url.contains("text={{speakText}}"))
    }

    @Test
    fun `URL携带阅读APP的语速变量`() {
        assertTrue(url.contains("speed={{speakSpeed}}"))
    }

    @Test
    fun `URL不包含voice参数`() {
        // 不变量：音色由 App 内选择在服务端决定，写死进导入配置会导致两边不一致
        assertFalse(url.contains("voice"))
    }
}
