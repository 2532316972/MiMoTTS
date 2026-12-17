package com.mimotts.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class LogWriteQueueTest {

    /** 同步执行器：入队即同步 drain，便于确定性断言。 */
    private fun directExecutor(): Executor = Executor { it.run() }

    @Test
    fun `enqueue drains lines immediately with direct executor`() {
        val written = mutableListOf<String>()
        val queue = LogWriteQueue(writer = { written += it }, executor = directExecutor())

        queue.enqueue("a")
        queue.enqueue("b")

        assertEquals(listOf("a", "b"), written)
        assertTrue(queue.isEmpty())
    }

    @Test
    fun `continuous enqueue drains all lines in order in bounded batches`() {
        // 排队执行器：任务先缓存，手动放行，模拟真实单线程写线程
        val queued = ConcurrentLinkedQueue<Runnable>()
        val written = mutableListOf<String>()
        val batchSizes = mutableListOf<Int>()
        val queue = LogWriteQueue(
            writer = { lines ->
                written += lines
                batchSizes += lines.size
            },
            executor = Executor { queued.add(it) }
        )

        for (i in 1..500) {
            queue.enqueue("line $i")
        }

        // 单飞：500 行只调度了一个写任务
        assertEquals(1, queued.size)

        // 依次放行任务，直到队列清空（drain 的 finally 会按需续调度）
        while (true) {
            val task = queued.poll() ?: break
            task.run()
        }

        assertEquals((1..500).map { "line $it" }, written)
        assertEquals(listOf(200, 200, 100), batchSizes)
        assertTrue(queue.isEmpty())
    }

    @Test
    fun `flush writes all pending lines synchronously`() {
        val queued = ConcurrentLinkedQueue<Runnable>()
        val written = mutableListOf<String>()
        val queue = LogWriteQueue(
            writer = { written += it },
            executor = Executor { queued.add(it) }
        )

        queue.enqueue("a")
        queue.enqueue("b")

        queue.flush()

        assertEquals(listOf("a", "b"), written)
        assertTrue(queue.isEmpty())

        // 之前调度的后台任务再放行也不会重复写
        queued.forEach { it.run() }
        assertEquals(listOf("a", "b"), written)
    }

    @Test
    fun `clear drops pending lines before they are written`() {
        val queued = ConcurrentLinkedQueue<Runnable>()
        val written = mutableListOf<String>()
        val queue = LogWriteQueue(
            writer = { written += it },
            executor = Executor { queued.add(it) }
        )

        queue.enqueue("a")
        queue.clear()
        assertTrue(queue.isEmpty())

        queued.forEach { it.run() }
        assertTrue(written.isEmpty())
    }

    @Test
    fun `write failure is swallowed and queue recovers on next enqueue`() {
        var fail = true
        val written = mutableListOf<String>()
        val queue = LogWriteQueue(
            writer = { lines ->
                if (fail) throw IllegalStateException("disk full") else written += lines
            },
            executor = directExecutor()
        )

        queue.enqueue("line 1")
        // 失败行被丢弃，异常被吞掉
        assertTrue(written.isEmpty())

        // 恢复：后续入队照常落盘
        fail = false
        queue.enqueue("line 2")

        assertEquals(listOf("line 2"), written)
        assertTrue(queue.isEmpty())
    }

    @Test
    fun `concurrent enqueue under load loses no lines`() {
        val executor = Executors.newSingleThreadExecutor()
        val written = CopyOnWriteArrayList<String>()
        val queue = LogWriteQueue(writer = { written.addAll(it) }, executor = executor)

        val threads = (1..4).map { t ->
            Thread {
                for (i in 1..250) {
                    queue.enqueue("t$t-$i")
                }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }

        // 等待后台写线程把队列清空（限时兜底，防止死等）
        val deadline = System.currentTimeMillis() + 5000
        while (!queue.isEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
        executor.shutdown()
        executor.awaitTermination(5, TimeUnit.SECONDS)

        assertTrue("写队列未在限时内清空", queue.isEmpty())
        // 1000 条全部落盘，且无重复
        assertEquals(1000, written.size)
        assertEquals(1000, written.toSet().size)
    }
}
