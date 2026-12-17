package com.mimotts.core

/**
 * 纯内存版 [TtsRequestConfig] 实现，供请求处理模块（service）的单元测试复用。
 *
 * 可变：通过 [snapshot] 属性整体替换配置即可模拟配置变化，
 * 无需真实 DataStore / 磁盘 IO。
 */
class InMemoryTtsRequestConfig(
    snapshot: TtsRequestConfig.Snapshot = TtsRequestConfig.Snapshot(),
) : TtsRequestConfig {

    /** 当前生效的配置快照，测试中可直接替换（如 `config.snapshot = config.snapshot.copy(...)`）。 */
    var snapshot: TtsRequestConfig.Snapshot = snapshot

    override suspend fun snapshot(): TtsRequestConfig.Snapshot = snapshot
}