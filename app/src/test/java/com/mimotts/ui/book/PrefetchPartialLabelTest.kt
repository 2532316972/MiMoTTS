package com.mimotts.ui.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 半成品章节的进度标签（[partialPrefetchLabel]）口径测试。
 *
 * 缺陷背景：「已预制」徽标的判据改成了「盘上音频齐全」之后，预制中途暂停、或系统清理了
 * 缓存目录里的文件，会留下「几十段在盘上、差几段」的章节。这类章节既没有徽标、页头进度环
 * 也算 0 章，用户看到的结论是「这一章根本没预制过」——比原来那句「已预制」还错。
 * 因此半成品必须报出「已预制段数/总段数」。
 */
class PrefetchPartialLabelTest {

    @Test
    fun `差几段的章节报进度而不是什么都不显示`() {
        assertEquals("49/50", partialPrefetchLabel(49, 50))
    }

    @Test
    fun `只剩一段没做也要报出来`() {
        assertEquals("1/50", partialPrefetchLabel(1, 50))
    }

    @Test
    fun `齐了的章节交给完整徽标 不再报进度`() {
        assertNull(partialPrefetchLabel(50, 50))
    }

    @Test
    fun `一段都没有时不算半成品`() {
        assertNull(partialPrefetchLabel(0, 50))
    }

    @Test
    fun `总段数未知时不算半成品 免得报出 0 分之几`() {
        assertNull(partialPrefetchLabel(3, 0))
    }

    @Test
    fun `段数超出总段数时按已完成处理 不报出越界数字`() {
        // 索引损坏或旧数据可能给出这种值，宁可当作已完成，也不要在徽标里写 51/50
        assertNull(partialPrefetchLabel(51, 50))
    }
}
