package com.mimotts.core.prefetch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 预制耗时估算：任务条 / 确认弹窗 / 通知三处共用同一份纯逻辑，这里锁住口径。
 *
 * 重点不是「算得准」，而是①没有样本时绝不编数字、②剩余工作量只数未完成的章、
 * ③文案只给量级（写在多细都别超过一位小数的「小时」）。
 */
class PrefetchEtaTest {

    private fun task(vararg chapters: PrefetchChapterState) = PrefetchTask(
        taskId = "t1",
        book = PrefetchBookInfo("b1", "书一", "u1"),
        chapters = chapters.toList(),
        voiceId = "冰糖",
        status = PrefetchTaskStatus.PROCESSING,
        abortReason = null,
        abortKind = PrefetchAbortKind.CONFIG,
        createdAt = "2026-09-13T01:00:00Z",
        updatedAt = "2026-09-13T01:00:00Z",
    )

    private fun chapter(
        status: PrefetchChapterStatus,
        total: Int = 0,
        completed: Int = 0,
    ) = PrefetchChapterState(
        chapterId = "c$status$total$completed",
        chapterTitle = "第 N 章",
        chapterIndex = 0,
        status = status,
        completedSegments = completed,
        totalSegments = total,
        error = null,
    )

    @Test
    fun `样本不足时不给速率 - 宁可没有估算也不编`() {
        val meter = PrefetchEta.Meter()
        assertNull(meter.secondsPerChar())
        // 一段 30 字、1 秒：字数没到 MIN_SAMPLE_CHARS，抖动太大
        meter.record(30, 1_000)
        assertNull(meter.secondsPerChar())
    }

    @Test
    fun `样本够时按累计字数与耗时给出秒每字`() {
        val meter = PrefetchEta.Meter()
        meter.record(200, 16_000) // 刚好 0.08 秒/字
        assertEquals(0.08, meter.secondsPerChar()!!, 1e-6)
        // 清零后重新攒样本（换任务不混算）
        meter.reset()
        assertNull(meter.secondsPerChar())
    }

    @Test
    fun `无效样本不入账 - 失败段几毫秒返回会把速率拉低成过于乐观`() {
        val meter = PrefetchEta.Meter()
        meter.record(0, 5_000)
        meter.record(300, 0)
        meter.record(-5, 5_000)
        assertNull(meter.secondsPerChar())
    }

    @Test
    fun `剩余耗时 - 只累加未完成章 已知段数按剩余段算 未知按整章估`() {
        val eta = PrefetchEta.remainingMillis(
            task(
                // 已完成：不计
                chapter(PrefetchChapterStatus.COMPLETED, total = 50, completed = 50),
                // 已知段数：还剩 10 段 × 40 字 = 400 字
                chapter(PrefetchChapterStatus.PROCESSING, total = 50, completed = 40),
                // 还没取正文：按整章 3000 字
                chapter(PrefetchChapterStatus.PENDING),
            ),
            secondsPerChar = 0.1,
        )
        // (400 + 3000) 字 × 0.1 秒/字 = 340 秒
        assertEquals(340_000L, eta)
    }

    @Test
    fun `剩余耗时 - 速率非正数时返回 0 而不是负值`() {
        assertEquals(0L, PrefetchEta.remainingMillis(task(chapter(PrefetchChapterStatus.PENDING)), 0.0))
    }

    @Test
    fun `时长文案 - 只给量级`() {
        assertNull(PrefetchEta.formatDuration(null))
        assertNull(PrefetchEta.formatDuration(0))
        assertEquals("不到 1 分钟", PrefetchEta.formatDuration(30_000))
        assertEquals("约 5 分钟", PrefetchEta.formatDuration(5 * 60_000L))
        assertEquals("约 1.5 小时", PrefetchEta.formatDuration(90 * 60_000L))
        // 10 小时以上不再报小数（估算本身没这个精度）
        assertEquals("约 12 小时", PrefetchEta.formatDuration(12 * 60 * 60_000L))
    }

    @Test
    fun `整批预估 - 按章数乘默认章字数 空选择返回 0`() {
        assertEquals(0L, PrefetchEta.estimateMillis(0, PrefetchEta.DEFAULT_SECONDS_PER_CHAR))
        val ten = PrefetchEta.estimateMillis(10, PrefetchEta.DEFAULT_SECONDS_PER_CHAR)
        // 10 章 × 3000 字 × 0.08 秒 = 2400 秒 = 40 分钟
        assertEquals(40 * 60_000L, ten)
        // 必须能被文案层消费成一个可读量级
        assertTrue(PrefetchEta.formatDuration(ten)!!.startsWith("约 "))
    }
}
