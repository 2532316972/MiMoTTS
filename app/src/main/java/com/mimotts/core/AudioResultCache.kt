package com.mimotts.core

/**
 * 合成结果短期去重缓存（LRU + TTL + 总字节上限）。
 *
 * 为什么需要它：阅读 App 的音频缓存键里带语速（`md5(url-|-speed-|-text)`），
 * 语速一变整章 + 预下载章节的缓存全部失效并立刻重下；而语速是本地 Sonic 变速，
 * **不在发给 MiMo 的请求体里**——也就是说重下的是一批「请求体完全相同」的段落。
 * 没有短期缓存时，这批请求会一段不落地重新走一遍 7 秒级的推理。
 *
 * 键是「请求体指纹」（[MiMoApiClient] 里 model/messages/audio/format/stream 全量摘要），
 * 指纹相同 ⇔ 会得到同一份音频，所以缓存不会改变听感。
 *
 * 这不是「结果永久缓存」：容量按条目数与总字节双上限，超时即失效，
 * 且不跨进程存活（进程重启即空）。
 */
class AudioResultCache(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
    private val ttlMillis: Long = DEFAULT_TTL_MS,
    private val now: () -> Long = System::currentTimeMillis,
) {

    private data class Entry(val bytes: ByteArray, val createdAt: Long)

    /** accessOrder=true：迭代顺序即「最久未使用 → 最近使用」，用于 LRU 淘汰 */
    private val map = LinkedHashMap<String, Entry>(32, 0.75f, true)
    private var totalBytes = 0L

    /** 命中返回音频字节；过期或未命中返回 null */
    @Synchronized
    fun get(key: String): ByteArray? {
        val entry = map[key] ?: return null
        if (now() - entry.createdAt > ttlMillis) {
            remove(key)
            return null
        }
        return entry.bytes
    }

    @Synchronized
    fun put(key: String, bytes: ByteArray) {
        dropExpired()
        remove(key)
        map[key] = Entry(bytes, now())
        totalBytes += bytes.size
        trim()
    }

    @Synchronized
    fun clear() {
        map.clear()
        totalBytes = 0L
    }

    /** 当前条目数（测试与日志用） */
    @Synchronized
    fun size(): Int = map.size

    /** 当前占用字节数（测试与日志用） */
    @Synchronized
    fun bytes(): Long = totalBytes

    private fun dropExpired() {
        val expired = map.entries.filter { now() - it.value.createdAt > ttlMillis }.map { it.key }
        expired.forEach { remove(it) }
    }

    private fun trim() {
        while (map.size > maxEntries || totalBytes > maxBytes) {
            val eldest = map.entries.firstOrNull() ?: return
            // 单条就超过字节上限时不能继续循环（remove 后仍超限）
            if (map.size <= 1) return
            remove(eldest.key)
        }
    }

    private fun remove(key: String) {
        map.remove(key)?.let { totalBytes -= it.bytes.size }
        if (totalBytes < 0) totalBytes = 0
    }

    companion object {
        /** 约 24 段正文：覆盖「重听上一段 / 语速变更后回补」的量级 */
        const val DEFAULT_MAX_ENTRIES = 24

        /** 12 MB：前台服务的稳妥上限（24kHz/16bit 单声道 ≈ 48 KB/秒音频，约 4 分钟音频） */
        const val DEFAULT_MAX_BYTES = 12L * 1024 * 1024

        /** 10 分钟：与阅读 App 的缓存清理周期同量级，超过这个时间的重听本就该重新合成 */
        const val DEFAULT_TTL_MS = 10 * 60 * 1000L
    }
}
