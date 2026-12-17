# 测试

> 由 `AGENTS.md` 拆分而来（渐进披露 / progressive disclosure）。触发条件：写/改测试、准备跑测试时。
> 只读与当前任务相关的文档；不要一次全读。

# 测试

- 单元测试：JUnit 4（`unitTests.isReturnDefaultValues = true`，Android stub 调用返回默认值，测试无需 Robolectric）；仪器测试：Espresso + Compose UI Testing；测试运行器：`AndroidJUnitRunner`；无快照测试
- **单元测试全部为 JVM 本地测试，不打真实 MiMo API**：网络行为一律经 MockWebServer（本地端口）验证，如 `MiMoApiDebounceTest`（防抖丢弃：窗口内被取代的请求抛 `DebounceDropException`，调用方兜底静音）、`MiMoApiSerializationTest`（串行锁：两个真正执行的请求不会并发到达 MockWebServer）、`MiMoApiResponseParseTest`（响应解析容错）。因此 `.\gradlew.bat test` 可直接全量运行
- 单元测试任务用 `.\gradlew.bat :app:testDebugUnitTest --tests "..."`（顶层 `test` 不接受 `--tests`）
- **mockk 用例在手机 proot 环境需要额外 JVM 参数**：proot 不转发 JVM 自附加所需的信号，ByteBuddy 自附加会 10.5s 超时（`AttachNotSupportedException: target process doesn't respond within 10500ms`），表现为整类 `ExceptionInInitializerError` / `Could not initialize class io.mockk.impl.JvmMockKGateway`。本机已在 `~/.gradle/init.d/mockk-attach.init.gradle` 给 Test 任务加 `-XX:+UnlockDiagnosticVMOptions -XX:+StartAttachListener` 解决（JVM 启动即开 attach 监听器）；换机器再遇到同样报错照此加参数即可，与本仓库代码无关，不要为此改测试代码或删 mockk
- **MockWebServer 用例在手机 proot 环境会「假失败」**：`mockServer.shutdown()` 抛 `java.io.IOException: Gave up waiting for queue to shut down`（栈固定 `okhttp3.mockwebserver.MockWebServer.shutdown(MockWebServer.kt:454)`，来自各测试类 `tearDown`），每个用例固定 ~5.5s 才抛。proot 下 Socket 关闭的握手/线程收敛不正常所致，**用例逻辑本身是过的**。表现为整类全红（`MiMoApiDebounceTest` 9/9、`MiMoApiResponseParseTest` 10/10、`MiMoApiSerializationTest` 1/1，`PrefetchBookManagerTest` 里用到 MockWebServer 的那一条）。2026-11 实测确认与本仓库代码无关：**不要为它改测试代码或删 `shutdown()`**；换到真机/正常 Linux 跑即可，或把该类的失败只当环境噪声看
- **共享测试夹具**（`core/` 下 3 个，可复用）：`FakeSharedPreferences`、`InMemoryTtsRequestConfig`、`InMemoryPerVoiceStyleConfig`
- **测试规模**：`app/src/test` 共 93 个测试类 / 917 个用例（另有 3 个夹具），`app/src/androidTest` 1 个仪器测试类
  - 系统 TTS：`ParagraphSynthesizerTest`（与 HTTP 共用合成核心）、`TtsVoiceCatalogTest`（含英文音色尊重用户设置）、`TtsSinkTest`（协议状态机：失败顺序 start→error→done、错误码 -8/-6、客户端中止、重复收尾幂等）、`WavPcmWriterTest`（分片上限与偶数字节、清洗后字符→原文区间、段落静音不参与映射、立体声下混）、`SystemTtsEngineTest`（空文本静音、失败→错误码映射、成功回调时机、默认音色链含克隆音色、语速音调钳位）、`TtsEngineContractTest`（CheckVoiceData/GetSampleText 握手）、`TextPreprocessorTest`（清洗文本与原文下标映射）、`ParagraphHistoryTest`（已随类移至 core 包）
  - 预制书：`core/prefetch/` 下 5 个（文本算法/存储/阅读客户端/任务机/`PrefetchEtaTest` 耗时估算口径）+ `PrefetchRequestHandlerTest` + `ui/book/DisplayBooksResolverTest`（书架网格展示口径）+ `ui/book/PrefetchDeleteTargetsTest`（批量删除目标口径）+ `ui/book/PrefetchVoiceOptionsTest`（音色选项口径）
  - 批量合成跳过防抖：`MiMoApiDebounceTest` 内两例（批量标记的连发不被放弃、不白等 300ms 窗口）
  - 新手引导：`ui/onboarding/GuideControllerTest`（步骤跳过、落盘回调时机、重播认领；共 **25** 例）
- 历史上曾有 4 个内含真实 API Key 的调优脚本（`MiMoCloneServerTest`、`MiMoCloneBenchmarkTest`、`MiMoCloneIntervalTest`、`MiMoAdaptiveTest`）与恒真断言的 `MiMoApiServerTest`，其结论已沉淀至本文档「实测耗时模型」与 `RetryPolicy` 常量注释，已于 2026-09 清理删除；如需重新调研可从 git 历史找回
