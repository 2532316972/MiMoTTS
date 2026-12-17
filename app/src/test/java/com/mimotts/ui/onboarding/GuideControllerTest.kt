package com.mimotts.ui.onboarding

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import com.mimotts.BuildConfig
import com.mimotts.core.OnboardingPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 页面级新手引导的调度逻辑（纯 Kotlin，无 Compose 运行时）。
 *
 * 这里锁住三条最容易退化、且退化后「看起来只是小毛病、实际很烦人」的行为：
 * - 锚点还没登记的步骤必须跳过，不能停在空遮罩上
 * - 开播即回调落盘标记（不等走完）：中途被欢迎页盖住、按返回退出、切页竞态
 *   收尾时回调链路轮不到执行，落盘漏了就会每次进页重播整套引导
 * - 一轮没启动起来（全部步骤不可用）时不能留下「已启动」的脏状态
 *
 * 锚点坐标由 GuideController 内部的私有 map 保存，测试通过反射写入——
 * 比为了可测性把 map 改成 public 更划算：这是 UI 内部细节，不该外泄。
 */
class GuideControllerTest {

    private fun newController(): GuideController = GuideController()

    private fun GuideController.putAnchor(key: String, rect: IntRect) {
        val field = GuideController::class.java.getDeclaredField("anchors")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val map = field.get(this) as MutableMap<String, IntRect>
        map[key] = rect
    }

    private fun rect(top: Int) = IntRect(left = 0, top = top, right = 100, bottom = top + 40)

    @Test
    fun `锚点未登记的步骤被跳过`() {
        val controller = newController()
        controller.putAnchor("b", rect(10))

        controller.start(
            page = OnboardingPage.HOME,
            steps = listOf(
                GuideStep(anchorKey = "a", title = "A", body = ""),
                GuideStep(anchorKey = "b", title = "B", body = ""),
                GuideStep(anchorKey = "c", title = "C", body = "")
            )
        )

        // 跳过 a（无锚点），停在 b
        assertEquals("b", controller.activeKey)
        assertEquals(2, controller.stepIndex)
        assertEquals(3, controller.stepTotal)

        // c 无锚点 → next() 挂起待定（不是当场结束）：刚打开的二级页要过一两帧
        // 才登记锚点，立刻跳过会把那一整页的步骤全吞掉（见 pendingIndex 的注释）
        controller.next()
        assertTrue("锚点未登记时应挂起等待，而不是当场跳过", controller.isActive)
        assertEquals(2, controller.pendingIndex)

        // 超时兜底：锚点确实不会来了 → 跳过并收尾
        controller.skipPending()
        assertFalse(controller.isActive)
    }

    /**
     * 待定步骤的锚点一旦登记上来，立刻接上，不必等超时。
     *
     * 这是「打开二级页后自动继续讲」的关键路径：OPEN_SUBPAGE 把章节页打开，
     * 那一页布局完成后 registerAnchor 触发，这里应当直接显示该步。
     */
    @Test
    fun `待定步骤的锚点登记后立刻接上`() {
        val controller = newController()
        controller.putAnchor("a", rect(0))
        controller.start(
            page = OnboardingPage.HOME,
            steps = listOf(
                GuideStep(anchorKey = "a", title = "A", body = ""),
                GuideStep(anchorKey = "later", title = "L", body = "")
            )
        )
        assertEquals("a", controller.activeKey)

        controller.next()
        // "later" 还没登记 → 挂起
        assertTrue(controller.isActive)
        assertEquals(1, controller.pendingIndex)

        // 二级页布局完成，锚点到位
        controller.registerAnchor("later", rect(80))
        assertEquals("later", controller.activeKey)
        assertEquals(2, controller.stepIndex)
        assertEquals(-1, controller.pendingIndex)
    }

    @Test
    fun `全部步骤都不可用时不回调也不残留状态`() {
        val controller = newController()
        var launched = 0

        controller.start(
            page = OnboardingPage.HOME,
            steps = listOf(GuideStep(anchorKey = "missing", title = "X", body = ""))
        ) { launched++ }

        assertFalse(controller.isActive)
        assertNull(controller.activeKey)
        assertEquals(0, controller.stepIndex)
        // 没真正展示过一轮，不该记「已引导」——否则用户永远看不到这条说明
        assertEquals(0, launched)
    }

    @Test
    fun `开播即回调落盘标记`() {
        val controller = newController()
        controller.putAnchor("only", rect(0))
        var launched = 0

        controller.start(
            page = OnboardingPage.HOME,
            steps = listOf(GuideStep(anchorKey = "only", title = "X", body = ""))
        ) { launched++ }

        // 开播那一刻就落盘，不等走完——中途任何关闭方式都不会漏标记，
        // 否则用户下次进页又从头被播一遍
        assertEquals(1, launched)
        assertTrue(controller.isActive)

        // 之后走完、中途关闭都不追加：落盘只有开播这一次
        controller.next()
        controller.finish()
        assertEquals(1, launched)
    }

