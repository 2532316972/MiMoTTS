# AGENTS.md

> AI 编程智能体的「项目护照」，每会话自动加载。主文件只放普适铁律+索引，模块细节拆在 `docs/agent/` 按需读（渐进披露）；只对某模块成立的内容写进对应文档，不进本文件。目标 ≤120 行。

## 简介

MiMoTTS：单模块 Android 应用（Kotlin+Compose），内嵌 NanoHTTPD 服务器（端口 4000）为阅读 App（Legado 等）提供小米 MiMo-V2.5-TTS 语音合成：`GET /api/tts?text=...&voice=...&speed=...`。同一合成业务另有两条出口：系统 TTS 引擎（`tts/`）、预制书（`/api/tts-prefetch`，提前批量合成、播放时查表直返）。

## 构建 / 运行

```bash
.\gradlew.bat :app:compileDebugKotlin                               # 快速编译检查（不打 dex/package，最快）
.\gradlew.bat assembleDebug                                         # 完整 debug 构建
.\gradlew.bat test                                                  # 单测全 JVM 本地，可全量跑（详见 docs/agent/testing.md）
.\gradlew.bat :app:testDebugUnitTest --tests "com.mimotts.SomeTest" # 单个测试类（顶层 test 不收 --tests）
```

- **AI 助手跑 Gradle 一律用 pwsh 工具**（`Set-Location 项目根; .\gradlew.bat ...`），禁用 MSYS Bash 直调 `gradlew.bat`：Bash 层会吞掉输出管道，任务实际在跑但结果传不回来，表现为「长时间无输出假死」（2026-11-11 实测，编译 23:20 已完成但 job 一直无输出）
- 工具链：Gradle 8.7（wrapper）、Kotlin 1.9.20、AGP 8.2.0（根 `build.gradle.kts` plugins 块）、Compose 编译器扩展 1.5.5（须配 Kotlin 1.9.20）；compileSdk/targetSdk 34、minSdk 26、versionCode 6、versionName 2.3.0（`app/build.gradle.kts`；发布前同步远端 `announcement.json` 的 `latest.version`，否则不触发更新/强制更新提示）
- JDK：README 声明 17（仓库无 CI/`.java-version` 固化），开发机实际为 21（如 Android Studio 自带 JBR，用户级 `JAVA_HOME`，未设则 gradlew 报 "JAVA_HOME is not set"；Gradle 8.7+AGP 8.2 用 21 编译与单测正常，声明与实况不一致是已知项）。PATH 用户级新增 Git `cmd` 与 `JAVA_HOME\bin`
- Gradle 缓存使用用户级 `GRADLE_USER_HOME`（各工程共用），`~/.gradle` 可指向它做 junction 双保险（防工具硬写 `~/.gradle`）。**禁在 `gradle.properties` 设 `systemProp.gradle.user.home`**（绝对路径，clone 迁移即错位并产生双份缓存；历史曾指项目内 `.gradle-home/`，理由「规避中文 Windows 路径」已不成立——当前用户目录纯 ASCII）
- 仓库：`settings.gradle.kts` 设 `repositoriesMode = FAIL_ON_PROJECT_REPOS`，仓库只能在 settings 声明（含阿里云镜像、JitPack；国内直连 Google/Maven Central 不稳）。无 CI（`docs/reference/阅读/legado-with-MD3/` 为本地 Legado 源码副本，自带 `.github/workflows`，不属本项目且不入库）

## 架构

单 `:app` 模块，无多模块、无 DI 框架。包（`app/src/main/java/com/mimotts/`）：

- `core/`：配置、MiMo API 客户端与合成编排、段落合成核心、响应装配、文本预处理、音频编解码、日志、段落历史、预制书子包
- `service/`：前台服务编排、NanoHTTPD 路由（`/api/tts`、`/api/tts-prefetch`）、两个请求 handler、通知
- `tts/`：系统 TTS 引擎（协议薄适配+纯 Kotlin 合成核心+音色目录）
- `audio/`：WAV 解码 → 变速变调（Sonic 内嵌源码）→ MP3 主链路；背景音频播放
- `data/`：音色数据模型（克隆 `VoiceClone`/预置 `presetVoices`）
- `ui/`：Compose 界面（首页/合成预览/预制书/设置/音色/引导/日志/公告/崩溃）

主链路：`阅读App → :4000/api/tts → TtsNanoHttpd → TtsRequestHandler → ParagraphSynthesizer → MiMoApiClient → WAV → 变速 → MP3`。端口 4000 硬编码（`ConfigManager.serverPort`→`Defaults.SERVER_PORT`），不可配置、无设置项。类职责表与四条数据流见 [architecture.md](docs/agent/architecture.md)。

