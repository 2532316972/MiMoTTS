package com.mimotts.ui.book

import com.mimotts.core.prefetch.PrefetchVoiceDefaults
import com.mimotts.data.VoiceClone
import com.mimotts.data.presetVoices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 预制音色选择弹窗的契约（[resolvePrefetchVoice] / [buildVoiceOptions] / [voiceGroupTabOf]）
 * 与「换音色后旧章节怎么处置」的三个纯函数（[staleVoiceChapterIds] / [selectedStaleVoiceIds] / [prefetchVoiceSummary]）。
 *
 * 缺陷背景（一）：旧弹窗有「跟随应用音色」项，且勾选判据对跟随项用 `savedVoice.isBlank()`、
 * 对具体音色用 `option.id == effectiveVoice`，而 `effectiveVoice` 正是空白时的解析结果，
 * 于是「跟随应用」与其跟随目标**同时打勾**——用户无法判断当前到底选了哪个。
 * 同时列表用无 key 的 `remember` 缓存 options 并直接读 `clones.value`，
 * 克隆音色异步加载完成后永不进列表，且与预置音色混在一处无法区分。
 *
 * 缺陷背景（二，真机 bug）：弹窗把空白设置展示成默认音色「冰糖」，而请求侧
 * `PrefetchBookManager.effectiveVoice()` 却回退到应用内选中音色（用户当时是自建克隆）——
 * 窗口显示冰糖、实际发的是克隆。因此默认值统一由 [PrefetchVoiceDefaults] 提供，
 * 界面与核心解析必须同源（见「界面默认音色与核心解析同源」）。
 *
 * 锁定语义：
 * - 去掉「跟随应用」项，恒有且只有一项命中 [resolvePrefetchVoice] 的结果；
 * - 预置 / 克隆用「分组标签」切换（[VoiceGroupTab]），[voiceGroupTabOf] 决定打开时停在哪一组；
 * - 设置项为空（首次使用 / 旧用户）时默认落到「冰糖」，且不写盘。
 */
class PrefetchVoiceOptionsTest {

    private fun clone(id: String, name: String, builtIn: Boolean = false) =
        VoiceClone(id = id, name = name, audioPath = "", mimeType = "", builtIn = builtIn)

    // ---- resolvePrefetchVoice ----

    @Test
    fun `设置项为空时默认冰糖`() {
        assertEquals(PREFETCH_DEFAULT_VOICE_ID, resolvePrefetchVoice(""))
    }

    /**
     * 回归（真机 bug）：界面显示的默认音色必须就是核心 [PrefetchVoiceDefaults] 解析出的
     * 生效音色。两处各写一份默认值，就会出现「窗口显示冰糖、请求发的是别的音色」。
     */
    @Test
    fun `界面默认音色与核心解析同源`() {
        assertEquals(PrefetchVoiceDefaults.resolvedVoiceId, resolvePrefetchVoice(""))
        assertEquals(PrefetchVoiceDefaults.VOICE_ID, PREFETCH_DEFAULT_VOICE_ID)
    }

    @Test
    fun `默认音色是预置音色中的一项`() {
        assertTrue(
            "默认音色必须在预置音色里，否则弹窗没有任何一项会被勾选",
            presetVoices.any { it.id == resolvePrefetchVoice("") }
        )
    }

    @Test
    fun `设置项非空时原样返回 不再解析跟随目标`() {
        assertEquals("克隆A", resolvePrefetchVoice("克隆A"))
        assertEquals("茉莉", resolvePrefetchVoice("茉莉"))
    }

    @Test
    fun `只有空白才落到默认 已选过具体音色的存量为空则不覆盖`() {
        assertEquals("Mia", resolvePrefetchVoice("Mia"))
        assertEquals(PREFETCH_DEFAULT_VOICE_ID, resolvePrefetchVoice(""))
    }

    // ---- buildVoiceOptions：分组标签 ----

    @Test
    fun `两个标签的标题是预置音色与克隆音色`() {
        assertEquals(listOf("预置音色", "克隆音色"), VoiceGroupTab.values().map { it.title })
    }

    @Test
    fun `预置标签覆盖全部预置音色且顺序不变`() {
        val options = buildVoiceOptions(VoiceGroupTab.PRESET, listOf(clone("c1", "自建")))
        assertEquals(presetVoices.map { it.id }, options.map { it.id })
        assertEquals(presetVoices.map { it.displayName }, options.map { it.name })
    }