    @Test
    fun `中途关闭不撤销已落盘的标记`() {
        val controller = newController()
        controller.putAnchor("a", rect(0))
        controller.putAnchor("b", rect(50))
        var launched = 0

        controller.start(
            page = OnboardingPage.HOME,
            steps = listOf(
                GuideStep(anchorKey = "a", title = "A", body = ""),
                GuideStep(anchorKey = "b", title = "B", body = "")
            )
        ) { launched++ }

        // 开播即落盘：只看第一步就关掉，标记也不回滚
        assertEquals(1, launched)
        controller.finish()
        assertEquals(1, launched)
        assertFalse(controller.isActive)
    }

    @Test
    fun `无锚点步骤不参与跳过判断`() {
        val controller = newController()
        // 整页说明（anchorKey 为 null）即使没有任何锚点也要能显示
        controller.start(
            page = OnboardingPage.HOME,
            steps = listOf(GuideStep(anchorKey = null, title = "整页说明", body = ""))
        )
        assertNull(controller.activeKey)
        assertTrue(controller.isActive)
        assertEquals(1, controller.stepTotal)
    }

    @Test
    fun `page 记录本轮归属，结束后清空`() {
        val controller = newController()
        controller.putAnchor("a", rect(0))

        controller.start(page = OnboardingPage.HOME, steps = listOf(GuideStep("a", "A", "")))
        assertEquals(OnboardingPage.HOME, controller.page)

        controller.finish()
        assertNull(controller.page)
    }

    @Test
    fun `步骤文案非空且锚点互不相同`() {
        val all = mapOf(
            "home" to HOME_GUIDE_STEPS,
            "synthesis" to SYNTHESIS_GUIDE_STEPS,
            "book" to BOOK_GUIDE_STEPS,
            "settings" to SETTINGS_GUIDE_STEPS,
            "log" to LOG_GUIDE_STEPS
        )
        all.forEach { (page, steps) ->
            assertTrue("$page 引导不应为空", steps.isNotEmpty())
            steps.forEach { step ->
                assertTrue("$page 的「${step.title}」缺少标题", step.title.isNotBlank())
                assertTrue("$page 的「${step.title}」缺少正文", step.body.isNotBlank())
                // 标题永远一句话
                assertTrue(
                    "$page 的「${step.title}」标题太长（${step.title.length} 字）",
                    step.title.length <= 12
                )
                if (step.anchorKey == null) {
                    // 整页说明：允许长文，因为它本来就是「讲清楚这一页」的唯一位置。
                    // 上限压住失控——超过这个长度就该拆成多步，而不是塞进一个气泡。
                    // 计数口径与下方「引导步进不自动翻页」那条一致：`**` 标记与 `\n`
                    // 分行都不算字（文件头与 onboarding.md 都这么写）。此前这里按
                    // raw length 数，带 4 个标记的正文会凭空多算 8 个字——首页人工
                    // 校订版就是这么被误判超限的。
                    val len = step.body.replace("**", "").replace("\n", "").length
                    assertTrue(
                        "$page 的整页说明「${step.title}」正文过长（$len 字）",
                        len <= 90
                    )
                } else {
                    // 控件步骤：一屏可能连播十几步，气泡只承担「当前这一步讲什么」：
                    // 长文会被读成说明书，用户直接点掉。上限按「一眼能读完」取。
                    // 正文允许 `**词**` 高亮标记，标记本身不算字数——剔除后再数。
                    //
                    // 2026-11 从 40 放宽到 56：合成页「三种合成模式」那步要在一屏内
                    // 讲清三个并列项（预置 / 文字设计 / 音色克隆各是什么），压到 40 字
                    // 只能写成「预置＝官方音色」这种电报体，新手反而看不懂。放宽的是
                    // 「一屏并列项最多三行」这个真实上限，不是取消红线。
                    val len = step.body.replace("**", "").length
                    assertTrue(
                        "$page 的「${step.title}」正文太长（$len 字）",
                        len <= 56
                    )
                }
            }
            // 同一页内锚点重复会导致后一步永远盖住前一步。
            // 例外：同一块区域连续讲多步（首页的音色区：左右滑 / 两个来源 / 上下滑）——
            // 这不是拆框，是同一块区域的三种用法分三次讲清楚
            val keys = steps.mapNotNull { it.anchorKey }
            val allowedRepeats = mapOf(
                "home" to setOf(GuideAnchor.HOME_VOICE_AREA)
            )
            val allowed = allowedRepeats[page].orEmpty()
            keys.forEach { key ->
                val count = keys.count { it == key }
                if (key in allowed) {
                    assertTrue("$page 的「$key」被用了 $count 次（允许重复，但别超过 3 次）", count <= 3)
                } else {
                    assertEquals("$page 存在重复锚点", 1, count)
                }
            }
        }
    }

