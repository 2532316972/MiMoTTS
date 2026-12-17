package com.mimotts.core

import java.io.File

/**
 * 日志文件写入器：把日志行批量追加到当前文件，超过大小上限时按序轮转。
 *
 * 从 [LogManager] 中提取出的可独立测试组件：
 * - 无 Android 依赖，可在 JVM 单元测试中验证轮转行为；
 * - 所有写操作由调用方保证串行（[LogManager] 用单线程写线程 + flush 兜底）。
 */
class LogFileWriter(
    private val dir: File,
    private val maxFileSize: Long = DEFAULT_MAX_FILE_SIZE,
    private val maxFileCount: Int = DEFAULT_MAX_FILE_COUNT
) {
    companion object {
        const val LOG_FILE_NAME = "log.txt"
        val DEFAULT_MAX_FILE_SIZE = 256L * 1024L
        const val DEFAULT_MAX_FILE_COUNT = 3

        private fun backupName(index: Int): String = "log_$index.txt"
    }

    /** 判断当前文件是否需要轮转（存在且超过大小上限）。 */
    fun needsRotation(): Boolean {
        val current = File(dir, LOG_FILE_NAME)
        return current.exists() && current.length() > maxFileSize
    }

    /** 批量追加行到当前文件；如超过上限先轮转。 */
    fun write(lines: List<String>) {
        if (lines.isEmpty()) return
        if (needsRotation()) {
            rotate()
        }
        File(dir, LOG_FILE_NAME).appendText(lines.joinToString("\n") + "\n")
    }

    /** 大小轮转：log.txt -> log_1.txt -> ... -> log_maxFileCount.txt（丢弃最旧）。 */
    fun rotate() {
        File(dir, backupName(maxFileCount)).delete()
        for (i in maxFileCount - 1 downTo 1) {
            val src = File(dir, backupName(i))
            if (src.exists()) {
                File(dir, backupName(i + 1)).delete()
                src.renameTo(File(dir, backupName(i + 1)))
            }
        }
        File(dir, LOG_FILE_NAME).renameTo(File(dir, backupName(1)))
    }

    /** 删除全部日志文件（当前 + 备份）。 */
    fun deleteAll() {
        (0..maxFileCount).forEach { i ->
            val name = if (i == 0) LOG_FILE_NAME else backupName(i)
            File(dir, name).delete()
        }
    }
}