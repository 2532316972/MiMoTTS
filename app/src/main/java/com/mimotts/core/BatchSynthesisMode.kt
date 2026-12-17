package com.mimotts.core

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * 「批量合成」协程上下文标记：带它的协程发出的合成请求**跳过 300ms 防抖窗口**。
 *
 * 防抖（[MiMoApiClient] 的 `debounceAwait`）存在的唯一理由是回收「已被阅读 App 放弃
 * 的请求」——翻页/改语速时连发的请求只有最后一个有意义。批量预制（预制书）与此完全
 * 不同：它的请求由本机生成循环**串行发起**，每个都等着结果落盘，既不会被放弃，也不会
 * 连发。此时再等 300ms 纯属空转：一段 3–8 秒的合成白白多花 0.3 秒，一章几十段就是
 * 十几秒，整本几十章就是几分钟。
 *
 * 用法（只在批量路径上）：
 * ```
 * withContext(BatchSynthesisMode()) { synthesizer.synthesize(...) }
 * ```
 *
 * **串行锁 `serialMutex` 不受影响**：跳出防抖不等于允许并发，那是防 429 的根本。
 */
class BatchSynthesisMode : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<BatchSynthesisMode>
}