    /**
     * 一步只演一个动作。
     *
     * 用户实机反馈过两次：先是「跳的非常快…只能看见切过来就是克隆」（动作太快看不见），
     * 再是「一个步骤展示的动作太多」（一步里塞了横滑 + 切分类）。前者靠放慢解决，
     * 后者靠拆步——所以首页「左右滑」那步只许演 [GuideDemo.SwipeHorizontal]，
     * 切分类另有它自己的一步。
     */
    @Test
    fun `首页一步只演一个动作`() {
        // 左右滑与切分类是两种类型，「一步只演一个动作」在类型层面就成立
        val horizontal = HOME_GUIDE_STEPS.filter { it.demo is GuideDemo.SwipeHorizontal }
        assertEquals("首页应有且只有一步演左右滑", 1, horizontal.size)

        val vertical = HOME_GUIDE_STEPS.filter { it.demo is GuideDemo.SwipeVertical }
        assertEquals("首页应有且只有一步演上下滑", 1, vertical.size)

        val tabSteps = HOME_GUIDE_STEPS.filter {
            it.demo is GuideDemo.SelectTab && it.anchorKey == GuideAnchor.HOME_VOICE_AREA
        }
        assertEquals("切音色来源该有独立的一步", 1, tabSteps.size)
    }

    /**
     * 遮罩 / 气泡 / 播放循环的渲染门槛必须覆盖整页说明步骤。
     *
     * 曾经门槛写成 `activeKey != null`，于是每页第一步（整页说明，anchorKey 为 null）
     * 连气泡都不渲染，播放循环也没启动——自动推进停在第一步，
     * 用户侧的表现就是「点了重播只有页面跳转、看不到任何引导」。
     * 门槛的正确语义是「本轮是否还在进行」，与 [GuideController.isActive] 同源。
     */
    @Test
    fun `整页说明步骤也必须渲染遮罩与气泡`() {
        val controller = newController()

        // 只有一步整页说明：没有任何锚点被登记
        controller.start(
            page = OnboardingPage.SETTINGS,
            steps = listOf(
                GuideStep(anchorKey = null, title = "这里是设置", body = "整页说明")
            )
        )

        assertTrue("整页说明步骤下 activeKey 为 null，但引导必须仍在进行", controller.isActive)
        assertNull(controller.activeKey)
        assertTrue(
            "渲染门槛不能只看 activeKey，否则整页说明连气泡都不显示",
            controller.shouldRender
        )

        // 结束之后门槛必须落下，不能留下一个空遮罩
        controller.finish()
        assertFalse(controller.shouldRender)
    }

    @Test
    fun `锚点步骤的渲染门槛同样成立`() {
        val controller = newController()
        controller.putAnchor("a", rect(0))

        controller.start(page = OnboardingPage.HOME, steps = listOf(GuideStep("a", "A", "")))

        assertTrue(controller.shouldRender)
        controller.finish()
        assertFalse(controller.shouldRender)
    }

    /**
     * 每页都必须以一步整页说明开头，且整页说明不重复。
     *
     * 曾经 5 个页面 24 步全挂在控件上，没有任何一步告诉用户「这页是干什么的、
     * 你要在这里完成什么」——领着看完一圈还是不知道每页各自的目的。
     * 首步无锚点（气泡居中、不挖孔）是这套引导唯一适合承载这个信息的位置。
     */
    @Test
    fun `每个页面都以一步整页说明开头`() {
        val pages = listOf(
            "home" to HOME_GUIDE_STEPS,
            "synthesis" to SYNTHESIS_GUIDE_STEPS,
            "book" to BOOK_GUIDE_STEPS,
            "settings" to SETTINGS_GUIDE_STEPS,
            "log" to LOG_GUIDE_STEPS
        )
        pages.forEach { (page, steps) ->
            assertNull(
                "$page 的第一步应为整页说明（anchorKey 为 null），实际是 ${steps.first().anchorKey}",
                steps.first().anchorKey
            )
            // 首页例外：总流程那步也是无锚点的，所以首页允许两步无锚点步骤。
            // 其余页面一律只有开头那一步整页说明——「点进书里」原本也是无锚点的，
            // 后来改成框住第一本书封面（用户反馈「不知道是怎么进来的」），
            // 有锚点就不再算整页说明。
            val expectedPageLevel = if (page == "home") 2 else 1
            val pageLevel = steps.filter { it.anchorKey == null }
            assertEquals(
                "$page 只应有一页整页说明，避免同一个意思讲两遍",
                expectedPageLevel,
                pageLevel.size
            )
        }
    }

