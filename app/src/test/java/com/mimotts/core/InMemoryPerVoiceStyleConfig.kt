package com.mimotts.core

/**
 * 纯内存版 [PerVoiceStyleConfig]，供单元测试复用。
 *
 * 与生产实现同形：写路径也是「整份快照一次落盘」（[saveStyle]），
 * 单字段修改走 [updateStyle] 的读改写；因此测试里「改一个字段、其余不变」
 * 的语义与 DataStore 版一致。
 *
 * 下面的 `setStyleXxx` 是**测试便利方法**（不属于 [PerVoiceStyleConfig] 接口），
 * 免得每个用例都写一长串 `updateStyle { copy(...) }`。
 */
class InMemoryPerVoiceStyleConfig : PerVoiceStyleConfig {

    private val store = mutableMapOf<String, PerVoiceStyleConfig.StyleSnapshot>()

    /** 记录每个音色被写入的次数（用于验证防抖是否真的合并了写入） */
    val writeCounts = mutableMapOf<String, Int>()

    override suspend fun styleSnapshot(voiceId: String): PerVoiceStyleConfig.StyleSnapshot =
        store[voiceId] ?: PerVoiceStyleConfig.StyleSnapshot()

    override suspend fun saveStyle(voiceId: String, snapshot: PerVoiceStyleConfig.StyleSnapshot) {
        writeCounts[voiceId] = (writeCounts[voiceId] ?: 0) + 1
        store[voiceId] = snapshot
    }

    override suspend fun updateStyle(
        voiceId: String,
        transform: PerVoiceStyleConfig.StyleSnapshot.() -> PerVoiceStyleConfig.StyleSnapshot,
    ) {
        writeCounts[voiceId] = (writeCounts[voiceId] ?: 0) + 1
        store[voiceId] = (store[voiceId] ?: PerVoiceStyleConfig.StyleSnapshot()).transform()
    }

    override suspend fun removeVoice(voiceId: String) {
        store.remove(voiceId)
    }

    // ---- 测试便利方法（不属于接口）----

    suspend fun setStyleInstruction(voiceId: String, instruction: String) =
        updateStyle(voiceId) { copy(styleInstruction = instruction) }

    suspend fun setStyleDirector(voiceId: String, director: String) =
        updateStyle(voiceId) { copy(styleDirector = director) }

    suspend fun setStyleTag(voiceId: String, tag: String) =
        updateStyle(voiceId) { copy(styleTag = tag) }

    suspend fun setStyleScope(voiceId: String, scope: String) =
        updateStyle(voiceId) { copy(styleScope = scope) }

    suspend fun setStyleMode(voiceId: String, mode: Int) =
        updateStyle(voiceId) { copy(styleMode = mode) }
}
