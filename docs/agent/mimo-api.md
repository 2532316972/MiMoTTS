# MiMo API 调用约束（实测结论）

> 由 `AGENTS.md` 拆分而来（渐进披露 / progressive disclosure）。触发条件：改 MiMoApiClient / 请求路径 / 重试 / 超时 / 缓存时，必读。
> 只读与当前任务相关的文档；不要一次全读。

## MiMo API 调用约束（实测结论，改动请求路径前必读）

依据 MiMo 官方 API 文档：

- **克隆（`mimo-v2.5-tts-voiceclone`）与文字设计（`-voicedesign`）没有低延迟流式**。文档第 396 行（voicedesign）与第 514 行（voiceclone）明确：流式接口降级为兼容模式，仅在全部推理完成后一次性返回（同文档第 79 / 250 行：「`mimo-v2.5-tts` 低延迟流式输出功能已上线」，只有预置音色有）。实测 `stream=true` + `pcm16` 时「首个带音频的 SSE 事件」时刻 == 总耗时，所以**克隆路径无法靠流式提前出音频**；只有 `mimo-v2.5-tts`（预置音色）支持低延迟流式，而本项目当前恒为 `stream=false`
- **音色复刻没有持久化音色 ID**：参考音频必须每次请求随 `audio.voice` 传 `data:{mime};base64,...`（内置样本 457 KB → base64 约 610 KB），服务端每次都要重做一次复刻，因此**克隆比预置音色慢约 2 倍**
- 文档要求 data URI 的 MIME 必须与音频真实格式一致。内置样本 `app/src/main/assets/yujie_lazy.mp3` **实际是 RIFF/WAVE**（PCM16 / 24 kHz / 单声道 / 9.76 s），所以必须按文件头判定（`VoiceCloneManager.detectAudioMime`），不能信扩展名或 ContentResolver 声明

实测耗时模型（正文约 90 字 + 1020 字风格指令 + `format=wav` + 串行）：

| 项 | 实测 |
|---|---|
| 每秒输出音频的合成耗时（正常） | 0.23–0.32 秒/秒，中位约 0.27 |
| 固定开销 | 约 0.5–1.3 秒/请求 |
| 1020 字风格指令额外开销 | 约 +1 秒 |
| 24 次同条件采样 | p50 7150ms / p90 11056ms / max 37613ms；1/24 打满当时的 `callTimeout`(60s) |
| 克隆 vs 预置（同指令、同文本） | 约 4280ms vs 1414ms |

由此得到下面这些必须遵守的约束：