    /**
     * 首次使用总流程：无锚点步骤，且只出现在首页。
     *
     * 顺序（填 Key → 挑音色 → 导入阅读）不在任何单个页面上，分散讲等于没讲；
     * 放首页是因为欢迎引导一结束就落在首页，是唯一保证新用户都会看到的位置。
     * 它不该被别的页面复用——那样每页都讲同一套流程，会把页面自己的信息盖掉。
     */
    @Test
    fun `首次使用总流程只挂在首页且无锚点`() {
        assertTrue("总流程不应为空", FIRST_RUN_GUIDE_STEPS.isNotEmpty())
        FIRST_RUN_GUIDE_STEPS.forEach { step ->
            assertNull("总流程步骤不应高亮任何控件", step.anchorKey)
            assertTrue("总流程文案不应为空", step.body.isNotBlank())
        }
        // 首页 = 总流程 + 首页自己的步骤（1 步整页说明 + 控件步骤）。
        // 用「首页自己的部分」而不是写死控件步数，避免新增控件步骤时这里跟着改
        val homeOwn = HOME_GUIDE_STEPS.drop(FIRST_RUN_GUIDE_STEPS.size)
        assertEquals(1, homeOwn.count { it.anchorKey == null })
        assertEquals(FIRST_RUN_GUIDE_STEPS.size + homeOwn.size, HOME_GUIDE_STEPS.size)
        assertEquals(
            "总流程必须是首页的第一、二步",
            FIRST_RUN_GUIDE_STEPS.map { it.title },
            HOME_GUIDE_STEPS.take(FIRST_RUN_GUIDE_STEPS.size).map { it.title }
        )
        // 其他页面不得夹带总流程步骤
        listOf(SYNTHESIS_GUIDE_STEPS, BOOK_GUIDE_STEPS, SETTINGS_GUIDE_STEPS, LOG_GUIDE_STEPS)
            .forEach { steps ->
                assertFalse(
                    "总流程步骤不应出现在别的页面",
                    steps.any { it.title in FIRST_RUN_GUIDE_STEPS.map { f -> f.title } }
                )
            }
    }

    /**
     * 首页的「这里是首页」说明必须紧跟总流程之后，且不复述总流程。
     *
     * 两步无锚点步骤挨在一起，最容易写成同一句话讲两遍（「三步开始听书」
     * + 「选音色、导入阅读都在这一页」）。这里要求首页那步讲的是「这一页负责什么」，
     * 而不是「先用哪个再用哪个」——顺序归总流程，职责归页面说明。
     */
    @Test
    fun `首页整页说明讲职责不讲顺序`() {
        val homeStep = HOME_GUIDE_STEPS[FIRST_RUN_GUIDE_STEPS.size]
        assertNull("首页第二页说明不应高亮控件", homeStep.anchorKey)
        assertFalse(
            "页面说明不该复述总流程的先后顺序",
            homeStep.body.contains("①") || homeStep.body.contains("②")
        )
    }

    /**
     * 首轮引导必须回答「先干什么、再干什么」。
     *
     * 只讲控件不讲师承关系，新手会按控件在屏幕上的位置去试：先点「一键导入」
     * 再回去填 Key，于是撞上「请先在设置中配置 API Key」的 Toast。流程里要点名
     * 设置页（填 Key）和首页（挑音色、导入），否则用户不知道该切到哪个 tab。
     */
    @Test
    fun `首次使用总流程点明页面顺序`() {
        val flowBody = FIRST_RUN_GUIDE_STEPS.joinToString(" ") { it.body }
        assertTrue("总流程必须提到设置页（填 Key 的地方）", flowBody.contains("设置"))
        // 「首页」与「当前页面」等价：这段话在首轮与首页两处都用（HOME_GUIDE_STEPS
        // = FIRST_RUN + 首页那 7 步），写在首页气泡里说「回到首页」是绕口令，
        // 2026-11 文案校订改成了「回到当前页面」。只要点明「挑音色的地方在哪」即可
        assertTrue(
            "总流程必须点明挑音色 / 导入的地方",
            flowBody.contains("首页") || flowBody.contains("当前页面")
        )
        // 保存是新手最容易漏的一步：填完 Key 不保存等于没填
        assertTrue("总流程必须提醒保存 API Key", flowBody.contains("保存"))
        // 最后一步必须落到「在阅读里选 MiMoTTS」，否则导入了也不知道去哪听
        assertTrue("总流程必须说明导入后去阅读里选引擎", flowBody.contains("MiMoTTS"))
    }

    /**
     * 引导不自动翻页：每一步都停在原地，节奏完全交给用户。
     *
     * 这是「清晰引导」的硬保障。曾经的自动播放按字数估算停留（长文案 8 秒、短的 2.2 秒），
     * 到点就翻页——用户正在读第二行，页面已经走了；而看清一句话本来就要两三秒。
     * 现改成：演示播完停在原地、纯文案步也停着，直到用户点「下一步」或「跳过」。
     *
     * 这里锁住该契约在文案侧的两个可见约定：
     * 1. 演示步必须真的存在（否则「演示效果」无处落实）；
     * 2. 整页说明的正文允许长（讲清楚一页职责需要字数），但有上限——超过就该拆步，
     *    因为气泡没有滚动，超长文案用户看不到结尾。
     */
    @Test
    fun `引导步进不自动翻页，等待用户确认`() {
        // 演示步必须存在，且都由真实控件自己完成（kind 非 NONE）
        val demoSteps = (
            HOME_GUIDE_STEPS + SYNTHESIS_GUIDE_STEPS + BOOK_GUIDE_STEPS +
                SETTINGS_GUIDE_STEPS + LOG_GUIDE_STEPS
            ).filter { it.demo !is GuideDemo.None }
        assertTrue("引导里应存在演示步，否则演示效果无处落实", demoSteps.isNotEmpty())

        // 整页说明的正文可以长，但不能超过一屏气泡能承载的量
        val pageLevel = (
            HOME_GUIDE_STEPS + SYNTHESIS_GUIDE_STEPS + BOOK_GUIDE_STEPS +
                SETTINGS_GUIDE_STEPS + LOG_GUIDE_STEPS
            ).filter { it.anchorKey == null }
        assertTrue(pageLevel.isNotEmpty())
        pageLevel.forEach { step ->
            // 与「步骤文案非空且锚点互不相同」同一口径：标记与换行不算字
            val len = step.body.replace("**", "").replace("\n", "").length
            assertTrue(
                "整页说明「${step.title}」正文过长（$len 字），气泡放不下",
                len <= 90
            )
        }
    }

