package com.mimotts.core.prefetch

import java.util.Locale

/**
 * 预制耗时估算（纯函数 + 一个计量器，无 Android 依赖，可直接 JVM 单测）。
 *
 * 为什么需要它：预制是「一段一次请求、服务端串行」的长跑，整本动辄数小时，而界面上
 * 原本只有「12/50 章」这种相对进度——用户看到的就是「怎么这么慢、还要多久」，没有任何
 * 时间参照。这里把**实测速率**（每合成一个字要花多少墙钟秒）与剩余工作量相乘给出估算。
 *
 * 为什么用「秒/字」而不是「秒/段」：段长差异极大（一句话的对话段 vs 上百字的描写段），
 * 而合成耗时与输出音频长度成正比，音频长度又基本正比于字数。字数才是稳定的自变量。
 */
object PrefetchEta {

    /**
     * 还没有任何实测样本时的默认速率（秒/字）。
     *
     * 依据（见 AGENTS「实测耗时模型」）：中文 TTS 音频约 4.5 字/秒，MiMo 合成约
     * 0.27 秒/秒音频 → 0.06 秒/字；再叠加每段 0.5–1.3 秒的请求固定开销
     * （一段约 40 字 → 每字再摊 0.015–0.03 秒），合计约 0.08 秒/字。
     * 只用于「任务还没跑过」的第一印象估算，跑起来后立刻被实测值取代。
     */
    const val DEFAULT_SECONDS_PER_CHAR = 0.08

    /** 还没取到正文的章节按多少字估：网文单章普遍 2000–4000 字，取中位数 */
    const val DEFAULT_CHARS_PER_CHAPTER = 3_000

    /** 已知段数的章节，按每段多少字估：正文按换行分段，段长普遍 20–60 字 */
    const val DEFAULT_CHARS_PER_SEGMENT = 40

    /** 样本字数下限：一两段的样本抖动极大（有时 3 秒、有时 60 秒），宁可先不给估算 */
    const val MIN_SAMPLE_CHARS = 200L

    /**
     * 实测速率计量器：累计「已合成字数 / 实际耗时」，给出秒/字。
     *
     * 只记**成功**的段落：失败段常常几毫秒就返回（没有音频生成），算进去会把速率
     * 拉低、估出过于乐观的剩余时间。
     */
    class Meter {
        private var chars = 0L
        private var millis = 0L

        /** 换任务时清零（不同书/不同音色的速率不该混算） */
        fun reset() {
            chars = 0
            millis = 0
        }

        /**
         * 记一段：`chars` = 该段字数，`millis` = 该段墙钟耗时（含请求固定开销与让位等待）。
         *
         * 耗时偏大只会让估算更保守（宁可说「约 2 小时」而实际 1.5 小时），不会骗人说快。
         */
        fun record(chars: Int, millis: Long) {
            if (chars <= 0 || millis <= 0) return
            this.chars += chars
            this.millis += millis
        }

        /** 秒/字；样本不足时返回 null（调用方回退到上一次已知速率或默认值） */
        fun secondsPerChar(): Double? {
            if (chars < MIN_SAMPLE_CHARS || millis <= 0) return null
            return millis / 1000.0 / chars
        }
    }

    /**
     * 任务剩余耗时（毫秒）。
     *
     * 剩余工作量按章节累加：已取到正文的章节（`totalSegments > 0`）用「剩余段数 × 每段字数」，
     * 还没取正文的章节用 [DEFAULT_CHARS_PER_CHAPTER] 估——取正文要联网，不能为了让估算
     * 精确而提前把整本正文拉一遍。
     *
     * @param secondsPerChar 实测速率（[Meter.secondsPerChar] 或 [DEFAULT_SECONDS_PER_CHAR]）
     */
    fun remainingMillis(task: PrefetchTask, secondsPerChar: Double): Long {
        if (secondsPerChar <= 0) return 0
        var chars = 0L
        for (chapter in task.chapters) {
            if (chapter.status == PrefetchChapterStatus.COMPLETED) continue
            chars += if (chapter.totalSegments > 0) {
                val remainingSegments = (chapter.totalSegments - chapter.completedSegments).coerceAtLeast(0)
                remainingSegments.toLong() * DEFAULT_CHARS_PER_SEGMENT
            } else {
                DEFAULT_CHARS_PER_CHAPTER.toLong()
            }
        }
        return (chars * secondsPerChar * 1000).toLong()
    }

    /**
     * 中文可读时长（任务条、确认弹窗、通知三处共用，唯一真相源）。
     *
     * 只给量级，不装精度：估算本身是粗的，写「约 2 小时」比「约 1 小时 47 分」诚实——
     * 后者会诱使用户拿秒表对。
     *
     * @return null = 没有估算（null / 非正数）
     */
    fun formatDuration(millis: Long?): String? {
        if (millis == null || millis <= 0) return null
        val minutes = millis / 60_000.0
        return when {
            minutes < 1 -> "不到 1 分钟"
            minutes < 60 -> "约 ${Math.round(minutes)} 分钟"
            else -> {
                val hours = minutes / 60
                if (hours < 10) "约 ${String.format(Locale.ROOT, "%.1f", hours)} 小时"
                else "约 ${Math.round(hours)} 小时"
            }
        }
    }

    /**
     * 未开工时的整批预估（「确认开始大批量预制」弹窗用）：只知道章数，按每章默认字数算。
     *
     * @param chapterCount 用户勾选的章数
     */
    fun estimateMillis(
        chapterCount: Int,
        secondsPerChar: Double,
        charsPerChapter: Int = DEFAULT_CHARS_PER_CHAPTER,
    ): Long {
        if (chapterCount <= 0 || secondsPerChar <= 0) return 0
        return (chapterCount.toLong() * charsPerChapter * secondsPerChar * 1000).toLong()
    }
}
