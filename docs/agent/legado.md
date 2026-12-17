# 与阅读 App（Legado）的集成约束

> 由 `AGENTS.md` 拆分而来（渐进披露 / progressive disclosure）。触发条件：改 HTTP 语义、导入配置、编码往返、缓存策略时，必读。
> 只读与当前任务相关的文档；不要一次全读。

# 与阅读 App（Legado）的集成约束

Legado 上游源码见 `HapeLee/legado-with-MD3`（代码位于 `app/src/main/java/io/legado/app/`；本地副本不入库）。下面这些行为决定了本服务「兜底静音」的代价极高，改动失败语义前必须先读：

- **默认是「整段下载成 mp3 再播放」，不是边下边播**：`service/HttpReadAloudService.kt:134` 依 `ReadConfig.streamReadAloudAudio` 分支，该项默认 `false`（`ui/config/readConfig/ReadTtsConfig.kt:73`）
- **落盘零校验**：`createSpeakFile` 只做 `copyTo`（`HttpReadAloudService.kt:532`）
- **缓存命中只看文件是否存在、没有 TTL**：`hasSpeakFile`（`HttpReadAloudService.kt:520`）。缓存文件名 = `md5(章节标题) + "_" + md5(url + 语速 + 正文)`（`:509`），存放于 `externalCacheDir/httpTTS`（`:84-85`），**App 重启后依然命中**；只有服务正常销毁时才按 mtime 清理（`audioCacheCleanTime` 默认 10 分钟，`removeCacheFile` 在 `:544`，默认值定义在 `ui/config/readConfig/ReadTtsConfig.kt:88-94`）
- **Legado 不检查 HTTP 状态码**：只对 `Content-Type` 判 `text/*`、`application/json`（`:450`）。因此返回 409/503 **无法**阻止落盘——`getSpeakStream` 返回 null 后调用方执行 `createSilentSound` 写入 2160 字节静音并缓存（`:184`、`:286`、`:515`）；唯一不写缓存的路径是让 `getSpeakStream` 抛异常，但那会触发 `pauseReadAloud()` 中断朗读
- **Legado 唯一的静音识别是硬编码 `it.length() == 2160L`（`:551`），且是「无条件清理」标记**：仅用于服务 `onDestroy` 时的 `removeCacheFile`（`HttpReadAloudService.kt:544-570`），命中即删，不看 mtime、不看是否当前章节。本项目兜底静音（`SilentAudioGenerator` 无参重载）已实现为**与 Legado `res/raw/silent_sound.mp3` 逐字节一致的 2160 字节内置常量**，命中该规则——失败段落的静音缓存会在 Legado 服务下次正常销毁时自动清除并重新合成。**有参（段落间隔）版本必须保持动态生成**：它拼接在正文 MP3 之后，长度语义不同，绝不能改成固定 2160
- **编码往返是三方契约，任何一环都不能单独改**：导入模板 `{{java.encodeURI(speakText)}}` 实为 `URLEncoder.encode`（空格→`+`，`help/JsExtensions.kt:677`）；NanoHTTPD `decodePercent` 委托 `URLDecoder`（`+`→空格）；Legado `AnalyzeUrl` 对已含 `%XX` 的 query 值原样透传（`utils/NetworkUtils.kt:98` 的 `encodedQuery`，由 `model/analyzeRule/AnalyzeUrl.kt:306` 调用；同文件 `:124` 的 `encodedForm` 是表单用的，别引错）。因此 `extractTextParam` 不做二次解码正确。禁止改成裸 `{{speakText}}`：Legado 会用 `escape()` 重编码（非 ASCII→`%uXXXX`），NanoHTTPD 解不开直接断连、无任何 HTTP 响应
- **Legado 侧超时**：TTS 下载 `readTimeout=300s`/`callTimeout=600s`（`HttpReadAloudService.kt:441` + `model/analyzeRule/AnalyzeUrl.kt:595-597`），超时/连接类错误无间隔立即重试至多 6 次——上节 <300s 红线的对侧依据：单请求一旦超 300s，Legado 会立刻并发重发最多 6 次
- **`concurrentRate` 是时间窗限速，没有并发语义**（`ConcurrentRateLimiter.kt:58-105`）：`"0"`=不限、纯数字=每 N ms 1 次、`n/m`=m ms 内 n 次。导入配置现为 `"0"`（不限速）：Legado 下载循环本就串行（请求→响应→下一段，`HttpReadAloudService.kt:436-444`），请求速率上限就是服务端合成速率，任何限速值都只会在 7–15s 合成延迟上徒增等待；历史上曾误写 `"1"` 以为是「并发 1」
- **语速与预下载都是原版/预期行为，不要修**：语速滑杆 0–80、发送值 +5 → 实收 5–85（`HttpReadAloudService.kt:103,626`），`SpeedMapper` 有意复刻原版语义（10→1.0x，50–85 钳位 2.0 是设计，`AudioPipeline` 注释「10~50」是旧说法）；预取是**后续 10 章**（`audioPreDownloadNum` 默认 10，循环见 `HttpReadAloudService.kt:257-295`，默认值定义在 `ui/config/readConfig/ReadTtsConfig.kt:83-86`），串行、失败不落缓存