    /**
     * 正文 `**词**` 轻标记的解析：标记段加粗 + 传入色，未配对不吞字。
     */
    @Test
    fun `正文高亮标记解析`() {
        val color = Color(0xFF006B5B.toInt())
        val plain = renderGuideBody("没有任何标记", color)
        assertEquals("没有任何标记", plain.text)

        val marked = renderGuideBody("先**保存**再退出", color)
        assertEquals("先保存再退出", marked.text)
        assertEquals(
            "标记段应命中主题色 SpanStyle",
            color,
            marked.spanStyles.filter { it.start == 1 && it.end == 3 }.single().item.color
        )

        // 未配对的 ** 原样保留，不吞字
        val odd = renderGuideBody("这是一个 ** 未配对标记", color)
        assertEquals("这是一个 ** 未配对标记", odd.text)
    }

    /**
     * 引导步骤引用的锚点必须都已定义。
     *
     * 注意 debug 专属步骤（听书背景音；「调试模式」卡已放开，其步骤不门控）
     * 在 release 变体下不进列表，
     * 所以这里断言的是「用到了的都在」而非「全部都要用到」——与 FeatureFlagsTest
     * 同源：断言跟随构建类型，不写死某一变体的取值，否则另一个变体必然失败。
     */
    @Test
    fun `引导步骤的锚点 key 都在已定义范围内`() {
        val defined = setOf(
            GuideAnchor.HOME_VOICE_AREA, GuideAnchor.HOME_ADD_VOICE,
            GuideAnchor.HOME_IMPORT, GuideAnchor.HOME_QUICK,
            GuideAnchor.SYN_MODE_PRESET,
            GuideAnchor.SYN_VOICE,
            GuideAnchor.SYN_TEXT, GuideAnchor.SYN_BUTTON,
            GuideAnchor.BOOK_CONNECTION, GuideAnchor.BOOK_SHELF, GuideAnchor.BOOK_IMPORT,
            GuideAnchor.BOOK_FILTER, GuideAnchor.BOOK_FIRST_COVER,
            // 章节选择二级页：演示时自动打开，四个锚点都在那一页上
            GuideAnchor.BOOK_PICKER_BATCH, GuideAnchor.BOOK_PICKER_LIST,
            GuideAnchor.BOOK_PICKER_VOICE, GuideAnchor.BOOK_PICKER_START,
            GuideAnchor.SETTINGS_API, GuideAnchor.SETTINGS_STYLE, GuideAnchor.SETTINGS_PAUSE,
            GuideAnchor.SETTINGS_HISTORY, GuideAnchor.SETTINGS_RESULT_CACHE,
            GuideAnchor.SETTINGS_ABOUT,
            GuideAnchor.SETTINGS_CONTENT_CACHE,
            GuideAnchor.SETTINGS_STORAGE, GuideAnchor.SETTINGS_BACKUP,
            GuideAnchor.SETTINGS_BG_AUDIO,
            GuideAnchor.SETTINGS_DEBUG,
            GuideAnchor.LOG_FLOAT, GuideAnchor.LOG_COPY, GuideAnchor.LOG_CLEAR
        )
        val used = (HOME_GUIDE_STEPS + SYNTHESIS_GUIDE_STEPS + BOOK_GUIDE_STEPS +
            SETTINGS_GUIDE_STEPS + LOG_GUIDE_STEPS).mapNotNull { it.anchorKey }.toSet()
        assertTrue("引导步骤引用了未定义的锚点", defined.containsAll(used))

        // 听书背景音一步仅 debug 变体进列表（与卡片显隐同源）
        val experimentalAnchors = setOf(
            GuideAnchor.SETTINGS_BG_AUDIO
        )
        assertEquals(
            "debug 变体应包含实验性设置的引导",
            BuildConfig.DEBUG,
            used.containsAll(experimentalAnchors)
        )
        // 「调试模式」卡已放开（两种包可见），其步骤不门控，任何变体都必须在列表里
        assertTrue(
            "调试模式步骤应在两种包的引导列表里",
            used.contains(GuideAnchor.SETTINGS_DEBUG)
        )
    }

