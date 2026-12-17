package com.mimotts.core

import java.util.concurrent.ConcurrentHashMap

/**
 * 维护按 voiceId 区分的段落历史，用于克隆音色合成时提供上下文。
 *
 * - FIFO 滚动：超过 [maxParagraphs] 段时丢弃最早的
 * - 时间衰减：距当前超过 [historyTtlMillis] 的历史不再返回，跨场景/跳章的旧上下文自动失效
 * - 去重：与最近一次记录相同的文本跳过，避免重听同一段产生重复上下文
 * - 尾部截断：单段超过 [maxCharsPerParagraph] 字符时，从段尾向前按句子边界截断，
 *   保留语义完整且最接近当前段的部分（对情绪衔接最关键）
 */
class ParagraphHistory(
    private val maxParagraphs: Int = 3,
    private val maxCharsPerParagraph: Int = 200,
    private val historyTtlMillis: Long = 10 * 60 * 1000L,
    private val nowMillis: () -> Long = System::currentTimeMillis
) {

    private data class Entry(val text: String, val timestamp: Long)

    private val store = ConcurrentHashMap<String, MutableList<Entry>>()

    fun record(voiceId: String, text: String) {
        val truncated = truncate(text)
        val list = store.getOrPut(voiceId) { mutableListOf() }
        synchronized(list) {
            if (list.isNotEmpty() && list.last().text == truncated) return
            list.add(Entry(truncated, nowMillis()))
            while (list.size > maxParagraphs) {
                list.removeAt(0)
            }
        }
    }

    fun getHistory(voiceId: String): List<String> {
        val list = store[voiceId] ?: return emptyList()
        val now = nowMillis()
        return synchronized(list) {
            list.filter { now - it.timestamp <= historyTtlMillis }.map { it.text }
        }
    }

    private fun truncate(text: String): String {
        if (text.length <= maxCharsPerParagraph) return text
        val maxKeep = maxCharsPerParagraph - 1
        val windowStart = text.length - maxKeep
        // 在段尾窗口内从后往前找最后一个句子边界，保留其后的完整句
        var boundary = -1
        for (i in text.length - 2 downTo windowStart) {
            if (text[i] in SENTENCE_ENDS) {
                boundary = i
                break
            }
        }
        val start = if (boundary >= 0) boundary + 1 else windowStart
        return "…" + text.substring(start)
    }

    private companion object {
        val SENTENCE_ENDS = setOf('。', '！', '？', '…', '.', '!', '?', '”', '』', '」')
    }
}