- **长段落耗时十几秒是正常现象**（与输出音频长度成正比），不要按绝对耗时告警。`MiMoApiClient.buildSlowResponseWarning` 已改为按「每秒音频耗时」判定：`> 0.6 秒/秒` 且绝对耗时 `> 15s`；音频时长解析不出时退回 30s 绝对阈值
- **并发会立刻 429**（实测 2 路并发时其中一路 284 ms 即返回 `Too many requests`）。串行化由 `MiMoApiClient` 的 `serialMutex`（`withApiLock`）承担，**必要**，不要以提速为由移除：串行锁保证的「上一个请求完整收到响应才发下一个」是防 429 的根本，任何绕过它的优化都不可取
- **超时上限必须高于真实尾延迟，否则重试会把等待放大**。现为 `readTimeout(120s)` / `callTimeout(120s)`；`RetryPolicy` 对**网络类异常（含超时）只重试 1 次**（退避基数 5s），429 仍为 3 次。实测旧值（read 30s / call 60s + 网络类重试 3 次）可把一次 60s 超时放大成 107s（最坏 254s），且全程持有串行锁（`withApiLock`），会把后续所有段落一起堵住。最坏总耗时上限由 `RetryPolicyTest` 锁定为必须 `< 300s`（阅读 App 的 readTimeout，超了会触发它自己的重试链并暂停朗读）
- **合成入口统一走 `MiMoApiClient.dispatch`**（短期结果缓存 → 防抖等待 → 串行锁 → 执行）：请求体 JSON 的 SHA-256 用作缓存指纹，`serialMutex` 保证同一时间只有一个请求发往 MiMo。历史上这里曾被改成 `core/SynthesisDispatcher` 的「在途请求合并 + 同车道淘汰/抢占」，实机验证不好用，已**刻意回退**为下面的「防抖丢弃」——不要重开这条支路（`MiMoRequestCoalescingTest` 已随实现一并删除）
- **请求回收走「防抖丢弃」（`MiMoApiClient.debounceAwait` + `checkLatest`）**：每个请求登记自己的序号后等 300ms，期间若有新请求到达就抛 [DebounceDropException] 放弃；抢到串行锁时再确认一次。阅读 App 翻页/改语速的连发请求只有最后一个会真正发到 MiMo，从根源上避免服务器侧并发触发 429。被放弃的请求由调用方兜底为静音，不记错误日志、不重试
- **当前实现里没有任何「抢占正在跑的请求」的代码路径，也不许新增**：`serialMutex` 只排队、不取消。原因就是上面那条——`Call.cancel()` 只让本地不再等响应，**已发出的请求在小米服务器那边仍在推理**；此时立刻发新请求，小米同时看到两个 → 立刻 429。真机日志证据：`51.617 新请求到达 → 51.628 请求已取消 ×2 → 51.866 克隆 429`（0.24 秒内）。历史上的模拟压测结论已并入本节，对应测试 `LegadoLoadSimulationTest` 已删除
- **试过并已回退的两种「更激进」回收，都实测有害，不要再尝试**：
  - **抢占（取消已经在跑的更旧任务）**：`Call.cancel()` 只让本地不再等响应，已发出的请求在小米那边仍在推理，抢占后立刻发新请求 → 小米同时看到两个 → 立刻 429（同上 0.24 秒内的真机证据）
  - **淘汰（丢弃还没开始的更旧请求 / 广义「最新者胜」）**：阅读 App **并不严格串行**，真机日志里同一秒内能并发好几个**不同段落**的请求（`19:36:40.277 / .587 / .883 / 41.091`）。此时只留最后一个，其余全部返回 2160 字节静音并被阅读 App 落盘缓存 → 那些段落当场哑掉（一次出现 9 条「请求已被更新的朗读请求取代」）。比 429 更糟：429 会重试，静音是悄无声息地哑
  - 防抖之所以可用，是因为它的窗口是**固定 300ms**，而「最新者胜」的窗口等于**排队时长（几十秒）**，误杀面积差两个数量级。真要进一步回收孤儿，前提是能确认「更旧的那个请求客户端已经断开」——只能靠连接活性检测（NanoHTTPD 的 `createClientHandler(Socket, InputStream)` 可重写拿到 `Socket`），不能靠"有更新的请求来了"来猜
