package com.mimotts.core.prefetch

/**
 * 预制书存储占用预估（纯函数，无 Android 依赖，可直接 JVM 单测）。
 *
 * 为什么需要它：预制是「一段一次请求、整本动辄数百 MB」的长跑。开始前如果只看到
 * 「多少章」和耗时，用户无法判断手机剩余空间够不够——真机上常见的结果是跑到一半
 * 因磁盘写满暂停，还得回头清理。这里只回答「还要新占多少」：已完整预制的章跳过，
 * 半成品章按剩余段数折算，和新任务实际会合成的内容一致。
 *
 * 为什么用「章数 × 每章 3000 字」：开始前还没有取正文，拿不到真实字数；[PrefetchEta]
 * 的耗时预估同样使用 [PrefetchEta.DEFAULT_CHARS_PER_CHAPTER]，两处保持同一套口径。
 */
object PrefetchStorageEstimate {

    /**
     * 每字约 3.6 KB 的保守估算。
     *
     * 音频固定为 128 kbps MP3（[com.mimotts.core.AudioConverter]）= 16,000 字节/秒；
     * 中文 TTS 约 4.5 字/秒 → 16,000 / 4.5 ≈ 3,556 字节/字。向上取整到 3,600，
     * 顺带覆盖 index.json（content 与 segment.text 各存一份正文，约 6 字节/字）以及
     * MP3 的 ID3/容器开销。预制音频的编码参数不随设备变化，所以这是稳定量级。
     */
    const val DEFAULT_BYTES_PER_CHAR = 3_600L

    /**
     * 按「等效章数」估算字节数。
     *
     * @param chapterUnits 等效章数：完整待预制章 = 1，半成品章按剩余段数比例（见
     * [com.mimotts.ui.book.pendingStorageChapterUnits]）
     * @param bytesPerChar 每字字节数，默认 [DEFAULT_BYTES_PER_CHAR]
     * @param charsPerChapter 每章估算字数，默认沿用 [PrefetchEta.DEFAULT_CHARS_PER_CHAPTER]
     * @return 字节数；非正输入返回 0，不编负数
     */
    fun estimateBytes(
        chapterUnits: Double,
        bytesPerChar: Long = DEFAULT_BYTES_PER_CHAR,
        charsPerChapter: Int = PrefetchEta.DEFAULT_CHARS_PER_CHAPTER,
    ): Long {
        if (chapterUnits <= 0 || bytesPerChar <= 0 || charsPerChapter <= 0) return 0
        return (chapterUnits * charsPerChapter * bytesPerChar).toLong()
    }
}