    @Test
    fun `可重放清单与各页引导步骤一一对应`() {
        // 页面身份收成 [OnboardingPage] 后，「页面 / 落盘键 / 重播清单」同源由编译器保证，
        // 剩下的真实风险是「加了页面却没写引导步骤」——设置页会多出一个点了没反应的 chip。
        val stepsByPage = mapOf(
            OnboardingPage.HOME to HOME_GUIDE_STEPS,
            OnboardingPage.SYNTHESIS to SYNTHESIS_GUIDE_STEPS,
            OnboardingPage.BOOK to BOOK_GUIDE_STEPS,
            OnboardingPage.SETTINGS to SETTINGS_GUIDE_STEPS,
            OnboardingPage.LOG to LOG_GUIDE_STEPS
        )
        assertEquals(
            "可重放清单里的页面必须都有引导步骤，反之亦然",
            OnboardingPage.replayable.toSet(),
            stepsByPage.keys
        )
        // 欢迎引导带权限申请，重来一次没必要，不该出现在设置页的重播 chip 里
        assertFalse(OnboardingPage.WELCOME in OnboardingPage.replayable)
        OnboardingPage.entries.forEach { page ->
            assertTrue("${page.name} 缺界面叫法", page.label.isNotBlank())
        }
    }

    /**
     * 重播请求的认领契约。
     *
     * 设置页投请求、目标页面认领，中间隔着一次页面切换。最容易写错的是 consume 的
     * 时机：如果认领时先 consume 再判断，或者 consume 时不校验 key，就会把别人
     * 的请求吃掉（用户在设置页连点两个页面，第二个永远不播）。
     */
    @Test
    fun `重播请求只被目标页面认领并消费`() {
        val host = GuideHost()

        host.requestGuide(OnboardingPage.HOME)
        assertEquals(OnboardingPage.HOME, host.request)

        // 非目标页面不消费
        host.consume(OnboardingPage.BOOK)
        assertEquals(OnboardingPage.HOME, host.request)

        // 目标页面消费后清空
        host.consume(OnboardingPage.HOME)
        assertNull(host.request)
    }

    @Test
    fun `欢迎引导页显示期间全局关闭引导`() {
        val host = GuideHost()
        assertTrue(host.enabled)
        host.enabled = false
        assertFalse(host.enabled)
    }

    @Test
    fun `圆角挖孔用的是足够大的值以包住圆形图标`() {
        val controlSteps = LOG_GUIDE_STEPS.filter { it.anchorKey != null }
        val circleSteps = controlSteps.filter { it.holeCorner == 999.dp }
        assertEquals("日志页顶栏图标应全部用圆形挖孔", controlSteps.size, circleSteps.size)
    }

    // ---- 日志页门槛 ----

    /**
     * 日志页引导必须等调试模式打开后再讲。
     *
     * 未开调试模式时整页是「请在设置中开启调试模式」，三个按钮（悬浮窗 / 复制 /
     * 清空）对着空页面高亮，讲出来的是「这里有日志可以复制」——但列表里什么都没有。
     * 所以门槛必须挂在页面侧（LogScreen 的 `pageEnabled = debugMode`）。
     *
     * 这里**扫源码**锁住这道门槛，而不是断言某句文案：文案由文案会话反复重写
     * （2026-11 就把「要先去设置里打开调试模式」这句改掉了），断言文案等于让一个
     * 与机制无关的改动把测试打红，久而久之只会被人当噪声删掉。
     */
    @Test
    fun `日志页引导步骤不依赖调试模式才能定义`() {
        // 步骤列表本身与调试模式无关（门槛在页面侧），但首步必须是整页说明，
        // 否则调试模式关闭时用户连「这页是干什么的」都看不到
        assertNull(LOG_GUIDE_STEPS.first().anchorKey)
        assertTrue("首步整页说明不能是空话", LOG_GUIDE_STEPS.first().body.isNotBlank())

        val logScreen = sourceFile("app/src/main/java/com/mimotts/ui/log/LogScreen.kt").readText()
        assertTrue(
            "日志页引导的门槛必须挂在 pageEnabled = debugMode 上（未开调试模式时整页是占位文案）",
            logScreen.contains("pageEnabled = debugMode")
        )
    }

    @Test
    fun `上一步跳过不可用锚点，且停在第一步而不是结束引导`() {
        val controller = newController()
        controller.putAnchor("b", rect(10))
        controller.start(
            page = OnboardingPage.HOME,
            steps = listOf(
                GuideStep(anchorKey = "a", title = "A", body = ""),
                GuideStep(anchorKey = "b", title = "B", body = ""),
                GuideStep(anchorKey = "c", title = "C", body = "")
            )
        )
        // start 后停在 b（a 无锚点被跳过）
        assertEquals("b", controller.activeKey)

        controller.previous()
        // 只有 b 可用：往前找不到更早的可用锚点，就停在当前步
        assertEquals("b", controller.activeKey)
        assertTrue("回退不是退出，引导必须仍在进行", controller.isActive)
    }

