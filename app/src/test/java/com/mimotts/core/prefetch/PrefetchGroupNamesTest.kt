package com.mimotts.core.prefetch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 书架分类名的本地存储：位掩码拆解 + 名字序列化往返。
 *
 * 背景：阅读的 Web 服务只给 `Book.group` 位掩码，分组名躺在它的 Room 数据库里、
 * 没有任何 HTTP 接口可读（实测 20 个候选路径全是静态资源兜底）。所以名字由本机起，
 * 这里锁定「位下标 ↔ 名字」这条契约不能漂。
 */
class PrefetchGroupNamesTest {

    @Test
    fun `位掩码拆解 - 单位与多位`() {
        // 第一个新建分组 = 第一个空位 = 位下标 0（阅读 getUnusedId 取 id=1）
        assertEquals(listOf(0), PrefetchGroupNames.bitIndices(1L))
        assertEquals(listOf(1), PrefetchGroupNames.bitIndices(2L))
        assertEquals(listOf(0, 2), PrefetchGroupNames.bitIndices(5L))
    }

    @Test
    fun `位掩码拆解 - 未分类与负数都不产生分类`() {
        // group=0 是「未分类」；阅读内置的虚拟分组是负数（IdAll=-1 等），都不该冒出来
        assertTrue(PrefetchGroupNames.bitIndices(0L).isEmpty())
        assertTrue(PrefetchGroupNames.bitIndices(-1L).isEmpty())
        assertTrue(PrefetchGroupNames.bitIndices(-2L).isEmpty())
    }

    @Test
    fun `默认名按位下标起 - 而不是分组 id 数值`() {
        // 用 id 数值会得到「分类 2」而实际是第一个分组，用户会以为数错了
        assertEquals("分类 1", PrefetchGroupNames.defaultLabel(0))
        assertEquals("分类 2", PrefetchGroupNames.defaultLabel(1))
    }

    @Test
    fun `labelOf - 起过名就用名字 空白名退回默认`() {
        assertEquals("修仙", PrefetchGroupNames.labelOf(0, mapOf(0 to "修仙")))
        assertEquals("分类 2", PrefetchGroupNames.labelOf(1, mapOf(0 to "修仙")))
        assertEquals("分类 1", PrefetchGroupNames.labelOf(0, mapOf(0 to "   ")))
    }

    @Test
    fun `序列化往返 - 名字含冒号与换行也不丢`() {
        val names = mapOf(0 to "修仙:热血", 3 to "都市", 5 to "第一行 第二行")
        val raw = PrefetchGroupNames.serialize(names)
        val back = PrefetchGroupNames.deserialize(raw)
        assertEquals("修仙:热血", back[0])
        assertEquals("都市", back[3])
        // 换行会被压成空格（格式用换行分隔条目，名字里不能再有换行）
        assertEquals("第一行 第二行", back[5])
    }

    @Test
    fun `反序列化 - 坏行逐行丢弃 不整体失败`() {
        val raw = "0:修仙\nabc\n-1:负数\n99:越界\n3:"
        val names = PrefetchGroupNames.deserialize(raw)
        assertEquals("修仙", names[0])
        // 越界下标、缺冒号的坏行、负数下标都不收
        assertEquals(setOf(0), names.keys)
    }

    @Test
    fun `空串反序列化 - 返回空表`() {
        assertTrue(PrefetchGroupNames.deserialize("").isEmpty())
        assertTrue(PrefetchGroupNames.deserialize("  \n ").isEmpty())
    }

    @Test
    fun `labelsOf - 一本书属于多个分类时全部列出`() {
        val labels = PrefetchGroupNames.labelsOf(5L, mapOf(0 to "修仙", 2 to "都市"))
        assertEquals(listOf("修仙", "都市"), labels)
    }
}
