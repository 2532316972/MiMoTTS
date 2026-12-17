# 系统 TTS 引擎约束

> 由 `AGENTS.md` 拆分而来（渐进披露 / progressive disclosure）。触发条件：改 tts/ 包、系统语音引擎、风格配置读写时，必读。
> 只读与当前任务相关的文档；不要一次全读。

## 系统 TTS 引擎约束（`tts/`，改动前必读）

本应用同时注册为 Android 系统语音引擎（Manifest：`MimoTtsEngineService`，经 `TTS_SERVICE` intent-filter 被发现），与 HTTP 服务相互独立、可同时可用：

- **只能输出裸 PCM16**：`SynthesisCallback.start(24000, ENCODING_PCM_16BIT, 1)` 声明格式；`audioAvailable` 每片 ≤ `getMaxBufferSize()`（固定 8192 字节），须检查返回值（非 SUCCESS 即客户端已停止，立即放弃，不调 `done()`）。WAV 须经 `WavDecoder` 解码，不能写 WAV/MP3 容器。输出收口只有两处：`tts/TtsSink`（`TtsAudioPort` 端口 + 状态机）与 `tts/PcmWriter`（`WavPcmWriter` 负责解码/变速变调/分片/字符区间），`MimoTtsEngineService.FrameworkSink` 只做原样转发，**禁止在服务里直接调 `callback.start/audioAvailable`**。
- **失败派发顺序必须是 start → error → done**（`TtsSink.fail`）：`PlaybackSynthesisCallback.start()` 一旦发现状态码非 SUCCESS 会直接 return `TextToSpeech.ERROR`（不置 started），而 `TextToSpeechService` 的兜底 `done()` 只在 hasStarted 时执行——先 error 再 start 会让 utterance 悬挂、客户端永远收不到 `onError`。错误码用框架常量：`ERROR_INVALID_REQUEST = -8`、`ERROR_NETWORK = -6`（`TtsFailure` 枚举，含 Key 失效/网络/超时/强制更新拦截等映射）。`start` 被客户端拒绝、或 `audioAvailable` 返回非 SUCCESS 时只置结束态，不再补派发。
- **单实例 MiMoApiClient**：HTTP 服务（`ServiceComponents.apiClient`）、系统 TTS 引擎、应用内预览共享 Application 的 `ttsSynthesizer` 单例，`serialMutex` 串行锁与短期结果缓存都作用于该实例。**不要在各入口各自 new `MiMoApiClient`**，多实例并发即 429。
- **单实例 ParagraphHistory（段落历史）**：HTTP 双链（`ServiceComponents.paragraphHistory` → app 单例）、系统 TTS 引擎（`MimoTtsEngineService` → app 单例）、预制书（`prefetchBookManager` → app 单例）共享 Application 上的同一实例（按音色分桶，FIFO 3 条 + TTL 10 分钟）。**不要在各入口各自 new**：克隆音色的前文上下文分裂后，预制书记下的历史对实时朗读无效，同一音色跨链路语气衔接对不上。
- **合成业务唯一入口**：`core/ParagraphSynthesizer`，HTTP（`TtsRequestHandler`）与系统 TTS（`SystemTtsEngine`）都委托它，差异仅在传输语义：HTTP 失败兜底静音 MP3，系统 TTS 失败回传错误码。风格作用域上二者同属外部调用（`StyleResolver.StyleSource.EXTERNAL`，`HTTP_ONLY` 生效，UI 文案「外部调用」）；应用内预览用 `StyleSource.APP`。
- **风格配置只有一套写路径**：`core/PerVoiceStyleConfig` 是按音色的风格存储，接口只有 4 个方法——`styleSnapshot`（读）、`saveStyle`（整份快照、**一次事务**）、`updateStyle`（读改写、一次事务）、`removeVoice`。**不要新增单字段 setter**：风格页一次编辑涉及 5 个字段，分多次写在中途失败会留下「模式已切、指令没跟上」的半截状态（用户看不见却会改变实际朗读效果）。`core/StyleDraft` 已删除，草稿单位就是 `PerVoiceStyleConfig.StyleSnapshot`。
- **风格页返回时草稿必须是「当前屏幕上的值」**：`StyleControlScreen` 的输入态（自然语言/标签/导演三字段）用**不带 key** 的 `remember`，配置快照只在 `reloadSnapshot()` 里显式灌入；退出时 `DisposableEffect.onDispose` 会 `flush` 一次兜底。历史上输入态用 `remember(voiceStyleXxx)` 挂配置 key，`reloadSnapshot` 重建 state 后 `onDispose` 仍持有重载前的旧 delegate（空值），退出即把已存风格清空（模式/范围却保留）——这是「配置完自己清空」的根因，勿回退。
：`core/StyleResolver`。`resolve` 是纯函数（给定快照算决策），`resolveForVoice` 负责取快照再决策（`voiceId` 为 null = 文字设计音色等无固定 id 的场景，用空快照）。请求来源用枚举 `StyleResolver.StyleSource.EXTERNAL / APP` 表达，**不要用布尔 `fromApp`**（调用点读不出含义）。`core/AppStyleResolver` 已并入本类。
- **请求路径只读一个配置方法**：`core/TtsRequestConfig` 现在只有 `snapshot()`。历史上并列的 5 个单字段 getter（`selectedVoice()` 等）在生产代码里**没有任何调用方**，留着只会诱使后来者绕过快照逐字段读盘；`Snapshot` 里也不再有全局 `styleInstruction/styleTag/styleScope`——真正生效的风格是**按音色**存的那份，全局那三份只是历史遗留设置项（仅参与备份）。
- **默认音色解析链**（Legado 不调 setVoice/setLanguage）：客户端 setVoice → 应用内选中音色 → 预置兜底（`TtsVoiceCatalog.defaultVoiceId`）。Voice 列表 = 预置（name=显示名）+ 克隆（name=`"显示名·id前8位"`）。音色语言标签唯一来源是 `data/VoiceData.kt` 的 `VoiceItem.languageTag`（Mia/Chloe/Milo/Dean = `en-US`，其余默认 `zh-CN`）；英文请求的默认音色优先用户设置（应用内选中 → 第一个英文音色），**不要在服务里硬编码英文音色 id 集合**（旧 `ENGLISH_PRESET_IDS` 与表格 subtitle 曾是两份真相源）。
- **没有「系统 TTS 专属默认音色」这一层了**（2026-11 删除）：设置页 `SystemTtsSettingsScreen`、跳板 `SystemTtsSettingsActivity`、`res/xml/tts_engine.xml` 的 `settingsActivity` 与 Manifest 的 `meta-data android.speech.tts` 已整体移除，`system_tts_voice` 存储键只留一次性清理（`ConfigManager.clearLegacySystemTtsVoice`，`MiMoTTSApplication` 启动时调用）。**系统朗读的音色 = 首页音色卡选中的那个**，克隆音色照样经此生效（`voices()` 含克隆，`firstOrNull { it.voiceId == selectedVoiceId }` 直接命中）；Legado 这类不调 `setVoice` 的客户端因此一直用的是「跟随应用内选中」。
  - 别把这条读成「系统朗读不能选音色」：第三方 App 自己 `setVoice` 仍可指定任意目录内音色（含克隆），引擎 `onGetVoices` 照旧暴露完整目录。
  - 也别再加回一个「只给系统朗读用」的音色设置项：默认链（跟随首页 → 兜底冰糖）已经覆盖绝大多数场景，多一层只会让「界面上选的」与「实际念的」对不上账。