    @Test
    fun `上一步可以回到更早的可用锚点`() {
        val controller = newController()
        controller.putAnchor("a", rect(0))
        controller.putAnchor("c", rect(20))
        controller.start(
            page = OnboardingPage.HOME,
            steps = listOf(
                GuideStep(anchorKey = "a", title = "A", body = ""),
                GuideStep(anchorKey = "b", title = "B", body = ""),
                GuideStep(anchorKey = "c", title = "C", body = "")
            )
        )
        assertEquals("a", controller.activeKey)

        // b 的锚点没登记 → next() 挂起待定（不是当场跳过）
        controller.next()
        assertEquals(1, controller.pendingIndex)

        // 超时兜底跳过 b，落到 c
        controller.skipPending()
        assertEquals("c", controller.activeKey)

        controller.previous()
        assertEquals("a", controller.activeKey)
    }

    /**
     * 换步骤必须换一段新演示。
     *
     * 页面侧的演示回调以 (activeKey, demoRunId) 为 key：只看 activeKey 的话，
     * 上一步再下一步回到同一步时 activeKey 没变，演示不会重新动——
     * 用户点来点去，控件却只动过一次。
     */
    /**
     * 跨步存在的界面状态，不能挂靠某一步的演示。
     *
     * 这条是踩了三次同一个坑之后立的规矩：预制书的「占位书」曾经由第 3 步的演示创建、
     * 由 restore 销毁，于是「点上一步」时 restore 先清掉、目标步没有演示就没人补建，
     * 表现为「回看上一步，示例书籍又没了」。同理还有二级页层级（曾用 OPEN_SUBPAGE
     * 演示副作用）与气泡定位。
     *
     * 契约：演示只描述**那一步自己的动作**（滚动 / 切分类 / 打字），
     * 凡是「整个引导期间都该存在」的东西，生命周期绑在 controller.isActive 上。
     * 这里用「演示类型必须是无状态动作」来兜住——新增演示类型时若它隐含了
     * 跨步状态，先想清楚该由谁管。
     */
    @Test
    fun `演示类型只描述当步动作`() {
        val all = HOME_GUIDE_STEPS + SYNTHESIS_GUIDE_STEPS + BOOK_GUIDE_STEPS +
            SETTINGS_GUIDE_STEPS + LOG_GUIDE_STEPS
        // 允许的演示类型：都是「让控件动一下」的瞬时动作，不含「创建/销毁某个跨步状态」。
        // 演示现在是 sealed 类型，新增一个子类不会自动获准——必须回来在这里签名，
        // 等于强制重新想一遍「它是不是跨步状态」。
        val allowed = setOf(
            GuideDemo.None::class,
            GuideDemo.SelectTab::class,
            GuideDemo.SwipeHorizontal::class,
            GuideDemo.SwipeVertical::class,
            GuideDemo.ScrollCarousel::class,
            GuideDemo.ScrollList::class,
            GuideDemo.TypeText::class,
            // 勾选章节：演的是「这些行可以被勾上」这个当步动作，勾选状态由页面
            // 在引导结束时还原，不跨步存在
            GuideDemo.SelectChapters::class
        )
        all.forEach { step ->
            assertTrue(
                "「${step.title}」用了不在允许集合里的演示类型 ${step.demo::class.simpleName}",
                step.demo::class in allowed
            )
        }
    }

    /**
     * 待定时 `currentStep()` 必须已经指向**目标步**，而不是停在原步。
     *
     * 页面侧的「层级同步」靠它决定要不要打开二级页：待定期间 activeKey/demoRunId
     * 都不变，唯一能读到目标步的入口就是 currentStep()。若它仍返回上一步，
     * 层级就不会切过去、锚点永远登记不上，最终整页步骤被超时跳过——
     * 真机表现「从第 4 步直接跳到第 9 步」。
     */
    @Test
    fun `待定时 currentStep 已指向目标步`() {
        val controller = newController()
        controller.putAnchor("a", rect(0))
        controller.start(
            page = OnboardingPage.HOME,
            steps = listOf(
                GuideStep(anchorKey = "a", title = "A", body = ""),
                GuideStep(anchorKey = "sub", title = "S", body = "", subpage = true)
            )
        )
        assertEquals("a", controller.activeKey)

        controller.next()
        // 待定：锚点还没来，但 currentStep 必须已经是「要二级页的那一步」
        assertEquals(1, controller.pendingIndex)
        assertEquals("sub", controller.currentStep()?.anchorKey)
        assertTrue("目标步声明了 subpage，页面据此打开二级页", controller.currentStep()?.subpage == true)

        // 二级页打开、锚点登记 → 立刻接上
        controller.registerAnchor("sub", rect(90))
        assertEquals("sub", controller.activeKey)
        assertEquals(-1, controller.pendingIndex)
    }

