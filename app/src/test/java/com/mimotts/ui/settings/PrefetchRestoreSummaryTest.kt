package com.mimotts.ui.settings

import com.mimotts.core.BackupData
import com.mimotts.core.BackupSettings
import com.mimotts.core.VoiceCloneBackup
import com.mimotts.core.prefetch.PrefetchBackup.RestoreResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 恢复确认弹窗摘要测试：分组归属、跳过口径、正文缓存脚注的触发条件。
 *
 * 分组是这次改版的核心——原来九行平铺、层级一样，用户原话「信息量有些杂乱」。
 */
class PrefetchRestoreSummaryTest {

    private fun result(
        chaptersImported: Int = 0,
        chaptersSkipped: Int = 0,
        tasksImported: Int = 0,
        coversImported: Int = 0,
        bookMetaImported: Int = 0,
        tasksSkipped: Int = 0,
        tasksVoiceMissing: Int = 0,
        backupData: BackupData? = null,
    ) = RestoreResult(
        chaptersImported = chaptersImported,
        chaptersSkipped = chaptersSkipped,
        tasksImported = tasksImported,
        coversImported = coversImported,
        backupData = backupData,
        tasksSkipped = tasksSkipped,
        tasksVoiceMissing = tasksVoiceMissing,
        bookMetaImported = bookMetaImported,
    )

    private fun backup(
        exportedAt: Long = 1_764_000_000_000L,
        appVersion: String = "2.2.0",
        settings: BackupSettings? = BackupSettings(),
        voices: List<VoiceCloneBackup>? = listOf(VoiceCloneBackup(id = "a")),
    ) = BackupData(exportedAt = exportedAt, appVersion = appVersion, settings = settings, voices = voices)

    private fun section(sections: List<RestoreSummarySection>, title: String) =
        sections.first { it.title == title }

    @Test
    fun `章节目录封面任务都归在预制书一组`() {
        val sections = prefetchRestoreSummarySections(
            result(chaptersImported = 3, bookMetaImported = 1, coversImported = 4, tasksImported = 1)
        )
        assertEquals(listOf("预制书"), sections.map { it.title })
        assertEquals("3 章音频、1 本书目录、4 张封面、1 个预制任务", sections.first().content)
    }

    @Test
    fun `跳过章节计入总数并退成说明行`() {
        val section = prefetchRestoreSummarySections(
            result(chaptersImported = 3, chaptersSkipped = 2)
        ).first()
        assertEquals("5 章音频", section.content)
        // 跳过说明在前，正文缓存说明跟在后（都属预制书恢复的后果）
        assertEquals("2 章本机已完整，将跳过", section.notes.first())
        assertEquals(2, section.notes.size)
    }

    @Test
    fun `保留较新任务与音色缺失各占一条说明`() {
        val section = prefetchRestoreSummarySections(result(tasksSkipped = 2, tasksVoiceMissing = 1)).first()
        assertTrue(section.notes.any { it.contains("保留本机较新的预制任务 2 个") })
        assertTrue(section.notes.any { it.contains("1 个任务的音色本机不存在") })
    }

    @Test
    fun `应用内容与文件各自成节`() {
        val sections = prefetchRestoreSummarySections(
            result(chaptersImported = 3, backupData = backup())
        )
        assertEquals(listOf("预制书", "应用内容", "文件"), sections.map { it.title })
        assertEquals("应用设置、1 个克隆音色", section(sections, "应用内容").content)
        assertTrue(section(sections, "文件").content.endsWith("（v2.2.0）"))
    }

    @Test
    fun `没有设置也没有音色时不出应用内容节`() {
        val sections = prefetchRestoreSummarySections(
            result(chaptersImported = 1, backupData = backup(settings = null, voices = null))
        )
        assertEquals(listOf("预制书", "文件"), sections.map { it.title })
    }

    @Test
    fun `正文缓存说明并进预制书节的说明行`() {
        val section = prefetchRestoreSummarySections(result(chaptersImported = 1)).first()
        assertTrue(section.notes.any { it.contains("正文缓存不在备份包内") })
    }

    @Test
    fun `只导入任务时也提醒重建正文缓存`() {
        val section = prefetchRestoreSummarySections(result(tasksImported = 1)).first()
        assertTrue(section.notes.any { it.contains("正文缓存不在备份包内") })
    }

    @Test
    fun `全部跳过时不提正文缓存`() {
        // 一条都没落盘，说「需联网重新生成」只会让人误以为动了数据
        assertNull(prefetchRestoreFootnote(result(chaptersSkipped = 4)))
        val section = prefetchRestoreSummarySections(result(chaptersSkipped = 4)).first()
        assertEquals(listOf("预制书"), prefetchRestoreSummarySections(result(chaptersSkipped = 4)).map { it.title })
        assertFalse(section.notes.any { it.contains("正文缓存") })
    }

    @Test
    fun `什么都没导入时分组为空`() {
        // 靠 RestoreSummaryView 的空态文案兜底，这里不编造一节假内容
        assertTrue(prefetchRestoreSummarySections(result()).isEmpty())
    }

    @Test
    fun `JSON 包只有应用内容与文件两节`() {
        val sections = restoreSummarySections(backup())
        assertEquals(listOf("应用内容", "文件"), sections.map { it.title })
    }

    @Test
    fun `文案里不出现字面量反斜杠 n`() {
        // 曾把 "\\n" 写进 Kotlin 字符串，弹窗里直接显示字面量 \n
        val sections = prefetchRestoreSummarySections(
            result(chaptersImported = 2, tasksImported = 1, coversImported = 3, tasksVoiceMissing = 1)
        )
        val allText = (sections.map { it.content } + sections.flatMap { it.notes }).joinToString("|")
        assertFalse(allText, allText.contains("\\n"))
    }
}
