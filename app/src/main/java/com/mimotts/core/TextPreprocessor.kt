package com.mimotts.core

/**
 * 文本预处理模块（深 module）：风格标签注入 + 用户内容构建 + 朗读前文本清洗。
 *
 * 全部为纯函数，无 I/O 依赖，易于单元测试和复用。
 * 从 [MiMoApiClient] 中提取，消除 HTTP module 与业务逻辑的耦合。
 */
object TextPreprocessor {

    /**
     * 剥离「不该念出来」的标记：data URI、HTML 标签（含 `<img src="…">`）、裸 URL、HTML 实体。
     *
     * 正文来自阅读 Web 服务的章节原文，插图段原样是 `<img src="https://…">`，有的书源
     * 还内嵌 `data:image/jpeg;base64,…`（几十 KB）。这些行不是自然语言：
     * - 送去合成会被服务端内容安全审核拒绝（HTTP 200 + `finish_reason=content_filter`、
     *   无 audio 字段，见 [MiMoApiClient]），该段永远合成不出来；
     * - 就算合成成功，音频也是把网址逐字念出来。
     *
     * 预制分段（`PrefetchTextProcessor.splitTextByNewline`）与实时朗读入口
     * （[ParagraphSynthesizer]、`ParagraphAudioResponder.silenceIfBlank`、系统 TTS）共用本函数，
     * 保证「预制时不合成什么」与「朗读时跳过什么」永远同一个口径。
     */
    fun stripUnspokenMarkup(text: String): String {
        if (text.isEmpty()) return text
        // data URI 可能在标签内长达几十 KB，必须先削掉，否则标签正则要吞整串 base64
        return UNSPOKEN_REGEXES.fold(text) { acc, regex -> acc.replace(regex, "") }
    }

    /**
     * 朗读前的有效文本：剥离标记后再 trim。
     *
     * 为空说明该段只有图片/链接/标记，**不是合成失败**，按空文本语义处理
     * （HTTP 返回裸静音、系统 TTS 回短静音、预制分段直接丢弃）。
     */
    fun spokeableText(text: String): String = stripUnspokenMarkup(text).trim()

    /**
     * 与 [spokeableText] 完全同源的结果，额外带回「清洗后每个字符在原文中的下标」与原文长度。
     *
     * 系统 TTS 的逐字区间需要在这两套字符坐标之间换算：音频念的是清洗后的文本，
     * 客户端手里的却是原文（含 `<img src="…">`、裸链接等被删掉的标记）。
     * 只有下标映射能让区间自然跳过标记，而不是按原文长度均分导致整体错位。
     *
     * [origins] 严格递增（每个保留字符唯一对应原文位置），[text] 恒等于
     * `spokeableText(原文)`——由 `TextPreprocessorTest` 锁定，不许两套实现漂移。
     */
    class SpokenText(
        val text: String,
        val origins: IntArray,
        /** 原文字符数（区间上界；清洗后的最后一段到此为止） */
        val sourceLength: Int,
    )

    /** [spokeableText] 的带下标版本（空文本返回空结果） */
    fun spokeableTextWithOrigins(text: String): SpokenText {
        if (text.isEmpty()) return SpokenText("", IntArray(0), 0)

        var chars = text
        var origins = IntArray(text.length) { it }
        for (regex in UNSPOKEN_REGEXES) {
            val kept = StringBuilder(chars.length)
            val keptOrigins = ArrayList<Int>(chars.length)
            var last = 0
            for (match in regex.findAll(chars)) {
                for (index in last until match.range.first) {
                    kept.append(chars[index])
                    keptOrigins.add(origins[index])
                }
                last = match.range.last + 1
            }
            for (index in last until chars.length) {
                kept.append(chars[index])
                keptOrigins.add(origins[index])
            }
            chars = kept.toString()
            origins = keptOrigins.toIntArray()
            if (chars.isEmpty()) return SpokenText("", IntArray(0), text.length)
        }

        // trim：与 String.trim() 同为 Unicode 空白判定
        var start = 0
        var end = chars.length
        while (start < end && chars[start].isWhitespace()) start++
        while (end > start && chars[end - 1].isWhitespace()) end--
        return SpokenText(chars.substring(start, end), origins.copyOfRange(start, end), text.length)
    }

    sealed interface TagApplyResult {
        data class Tagged(val text: String) : TagApplyResult
        data object SingingNotSupported : TagApplyResult
    }

