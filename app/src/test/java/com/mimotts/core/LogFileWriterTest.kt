package com.mimotts.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LogFileWriterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `write appends lines to current log file`() {
        val dir = tempFolder.root
        val writer = LogFileWriter(dir)

        writer.write(listOf("line one", "line two"))
        writer.write(listOf("line three"))

        val content = File(dir, "log.txt").readText()
        assertEquals("line one\nline two\nline three\n", content)
    }

@Test
    fun `write rotates when current file exceeds max size`() {
        val dir = tempFolder.root
        val writer = LogFileWriter(dir, maxFileSize = 10)

        // 首次写入：文件不存在，不轮转
        assertFalse(writer.needsRotation())
        writer.write(listOf("1234567890"))              // 写入后 11 字节 > 10
        assertTrue(writer.needsRotation())

        // 第二次写入前检测到超限，先轮转再写
        writer.write(listOf("abcdefghij"))
        assertTrue(File(dir, "log.txt").exists())
        assertTrue(File(dir, "log_1.txt").exists())

        assertEquals("1234567890\n", File(dir, "log_1.txt").readText())
        assertEquals("abcdefghij\n", File(dir, "log.txt").readText())
    }

    @Test
    fun `rotation keeps newest backups and drops oldest`() {
        val dir = tempFolder.root
        val writer = LogFileWriter(dir, maxFileSize = 10, maxFileCount = 3)

        // 批次 1..5，每批 11 字节，每次写入都触发一次轮转
        for (i in 1..5) {
            writer.write(listOf("batch-$i" + "xyz"))
        }

        val current = File(dir, "log.txt").readText()
        assertEquals("batch-5xyz\n", current)

        assertEquals("batch-4xyz\n", File(dir, "log_1.txt").readText())
        assertEquals("batch-3xyz\n", File(dir, "log_2.txt").readText())
        assertEquals("batch-2xyz\n", File(dir, "log_3.txt").readText())

        // batch-1 是最旧，应已被移除
        assertFalse(File(dir, "log_4.txt").exists())
    }

    @Test
    fun `deleteAll removes current and all backups`() {
        val dir = tempFolder.root
        val writer = LogFileWriter(dir, maxFileSize = 10)
        for (i in 1..3) writer.write(listOf("data-" + "x".repeat(10)))

        writer.deleteAll()

        assertFalse(File(dir, "log.txt").exists())
        assertFalse(File(dir, "log_1.txt").exists())
        assertFalse(File(dir, "log_2.txt").exists())
        assertFalse(File(dir, "log_3.txt").exists())
    }
}