package com.mimotts.core

import android.app.ApplicationExitInfo
import android.content.Context
import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CrashHandlerTest {

    private val prefs = FakeSharedPreferences()

    @Before
    fun setUp() {
        CrashHandler.initForTest(prefs)
        CrashHandler.clearCrash()
        LogManager.setDebugMode(false)
        LogManager.clear()
    }

    @Test
    fun `saveCrash records crash and clears running flag`() {
        CrashHandler.markRunning()
        assertTrue(CrashHandler.hasUncleanExit())

        CrashHandler.saveCrash(RuntimeException("test crash"))

        assertTrue(CrashHandler.hasCrash())
        assertFalse(CrashHandler.hasUncleanExit())
        assertTrue(CrashHandler.getCrashLog()!!.contains("test crash"))
    }

    @Test
    fun `saveCrash increments crash count`() {
        CrashHandler.saveCrash(RuntimeException("crash one"))
        CrashHandler.saveCrash(RuntimeException("crash two"))
        CrashHandler.saveCrash(RuntimeException("crash three"))

        assertEquals(3, CrashHandler.getCrashCount())
    }

    @Test
    fun `saveCrash includes recent logs as context`() {
        LogManager.i("TtsServer", "request received")
        LogManager.e("TtsServer", "synthesis failed")

        CrashHandler.saveCrash(RuntimeException("boom"))

        val crashLog = CrashHandler.getCrashLog()!!
        assertTrue(crashLog.contains("request received"))
        assertTrue(crashLog.contains("synthesis failed"))
    }

    @Test
    fun `clearCrash removes crash record`() {
        CrashHandler.saveCrash(RuntimeException("boom"))
        CrashHandler.clearCrash()

        assertFalse(CrashHandler.hasCrash())
        assertEquals(null, CrashHandler.getCrashLog())
    }

    @Test
    fun `markRunning without clean exit leaves unclean exit flag`() {
        CrashHandler.markRunning()

        assertTrue(CrashHandler.hasUncleanExit())
        assertFalse(CrashHandler.hasCrash())
    }

    @Test
    fun `clearRunning removes unclean exit flag on graceful leave`() {
        CrashHandler.markRunning()

        // 用户正常离开（MainActivity.onStop）后，下次启动不该再报「上次异常退出」
        CrashHandler.clearRunning()

        assertFalse(CrashHandler.hasUncleanExit())
        assertFalse(CrashHandler.hasCrash())
    }

    @Test
    fun `beginSession does not report unclean exit when previous session left cleanly`() {
        // 首次启动：没有残留标记
        CrashHandler.beginSession()
        assertFalse(CrashHandler.consumePreviousSessionUnclean())
        // 但本次运行已经置位（崩溃检测要靠它）
        assertTrue(CrashHandler.hasUncleanExit())

        // 用户正常离开 → 再次启动仍然不该报
        CrashHandler.clearRunning()
        CrashHandler.beginSession()
        assertFalse(CrashHandler.consumePreviousSessionUnclean())
        assertFalse(CrashHandler.hasCrash())
    }

    @Test
    fun `beginSession reports unclean exit when previous session was killed`() {
        CrashHandler.beginSession()
        // 进程被系统杀掉：既不走 clearRunning，也不走 saveCrash

        CrashHandler.beginSession()
        assertTrue(CrashHandler.consumePreviousSessionUnclean())
        // 结论只消费一次：Activity 重建（旋屏 / 换主题）不该再弹一遍
        assertFalse(CrashHandler.consumePreviousSessionUnclean())
    }

    @Test
    fun `user-requested force stop is not reported as unclean exit`() {
        // 强行停止 / adb am force-stop 直接杀进程，走不到 onStop，残留「运行中」标记
        CrashHandler.initForTest(prefs, lastExitReason = ApplicationExitInfo.REASON_USER_REQUESTED)
        CrashHandler.markRunning()
        assertFalse(CrashHandler.hasUncleanExit())

        CrashHandler.initForTest(prefs, lastExitReason = ApplicationExitInfo.REASON_USER_REQUESTED)
        CrashHandler.beginSession()
        assertFalse(CrashHandler.consumePreviousSessionUnclean())

        // 其他退出原因（如系统内存回收）不是用户主动停止，仍要报出来
        CrashHandler.initForTest(prefs, lastExitReason = ApplicationExitInfo.REASON_LOW_MEMORY)
        CrashHandler.markRunning()
        assertTrue(CrashHandler.hasUncleanExit())
    }

    @Test
    fun `dispatchUncaughtException saves report then delegates to previous handler`() {
        val previous = RecordingHandler()
        val exception = RuntimeException("dispatch boom")
        val thread = Thread.currentThread()
        CrashHandler.markRunning()

        CrashHandler.dispatchUncaughtException(thread, exception, previous)

        assertEquals(1, previous.invocations)
        assertSame(thread, previous.lastThread)
        assertSame(exception, previous.lastThrowable)
        assertTrue(CrashHandler.hasCrash())
        // 保存崩溃后必须清除运行中标记，避免下次启动误报「非正常退出」
        assertFalse(CrashHandler.hasUncleanExit())
        val crashLog = CrashHandler.getCrashLog()!!
        assertTrue(crashLog.contains("dispatch boom"))
        assertTrue(crashLog.contains("线程: ${thread.name}"))
    }

    @Test
    fun `dispatchUncaughtException still delegates when saving fails`() {
        CrashHandler.initForTest(ThrowingEditSharedPreferences(prefs))
        val previous = RecordingHandler()

        CrashHandler.dispatchUncaughtException(Thread.currentThread(), RuntimeException("save fails"), previous)

        // 保存失败不能阻断委托，否则进程无法按系统默认行为终止
        assertEquals(1, previous.invocations)
        assertFalse(CrashHandler.hasCrash())
    }

    @Test
    fun `install registers global handler and is idempotent`() {
        val original = Thread.getDefaultUncaughtExceptionHandler()
        try {
            CrashHandler.install()
            assertSame(CrashHandler.uncaughtExceptionHandler, Thread.getDefaultUncaughtExceptionHandler())

            CrashHandler.install()
            assertSame(CrashHandler.uncaughtExceptionHandler, Thread.getDefaultUncaughtExceptionHandler())
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(original)
        }
    }
}

/** 记录委托调用的假「上一个处理器」。 */
private class RecordingHandler : Thread.UncaughtExceptionHandler {
    var invocations = 0
    var lastThread: Thread? = null
    var lastThrowable: Throwable? = null

    override fun uncaughtException(thread: Thread, throwable: Throwable) {
        invocations++
        lastThread = thread
        lastThrowable = throwable
    }
}

/** edit() 即抛异常的 prefs，用于模拟崩溃时报告落盘失败。 */
private class ThrowingEditSharedPreferences(
    private val delegate: SharedPreferences
) : SharedPreferences by delegate {
    override fun edit(): SharedPreferences.Editor = throw RuntimeException("disk full")
}