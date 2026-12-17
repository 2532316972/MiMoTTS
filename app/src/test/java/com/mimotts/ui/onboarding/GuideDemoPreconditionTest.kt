package com.mimotts.ui.onboarding

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 演示依赖的前置状态必须由演示自己摆好（见 docs/agent/onboarding.md 第 8 节第一条）。
 *
 * 背景：2026-11 用户报障「回播演示失败」——首页「两个音色来源」那步演「切到克隆分类」，
 * 回播时本来就停在克隆分类，`if (selectedCategory.value != target)` 把整段动作跳过，
 * 这一步就成了零动作。同类问题在四个页面各有一份：前置分类不对、列表滚不动、
 * 覆盖用户已填内容。
 *
 * 这些是**页面侧的 play 分支**，不是引导引擎能管的事，所以只能用源码扫描来锁：
 * 谁把这几个分支改回「无条件 / 无铺垫」的写法，这里就红。
 * 断言故意写得宽（找关键语句而不是整段文本），避免排版一改就误报。
 */
class GuideDemoPreconditionTest {

    @Test
    fun `首页切分类演示：已停在目标分类时先摆到相反一侧`() {
        val source = sourceFile("app/src/main/java/com/mimotts/ui/home/HomeScreen.kt").readText()
        val branch = source.substringAfter("is GuideDemo.SelectTab ->", "")
            .substringBefore("is GuideDemo.SwipeHorizontal ->")
        assertTrue("SelectTab 分支没找到（演示类型改名了？）", branch.isNotBlank())
        assertTrue(
            "切分类演示必须处理「已经停在目标分类」：先摆到相反一侧再切，否则回播时零动作",
            branch.contains("selectedCategory.value == target")
        )
        assertTrue(
            "切分类演示要打开滑块弹簧动画（categoryTouched），否则标签是 snap 瞬移、看不出被切了",
            branch.contains("categoryTouched = true")
        )
    }

    @Test
    fun `首页上下滑演示：前置分类不是克隆时先切过去`() {
        val source = sourceFile("app/src/main/java/com/mimotts/ui/home/HomeScreen.kt").readText()
        val branch = source.substringAfter("is GuideDemo.SwipeVertical ->", "")
            .substringBefore("else -> Unit")
        assertTrue("SwipeVertical 分支没找到（演示类型改名了？）", branch.isNotBlank())
        assertTrue(
            "可上下滑的卡只在克隆分类下存在：演之前必须先把分类切到克隆，" +
                "否则 indexOfFirst { !it.builtIn } 恒为 -1，这一步静默零动作",
            branch.contains("VoiceCategory.CLONE")
        )
        assertTrue(
            "切分类后要等一拍再演手势，否则手势演在旧卡上",
            branch.contains("delay(DEMO_LEAD_IN_MS)")
        )
    }

    @Test
    fun `合成页滚音色演示：真的滚行，且不自己起协程`() {
        val source = sourceFile("app/src/main/java/com/mimotts/ui/synthesis/SynthesisScreen.kt").readText()
        val branch = source.substringAfter("is GuideDemo.ScrollCarousel ->", "")
            .substringBefore("is GuideDemo.TypeText ->")
        assertTrue("ScrollCarousel 分支没找到（演示类型改名了？）", branch.isNotBlank())
        assertTrue(
            "只改下标等于静默换选中、行不会动：必须真的滚 LazyRow（scrollToItem / animateScrollToItem）",
            branch.contains("scrollToItem")
        )
        assertTrue(
            "滚动要在 play 自己的挂起函数里跑（play 在 GuideDemoRunner 的 job 里），" +
                "自己 launch 的话换步不会取消它，上一步的滚动会演到下一步里",
            !branch.contains("launch {")
        )
        assertTrue(
            "音色行只在「预置」模式下存在，演之前要先把模式摆回预置",
            branch.contains("SynthesisMode.PRESET")
        )
    }

    @Test
    fun `打字演示：已有内容就不重打`() {
        val synthesis = sourceFile("app/src/main/java/com/mimotts/ui/synthesis/SynthesisScreen.kt").readText()
        val synthesisBranch = synthesis.substringAfter("is GuideDemo.TypeText ->", "")
            .substringBefore("else -> Unit")
        assertTrue(
            "合成页打字演示必须判空：用户填了半句会被冲掉换成示例文字",
            synthesisBranch.contains("isBlank()")
        )

        val settings = sourceFile("app/src/main/java/com/mimotts/ui/settings/SettingsScreen.kt").readText()
        val settingsBranch = settings.substringAfter("play = { demo ->", "")
            .substringBefore("Column(")
        assertTrue(
            "设置页打字演示必须判空：那里可能真填着用户的 API Key，" +
                "演示把它冲成 sk-xxxx 再还回去，中间那一下等于把 Key 显示在屏幕上",
            settingsBranch.contains("isBlank()")
        )
    }

    @Test
    fun `滚动演示：滚不动就不滚，且重播时先清空再勾选`() {
        val source = sourceFile("app/src/main/java/com/mimotts/ui/book/PrefetchBookScreen.kt").readText()
        assertTrue(
            "滚动演示要走 scrollGuideList：按真实可滚距离判断，" +
                "书架只有一本占位书时 coerceAtMost(total - 1) 会把目标压回 0、空转",
            source.contains("private suspend fun scrollGuideList")
        )
        assertTrue(
            "两个重载都要有（章节列表是 LazyListState，书架是 LazyGridState）",
            source.contains("scrollGuideList(pickerListState") &&
                source.contains("scrollGuideList(shelfScrollState")
        )
        val chaptersBranch = source.substringAfter("is GuideDemo.SelectChapters ->", "")
            .substringBefore("else -> Unit")
        assertTrue(
            "重播「勾选章节」时这几章早就勾着，直接赋同一个集合是零动作：要先清空、停一拍再勾上",
            chaptersBranch.contains("pickerSelectedIds = emptySet()")
        )
    }

    /** 定位仓库内源文件（Gradle 测试工作目录可能是模块目录，也可能是仓库根目录）。 */
    private fun sourceFile(relativePath: String): File {
        val userDir = checkNotNull(System.getProperty("user.dir"))
        var dir: File? = File(userDir)
        while (dir != null) {
            val candidate = File(dir, relativePath)
            if (candidate.exists()) return candidate
            dir = dir.parentFile
        }
        error("找不到源文件 $relativePath（测试工作目录 ${System.getProperty("user.dir")}）")
    }
}
