package com.mimotts.core

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import java.security.MessageDigest

/**
 * 基于 DataStore 的按音色独立风格配置管理器。
 *
 * key 结构：MD5(voiceId) + 后缀，例如 `e10adc3949ba59abbe56e057f20f883e_style_instruction`。
 * 未配置的音色读回 [PerVoiceStyleConfig.StyleSnapshot] 默认值。
 *
 * 所有写入都走 [DataStore.edit]（一次事务内完成），确保「要么全写进去、要么没写」：
 * 风格页一次编辑涉及 5 个字段，分 5 次事务写在中途失败会留下半截状态
 * （模式已切、指令没跟上），这类状态对用户完全不可见却会改变实际朗读效果。
 */
class PerVoiceStyleManager(
    private val dataStore: DataStore<Preferences>,
) : PerVoiceStyleConfig {

    private fun md5(input: String): String {
        val bytes = MessageDigest.getInstance("MD5").digest(input.toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun key(voiceId: String, suffix: String) =
        stringPreferencesKey("${md5(voiceId)}_$suffix")

    private fun intKey(voiceId: String, suffix: String) =
        intPreferencesKey("${md5(voiceId)}_$suffix")

    /** 从一份 Preferences 读出该音色的风格快照（缺字段用默认值） */
    private fun Preferences.readStyle(voiceId: String): PerVoiceStyleConfig.StyleSnapshot =
        PerVoiceStyleConfig.StyleSnapshot(
            styleInstruction = this[key(voiceId, "style_instruction")] ?: "",
            styleDirector = this[key(voiceId, "style_director")] ?: "",
            styleTag = this[key(voiceId, "style_tag")] ?: "",
            styleScope = this[key(voiceId, "style_scope")] ?: PerVoiceStyleConfig.SCOPE_ALL,
            styleMode = this[intKey(voiceId, "style_mode")] ?: 0,
        )

    /** 把一份风格快照写进一份可写 Preferences（覆盖式，5 个字段全写） */
    private fun MutablePreferences.writeStyle(
        voiceId: String,
        snapshot: PerVoiceStyleConfig.StyleSnapshot,
    ) {
        this[key(voiceId, "style_instruction")] = snapshot.styleInstruction
        this[key(voiceId, "style_director")] = snapshot.styleDirector
        this[key(voiceId, "style_tag")] = snapshot.styleTag
        this[key(voiceId, "style_scope")] = snapshot.styleScope
        this[intKey(voiceId, "style_mode")] = snapshot.styleMode
    }

    override suspend fun styleSnapshot(voiceId: String): PerVoiceStyleConfig.StyleSnapshot =
        dataStore.data.first().readStyle(voiceId)

    override suspend fun saveStyle(voiceId: String, snapshot: PerVoiceStyleConfig.StyleSnapshot) {
        dataStore.edit { it.writeStyle(voiceId, snapshot) }
    }

    /**
     * 读改写在**同一个事务**里完成：edit 块内读到的就是当前已持久化的值，
     * 不必先 first() 再 edit()（那两步之间可能被别的写入插队）。
     */
    override suspend fun updateStyle(
        voiceId: String,
        transform: PerVoiceStyleConfig.StyleSnapshot.() -> PerVoiceStyleConfig.StyleSnapshot,
    ) {
        dataStore.edit { prefs ->
            prefs.writeStyle(voiceId, prefs.readStyle(voiceId).transform())
        }
    }

    override suspend fun removeVoice(voiceId: String) {
        // 一次事务删干净：六种 key 的类型不同，分别 remove，避免残留任何一种
        dataStore.edit { prefs ->
            prefs.remove(key(voiceId, "style_instruction"))
            prefs.remove(key(voiceId, "style_director"))
            prefs.remove(key(voiceId, "style_tag"))
            prefs.remove(key(voiceId, "style_scope"))
            prefs.remove(intKey(voiceId, "style_mode"))
        }
    }
}
