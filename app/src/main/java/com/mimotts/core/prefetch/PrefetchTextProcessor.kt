package com.mimotts.core.prefetch

import com.mimotts.core.TextPreprocessor
import java.security.MessageDigest

/**
 * 预制书文本处理（纯函数对象）：分段、归一化、LCS 相似度、目录名哈希。
 *
 * 算法原样移植自参考实现（DoBao-TTS），分段规则是命中率的根基，禁止随意调整：
 * - 预制阶段按 `\n` 逐段切分（绝不合并短行）——阅读 App 逐段送出 `speakText`，
 *   「但是」「……」这类短段必须能独立命中；
 * - 查询阶段先做精确归一化等值匹配（HashMap 命中，O(1)），未命中再走
 *   长度过滤后的 LCS 相似度扫描（避免参考实现「全书逐段 LCS」的性能缺陷）。
 */
object PrefetchTextProcessor {

    /** 直接命中阈值：归一化后 LCS 相似度 ≥ 0.95 无需变体匹配 */
    const val SCORE_EXACT = 0.95

    /** 变体匹配阈值：≥ 0.85 时再走变体精确匹配（去空白/去标点/去空白+标点+小写） */
    const val SCORE_VARIANT = 0.85

    /** 全局搜索的最低记录阈值（低于仅忽略；本服务端点无 bookId，恒为全局搜索） */
    const val SCORE_MIN_GLOBAL = 0.6

    /**
     * 按 `\n` 切分正文为段落。
     *
     * 统一 `\r\n`/`\r` 为 `\n` 后切分，trim 每段、过滤空行。
     * **绝不合并短段落**——阅读 App 请求的文本可能只包含短段落（如「但是」「……」），
     * 合并段落会导致缓存查询永远无法命中（参考实现踩过的坑）。
     *
     * 每段先过 [stripUnspokenMarkup]：章节正文里的插图（`<img src="…">`）原本是一整行
     * 标记，不清理就会被当成段落合成送去内容安全审核。
     */
    fun splitTextByNewline(content: String): List<String> {
        if (content.isEmpty()) return emptyList()
        val normalized = content.replace("\r\n", "\n").replace('\r', '\n')
        return normalized.split('\n')
            .map { stripUnspokenMarkup(it).trim() }
            .filter { it.isNotEmpty() }
    }

    /**
     * 剥离「不该念出来」的标记（图片/链接/标签/实体）。
     *
     * 实现收口在 [TextPreprocessor.stripUnspokenMarkup]：实时朗读入口也用同一份，
     * 保证「预制时不合成什么」与「朗读时跳过什么」同一个口径。此处只做转发。
     */
    fun stripUnspokenMarkup(text: String): String = TextPreprocessor.stripUnspokenMarkup(text)

    /**
     * 拼接章节标题与正文（标题固定成为第一段 seg_001，与阅读 App 朗读顺序一致）。
     */
    fun contentWithTitle(chapterTitle: String, content: String): String {
        if (chapterTitle.isBlank()) return content
        return "$chapterTitle\n\n$content"
    }

    /**
     * 文本归一化：去掉全部空白与全角空格，只保留中英文与数字，转小写。
     *
     * 预制侧正文（段首全角空格缩进）与阅读 App 请求文本两侧的噪声
     * 被同一套规则消掉——这是「按行切分能对上」的另一半前提。
     */
    fun normalizeText(text: String): String = text
        .replace(Regex("[\\s\u3000]+"), "")
        .replace(Regex("[^\u4e00-\u9fa5a-zA-Z0-9]"), "")
        .lowercase()

    /** 去空白变体 */
    fun variantNoWhitespace(text: String): String = text.replace(Regex("\\s+"), "")

    /** 去标点变体（只留中英文数字与其间空白） */
    fun variantNoPunctuation(text: String): String = text.replace(Regex("[^\u4e00-\u9fa5a-zA-Z0-9\\s]"), "")

    /** 去空白+标点+小写变体 */
    fun variantStripped(text: String): String = variantNoPunctuation(variantNoWhitespace(text)).lowercase()

    /**
     * 相似度：完全相等 → 1.0；否则 LCS 长度 / 较长文本长度。
     * LCS 为 O(m·n) 动态规划，调用方必须先做长度过滤（见 [lcsUpperBound]）。
     */
    fun calculateMatchScore(t1: String, t2: String): Double {
        if (t1.isEmpty() || t2.isEmpty()) return 0.0
        if (t1 == t2) return 1.0
        return lcsLength(t1, t2).toDouble() / maxOf(t1.length, t2.length)
    }

    /**
     * LCS 可得分数的上界：LCS ≤ 较短文本长度，故 score ≤ min/max。
     * 相似度扫描前先用它做 O(1) 剪枝，避免全书逐段跑 DP。
     */
    fun lcsUpperBoundScore(t1: String, t2: String): Double {
        if (t1.isEmpty() || t2.isEmpty()) return 0.0
        return minOf(t1.length, t2.length).toDouble() / maxOf(t1.length, t2.length)
    }

    /** 最长公共子序列长度（两行滚动数组，O(m·n) 时间 / O(n) 空间） */
    fun lcsLength(a: String, b: String): Int {
        if (a.isEmpty() || b.isEmpty()) return 0
        val prev = IntArray(b.length + 1)
        val curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            val ca = a[i - 1]
            for (j in 1..b.length) {
                curr[j] = if (ca == b[j - 1]) {
                    prev[j - 1] + 1
                } else {
                    maxOf(prev[j], curr[j - 1])
                }
            }
            System.arraycopy(curr, 1, prev, 1, b.length)
        }
        return prev[b.length]
    }

    /** 段落序号 → segmentId（`seg_` + 3 位零填充） */
    fun segmentId(index: Int): String = "seg_" + (index + 1).toString().padStart(3, '0')

    /**
     * 目录名安全化：md5 前 16 位十六进制（小写）。
     *
     * 规避书名/章节 URL 中的非法字符与超长路径；对已是 16 位 hex 的输入幂等。
     */
    fun safeDirName(name: String): String {
        if (name.isEmpty()) return "unknown"
        if (SAFE_HASH_REGEX.matches(name)) return name.lowercase()
        val digest = MessageDigest.getInstance("MD5")
            .digest(name.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.substring(0, 16)
    }

    private val SAFE_HASH_REGEX = Regex("^[a-fA-F0-9]{16}$")
}
