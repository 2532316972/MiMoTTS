package com.mimotts.audio

import com.mimotts.core.LogManager

/**
 * 音频模块日志接口（seam）。
 *
 * 隔离 audio/ 包对 core/LogManager 的直接依赖，遵循依赖倒置原则。
 * 生产实现通过 [default] 桥接到 [LogManager]；测试时可注入 fake。
 */
interface AudioLogger {
    fun d(tag: String, message: String)
    fun i(tag: String, message: String)
    fun w(tag: String, message: String)
    fun e(tag: String, message: String, throwable: Throwable? = null)

    companion object {
        /** 生产环境默认实现：桥接到 [LogManager]。 */
        fun default(): AudioLogger = object : AudioLogger {
            override fun d(tag: String, message: String) = LogManager.d(tag, message)
            override fun i(tag: String, message: String) = LogManager.i(tag, message)
            override fun w(tag: String, message: String) = LogManager.w(tag, message)
            override fun e(tag: String, message: String, throwable: Throwable?) {
                if (throwable != null) LogManager.e(tag, message, throwable)
                else LogManager.e(tag, message)
            }
        }
    }
}