## 铁律速查（违反过的都踩过坑）

**全局——任何合成路径/契约改动都适用：**

- **并发必 429**：`MiMoApiClient.serialMutex` 串行锁不许移除，不许新增「抢占/淘汰/在途合并」；回收只走固定 300ms「防抖丢弃」（[mimo-api](docs/agent/mimo-api.md)）
- `readTimeout`/`callTimeout` 均 120s，网络类异常只重试 1 次；最坏总耗时 <300s（`RetryPolicyTest` 锁定；超了阅读 App 会自重试并暂停朗读）（mimo-api）
- 全应用唯一 `MiMoApiClient`（Application 级），HTTP/系统 TTS/应用内预览共用，**禁止各入口各自 new**（多实例并发即 429）（[system-tts](docs/agent/system-tts.md)）
- 全应用唯一 `ParagraphHistory`（Application 级 `paragraphHistory`），HTTP 双链/系统 TTS/预制书共用前文上下文，**禁止各入口各自 new**（克隆音色跨链路语气衔接会分裂）（[system-tts](docs/agent/system-tts.md)）
- 失败语义与装配收口：HTTP 兜底=**裸 2160 字节静音**（不拼段落间隔）；系统 TTS 失败必须回 error、**不许回静音**；防抖放弃不算失败、不记 ERROR；`/api/tts` 与 `/api/tts-prefetch` 只在 `core/ParagraphAudioResponder` 一处装配，handler 不另写（[http-response](docs/agent/http-response.md)）
- 朗读入口先过 `TextPreprocessor.spokeableText`/`stripUnspokenMarkup`（图片、裸链接段按空文本）；`content_filter` 服务端硬拒**不重试**、记 WARN；实时朗读拿排版后文本，**只有预制书拿原始 HTML**（mimo-api · [legado](docs/agent/legado.md)）
- Legado 导入模板必须 `{{java.encodeURI(speakText)}}`（`URLEncoder`→NanoHTTPD `decodePercent` 三方契约），**禁裸 `{{speakText}}`**（会 %uXXXX 编码后断连）（legado）
- **界面文案一律进 `com.mimotts.text`**（按页面一个 object，带插值写 `fun`），禁再往 .kt 里硬编码中文字面量；日志文本、`VoiceData` 音色 id/显示名、用于字符串匹配的识别词不在此列（[copy](docs/agent/copy.md)）

**模块——碰该区域前必读对应文档，全部约束与原因都在文档里：**

