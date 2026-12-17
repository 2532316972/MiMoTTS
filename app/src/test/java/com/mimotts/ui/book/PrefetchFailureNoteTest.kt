package com.mimotts.ui.book

import com.mimotts.core.prefetch.PrefetchBookInfo
import com.mimotts.core.prefetch.PrefetchChapterState
import com.mimotts.core.prefetch.PrefetchChapterStatus
import com.mimotts.core.prefetch.PrefetchTask
import com.mimotts.core.prefetch.PrefetchTaskStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 任务条副行的失败摘要口径（[unfinishedChapterFailureNote]）：
 * 只汇总「未完成且有原因」的章，单章点名、多章报数并取第一条原因做样本。
 */
class PrefetchFailureNoteTest {

    private fun task(vararg chapters: PrefetchChapterState) = PrefetchTask(
        taskId = "task_1",
        book = PrefetchBookInfo("book_1", "测试书", "https://example.invalid"),
        chapters = chapters.toList(),
        voiceId = "冰糖",
        status = PrefetchTaskStatus.PARTIAL,
        createdAt = "2026-10-31T00:00:00Z",
        updatedAt = "2026-10-31T00:00:00Z",
    )

    private fun chapter(
        id: String,
        title: String,
        status: PrefetchChapterStatus,
        error: String? = null,
    ) = PrefetchChapterState(id, title, 0, status, 0, 0, error)

    @Test
    fun `没有失败原因时返回null 退回通用文案`() {
        assertNull(unfinishedChapterFailureNote(task(chapter("c1", "第一章", PrefetchChapterStatus.PARTIAL))))
        // 已完成章残留的旧原因不算失败（否则完成的书也会被报「有失败段」）
        assertNull(
            unfinishedChapterFailureNote(
                task(chapter("c1", "第一章", PrefetchChapterStatus.COMPLETED, "残留原因"))
            )
        )
    }

    @Test
    fun `单章失败点名章节与原因`() {
        val note = unfinishedChapterFailureNote(
            task(chapter("c1", "第一章", PrefetchChapterStatus.PARTIAL, "3 段合成失败（超时）"))
        )
        assertEquals("第一章 3 段合成失败（超时）", note)
    }

    @Test
    fun `多章失败报章数并取第一条原因做样本`() {
        val note = unfinishedChapterFailureNote(
            task(
                chapter("c1", "第一章", PrefetchChapterStatus.COMPLETED),
                chapter("c2", "第二章", PrefetchChapterStatus.PARTIAL, "1 段合成失败（内容审核）"),
                chapter("c3", "第三章", PrefetchChapterStatus.FAILED, "2 段合成失败（超时）"),
            )
        )
        assertEquals("2 章有失败段（1 段合成失败（内容审核））", note)
    }
}