    /**
     * 设置页的步骤顺序必须与卡片在页面上的排列一致。
     *
     * 用户的眼睛跟着滚动走，跳着讲等于让他来回找。曾经漏了三张卡
     * （段落历史上下文 / 合成结果缓存 / 关于），还把「调试模式」排到了最后，
     * 用户反馈「缺内容，顺序也不对」。
     *
     * **期望值从 `SettingsScreen.kt` 源码里现扫，不许手抄。** 早先这里是手写的
     * 一份 expected 列表，等于把引导自己的顺序抄了一遍：页面把「听书背景音」挪到
     * 一排开关卡中间（2026-11），引导还留在「备份与恢复」后面，这条测试照样是绿的，
     * 真机上就出现「讲到第 6 步跳过去、到最后才折回来」（用户报障「步骤顺序是乱的」）。
     */
    @Test
    fun `设置页引导顺序与卡片顺序一致`() {
        val screen = sourceFile("app/src/main/java/com/mimotts/ui/settings/SettingsScreen.kt")
        // 源码里写的是常量名（SETTINGS_API），引导里存的是常量值（"settings_api"），按常量名映射一次
        val cardOrder = ANCHOR_PATTERN.findAll(screen.readText())
            .map { anchorValue(it.groupValues[1]) }
            .distinct()
            .toList()
        // 听书背景音那张卡只在 debug 包显示（EXPERIMENTAL_SETTINGS_ENABLED），release 包里没有这一步
        val expectedOrder = if (BuildConfig.DEBUG) cardOrder else cardOrder - GuideAnchor.SETTINGS_BG_AUDIO
        // 不过滤：引导里若出现页面上已经没有的锚点，长度对不上也该红
        val guideOrder = SETTINGS_GUIDE_STEPS.mapNotNull { it.anchorKey }
        assertEquals("设置页引导顺序应与卡片从上到下的顺序一致（改卡片顺序必须同步 GuideSteps.kt）", expectedOrder, guideOrder)
    }

    /**
     * 预制书页的步骤顺序必须与控件在页面上的**上下位置**一致。
     *
     * 2026-11 用户报障「顺序是乱的」时，有两处反着讲：
     * 找书条在书架**上方**（搜索框 → 网格），引导却先讲书架；
     * 章节列表在控制卡**上方**（卡浮在底部压住列表下沿），引导却先讲卡里的整本/清空。
     *
     * **期望值从 `PrefetchBookScreen.kt` 源码里现扫，不许手抄**——理由同设置页那条：
     * 手抄的期望值抄的就是引导自己的顺序，布局怎么挪都绿。
     */
    @Test
    fun `预制书引导顺序与控件上下顺序一致`() {
        val screen = sourceFile("app/src/main/java/com/mimotts/ui/book/PrefetchBookScreen.kt")
        // 同一锚点可能挂两处（书架空态 / 有书分支、导入球 / 任务条），associate 后写覆盖先写，
        // 留下的是源码里靠后那处——那是「有书」时的真实布局，引导框的也正是它。
        val anchorOffset = BOOK_ANCHOR_PATTERN.findAll(screen.readText())
            .associate { anchorValue(it.groupValues[1]) to it.range.first }
        val expectedOrder = anchorOffset.entries.sortedBy { it.value }.map { it.key }
        val guideOrder = BOOK_GUIDE_STEPS.mapNotNull { it.anchorKey }
        assertEquals("预制书引导顺序应与控件从上到下的顺序一致（改布局必须同步 GuideSteps.kt）", expectedOrder, guideOrder)
    }

    /** 按 `guideAnchor(GuideAnchor.SETTINGS_XXX)` / `(BOOK_XXX)` 出现顺序取锚点；锚点即控件的物理位置。 */
    private companion object {
        val ANCHOR_PATTERN = Regex("""guideAnchor\(GuideAnchor\.(SETTINGS_[A-Z_]+)\)""")
        val BOOK_ANCHOR_PATTERN = Regex("""guideAnchor\(GuideAnchor\.(BOOK_[A-Z_]+)\)""")

        /** 常量名 → 锚点字符串值。反射取，避免把「常量名小写就是值」这条隐含约定也写死。 */
        fun anchorValue(constantName: String): String =
            GuideAnchor::class.java.getField(constantName).get(null) as String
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

    @Test
    fun `换步骤都会换一段新演示`() {
        val controller = newController()
        controller.putAnchor("a", rect(0))
        controller.putAnchor("b", rect(50))
        controller.start(
            page = OnboardingPage.HOME,
            steps = listOf(
                GuideStep(anchorKey = "a", title = "A", body = ""),
                GuideStep(anchorKey = "b", title = "B", body = "")
            )
        )
        val initial = controller.demoRunId

        controller.next()
        assertTrue("下一步必须换新演示，否则上一段的动画尾巴会追上来", controller.demoRunId > initial)

        val beforePrevious = controller.demoRunId
        controller.previous()
        assertTrue("退回上一步也要换新演示", controller.demoRunId > beforePrevious)
    }
}
