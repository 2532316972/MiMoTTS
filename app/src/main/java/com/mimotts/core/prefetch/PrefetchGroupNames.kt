package com.mimotts.core.prefetch

/**
 * 阅读书架分组的**编号 ↔ 名字**映射（纯函数，无 Android 依赖，便于单测）。
 *
 * ## 为什么只能「本地命名」
 *
 * 阅读的 `Book.group` 是一个**位掩码**：第 n 位为 1 表示这本书在第 n 号分组里，
 * 一本书可以同时属于多个分组（值为 `1|2 = 3` 时属于 1 号与 2 号）。
 *
 * 编号拿得到，**分组名拿不到**——阅读的 Web 服务路由清单里没有任何一条读
 * `book_groups` 表的接口（实测 `/getBookGroup`、`/getBookGroups`、`/getGroups`、
 * `/getCategory` 等 20 个候选路径全部落进静态资源兜底，返回 `web/getBookGroup`
 * 这样的字符串；上游最新版 `KtorServer.kt` 与阅读自带 Vue 前端的 bundle 里
 * 同样零命中）。分组名只存在于手机本地的 Room 数据库。
 *
 * 因此这里让用户**给编号起一次名**，存进 DataStore 长期生效：一次配置之后，
 * 书架就能按分类筛选了。
 */
internal object PrefetchGroupNames {

    /** 位掩码里最多考虑的分组位（Long 有 63 个可用位，阅读实际只用低几位） */
    const val MAX_GROUP_BITS = 62

    /** 未命名分组在界面上的占位名：`分类 1`、`分类 2`…（编号从 1 起，符合直觉） */
    fun defaultLabel(bitIndex: Int): String = "分类 ${bitIndex + 1}"

    /**
     * 把位掩码拆成升序的**位下标**列表。
     *
     * 用位下标（0、1、2…）而不是 `groupId` 数值（1、2、4…）作为键：阅读的
     * `BookGroupDao.getUnusedId()` 取的就是「第一个为 0 的位」，位位置是稳定的，
     * 而显示给用户的 `分类 N` 直接由下标 + 1 得到。
     *
     * 负数（阅读内置虚拟分组 `IdAll = -1` 等）不参与：它们不是用户建的分类。
     */
    fun bitIndices(mask: Long): List<Int> {
        if (mask <= 0L) return emptyList()
        val result = mutableListOf<Int>()
        for (bit in 0..MAX_GROUP_BITS) {
            if (mask and (1L shl bit) != 0L) result += bit
        }
        return result
    }

    /** 某个分组的显示名：用户命名过就用名字，否则退回 `分类 N` */
    fun labelOf(bitIndex: Int, names: Map<Int, String>): String =
        names[bitIndex]?.takeIf { it.isNotBlank() } ?: defaultLabel(bitIndex)

    /** 一本书的分组显示名列表（按位下标升序）；不属于任何分组时返回空列表 */
    fun labelsOf(mask: Long, names: Map<Int, String>): List<String> =
        bitIndices(mask).map { labelOf(it, names) }

    /**
     * 把「编号=名字」映射序列化成一行字符串（DataStore 只能存字符串）。
     *
     * 格式：`下标:名字`，多条用换行分隔。名字里的换行会被压成空格——换行是分隔符，
     * 允许它出现会让整份映射解析错位。名字里的冒号安全：只按**第一个**冒号切分。
     */
    fun serialize(names: Map<Int, String>): String =
        names.entries
            .filter { it.value.isNotBlank() }
            .sortedBy { it.key }
            .joinToString("\n") { "${it.key}:${it.value.replace('\n', ' ').trim()}" }

    /** 反序列化；坏行（没有冒号 / 下标非数字）逐行丢弃，不让一行坏数据毁掉整份映射 */
    fun deserialize(raw: String): Map<Int, String> {
        if (raw.isBlank()) return emptyMap()
        val result = mutableMapOf<Int, String>()
        raw.lineSequence().forEach { line ->
            val separator = line.indexOf(':')
            if (separator <= 0) return@forEach
            val index = line.substring(0, separator).trim().toIntOrNull() ?: return@forEach
            val name = line.substring(separator + 1).trim()
            if (index in 0..MAX_GROUP_BITS && name.isNotEmpty()) result[index] = name
        }
        return result
    }
}