- **设置页入口**：`SettingsScreen.kt` 头 `EXPERIMENTAL_SETTINGS_ENABLED = BuildConfig.DEBUG`（跟随构建类型）——现仅辖「听书背景音」一张入口卡（「系统 TTS」卡已随页面删除）。「调试模式」「段落历史上下文」「合成结果缓存」三卡更早已成熟放开。底层不受开关影响：引擎仍注册可用，背景音/结果缓存/历史上下文/调试模式按已存配置生效。卡片隐藏后其上下的 12.dp `Spacer` 必须同步门控（`EXPERIMENTAL_SETTINGS_ENABLED || ONBOARDING_GUIDE_ENABLED`，缝叠成多倍空白的教训）。2026-11 曾短暂钉死 true 放开两卡，同月按用户要求回退为跟随构建类型；同月「系统 TTS」页整体删除，引擎本身仍在 Manifest 注册可用。
- **语速/音调**：系统 TTS 单位 100=正常，映射为 Sonic 倍率 `percent/100` 并钳位 `[0.5, 2.0]`（`SystemTtsEngine.percentToFactor`）；与 HTTP 路径 Legado 刻度（10=原速，`SpeedMapper`）不同，勿混用。
- **Legado 朗读行为**：按 `\n` 整段 speak、无重试无缓存、onError 跳段继续；实现 `rangeStart` 供逐字翻页：帧位置先映射到**清洗后**字符，再经 `TextPreprocessor.spokeableTextWithOrigins` 折回原文下标（含插图/裸链接的段落不再因 `spokeableText` 删字而区间错位）；段落间隔静音段发 `text = null`，不产生区间。
- **服务级语义与 HTTP 对齐**（引擎经构造回调注入，语义同 `TtsRequestHandler`）：API Key 缺失/失效通知（每次会话一次，成功后撤销）、段落间隔静音（`paragraphPauseDuration` 在 PCM 尾部拼接，逐字区间只映射语音段）、空文本返回 0.5s 静音。**失败必须回 error 而非静音**：error 让 Legado 跳段并配合 Key 通知；否则 Key 失效时整章播完静音。派发顺序见上文（旧实现先 error 后 start，Key 失效这类「写出任何音频之前就失败」根本到不了 `onError`）。
- **强制更新拦截与锁已接入引擎**：`forceUpdate` 时拒绝合成（error + 更新通知，每次会话一次），启动时轮询 `announcementClient`（30 分钟间隔）；WakeLock/WiFiLock 仅朗读期持有：`onSynthesizeText` 获取、结束/停止后延迟 10s 释放，空闲不持锁。
- **背景音为进程级单例，跨两条合成路径生效**：播放器在 `MiMoTTSApplication.backgroundAudioPlayer`（两路共用同一 AudioTrack 与状态，多实例双重出声；`ServiceComponents` 仅代理，勿再 new）。**AUTO 只看所选来源 App 的媒体会话播放状态**（`audio/MediaSessionGate` + `MediaSessionWatchService` 通知使用权），不监听系统音频、也不看本服务合成流量（旧 ReaderTracker 与 `ReadingSessionMonitor` 均已整体删除，勿回潮）。
  - 信号源：`MediaSessionManager.getActiveSessions` 查 `background_audio_tts_source` 所选包的会话；`STATE_PLAYING` → 放，暂停/停止/无会话 → 停（300ms 轮询 + 500ms 防抖）；未选择来源/未授权/查询失败 → 一律不放；所选包已卸载自然查不到会话，结果同样不放。控制器每 300ms 轮询。
  - **不再有白名单计数**：系统 TTS 调用方包名解析（`callerUid`→`getPackagesForUid`）已随 `ReadingSessionMonitor` 删除；AUTO 的「是不是朗读」完全由阅读 App 自己的媒体会话回答。
  - **手动模式已移除**：悬浮球（`BgFloatBallService`）、`BgControlMode`、`background_audio_control_mode` / 悬浮球坐标配置与备份字段已整体删除，勿回潮；设置页只保留总开关、来源、通知使用权、播放顺序、音频列表与音量。设置页已于 2026-11 整页重写为**一屏无滚动**的仪表式布局（无卡片元素）：顶部状态区（渐变底 + 状态点 + 实时波形条）→「来源 / 通知使用权 / 播放顺序」三项指标（1dp 细线分隔）→ 音量条 → 曲目列表（仅列表内部滚动）。
- 框架合成线程（SynthThread）全局串行：长段落阻塞（克隆 7s+）正常，但引擎侧加了看门狗 `SystemTtsEngine.MAX_SYNTHESIS_WAIT_MS = 120_000L`（`withTimeoutOrNull` + `job.cancel()`，再等 `CANCEL_GRACE_MS = 3_000L` 后 `sink.fail(NETWORK)`），最坏约 123s 释放串行线程，**不要退回无超时的 `job.join()`**（旧实现可堵到 ~245s，后续 speak 全排队）；`onStop` → `SystemTtsEngine.cancelActive()` 取消当前合成（只停本地等待——小米侧那次推理仍会跑完，不能靠取消去「抢占」）。