    /**
     * 构造通用 user.content（预置音色与克隆音色共用）。
     *
     * - [styleInstruction] 为 null 或空白时为空串
     * - [historyParagraphs] 非空时拼接到指令末尾，作为对话历史上下文
     */
    fun buildUserContent(
        styleInstruction: String?,
        historyParagraphs: List<String>
    ): String {
        val instruction = styleInstruction?.takeIf { it.isNotBlank() } ?: ""
        if (historyParagraphs.isEmpty()) return instruction

        val historyBlock = historyParagraphs.mapIndexed { index, text ->
            "【${index + 1}】$text"
        }.joinToString("\n")

        val base = if (instruction.isEmpty()) "" else "$instruction\n\n"
        return base +
            "以下为已朗读过的历史段落，仅用于情绪与语气衔接参考，" +
            "请勿复述或朗读其中的任何内容，只朗读最后提供的那一段目标文本：\n\n" +
            historyBlock
    }

    /**
     * 构造克隆音色合成的 user.content。
     */
    fun buildCloneUserContent(
        styleInstruction: String?,
        historyParagraphs: List<String>
    ): String = buildUserContent(
        styleInstruction = styleInstruction,
        historyParagraphs = historyParagraphs
    )

    /**
     * 应用全局风格标签到目标文本，并校验唱歌标签限制。
     *
     * - [globalTag] 为空时不注入；未以括号开头时自动补全半角括号
     * - 文本开头已是标签起始符时不注入
     * - 最终文本开头为唱歌标签时返回 [TagApplyResult.SingingNotSupported]
     */
    fun applyStyleTag(
        rawText: String,
        globalTag: String = ""
    ): TagApplyResult {
        val tag = globalTag.trim()
        val finalText = when {
            tag.isEmpty() -> rawText
            startsWithTagOpener(rawText) -> rawText
            else -> {
                val normalized = if (startsWithTagOpener(tag)) tag else "($tag)"
                normalized + rawText
            }
        }
        return if (isSingingTag(finalText)) {
            TagApplyResult.SingingNotSupported
        } else {
            TagApplyResult.Tagged(finalText)
        }
    }

    private fun startsWithTagOpener(text: String): Boolean {
        return text.trimStart().firstOrNull() in setOf('(', '（', '[')
    }

    private fun isSingingTag(text: String): Boolean {
        val trimmed = text.trimStart()
        val opener = trimmed.firstOrNull() ?: return false
        val closer = when (opener) {
            '(' -> ')'
            '（' -> '）'
            '[' -> ']'
            else -> return false
        }
        val closeIndex = trimmed.indexOf(closer)
        if (closeIndex <= 0) return false
        val tokens = trimmed.substring(1, closeIndex)
            .split(Regex("[\\s,，、;；]+"))
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
        return tokens.any { it in SINGING_MARKERS }
    }

    private val SINGING_MARKERS = setOf("唱歌", "sing", "singing")

    /** 裸 data URI（含标签属性里的）：吃到空白/引号/尖括号为止，避免逐字符回溯 */
    private val DATA_URI_REGEX = Regex("data:[^\\s\"'<>]+", RegexOption.IGNORE_CASE)

    /** HTML/XML 标签：`<` 后必须是字母或 `/`，否则不当作标签（正文里的「1 < 2」不能误删） */
    private val HTML_TAG_REGEX = Regex("</?[a-zA-Z][^<>]*>")

    /** 裸链接（图片地址、引用出处），不属于正文朗读内容 */
    private val URL_REGEX = Regex("(?:https?|ftp)://[^\\s\"'<>]*", RegexOption.IGNORE_CASE)

    /** HTML 实体：`&nbsp;`/`&amp;`/`&#12288;` */
    private val HTML_ENTITY_REGEX = Regex("&(?:[a-zA-Z]+|#\\d+|#[xX][0-9a-fA-F]+);")

    /**
     * 剥离顺序即数组顺序：data URI 必须先于标签正则（见 [stripUnspokenMarkup]）。
     * [stripUnspokenMarkup] 与 [spokeableTextWithOrigins] 共用这一份顺序，禁止各自维护。
     */
    private val UNSPOKEN_REGEXES = arrayOf(DATA_URI_REGEX, HTML_TAG_REGEX, URL_REGEX, HTML_ENTITY_REGEX)
}
