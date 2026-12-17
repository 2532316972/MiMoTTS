package com.mimotts.ui.onboarding

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 引导步骤：一段说明，可选地高亮某个 [anchorKey]，可选地播一段 [demo] 演示。
 *
 * [anchorKey] 为 null 时是**整页说明**：不挖孔、不高亮，气泡居中。它负责讲
 * 「这页是干什么的、你在这里要完成什么」——这件事不在任何单个控件上，
 * 却是新手最容易缺的一块。
 *
 * [demo] 是让真实控件自己动起来：挖孔负责指「说的是这里」，页面执行的 demo
 * 负责演「到底怎么操作」。两者不重复：孔里露出的是真实控件（此刻点不到），
 * 页面上的控件自己切分类、滑卡片、打字。演示**跟着用户点下一步的节奏走**——
 * 不再有自动播放替用户决定看多久。
 */
data class GuideStep(
    /** 锚点 key；为 null 时作为无高亮的整页说明（气泡居中）。 */
    val anchorKey: String? = null,
    /** 标题，一句话讲清「这是什么」。 */
    val title: String,
    /** 正文，讲清「怎么用 / 为什么这样设计」。 */
    val body: String,
    /** 挖孔圆角，默认 16dp；圆形小控件可传 999.dp。 */
    val holeCorner: Dp = 16.dp,
    /** 挖孔相对控件实际边界的外扩量，让小图标也能被完整圈住。 */
    val holePadding: Dp = 6.dp,
    /** 演示卡片内容；[GuideDemo.None] 表示本步不演示，只讲文案。 */
    val demo: GuideDemo = GuideDemo.None,

    /**
     * 本步所在的界面层级：true = 需要二级页打开着（如预制书的章节选择页）。
     *
     * **为什么是声明式的**：页面层级不能靠演示的副作用来管。曾经用
     * 演示副作用在演示里打开二级页，结果点「上一步」时
     * `onRestore` 把页面关掉、而目标步正需要它开着——表现为「回退后那一步
     * 框不住控件」。现在每一步自己声明在哪一层，换步时由 [PageGuideEffect]
     * 按目标步调整，前进、回退、跳转都走同一条路。
     */
    val subpage: Boolean = false
)