    @Test
    fun `预置标签不含克隆音色`() {
        val options = buildVoiceOptions(VoiceGroupTab.PRESET, listOf(clone("c1", "自建")))
        assertFalse(options.any { it.id == "c1" })
    }

    @Test
    fun `克隆标签只含克隆音色 内置音色副标题区分`() {
        val options = buildVoiceOptions(
            VoiceGroupTab.CLONE,
            listOf(clone("c1", "自建音色"), clone("builtin-yujie", "御姐", builtIn = true))
        )
        assertEquals(listOf("c1", "builtin-yujie"), options.map { it.id })
        assertEquals(listOf("克隆音色", "内置音色"), options.map { it.subtitle })
    }

    @Test
    fun `无克隆音色时克隆标签为空列表`() {
        assertEquals(emptyList<VoiceOption>(), buildVoiceOptions(VoiceGroupTab.CLONE, emptyList()))
    }

    /** 旧弹窗的「双勾」根因：列表里曾有一个 id 为空的跟随项参与判选 */
    @Test
    fun `两个标签下都不含跟随应用项 没有空id选项`() {
        val clones = listOf(clone("c1", "我的音色"))
        val allIds = VoiceGroupTab.values().flatMap { buildVoiceOptions(it, clones) }.map { it.id }
        assertFalse("空 id 是旧「跟随应用音色」项的标志，应已移除", allIds.any { it.isBlank() })
        assertEquals("选项 id 不应重复", allIds.size, allIds.toSet().size)
    }

    /** 弹窗恒有且只有一项打勾（判据 `option.id == resolvePrefetchVoice(saved)`） */
    @Test
    fun `任意设置值下恒有且只有一项被勾选`() {
        val clones = listOf(clone("c1", "我的音色"))
        val allOptions = VoiceGroupTab.values().flatMap { buildVoiceOptions(it, clones) }
        val cases = listOf("", PREFETCH_DEFAULT_VOICE_ID, "茉莉", "c1")
        cases.forEach { saved ->
            val effective = resolvePrefetchVoice(saved)
            val checked = allOptions.filter { it.id == effective }
            assertEquals("saved=$saved 时应恰好命中一项", 1, checked.size)
        }
    }

    // ---- voiceGroupTabOf：打开时停在哪一组 ----

    @Test
    fun `预置音色归到预置标签`() {
        assertEquals(VoiceGroupTab.PRESET, voiceGroupTabOf("冰糖", listOf(clone("c1", "自建"))))
    }

    @Test
    fun `克隆音色归到克隆标签`() {
        assertEquals(VoiceGroupTab.CLONE, voiceGroupTabOf("c1", listOf(clone("c1", "自建"))))
    }

    /** 克隆音色被删除后，已存设置不能把弹窗留在一个空的克隆标签里 */
    @Test
    fun `设置指向已删除的克隆音色时退回预置标签`() {
        assertEquals(VoiceGroupTab.PRESET, voiceGroupTabOf("c1", emptyList()))
    }

    @Test
    fun `默认音色落在预置标签`() {
        assertEquals(
            VoiceGroupTab.PRESET,
            voiceGroupTabOf(resolvePrefetchVoice(""), listOf(clone("c1", "自建")))
        )
    }

    /** 用户改过之后必须记住用户的选择，而不是退回默认 */
    @Test
    fun `用户选择的克隆音色被记住 且能在其标签下勾出`() {
        val clones = listOf(clone("c1", "我的音色"))
        val effective = resolvePrefetchVoice("c1")
        assertEquals("c1", effective)
        assertTrue(buildVoiceOptions(VoiceGroupTab.CLONE, clones).any { it.id == effective })
        assertEquals(VoiceGroupTab.CLONE, voiceGroupTabOf(effective, clones))
    }

    // ---- staleVoiceChapterIds：换音色后哪些章是「旧音色」 ----

