package com.mimotts.service

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 回归测试：text 参数已由 NanoHTTPD 解码过一次，服务端不得二次 URL 解码。
 *
 * 背景：旧实现 `URLDecoder.decode(params["text"])` 对含裸 `%` 的文本（如"50%"）
 * 抛出 IllegalArgumentException，异常早于请求日志且不在 try 内，导致：
 * - 连接被直接断开，阅读端收到 "unexpected end of stream"
 * - 该段被当作无声/跳段处理
 * - 服务端无该段请求记录
 */
class TtsTextParamTest {

    @Test
    fun `含百分号的文本原样返回`() {
        val raw = "所有二、三级医院50%的门诊号源提前向社区卫生服务中心开放"
        assertEquals(raw, extractTextParam(mapOf("text" to raw)))
    }

    @Test
    fun `含加号的文本不做 URLDecoder 的加号转空格处理`() {
        val raw = "A+B 是两个量"
        assertEquals(raw, extractTextParam(mapOf("text" to raw)))
    }

    @Test
    fun `普通文本原样返回`() {
        val raw = "优先预约上级专家号。"
        assertEquals(raw, extractTextParam(mapOf("text" to raw)))
    }

    @Test
    fun `text 缺失时返回空字符串`() {
        assertEquals("", extractTextParam(emptyMap()))
        assertEquals("", extractTextParam(mapOf("voice" to "zh")));
    }

    @Test
    fun `text 为空字符串时返回空字符串`() {
        assertEquals("", extractTextParam(mapOf("text" to "")))
    }

    @Test
    fun `模拟 NanoHTTPD 解码后结果再解码一次会抛异常的输入可安全通过`() {
        // NanoHTTPD 对 "%E5%8C%BB%E9%99%A250%25" 解码后得到 "医院50%"
        // 旧代码再 URLDecoder.decode("医院50%") 会抛 IllegalArgumentException
        val decodedOnceByNanoHttpd = "医院50%的门诊号源"
        assertEquals(decodedOnceByNanoHttpd, extractTextParam(mapOf("text" to decodedOnceByNanoHttpd)))
    }
}
