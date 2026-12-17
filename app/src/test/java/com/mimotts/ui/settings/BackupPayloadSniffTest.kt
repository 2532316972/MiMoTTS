package com.mimotts.ui.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 备份文件头嗅探：JSON 与 ZIP 两种包必须能被稳定区分。
 *
 * 引导页和设置页共用这一个判定。历史上引导页少了这一步，把 ZIP 按 UTF-8 当文本
 * 读、交给 JSON 解析器，用户看到的是「备份文件不是有效的 JSON」——包本身没坏，
 * 是入口认错了格式。
 */
class BackupPayloadSniffTest {

    @Test
    fun zip_包以_PK_开头被判为_ZIP() {
        // 真实 ZIP 的本地文件头：50 4B 03 04 ("PK\x03\x04")
        val zip = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00)
        assertTrue(isZipPayload(zip))
    }

    @Test
    fun 纯_JSON_备份不被误判成_ZIP() {
        val json = "{\"version\":2,\"settings\":{}}".toByteArray(Charsets.UTF_8)
        assertFalse(isZipPayload(json))
    }

    @Test
    fun 空文件与单字节都安全返回_false() {
        assertFalse(isZipPayload(ByteArray(0)))
        assertFalse(isZipPayload(byteArrayOf(0x50)))
    }

    @Test
    fun 只以_P_开头不算_ZIP() {
        assertFalse(isZipPayload("Plain text backup".toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun 空_ZIP_备份也能被认出() {
        // 空 ZIP 归档以 PK\x05\x06 结尾记录开头，同样是 "PK" 前缀
        val emptyZip = byteArrayOf(0x50, 0x4B, 0x05, 0x06, 0x00, 0x00)
        assertTrue(isZipPayload(emptyZip))
    }

    @Test
    fun ZIP_内容按_UTF8_解码会是乱码_说明必须先嗅探再决定读法() {
        // 这条测试锁住的是「为什么不能一律当文本读」：ZIP 的二进制头解出来不是 '{'
        val zip = byteArrayOf(0x50, 0x4B, 0x03, 0x04)
        val asText = zip.toString(Charsets.UTF_8)
        assertFalse(asText.trimStart().startsWith("{"))
    }
}