**结论：`TtsRequestHandler` 把「合成失败」兜底成 HTTP 200 + 静音，等价于让该段落在本章内永久静音**（需等缓存过期或服务销毁才可能恢复）。因此**降低失败率就是唯一出路**——即上节的超时上限与重试预算。也正因如此，**「防抖丢弃」的窗口必须保持固定且极短（300ms）**：被丢弃的请求同样返回 200 + 静音，窗口一旦放大（历史上的「最新者胜」把窗口放到了排队时长），静音就会大面积写进阅读 App 的永久缓存。

Legado 会在几秒内对同一段落重复发起请求：`play()` / `upSpeechRate()` 每次都先 `downloadTask?.cancel()` 再重建任务（`downloadAndPlayAudios` 内 `:159`、`upSpeechRate` 内 `:624`），而协程取消是协作式的——已发出的 HTTP 请求会继续；`hasSpeakFile` 检查与发请求之间非原子且全仓没有去重；`HttpTTS.concurrentRate` 默认 `"0"`（不限速，`entities/HttpTTS.kt:23`）。**固定 300ms 的防抖窗口**负责把「同一段落 / 翻页 / 改语速」造成的连发收成一次真实推理，**`serialMutex` 串行锁**负责让其余请求排队——两者配合才不会打爆 MiMo 的并发限额。

另一条关键事实：**NanoHTTPD 2.3.1 的 `DefaultAsyncRunner` 是「每个请求起一个线程」**（实测 `NanoHTTPD$DefaultAsyncRunner.class` 内含 `Request Processor`/`setDaemon`/`Thread`，常量池无 `Executor`），没有固定线程池。因此「让请求在服务端排队等待」不会打满线程池，但每个排队请求都会各占一个线程与一份 610 KB 请求体。

## 朗读文本是「排版后」的，不是原始正文（已核源码）

这决定了「图片行会不会被送去合成」：

- **实时朗读路径：图片早已被排版层吃掉**。`contentList` 来自 `TextChapter.getNeedReadAloud(...)`（`BaseReadAloudService.kt:248`、`HttpReadAloudService.kt:251`）。而 `TextChapter` 是排版产物：`TextChapterLayout.kt:407` 用 `AppPattern.imgPattern`（`AppPattern.kt:12`）匹配 `<img>` 后交给 `setTypeImage()` 画成图片行，标签本身被替换成占位符 `srcReplaceChar = "袮"`（`ChapterProvider.kt:41`，注释写明「这是不应该存在的汉字」）；`TextChapter.kt:203` 的 `getNeedReadAloud` 再执行 `pages[index].text.replace(Regex("[袮꧁]"), " ")` 把占位符换成空格。**所以实时路径几乎不可能出现 `<img src="…">`**，本项目那层清洗对它只是防御性冗余
- **纯符号段直接静音，不发请求**：`AppPattern.notReadAloudRegex = Regex("^(\\s|\\p{C}|\\p{P}|\\p{Z}|\\p{S})+$")`（`AppPattern.kt:63`）是**整段锚定**的，只判「整段是否纯空白/控制符/标点/分隔符/符号」。命中后 `HttpReadAloudService.kt:174-177`（及 `:277`、`:317`、`:374` 的预下载分支）走 `createSilentSound(fileName)`，不发 HTTP 请求。这与本项目「空文本短路返回裸静音」是同构设计
- **预制书是唯一会拿到原始 HTML 的入口**：预制书取正文走 `BookController.getBookContent`（`BookController.kt:175-223`），只做 `BookHelp.getContent`（读 `downloadDir/cache` 的缓存文件，`:642`）+ `ContentProcessor.getContent`（替换规则、去重标题），**不做 TextChapter 排版**。因此 `<img src="https://…">`、`data:image/…;base64,…` 会原样留在正文里，送合成就会被 `content_filter` 拒——这就是「同一本书正常朗读没事、预制那几章必失败」的根因

