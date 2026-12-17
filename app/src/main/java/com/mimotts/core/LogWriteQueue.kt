package com.mimotts.core

import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 待落盘日志行的异步写入队列。
 *
 * 从 [LogManager] 中抽出的可独立测试组件：
 * - 单飞：同一时刻至多一个写任务在跑，入队只在无写任务时调度；
 * - 写入失败静默忽略（日志系统自身失败不能拖垮业务），后续入队自动恢复；
 * - [writer] 与 [executor] 均由调用方注入，测试可用同步执行器与可控写入函数覆盖竞态路径；
 * - 无 Android 依赖，可在 JVM 单元测试中直接验证。
 */
internal class LogWriteQueue(
    private val writer: (List<String>) -> Unit,
    private val executor: Executor
) {
    companion object {
        /** 单次落盘的最大行数，防止单次写太多 */
        internal const val MAX_BATCH_SIZE = 200
    }

    private val pendingLines = ConcurrentLinkedQueue<String>()
    private val writerRunning = AtomicBoolean(false)

    /** 入队一行，并在无写任务运行时调度一次写。 */
    fun enqueue(line: String) {
        pendingLines.add(line)
        if (writerRunning.compareAndSet(false, true)) {
            executor.execute { drainAndWrite() }
        }
    }

    /** 把待落盘队列中的行立即同步写入（崩溃时调用，行数不设上限）。 */
    fun flush() {
        val batch = ArrayList<String>()
        collectPending(batch)
        writeBatch(batch)
    }

    /** 丢弃所有待落盘行。 */
    fun clear() {
        pendingLines.clear()
    }

    /** 是否还有待落盘的行。 */
    fun isEmpty(): Boolean = pendingLines.isEmpty()

    private fun drainAndWrite() {
        try {
            val batch = ArrayList<String>()
            collectPending(batch, MAX_BATCH_SIZE)
            if (batch.isNotEmpty()) writeBatch(batch)
        } finally {
            writerRunning.set(false)
            if (pendingLines.isNotEmpty() && writerRunning.compareAndSet(false, true)) {
                executor.execute { drainAndWrite() }
            }
        }
    }

    /** 从队列收集最多 [max] 行（0 表示全部）。 */
    private fun collectPending(target: MutableCollection<String>, max: Int = 0) {
        var count = 0
        while (true) {
            if (max > 0 && count >= max) break
            val line = pendingLines.poll() ?: break
            target.add(line)
            count++
        }
    }

    private fun writeBatch(lines: List<String>) {
        if (lines.isEmpty()) return
        try {
            writer(lines)
        } catch (e: Exception) {
            // 日志系统自身失败不能拖垮业务，静默忽略
        }
    }
}
