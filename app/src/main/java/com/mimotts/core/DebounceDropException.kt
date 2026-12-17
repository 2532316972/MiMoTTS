package com.mimotts.core

/**
 * 防抖放弃异常。
 *
 * 当新请求到达时，正在等待的旧请求会被放弃并抛出此异常。
 * 这不是错误，是正常的防抖行为，不应记录为错误日志。
 */
class DebounceDropException(message: String) : IllegalStateException(message)
