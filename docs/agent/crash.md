# 崩溃 / 异常退出提示

> 由 `AGENTS.md` 拆分而来（渐进披露 / progressive disclosure）。触发条件：改 CrashHandler 或崩溃弹窗时，必读。
> 只读与当前任务相关的文档；不要一次全读。

# 崩溃/异常退出提示（`core/CrashHandler` + `ui/crash/CrashDialog`，改动前必读）

异常退出看 SharedPreferences 的 `is_running`：`beginSession` 置位，离开（`MainActivity.onStop`/`onDestroy(isFinishing)`）清除，留着=上次被杀。**必须先快照再置位**：`previousSessionUnclean = hasUncleanExit()` 在 `markRunning()` 之前，否则冷启动误报；快照存内存（`consumePreviousSessionUnclean` 读过即清），否则 Activity 重建重复弹窗。

**覆盖安装必须排除**：`adb install -r`/应用商店更新**强杀**进程，退出连 `onStop` 走不到，标记残留。判据：APK `lastUpdateTime`（`getPackageInfo(...).lastUpdateTime`）比 `crash_prefs` 的 `last_update_time` 新即覆盖安装，`hasUncleanExit()` 返回 false；`beginSession` 在快照**之后**才写新时间戳，同一会话内不误判两次。该时间戳只有外部安装能改，真崩溃仍报得出。

**用户强行停止也不算异常**：`adb am force-stop` / 系统设置的「强行停止」同样是直接杀进程、`onStop` 走不到，`is_running` 残留会误弹「异常退出」。API 30+ 用 `ActivityManager.getHistoricalProcessExitReasons(pkg, 0, 1)` 取最近一次退出原因，`REASON_USER_REQUESTED`（含 FORCE STOP）直接判为非异常；低版本或查询失败退回旧的标记判断，系统内存回收等其他原因照报。JVM 单测经 `initForTest(prefs, ..., lastExitReason = ...)` 注入退出原因，勿在测试里调系统 API。
