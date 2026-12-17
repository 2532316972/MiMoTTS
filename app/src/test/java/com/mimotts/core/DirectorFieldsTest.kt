package com.mimotts.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectorFieldsTest {

    // ── parse ──

    @Test
    fun `完整三字段 - 正确解析`() {
        val result = DirectorFieldsParser.parse("【角色】温柔姐姐\n\n【场景】深夜电台\n\n【指导】语速放缓")
        assertEquals(DirectorFields("温柔姐姐", "深夜电台", "语速放缓"), result)
    }

    @Test
    fun `仅角色和场景 - 指导为空`() {
        val result = DirectorFieldsParser.parse("【角色】老师\n\n【场景】课堂")
        assertEquals(DirectorFields("老师", "课堂", ""), result)
    }

    @Test
    fun `仅角色 - 其余为空`() {
        val result = DirectorFieldsParser.parse("【角色】老者")
        assertEquals(DirectorFields("老者", "", ""), result)
    }

    @Test
    fun `非导演格式文本 - 返回null`() {
        assertNull(DirectorFieldsParser.parse("温柔朗读"))
        assertNull(DirectorFieldsParser.parse("只是普通文本"))
        assertNull(DirectorFieldsParser.parse(""))
    }

    @Test
    fun `字段前后有空白 - 正确trim`() {
        val result = DirectorFieldsParser.parse("【角色】  张三  \n\n【场景】  深夜  ")
        assertEquals(DirectorFields("张三", "深夜", ""), result)
    }

    // ── buildInstruction ──

    @Test
    fun `buildInstruction - 完整字段用换行分隔`() {
        val fields = DirectorFields("温柔姐姐", "深夜电台", "语速放缓")
        assertEquals("【角色】温柔姐姐\n\n【场景】深夜电台\n\n【指导】语速放缓", fields.buildInstruction())
    }

    @Test
    fun `buildInstruction - 仅角色`() {
        assertEquals("【角色】老者", DirectorFields("老者", "", "").buildInstruction())
    }

    @Test
    fun `buildInstruction - 全空返回空串`() {
        assertEquals("", DirectorFields().buildInstruction())
    }

    // ── roundtrip ──

    @Test
    fun `解析后重建 - 与原始格式一致`() {
        val original = "【角色】温柔姐姐\n\n【场景】深夜电台\n\n【指导】语速放缓"
        val parsed = DirectorFieldsParser.parse(original)!!
        assertEquals(original, parsed.buildInstruction())
    }

    // ── isAnyBlank ──

    @Test
    fun `isAnyBlank - 全填返回false`() {
        assertFalse(DirectorFields("a", "b", "c").isAnyBlank())
    }

    @Test
    fun `isAnyBlank - 部分空返回true`() {
        assertTrue(DirectorFields("a", "", "").isAnyBlank())
        assertTrue(DirectorFields("", "b", "").isAnyBlank())
        assertTrue(DirectorFields("", "", "c").isAnyBlank())
    }

    @Test
    fun `isAnyBlank - 全空返回true`() {
        assertTrue(DirectorFields().isAnyBlank())
    }
}