结论：`TextPreprocessor.stripUnspokenMarkup` 的**主战场是预制分段**（`PrefetchTextProcessor.splitTextByNewline`）；实时入口那层是为了「预制与朗读同一个口径」而保留的一致性保障，不是必须，但也不该删（排版层若变、或换用别的阅读 App，它就是唯一防线）。

## 朗读流量 ≠ 真实播放（背景音 AUTO 的铁律，已核源码）

Legado 的暂停/停止**不会停止 `/api/tts` 请求流**，这是背景音「不跟随朗读启停、其它 App 出声时误播」两个历史 bug 的共同根因：

- **暂停不取消下载**：`pauseReadAloud()`（`HttpReadAloudService.kt:573-579`）只 `playIndexJob?.cancel()` + `exoPlayer.pause()`，`downloadTask` 继续——本章剩余段落 + 后续 10 章预下载照常打请求
- **停止后仍有在途请求**：`playStop()`（`:142-145`）同样不取消 `downloadTask`（`onDestroy` 才取消），且已发出的请求要等读满响应；音频焦点丢失（其它 App 出声）→ `onAudioFocusChange` AUDIOFOCUS_LOSS → `pauseReadAloud()`（`BaseReadAloudService.kt:579-612`）→ 流量不断
- 因此「本服务合成流量」不能作为 AUTO 判定信号：它既会在段落间隙/长段播放时过期（误停），又会在暂停后预下载时持续存在（误播）；旧 `ReadingSessionMonitor` 与流量兜底已整体删除，**禁止回潮**

**判定契约（`audio/MediaSessionGate` + `BackgroundAudioController`）**：背景音 AUTO 起播 = `MediaSessionGate.autoStartAllowed(signal)`，即**只看来源 App 的媒体会话**：`STATE_PLAYING` → 放；暂停/停止/无会话 → 停（300ms 轮询 + 500ms 防抖，实测 ≤1 秒）；信号不可用（未选择来源/未授权/查询失败）→ 一律不放；所选包已卸载时查不到会话，结果同样是不放（无需单独的「未安装」分支）。信号来自 `MediaSessionManager.getActiveSessions`（需通知使用权，`MediaSessionWatchService` 空监听服务获取资格，不读通知），所选来源包名见 `backgroundAudioTtsSource`（设置页「来源」栏，见 system-tts.md 的设置页布局说明）。改动判定语义前必须先读 `BackgroundAudioController.pollReadingActivity()` 与 `MediaSessionGateTest` 的回归矩阵（含「其它 App 在播不影响目标包判定」）。

**来源选错 = 背景音永久不起播**：设备上常有多个同名「阅读」（`io.legato.kazusa`、`io.legado.app.release`、`io.legado.app.debug`…），选到不用的那个时该包无媒体会话 → 信号恒为 NOT_PLAYING → 朗读再正常也不出声。设置页已选行必须同时显示**包名**（不只应用名）；排查时用 `dumpsys usagestats` 看真实在用的包、`dumpsys media_session` 看朗读时是否有该包的 `state=3` 会话。