    /**
     * 用户换音色后，盘上固化了旧音色的章节必须被识别出来——它们照旧会被查表回退
     * 命中播放（不会闷掉），因此既不能算「没预制」，也不该被默默删掉重做。
     */
    @Test
    fun `固化了其他音色的已预制章算旧音色章`() {
        val completed = setOf("c1", "c2", "c3")
        val voices = mapOf("c1" to "冰糖", "c2" to "茉莉", "c3" to "茉莉")
        assertEquals(setOf("c1"), staleVoiceChapterIds(completed, voices, effectiveVoice = "茉莉"))
    }

    @Test
    fun `全部章节音色一致时没有旧音色章`() {
        val completed = setOf("c1", "c2")
        val voices = mapOf("c1" to "茉莉", "c2" to "茉莉")
        assertTrue(staleVoiceChapterIds(completed, voices, effectiveVoice = "茉莉").isEmpty())
    }

    /** 音色未知（旧索引缺 voiceId）不算旧音色：无从判断就不打扰用户 */
    @Test
    fun `音色缺失的章节不算旧音色章`() {
        val completed = setOf("c1", "c2")
        val voices = mapOf("c1" to "", "c2" to "茉莉")
        assertEquals(
            emptySet<String>(),
            staleVoiceChapterIds(completed, voices, effectiveVoice = "茉莉")
        )
        // 索引里根本没有这一章（例如音色未落盘的旧数据）同样不算
        assertEquals(
            emptySet<String>(),
            staleVoiceChapterIds(setOf("c9"), emptyMap(), effectiveVoice = "茉莉")
        )
    }

    /** 没预制完的章不在 [completedIds] 里，不该被当成「旧音色章」去问用户 */
    @Test
    fun `未完成章节不参与旧音色判定`() {
        val voices = mapOf("c1" to "冰糖", "c2" to "冰糖")
        assertEquals(
            setOf("c1"),
            staleVoiceChapterIds(completedIds = setOf("c1"), chapterVoices = voices, effectiveVoice = "茉莉")
        )
    }

    // ---- selectedStaleVoiceIds：弹窗判定只按勾选章 ----

    /** 真机 bug 回归：全书有旧音色章，但勾选章没有 → 不该弹「有旧音色的章节」 */
    @Test
    fun `整本书有旧音色章但勾选章没有时不算旧音色章`() {
        val completed = setOf("c1", "c2")
        val voices = mapOf("c1" to "冰糖", "c2" to "茉莉")
        assertTrue(
            selectedStaleVoiceIds(
                selectedIds = setOf("c2"),
                completedIds = completed,
                chapterVoices = voices,
                effectiveVoice = "茉莉",
            ).isEmpty()
        )
    }

    @Test
    fun `只有勾选章里的旧音色章才被挑出`() {
        val completed = setOf("c1", "c2", "c3")
        val voices = mapOf("c1" to "冰糖", "c2" to "茉莉", "c3" to "冰糖")
        assertEquals(
            setOf("c1"),
            selectedStaleVoiceIds(
                selectedIds = setOf("c1", "c2"),
                completedIds = completed,
                chapterVoices = voices,
                effectiveVoice = "茉莉",
            )
        )
    }

    /** 勾选的未完成章不在 completedIds 里，不参与旧音色判定 */
    @Test
    fun `勾选的未完成章不参与旧音色判定`() {
        val voices = mapOf("c1" to "冰糖", "c2" to "冰糖")
        assertEquals(
            setOf("c1"),
            selectedStaleVoiceIds(
                selectedIds = setOf("c1", "c2"),
                completedIds = setOf("c1"),
                chapterVoices = voices,
                effectiveVoice = "茉莉",
            )
        )
    }

    // ---- prefetchVoiceSummary：本地预制内容的音色说明 ----

    @Test
    fun `单个音色直接给出名称`() {
        assertEquals("预制音色：冰糖", prefetchVoiceSummary(listOf("冰糖")) { it })
    }

    /** 混音色必须全部列出：只说一个会让用户以为整本都是那个声音 */
    @Test
    fun `多个音色列出全部并标注混音色`() {
        val names = mapOf("冰糖" to "冰糖", "clone-a" to "cs")
        assertEquals(
            "预制音色：冰糖 / cs（混音色）",
            prefetchVoiceSummary(listOf("冰糖", "clone-a")) { names.getValue(it) }
        )
    }

    @Test
    fun `没有预制内容时不给音色说明`() {
        assertEquals(null, prefetchVoiceSummary(emptyList()) { it })
    }
}