- `executeRequest` 的 HTTP 调用走可取消的 `Call.awaitResponse()`（enqueue）而非阻塞式 `execute()`：这样调用方取消（阅读 App 断连）能真正停掉本地等待，而不是干等到整次请求结束。注意它**不能**取消小米服务器那边的推理——所以不能用它来"抢占"已在跑的请求
- **短期结果缓存（`core/AudioResultCache`，24 条 / 12MB / 10 分钟 LRU）默认关闭，由设置页「合成结果缓存」开关控制**：阅读 App 的缓存键含语速（`md5(url-|-speed-|-text)`），语速一变整章 + 预下载章节全部重下，而**语速是本地 Sonic 变速、不进请求体**——那些重发请求的指纹完全相同，不该重新推理。缓存键就是请求指纹（含 model/messages/style/历史），指纹相同 ⇔ 同一份音频。接线：`ConfigManager.synthesisResultCacheEnabled`（默认 false）→ `MiMoTTSApplication.observeResultCacheSwitch`（收集配置流）→ `MiMoApiClient.setResultCacheEnabled`。请求路径不读这个配置，开关只作用在进程级单例上
- **「HTTP 200 但取不到音频」必须留下响应痕迹**（线上实测出现过 `HTTP 0: 音频解析失败`）。旧实现丢掉整个响应体只抛一句笼统错误，无从定位是服务端回了什么。现在 `MiMoApiClient` 逐层区分「200 里带 error / 响应是 SSE 帧 / 缺 choices / 缺 audio.data / base64 非法」，失败时抛 `音频解析失败: <原因>` 并在日志里写下 `Content-Type` 与响应体预览（截断 300 字符，含原始长度）。排查时先搜 `音频解析失败` 那条 `MiMoApiClient` 日志。已知非标准形态（SSE 帧、`data:audio/wav;base64,` 前缀、流式 `delta.audio.data`）在解析层已容错，不要退回「取不到就当失败」。注意：这类失败目前**不重试**（`HttpException(0)` 既不是 429 也不走网络预算）
- **每次真实请求的耗时基线日志（D 级）**：`executeRequest` 成功后记 `请求完成: 耗时Xms, 音频Y秒(R秒/秒)`（含重试退避；命中结果缓存的请求直接从 `dispatch` 返回，无此日志；音频时长解析不出时省略音频段；**内容预览不在这里重复**——它只在请求进入时的画像日志出现一次，见下）；串行锁排队 ≥1s（`LOCK_WAIT_LOG_THRESHOLD_MS`）另记 `串行锁排队Xms 后取得`。排查「慢」的差值法：调用方的段落墙钟时间 −「请求完成」耗时 = 排队等锁的时间；「秒/秒」超出实测正常区间 0.23–0.32 才是服务端变慢，克隆音色天然约 2 倍。**带内容预览的请求画像（`内容=30字预览, 指令长度, 历史段数`）是三条入口各一条**：预置（`预置音色请求`）/ 克隆（`克隆请求`）/ 文字设计（`文字设计请求`），走 `textPreview` 截 30 字——风格指令实测每段多 ~1 秒，「为什么每句都慢」先看指令长度与历史段数
- **内容安全审核拒绝单独成一类（`AudioParseResult.ContentRejected` → `SynthesisException.ContentRejected`）**：形态是 HTTP 200、JSON 结构完整、`finish_reason=content_filter`（同义取值 `safety`/`sensitive`）、没有音频。它是**服务端硬拒**——同一段文本重试多少次都会被再判，所以不进重试预算；也不是程序故障，日志记 WARN 而非 ERROR（`MiMoApiResponseParseTest` 锁定「不重试」与「异常类型」）。已知首要诱因是正文行里夹了**图片/网址这类非自然语言**（`<img src="…">`、`data:image/…;base64,…`、裸链接），因此所有朗读入口统一走 `TextPreprocessor.spokeableText` / `stripUnspokenMarkup` 清洗：预制分段（`PrefetchTextProcessor.splitTextByNewline`）、实时入口（`ParagraphSynthesizer`、`ParagraphAudioResponder.silenceIfBlank`、系统 TTS）。只有标记的段落按**空文本**处理（静音/丢弃），不是失败
- **清洗在两条入口上的实际权重不同**（已核 Legado 源码）：实时朗读拿到的是**排版后的文本**——图片标签在 `TextChapterLayout.kt:407` 就被 `setTypeImage` 吃掉、换成占位符 `袮`（`ChapterProvider.kt:41`），`TextChapter.kt:203` 再把它替换成空格，所以实时路径里 `<img>` 基本不存在，清洗是防御性冗余；**预制书才是真会拿到原始 HTML 的入口**，因为它走 `BookController.getBookContent`（`BookController.kt:175-206`，只做 `BookHelp.getContent` + `ContentProcessor.getContent`，不做排版）。细节见 [legado](legado.md)
