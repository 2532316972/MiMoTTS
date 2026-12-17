# 架构地图

> 由 `AGENTS.md` 拆分而来（渐进披露 / progressive disclosure）。触发条件：要定位某个能力在哪个包/文件时。
> 只读与当前任务相关的文档；不要一次全读。

## 核心包（`app/src/main/java/com/mimotts/`）

| 包 | 职责 |
|---|---|
| `core/` | 配置管理（`ConfigManager` 实现 `TtsRequestConfig`/`TtsCoreConfig`/`RuntimeConfig`/`PrefetchVoiceConfig` 共 **4** 个窄接口，见 `ConfigManager.kt:33`）、API 客户端与合成编排（`MiMoApiClient`）、合成能力抽象接口（`TtsSynthesizer`）、**段落合成核心（`ParagraphSynthesizer`：风格决策+克隆/预置分流+历史，HTTP 与系统 TTS 共用）**、**段落音频响应装配（`ParagraphAudioResponder`：「一段文本 → 可播放响应字节」的全部失败语义收口，`/api/tts` 与 `/api/tts-prefetch` 回退分支共用，见「HTTP 响应装配」一节）**、文本预处理（`TextPreprocessor`：纯函数风格标签+内容构建）、音频编解码（`AudioConverter`，**LAME 编码实现实际在此**）、崩溃处理（`CrashHandler`）、音色克隆管理（`VoiceCloneManager`）、**段落历史（`ParagraphHistory`：按音色维护的历史段落上下文，供克隆合成做情绪/语气衔接，去重只是其副作用）**、日志（`LogManager`）、**实时需求信号（`RealtimeDemand`，预制让位用）**、**预制书（`prefetch/` 子包：`PrefetchBookManager` 编排 + 深模块 `PrefetchLookupIndex` 查表 / `PrefetchShelfSync` 书架同步 / `PrefetchContentCache` 正文缓存 / `PrefetchStore` 落盘，见「预制书功能约束」一节）** |
| `service/` | `TtsForegroundService`（编排层：组装 handler/httpd/通知、Wake/WiFi 锁、更新检查）、`TtsNanoHttpd`（HTTP adapter，路由 `/api/tts` 与 `/api/tts-prefetch`）、`TtsRequestHandler`（`/api/tts` 的 HTTP 适配器：结果映射 200/400 + 请求日志 + 实时需求信号；装配委托 `core/ParagraphAudioResponder`）、`PrefetchRequestHandler`（预制书播放端点 `/api/tts-prefetch`：查表命中本地变速、未命中回退实时合成；装配同样委托 `core/ParagraphAudioResponder`）、`TtsNotificationManager`（通知 adapter） |
| `tts/` | **Android 系统 TTS 引擎**：`MimoTtsEngineService`（`TextToSpeechService` 薄适配：语言/音色/PCM 协议翻译）、`SystemTtsEngine`（纯 Kotlin 合成编排：空文本静音、音色解析、120s 看门狗、失败→错误码）、`TtsSink`（协议状态机：start→error→done 顺序与错误码）、`PcmWriter`/`WavPcmWriter`（WAV→PCM、变速变调、分片、`onRangeStart` 逐字区间映射回原文）、`TtsVoiceCatalog`（预置+克隆音色目录，Voice name↔音色 id 解析） |
| `audio/` | `AudioPipeline`（WAV → 变速 → MP3 主链路）、PCM 解码（`WavDecoder`、`AudioDecoder`）、变速变调（Sonic 内嵌源码 `audio/sonic/Sonic.java`，`SonicSpeedConverter.changeSpeed` 支持可选 pitch）、背景音频播放（`BackgroundAudioPlayer` 门面 + `AudioPlaybackEngine`/`BackgroundAudioController`/`Provider`）、媒体会话闸门（`MediaSessionGate` 判定来源 App 真实播放状态 + `MediaSessionWatchService` 空通知监听服务，仅取得 `getActiveSessions` 查询资格，不读通知）；包内日志统一走 `AudioLogger` 接口（seam，默认桥接 core/`LogManager`，测试可注入 fake） |
| `data/` | 音色数据模型：克隆音色（`VoiceClone`）+ 预置音色（`VoiceData` 的 `VoiceItem`/`presetVoices`） |
| `ui/` | Compose 界面：`home/`（真正的首页，`MainActivity.kt:466` 挂载 `HomeContent`）、`preview/`（预览页 + `MainBottomNavigation`；预制书占位卡片 `BookScreenPreview.kt` 已随开关钉死删除，紧急回退时需重建）、`book/`（预制书 tab 真实页面 `PrefetchBookScreen.kt`，文件头 `PREFETCH_BOOK_ENABLED` 开关**钉死 true**，debug / release 均显示；需紧急回退入口时改回 `BuildConfig.DEBUG`）、`synthesis/`（含 `SynthesisViewModel`）、`settings/`、`voice/`、`onboarding/`（首次启动欢迎引导 + **页面级遮罩引导**，见「页面级新手引导」一节）、`log/`（日志页；调试页/悬浮窗的显示过滤 `filterDebugLogs` 在 `ui/log/LogScreen.kt`，属 UI 展示策略）、`announcement/`、`crash/`、`designsystem/`（`DesignSystem.kt` 通用组件） |

## 数据流

阅读 App → HTTP `GET :4000/api/tts` → `TtsNanoHttpd` → `TtsRequestHandler` → `ParagraphSynthesizer`（core，风格/克隆/历史）→ `TtsSynthesizer` → `MiMoApiClient`（调用 MiMo API）→ WAV → 可选变速 → MP3 → 响应

阅读 App（预制模式引擎）→ HTTP `GET :4000/api/tts-prefetch?text=&speed=` → `TtsNanoHttpd` → `PrefetchRequestHandler` → `PrefetchBookManager.findAudioByText` → `PrefetchLookupIndex`（归一化/LCS 查表、全量一次换表/段级增量更新、本地库派生）→ 命中：原速段落 MP3 按请求语速本地变速（`AudioDecoder` 解码 + `processPcm16`）；未命中：`ParagraphSynthesizer` 实时合成（应用当前音色/请求语速）→ MP3 → 响应

预制书任务：UI（tab 2）→ `PrefetchBookManager.startTask` → 阅读 Web 服务取正文（`LegadoWebClient`）→ 按 `\n` 分段 → `ParagraphSynthesizer` 串行合成 → `AudioPipeline` 转 MP3 → `PrefetchStore` 落盘（`filesDir/prefetch/books/<hash>/chapters/<hash>/{index.json, audio/seg_XXX.mp3}` + 渐进写索引，断点续传）

任何 App → 系统 TTS 框架 → `MimoTtsEngineService` → `SystemTtsEngine` → `ParagraphSynthesizer`（同一套业务）→ `MiMoApiClient` → WAV → 解码 PCM → 可选变速变调 → PCM16 分片回调

注意：音频全链路采样率 24000 Hz（见 `AudioConverter.SAMPLE_RATE`）；`AudioPipeline` 中 `speed == 10`（原速）走旁路快路径，跳过变速直接编码。

## 重要：NanoHTTPD 监听端口 4000

端口硬编码在 `ConfigManager.serverPort`，阅读 App 需指向 `http://<设备IP>:4000/api/tts`。
