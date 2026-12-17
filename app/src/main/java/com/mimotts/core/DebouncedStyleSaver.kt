package com.mimotts.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 风格草稿的防抖落盘器（深模块）。
 *
 * 背景：风格控制页每敲一个字符都写 DataStore 会浪费大量事务；而用
 * `rememberCoroutineScope()` 直接写，退出页面时协程被取消，最后几个字会丢。
 *
 * 约定：
 * - [schedule] 合并短时间内的连续编辑（默认 300ms）；
 * - [flush] 取消待执行的写入并立即落盘，供退出页面 / 切换音色时调用；
 * - 外部传入的 [scope] 必须**不随页面销毁而取消**（应用级或 ViewModel 级），
 *   否则退出页面时写入仍会被取消，问题依旧。
 *
 * 落盘单位是**整份快照**（[PerVoiceStyleConfig.StyleSnapshot]）而非单个字段：
 * 一次编辑涉及 5 个字段，若分多次写，中途失败会留下「模式已切、指令没跟上」
 * 的半截状态——这类状态用户看不见，却会改变实际朗读效果。
 */
class DebouncedStyleSaver(
    private val scope: CoroutineScope,
    private val styleConfig: PerVoiceStyleConfig,
    private val delayMs: Long = DEFAULT_DELAY_MS,
) {

    companion object {
        const val DEFAULT_DELAY_MS = 300L
    }

    @Volatile
    private var pending: Job? = null

    /** 合并写入：防抖窗口内的最后一次草稿生效 */
    fun schedule(voiceId: String, draft: PerVoiceStyleConfig.StyleSnapshot) {
        pending?.cancel()
        pending = scope.launch {
            delay(delayMs)
            styleConfig.saveStyle(voiceId, draft)
        }
    }

    /** 立即落盘（退出页面 / 切换音色前调用），并撤销尚未执行的防抖写入 */
    fun flush(voiceId: String, draft: PerVoiceStyleConfig.StyleSnapshot) {
        pending?.cancel()
        pending = null
        scope.launch { styleConfig.saveStyle(voiceId, draft) }
    }

    /** 丢弃待写入内容（音色已被删除等场景） */
    fun cancelPending() {
        pending?.cancel()
        pending = null
    }
}