- 预制书（`core/prefetch/`、`/api/tts-prefetch`）→ [prefetch-book](docs/agent/prefetch-book.md)：禁合并短行；查表只在 `PrefetchLookupIndex`、书架同步只在 `PrefetchShelfSync`（顶层 `ShelfState`）、正文缓存只在 `PrefetchContentCache`（5 接口，策略不回写 manager；触发=朗读命中 `onPlaybackHit` + 连上阅读服务 `onShelfConnected` 两条路、同一闸门），全量重建完成后一次换表、有效段归零撤掉旧章；离线预检与章节处理共用 `selectChapterResume`（含匹配音色的重做暂存断点）；停服务一律走 5s 晋级宽限+onCreate 占位进前台（fast-ROM 崩溃），起服务前 300ms 复核任务仍在 PROCESSING、所选章全 COMPLETED 直接拒绝起任务（防空转连击）；章节目录进 UI 前必须过 `dedupeChaptersByUrl`（重复 url=LazyColumn key 崩溃，三层防线见文档不许删）；章节页在线分支先渲染本地快照再后台刷新（阅读侧 refreshToc 无超时，干等网络=90s 转圈「永远连不上」，见文档不许删）；批量段跳 300ms 防抖但绝不跳串行锁；旧音色确认弹窗按勾选章判定（`selectedStaleVoiceIds` = 勾选 ∩ 全书旧音色章），不拿全书旧音色章打扰用户（真机「0 章是冰糖旧音色」误报）；换音色重做走「先预制再改」（新音色合成到暂存区、整章成功后才提交替换旧音频，提交前失败/暂停旧音色原样保留；多文件提交不保证崩溃原子性，绝不先删导致阅读未命中回退实时合成）；正文缓存只许有界滚动（命中后按**预制进度前沿**缓存之后 N 章、默认 10、0=关闭且立即清理、无任务的书跳过；已缓存章也连 web 用 `normalizeText` 比对、不符即重写；缓存窗口锚死预制前沿（前沿之后的前 N 章 `take(limit)`，不许沿书目前滑）），禁回潮无界 texts/；章节取正文 web 优先、仅连不上（`LegadoApiException`）才回退缓存；章节 COMPLETED 时联动删该章正文缓存（全文已在 index.json）；离线章节页可勾选集=有音频∪有正文缓存（`offlineSelectable`），离线也有「开始预制」按钮（web 连不上回退正文缓存合成）；任务创建时固化音色与风格（续跑沿用，见「任务快照」节），启动前校验音色存在，删克隆同步清理引用并暂停相关任务；删任务/删音频必须联动正文缓存与章节状态回退；备份导出/恢复（`PrefetchBackup`）ZIP 流式、按章合并、两阶段预览/落盘、任务按 updatedAt 取新、恢复后清正文缓存、运行中禁止导出/恢复；包内必须带整本章节目录（`prefetch/books/<书哈希>/book.json`，cache/ 不进包，恢复后靠它补回目录）与书籍封面（封面缓存键是 bookId 不是 coverUrl，导出/恢复都按 bookId 取），导出与恢复的「有目录」接受条件必须同一条（文档「备份导出与恢复」节）；预制前存储预估固定按 128kbps×4.5字/秒×3000字/章（约 3.6KB/字），控制卡与 >20 章确认弹窗显示本次新增（跳过已完成、半成品按剩余段折算）并读剩余空间，空间不足只红字提醒不拦开始；写盘一律走 `PrefetchStore.writeBytesChecked`（2MB 余量预检，不足抛中文 `InsufficientStorageException`），该异常必须穿透段级/章节级 catch 让任务停成 PAUSED，不许吞成「本章失败」；服务启动不许因 `setServerRunning` 落盘失败而 stopSelf（端口已 listen 就别自杀，见文档「磁盘写满」节）
- 系统 TTS 引擎与风格 → [system-tts](docs/agent/system-tts.md)：只输出裸 PCM16（24kHz 单声道），非 SUCCESS 立即放弃，`onStop` 不能抢占；输出收口 `tts/TtsSink`（失败顺序 start→error→done，码 -8/-6）+ `tts/PcmWriter`，看门狗 120s；**默认音色只有「客户端 setVoice → 应用内选中 → 兜底冰糖」一条链**（设置页与 `system_tts_voice` 已于 2026-11 删除，禁再加「只给系统朗读用」的音色项）；风格写路径只有 `PerVoiceStyleConfig`（禁单字段 setter），决策只有 `StyleResolver`
- UI 读配置 → [config](docs/agent/config.md)：只走 `ConfigManager.uiSnapshot` 热快照，**禁冷 Flow+`collectAsState(initial = …)`**（切 tab 回页闪默认值帧）
- 功能开关 → prefetch-book · [onboarding](docs/agent/onboarding.md)：预制书入口**已无开关**（`PREFETCH_BOOK_ENABLED` 已删除，`MainActivity` 直挂）；`PREFETCH_NEW_FEATURES_ENABLED`（**已钉死 true**：辖预制书备份导入导出，两包恒显恒生效；「预制正文缓存」2026-11 同样放开、不经本开关；保留为紧急回退口，回退须同步 `FeatureFlagsTest`）/`EXPERIMENTAL_SETTINGS_ENABLED`（现仅辖「听书背景音」一卡，「系统 TTS」卡已随页面删除；调试模式/段落历史/结果缓存已成熟双包显示）/`ONBOARDING_GUIDE_ENABLED` 跟随 `BuildConfig.DEBUG`；改开关须同步 12.dp `Spacer` 门控与 `FeatureFlagsTest`
- 主题 → [theme](docs/agent/theme.md)：换色=整屏颜色插值（禁 `Crossfade`/`key()` 重建整树）；深色只用 `isDarkTheme()` 判；`surfaceTint` 不改回 `primary`；`AndroidView` 内原生 View 手动上色
- 二级页导航/返回手势 → [navigation](docs/agent/navigation.md)：二级页返回统一走 MainActivity 中央 PredictiveBackHandler（`closeCurrent`），**新二级页禁自带 BackHandler**；转场位姿只由 `SecondaryPageTransition.transitionPose` 计算；后层按 `selectedTab` 渲染（禁按 screenOrder）；底栏静态属于后层（禁放回 Scaffold `bottomBar`，否则退场期 padding 残留会垫出黑带）
- 崩溃检测 → [crash](docs/agent/crash.md)：`hasUncleanExit()` 必须在 `markRunning()` 之前快照；排除覆盖安装（APK `lastUpdateTime`）与用户强行停止（`REASON_USER_REQUESTED`）

