package com.mimotts.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 媒体会话闸门纯判定逻辑测试（不触碰 Android 框架）。
 *
 * 判定语义定稿：
 * - AUTO 只看来源 App 的媒体会话：PLAYING 即放，NOT_PLAYING 即停；
 *   信号不可用（未选择来源/未授权/查询失败）一律不放。
 *   旧版「本服务合成流量」判定已删除（段落间隙流量会过期、暂停后预下载流量仍在）。
 * - 来源未选择或查询失败 → 不可用；找不到目标包会话 → 明确没在播（会话已释放=停止，
 *   来源 App 被卸载时也走这一支）。
 */
class MediaSessionGateTest {

    private fun snap(pkg: String, playing: Boolean) =
        MediaSessionGate.SessionSnapshot(packageName = pkg, isPlaying = playing)

    // ---- evaluate：信号计算 ----

    @Test
    fun `未选择来源时信号不可用`() {
        assertEquals(MediaSessionSignal.UNAVAILABLE, MediaSessionGate.evaluate(null, emptyList()))
        assertEquals(MediaSessionSignal.UNAVAILABLE, MediaSessionGate.evaluate("", emptyList()))
        assertEquals(MediaSessionSignal.UNAVAILABLE, MediaSessionGate.evaluate("  ", emptyList()))
    }

    @Test
    fun `查询失败时信号不可用`() {
        assertEquals(
            MediaSessionSignal.UNAVAILABLE,
            MediaSessionGate.evaluate("io.legato.app", null)
        )
    }

    @Test
    fun `来源 App 已卸载时按没在播处理`() {
        // 陈旧选择不会永久拦停：查不到目标包会话即「没在播」，朗读正常时其它包在播也不算它
        val sessions = listOf(snap("com.spotify.music", true))
        assertEquals(MediaSessionSignal.NOT_PLAYING, MediaSessionGate.evaluate("io.legato.app", sessions))
    }

    @Test
    fun `目标包会话在播则信号为播放中`() {
        val sessions = listOf(
            snap("com.android.chrome", false),
            snap("io.legato.app", true)
        )
        assertEquals(MediaSessionSignal.PLAYING, MediaSessionGate.evaluate("io.legato.app", sessions))
    }

    @Test
    fun `目标包会话暂停则信号为没在播`() {
        val sessions = listOf(snap("io.legato.app", false))
        assertEquals(MediaSessionSignal.NOT_PLAYING, MediaSessionGate.evaluate("io.legato.app", sessions))
    }

    @Test
    fun `目标包无会话视为没在播`() {
        val sessions = listOf(snap("com.spotify.music", true))
        assertEquals(MediaSessionSignal.NOT_PLAYING, MediaSessionGate.evaluate("io.legato.app", sessions))
    }

    @Test
    fun `其它 App 在播不影响目标包判定`() {
        // 症状 B 的回归用例：远控/音乐 App 出声时，阅读 App 会话仍是判定对象
        val sessions = listOf(
            snap("com.spotify.music", true),
            snap("io.legato.app", true)
        )
        assertEquals(MediaSessionSignal.PLAYING, MediaSessionGate.evaluate("io.legato.app", sessions))
    }

    // ---- autoStartAllowed：起播判定矩阵 ----

    @Test
    fun `会话播放中即允许起播`() {
        assertTrue(MediaSessionGate.autoStartAllowed(MediaSessionSignal.PLAYING))
    }

    @Test
    fun `会话暂停或停止一律不起播`() {
        // 症状 A/B 的核心修复：暂停/停止后预下载流量仍在，但会话已暂停 → 不起播
        assertFalse(MediaSessionGate.autoStartAllowed(MediaSessionSignal.NOT_PLAYING))
    }

    @Test
    fun `信号不可用时一律不起播`() {
        // 旧版流量兜底已删除：未选择来源/未授权/查询失败时宁可不出声
        assertFalse(MediaSessionGate.autoStartAllowed(MediaSessionSignal.UNAVAILABLE))
    }
}
