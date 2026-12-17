package com.mimotts.text

/**
 * 跨页面通用的界面词（确定 / 取消 / 保存 / 删除 …）。
 *
 * 只放**到处都在用、语义完全一致**的短词：一页里换个说法的（「清空筛选」vs「清空」）
 * 不算通用词，留在各自的 XxxText 里。
 */
object CommonText {
    const val confirm = "确定"
    const val cancel = "取消"
    const val save = "保存"
    const val delete = "删除"
    const val retry = "重试"
    const val back = "返回"
    const val close = "关闭"
    const val clear = "清空"
    const val reconnect = "重新连接"
    const val copied = "已复制"

    /** 异常 message 为 null 时的兜底。 */
    const val unknownError = "未知错误"
}