**通用纪律**（本文件）：改动小而聚焦、一次一件事、不做没要求的大重构；测试只跑受影响部分；**动模块前先读对应主题文档，改完同步该文档铁律段与本节**；提交遵循 conventional commits（`type(scope): 中文描述`）；注释/UI 文案/文档一律简体中文。

**安全**（本文件）：密钥、口令只放 `keystore.properties` 或环境变量，不写进代码/日志/提交。

## 文档索引（`docs/agent/`，按任务读）

[architecture](docs/agent/architecture.md)（定位能力/类、四条数据流）· [config](docs/agent/config.md)（UI 读配置/加设置项/切页闪烁）· [navigation](docs/agent/navigation.md)（二级页转场/预测式返回/底栏显隐）· [mimo-api](docs/agent/mimo-api.md)（请求路径/重试/超时/结果缓存/响应解析）· [http-response](docs/agent/http-response.md)（`/api/tts` 响应/静音兜底/策略拒绝）· [system-tts](docs/agent/system-tts.md)（系统 TTS 引擎/音色目录/风格读写）· [prefetch-book](docs/agent/prefetch-book.md)（预制书：生成/查表/离线书架/删除/调度/断点续传）· [onboarding](docs/agent/onboarding.md)（页面级新手引导）· [theme](docs/agent/theme.md)（主题/配色/启动画面/状态栏/顶栏）· [crash](docs/agent/crash.md)（崩溃弹窗/异常退出检测）· [legado](docs/agent/legado.md)（服务端契约/导入配置/编码往返/Legado 缓存语义）· [testing](docs/agent/testing.md)（测试规模/共享夹具）· [copy](docs/agent/copy.md)（界面文案集中管理：改一句话去哪找/哪些串不能搬）

## 本机环境与项目约定

- 签名：可选。根 `keystore.properties`（`.gitignore` 忽略、须备份）有效时 debug/release 共用 `keystore/mimotts-release.jks`，可原地覆盖升级；缺失时回退默认签名（debug 用调试签名、release 未签名），新克隆可直接构建。签名不一致覆盖安装报 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`（错误码 -7），只能卸载重装
- MiMo 端点：`https://api.xiaomimimo.com/v1/chat/completions`（`ConfigManager` 常量 `Defaults.API_URL`，经 `apiUrl` Flow 暴露、`setApiUrl` 改）
- 构建杂项：无额外 lint/typecheck（仅 Gradle 任务）；R8/Proguard 未启用（`isMinifyEnabled = false`）、无自定义规则；`android.injected.testOnly=false`（debug 包可直接安装免卸载）；`app/build.gradle.kts` 的 `kotlinOptions.freeCompilerArgs` 启用 `experimentalStrongSkipping=true`
- 依赖：NanoHTTPD、LAME、OkHttp、Gson、DataStore Preferences、Markwon、Security-Crypto、`kotlinx-coroutines-android`、ViewModel Compose、Compose、AndroidX、`mockwebserver`/`mockk`；Sonic 为内嵌源码非依赖
- 目录：`docs/reference/`=本地参考材料（含 Legado，部分自带独立 AGENTS.md，非源码；仅 `announcement-system/SKILL.md` 入库）；`scripts/`（`generate_app_icon_vector.py` 出图到 `scripts/output/`、`bench_voiceclone.mjs`、`theme-probe/`=主题切换逐帧诊断脚本）；仓库根 `m3jar/`=本地反编译 material3 class（对应 1.1.2 源码 `AppBar.kt:1049-1052`）核对 M3 行为，不参与构建、不入库
- 打包安装：**没有手动脚本**（旧的 `build-env.sh` / `scripts/build-install.sh` 已于 2026-11-30 删除）。需要出包时直接叫 AI 助手做——它在 DSH 的 Ubuntu 环境里跑 `sh ./gradlew --console=plain -Pandroid.aapt2FromMavenOverride=/usr/bin/aapt2 :app:assembleDebug`（或 `assembleRelease`），产物落在 `build/`；再把 APK 拷到设备临时目录用 root `pm install -r` 安装（`pm` 读不了共享存储的 FUSE，必须中转）。构建产物命名 `MiMoTTS-<版本>-<变体>-<月日-时分>.apk`；缺 `keystore.properties` 时回退默认签名，不阻塞构建

## 维护约定

细节先写 `docs/agent/` 对应文档（主文件只留普适禁令与一行指针）；动模块就同步该文档铁律段与主文件铁律节；写「文件:行号+函数名」指针、不贴大段代码；新主题新建 `docs/agent/<主题>.md` 并在文档索引加行，文档间相对链接互指。