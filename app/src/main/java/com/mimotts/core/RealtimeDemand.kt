package com.mimotts.core

import java.util.concurrent.atomic.AtomicInteger

/**
 * 实时朗读需求信号：实时请求（HTTP /api/tts、系统 TTS、预制端点回退合成）在
 * 处理期间置位，预制任务的生成循环据此「实时优先让位」——段间检测到需求即挂起，
 * 实时请求结束后再继续，保证实时朗读优先获得串行锁（避免朗读被批量预制拖慢）。
 *
 * 全局单例 [global] 由各请求入口共享；测试注入独立实例。
 */
class RealtimeDemand {

    private val count = AtomicInteger(0)

    /** 请求入口进入处理时调用（务必配对 [leave]，建议 try/finally） */
    fun enter() {
        count.incrementAndGet()
    }

    /** 请求处理结束时调用（未配对调用不会把计数打成负数） */
    fun leave() {
        count.updateAndGet { cur -> if (cur > 0) cur - 1 else 0 }
    }

    /** 当前是否有实时请求在处理 */
    val active: Boolean get() = count.get() > 0

    companion object {
        /** 进程级共享实例 */
        val global = RealtimeDemand()
    }
}
