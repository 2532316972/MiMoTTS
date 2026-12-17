package com.mimotts.core

import com.mimotts.core.prefetch.PrefetchBookManager

/**
 * 音色删除的编排（深模块）：删音色时清掉它留下的所有引用。
 *
 * 风格配置按 `MD5(voiceId)` 存在 DataStore，音色删除后无法反查归属，
 * 只在 [VoiceCloneManager.removeClone] 里删音频文件会让这 6 条 key 永久残留；
 * 而重建同名音色又是新的 voiceId，旧配置既用不上也删不掉。
 *
 * 除风格外，音色 id 还散落在三个设置项与预制任务里：不清理的话，
 * 朗读/预制会拿着一个已不存在的音色继续请求，表现为「每段都失败」却看不出原因。
 */
class VoiceRemovalCoordinator(
    private val cloneManager: VoiceCloneManager,
    private val styleConfig: PerVoiceStyleConfig,
    /** 设置项引用清理（可为 null：只做音色+风格删除的旧调用方） */
    private val configManager: ConfigManager? = null,
    /** 预制任务引用清理（可为 null：同上） */
    private val prefetchBookManager: PrefetchBookManager? = null,
) {

    /** 删除音色及其全部引用（风格配置、设置项、预制任务） */
    suspend fun remove(cloneId: String) {
        cloneManager.removeClone(cloneId)
        styleConfig.removeVoice(cloneId)
        configManager?.clearVoiceReferences(cloneId)
        prefetchBookManager?.onVoiceRemoved(cloneId)
    }
}
