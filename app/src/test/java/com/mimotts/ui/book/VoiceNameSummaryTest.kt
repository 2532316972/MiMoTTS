package com.mimotts.ui.book

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [summarizeVoiceNames]：音色名列表的收敛显示。
 *
 * 徽标 104dp 单行 + 弹窗文案共用，口径必须一致。
 * **先去重再判「多种」**：同一音色的重复出现是段级记录的常态（一段一条），
 * 不去重的话第二章就能被数成「多种」——那是把数据形态错报成了内容。
 */
class VoiceNameSummaryTest {

    private val nameOf: (String) -> String = { id ->
        when (id) {
            "cs" -> "cs"
            "bingtang" -> "冰糖"
            "moli" -> "茉莉"
            "longname1" -> "御姐-慵懒苏"
            else -> id
        }
    }

    @Test
    fun `空列表返回空串`() {
        assertEquals("", summarizeVoiceNames(emptyList(), nameOf))
    }

    @Test
    fun `单个音色直接报名`() {
        assertEquals("cs", summarizeVoiceNames(listOf("cs"), nameOf))
    }

    @Test
    fun `两个仍全列，三种起才显示多种`() {
        assertEquals("cs / 茉莉", summarizeVoiceNames(listOf("cs", "moli"), nameOf))
        assertEquals("多种", summarizeVoiceNames(listOf("cs", "moli", "bingtang"), nameOf))
        assertEquals("多种", summarizeVoiceNames(listOf("cs", "moli", "bingtang", "x", "y"), nameOf))
    }

    @Test
    fun `空白项与重名去重`() {
        // 去重在「是不是多种」之前：同一个音色重复出现（段级音色自然重复）不是多种，
        // 空白项更是无从判断，一律不算
        assertEquals("cs", summarizeVoiceNames(listOf("cs", "", "cs"), nameOf))
        assertEquals("cs / 茉莉", summarizeVoiceNames(listOf("cs", "", "moli", "cs"), nameOf))
        assertEquals("多种", summarizeVoiceNames(listOf("cs", "", "moli", "bingtang", "cs"), nameOf))
    }

    @Test
    fun `长名字截到四字加省略号，两个名字都露脸`() {
        // 真机被反馈过「名字特别长还两个音色」：长名吃满 104dp 徽标宽度，第二个名字被
        // 截没了，看起来就像只有一个音色——每个名字先各自收敛，保证都露脸
        assertEquals(
            "御姐-慵… / 茉莉",
            summarizeVoiceNames(listOf("longname1", "moli"), nameOf),
        )
        // 恰好 4 字（含 4 字）不截，纯短名不受影响
        assertEquals("cs / 茉莉", summarizeVoiceNames(listOf("cs", "moli"), nameOf))
        // 三个起仍收敛为「多种」，与名字长短无关
        assertEquals(
            "多种",
            summarizeVoiceNames(listOf("longname1", "moli", "bingtang"), nameOf),
        )
    }
}
