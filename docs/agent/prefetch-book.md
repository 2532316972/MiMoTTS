# 预制书功能约束

> 由 `AGENTS.md` 拆分而来（渐进披露 / progressive disclosure）。触发条件：改 core/prefetch/ 或 ui/book/ 时，必读。
> 只读与当前任务相关的文档；不要一次全读。

# 预制书功能约束（`core/prefetch/` + `ui/book/`，改动前必读）

段落 MP3 落盘，朗读按文本查表直返，未命中回退实时合成。移植自 DoBao-TTS（原移植指南已删除；旧历史仅保留在本地备份中，不再提供 git show 路径）。

## 端点与变速

- 专用端点：`/api/tts-prefetch?text={{java.encodeURI(speakText)}}&speed={{speakSpeed}}`，引擎 JSON 名 `MiMoTTS-预制`（`generatePrefetchImportConfig()`）
- 变速在本地：段落以原速（speed=10，编码快路径）落盘，播放按 `{{speakSpeed}}` 用 Sonic 现场变速，失败回退原速字节；路径 `AudioDecoder.decodeToPcm16`（24kHz mono）→ `AudioPipeline.processPcm16`
- Web 服务地址固定 `127.0.0.1:1122`（`LegadoWebClient.LOCAL_BASE_URL`），连接失败由 UI 映射提示

## 显隐开关

预制书功能开关现状（2026-11 用户拍板：**正文缓存与备份音频均已放开，两包恒显恒生效**）：

- **预制书入口已无开关**（2026-11 用户拍板删除死常量 `PREFETCH_BOOK_ENABLED`）：`MainActivity` 的 `when (page)` 直接挂载真实页面，debug / release 均显示。要重新藏入口只能改 `MainActivity` 本身（需同步补占位分支）。隐藏入口不影响底层：`/api/tts-prefetch` 端点 release 仍服务。
- `PrefetchBookManager.kt` 文件头 `val PREFETCH_NEW_FEATURES_ENABLED = true`：**已钉死 true**（2026-11 用户拍板放开），辖**备份/恢复的预制书音频支持**（「备份与恢复」页「预制书」勾选项、ZIP 导出的预制书条目、恢复时的按章合并）——两包都显示并生效。开关**保留为紧急回退口**：改回 `BuildConfig.DEBUG` 即回到「release 隐藏入口 + 底层不生效」（导出不含预制书条目、恢复含条目的包时静默丢弃），底层 `prefetchActive` 那道判断不用动，但**必须同步改 `FeatureFlagsTest`** 的断言与注释。**预制正文缓存不经过本开关**：同月用户拍板放开，两包恒显恒生效（设置页卡片无门控，`PrefetchContentCache` 无 release 短路）。

## 离线书架 = 书架快照 + 本地预制库

- 快照（`cache/shelf.json`）：`refreshBookshelf()` 成功即全量覆盖写，但只对书目集合成立：`PrefetchStore.saveBookshelf(books, chapters)`（`:322`）重写书目列表、每本书章节取入参（`:332`）；`updateBookChapters`（`:352`）只更新一本
- 本地库 `localLibrary`：由查表内存索引派生，不按生效音色过滤；音色随 `LocalBook.voiceId`（混音色看 `voiceIds` / `mixedVoice` 与逐章 `LocalChapter.voiceId`）标注；播放侧查表先严格匹配、未命中再放开回退
- 展示集合由 `ui/book/PrefetchBookLogic.kt` 的纯函数 `resolveDisplayBooks(books, localLibrary, connected)` 决定：

  | 态 | 口径 |
  |---|---|
  | 在线 | `在线书架 ∪ 本地预制书`：盘上有音频但已从阅读书架移除的书仍要能打开；离线派生书的 `bookUrl` 就是 bookId 哈希，`safeDirName` 幂等 |
  | 未连接 | 只留「盘上确有预制内容」的书：判据是本地库有该 `bookId` 键（查表索引对零有效段落的章节不收录） |

  未连接时绝不能把整本书架快照当成本机内容；在线时必须列全。

- 章节页只读判据是 `offline = !connected`（只看 Web 服务在不在线，旧判据会误判去 `fetchChapters`）。`offline` 态章节来自本地索引、不显示「整本」chip（「续 10 / 续 30」已下线），但**显示音色选择器**（2026-11-15 用户拍板：离线预制同样烧音色，选音色只读本地配置不需网络）；有正文缓存的章离线也能预制（章节处理 web 连不上回退正文缓存），其余新章仍须连接阅读
- 离线章节列表 = 书架快照里的整本目录：`LaunchedEffect` 走 `manager.cachedChapters(bookId)`（`PrefetchBookManager` 只读入口，`store.readChapters` 读快照），从没在线拉过目录的书才退回 `localChapters`。目录里既没音频也没正文缓存的章离线不能预制不能删

## 离线态的操作（两种态都要渲染控制卡）

`ChapterRow` 新增 `selectable`：`selectable = !offline || chapterId in offlineSelectable`，其中 `offlineSelectable = chaptersWithAudio + contentCachedIds`（`contentCachedIds` = `manager.cachedContentChapterIds(bookId)` → `PrefetchStore.listContentIds`，正文缓存文件名去 `.txt` 即 chapterId，与章节页同键）。false 时整体不挂 `combinedClickable`（不是传 `enabled = false`）且标题压暗到 `onSurfaceVariant.copy(alpha = 0.55f)`。同理离线不自动勾选任务章节（`LaunchedEffect(book.bookUrl, taskChapterIds, offline)` 里 `&& !offline`）。

但离线不等于没有操作：底部控制卡两种态都要渲染（早期套在 `if (!offline)` 里）；离线换成批量删除：

- chips 只留「全选已有」，只勾盘上有音频的章（`selectedIds = chaptersWithAudio`，2026-11-15 用户拍板：全选=预制中∪预制完成，正文缓存章不混进全选、要合成时自己点选）；离线底部另有「开始预制/更新任务」按钮（与在线同一个 `requestStart`，正文缓存章离线可合成；音频口径的「删除」按钮不变）
- 计数走纯函数 `prefetchDeleteTargets(selected, chaptersWithAudio) = selected ∩ chaptersWithAudio`；`chaptersWithAudio` 由 `chaptersWithAudioIds(completedIds, localCompletedIds, partialChapterIds)` 给出 = 完整章 ∪ 半成品章，`partialChapterIds` 是 `localPartialLabels` 的键
- 半成品章必须算进来：盘上有音频、`deleteChapterAudio` 删得动（任务处理中才拒绝），否则「预制到一半暂停」的章永远选不中、删不掉（真机踩过：勾 10 章不显示「已选 N 章」）。只有 index.json 条目、无音频的章排除
- 红色「删除」按钮（只有按钮：不放垃圾桶图标、不放「勾选要删除的章节」说明；数量不写在按钮上，改成按钮左侧 14sp 小字「已选 N 章」）

删除入口只有一处：勾选 + 底部按钮，两态同款——左侧「已选 N 章」14sp 小字（没勾选不显示）+ 右侧「删除」按钮（离线红色实心 `Button`，在线红色内容色 `TextButton`）。在线态不要退回裸图标（18dp 垃圾桶 `IconButton`）。两态口径都是 `prefetchDeleteTargets(selected, chaptersWithAudio)`，走同一 `showBulkDeleteConfirm`。

行尾徽标是纯状态标签，不可点击；文案 `voiceLabel ?: "已预制"` + `contentDescription = "本章音色：…"`，宽度 `widthIn(max = 104.dp)`。徽标显示该章全部音色（`LocalChapter.voiceIds` = 章级 `voiceId` ∪ 段级 `PrefetchSegment.voiceId`，`joinToString(" / ")` 后按 `voiceNameOf` 映射）。

半成品章另报进度：`partialPrefetchLabel(completedSegments, totalSegments)`（纯函数，`PrefetchPartialLabelTest` 锁定）在「有一段以上但不齐」时返回 `49/50`，徽标位改报段数、音色退 `contentDescription`。

按钮尺寸：离线态 42dp 高、左右内边距 20dp，14sp 小字 + 12sp 文案；在线态的「开始预制/更新任务」必须同档（旧实现在线是 40dp/12dp/13sp）。

列表顶部不再放「旧音色预制」提示条：行尾徽标标出该章固化音色；点「开始预制」时若有旧音色章，`requestStart` 先弹「保留 / 重新预制」（文案「这本书里有 N 章是用别的音色（X）预制的…」）。**不要再把常驻提示条加回来**：它占掉列表首屏、且与徽标信息重复。

长按章节 = 标记「成段起点」`rangeAnchor`，再点结尾章节把该区间并入勾选（`续 10 / 续 30 / 整本` 覆盖不到的区间）。无视觉入口的隐藏手势，两处提示不能省：列表顶部常驻长按标记起点提示（有起点时该行显示「起点 ×」标签，序号加 2dp 环，被勾选时环用 `onPrimary` 反色，点标签取消），控制卡底部只留一行「点结尾章节完成成段选择」——不重复章号、不另给取消按钮。

删除目标口径由 `ui/book/PrefetchDeleteTargetsTest.kt` 锁定，书架过滤口径由 `ui/book/DisplayBooksResolverTest.kt` 锁定。

## 悬浮控制卡必须与列表 `AppCard` 同级

`Box(Modifier.weight(1f))` 的两个直接子节点（`AppCard(fillMaxSize)` + `Surface(Modifier.align(Alignment.BottomCenter))`）。放进其 content 里会被 `Surface` 的 `propagateMinConstraints = true` 按父高度撑满——控制卡撑满、压住提示条与首章行（`onSizeChanged` 可量），横向内缩变 12dp+16dp=28dp。缺 `}` 即退化。

## 正文缓存（有界滚动，texts/ 不可回潮）

全书正文曾下载到 `texts/` 供离线预制，因无界膨胀已整体删除——**不要把 texts/ 加回来**。现在的替代是**有界滚动正文缓存**（用户明确要求）：`PrefetchStore` 的 `cache/contents/<bookHash>/<chapterHash>.txt` 存「预制进度前沿之后 N 章」的含标题全文（与 `index.json` 的 `content` 同一形态）。

- 触发（两条路，同一闸门与执行体）：① `PrefetchBookManager.lookupSegment` 查表命中（=用户在听这本预制书）后调 `maybePrefetchContent(bookId)`（转发 `PrefetchContentCache.onPlaybackHit`）；② `refreshBookshelf()` 成功（=连上阅读 Web 服务，进预制书页/顶栏刷新/连接弹窗重连都会走）后 `scope.launch { contentCache.onShelfConnected() }`——为**每本有任务的书**各转投一次 `onPlaybackHit`（2026-11 用户拍板：连接即检查，不依赖朗读命中）。两者都在 `PrefetchContentCache` 内部过同一套闸门（限流/冷却/预制运行中跳过/单飞锁），后台锚定**预制进度前沿**（该书最新任务里最后一个完成/部分完成章的章号）并只缓存前沿之后的前 N 章（`targets.take(limit)` 锚定窗口，前沿之前的章已有 `index.json`，内容就在里面，缓存是浪费；不锚定的话比对轮抓新章凑名额 + trim 淘汰旧章会让窗口沿书目向前滑、脱离朗读进度，2026-11-15 实测修复）；任务无完成章时退到任务首章之前（缓存任务自己的 pending 章）；**无任务的书直接跳过**（没有进度可延伸）。**书架快照缺失时回退任务数据**：`cache/shelf.json` 是可再生的派生数据、不进备份包，还原备份后快照为空——此时书址取任务自带的 `task.book.bookUrl`、章节表取 `task.chapters`（chapterId/标题/章号齐全，与预制读缓存的键一致），缓存范围从本轮到任务末章；快照在时仍优先用快照（能覆盖任务范围之后的章）。逐章 `getBookContent`，**已缓存的章也连 web 比对**（`normalizeText` 归一化后不等即重写缓存——阅读侧正文可能已变化：换源/重新搜索缓存；web 连不上时预制会回退这份缓存，必须保证它是新正文），`trimContents(bookId, limit)` 按文件修改时间淘汰最旧（新增缓存名额按「全书已有缓存数」计：比对重写不占名额也不挤别人，窗口超限由 trim 自愈）；模块内 `contentPrefetchMutex` 保证单飞（并发命中直接放弃），单章业务失败记 WARN 不中断，全部 try-catch 吞错（正文缓存失败绝不影响朗读）。**连接类失败立即中止**：`getBookContent` 抛「连接阅读 Web 服务失败」前缀的 `LegadoApiException`（阅读 Web 服务没开/断连）时，本轮循环立即 break 并进入 **3 分钟冷却**（`contentPrefetchBlockedUntil`，`contentPrefetchCooldownMs` 为 internal 测试缝）——冷却期内 `onPlaybackHit` 入口直接 return（不抢锁不启动协程，连接触发的 `onShelfConnected` 也走它，同样被冷却拦住）；成功缓存若干章后清零冷却。没有这两道闸，阅读 App 每段朗读的查表命中都会触发一轮「前沿之后 800+ 章逐章连环失败」的日志爆炸（曾实测每 2-3ms 一条 WARN 刷屏）。章数设置 `prefetch_content_cache_limit`（默认 10，0 = 关闭；`ConfigManager`/`UiConfigSnapshot.prefetchContentCacheLimit` 同源，钳位 0..99）
- 消费：`processChapter` 取正文**web 优先、缓存兜底**（2026-11 用户拍板：阅读侧正文可能已变化，在线时永远用最新正文；仅 `LegadoApiException`（连不上）才回退 `readCachedContent`，缓存也没有才回退 pending→PAUSED）——缓存命中不再「跳过网络」，离线预制能力不变；`isOfflineResumable` 仍以「断点或缓存命中」判离线可续跑。**章节 COMPLETED 时联动删该章正文缓存**（`index.json` 的 `content` 就是全文，缓存留着只会被 trim 当「最旧」淘汰；未预制章的缓存保留）。**两条缓存消费路径都走 `readCachedContent` 助手（两包恒生效，无 release 短路；暂存断点复用不受任何开关限制）**
- 联动：`storageReport` 并入 `bookContentUsage()`（存储管理各书占用含正文缓存，`StorageReport.contentBytes/contentCounts` 另给正文字节与章数）；存储页标题/行内「正文缓存 N 章」与「清空正文缓存」入口**不按任何开关门控**，两包都显示（正文缓存 2026-11 已放开）。删单章/整书/清空全部联动 `deleteContent`/`deleteBookContents`/`clearContents`；**删任务记录（`deleteTask`）也要删该书正文缓存**——任务没了就没有缓存轮滚动淘汰，正文会变成不可见的死数据。删章/删书后任务里对应章节状态回退 `PENDING`（整书删除时任务置 `PAUSED`；单章删除且任务原为 `COMPLETED` 时退 `PARTIAL`，否则 `resumeTask` 拒绝 COMPLETED，用户无法补回）。**改章数立即生效**：`MiMoTTSApplication` 收集 `prefetchContentCacheLimit.distinctUntilChanged()` → `PrefetchBookManager.applyContentLimit()`，每本按新上限 trim；设 0 时 `trimContents` 直接删除该书全部正文（不再是「0 不删」），并清空其余书。缓存文件在 `cache/` 下，`cacheUsageBytes` 口径随之增长（`PrefetchStoreTest` 有断言）

## 音色烧进音频，四处必须同源

生效预制音色 = `prefetch_voice` 设置（空白 → `PrefetchVoiceDefaults.resolvedVoiceId`，默认「冰糖」），经 `PrefetchBookManager.effectiveVoice()` 统一解析；任务创建、查表命中过滤、回退合成三处都用它，章节选择页的音色弹窗也从 `PrefetchVoiceDefaults` 取默认值（`resolvePrefetchVoice` 只做「空 → 默认」映射）。空白绝不回退到应用内选中音色（不得回退 `configSnapshot().voice`）。章节选择页提供音色选择器（无「跟随应用音色」项）。**启动前必须校验音色仍存在**：构造器注入 `isKnownVoice`（预置 id ∪ 克隆），`startTaskLocked` 与 `launchTaskLoop` 恢复任务时命中未知音色直接 `failure`/`PAUSED`（原因「预制音色不存在或已删除」，`abortKind=CONFIG`），不许照跑全章失败白烧配额。**删除克隆联动清理引用**：`VoiceRemovalCoordinator.remove()` 调 `ConfigManager.clearVoiceReferences()`（`prefetch_voice`/`selected_voice` 命中即复位）与 `PrefetchBookManager.onVoiceRemoved()`（当前任务音色命中：处理中先暂停，任务置 `PAUSED` 并写原因），不要只删音色与风格项

## 换音色时旧章节的处置由用户拍板

不能默默删掉重做。默认语义：保留旧音频并计入进度，只补没做过的章节，本书混音色，UI 须逐章标出实际音色。

- 判定/回退：`PrefetchBookManager.completedChapterIds(bookId)` 与 `listCompletedCounts()` 不按音色过滤；逐章音色走 `completedChapterVoices(bookId): Map<章节id, 音色id>`。查表两段式：先用生效音色 `findAudioByText(text, voice)` 严格匹配，未命中再放开回退匹配，回退命中时日志写明「命中预制音频(旧音色 X / 当前 Y)」。该函数仍严格过滤，不要放宽（测试 `音色过滤 - 查表只命中当前生效音色的章节` 锁定）
- 生成侧：`PrefetchTask.regenerateAll`（末位字段，旧任务文件缺 → false 兼容）由 UI 弹窗写入；`processChapter` 与离线预检通过 `selectChapterResume` 共用已提交断点复用判据（音色一致或未要求重做），默认不删旧章。用户选「重新预制」走「**先预制再改**」：新音色先合成到暂存区（`PrefetchStore` 的 `staging/`，经 `writeStagingIndex`/`writeStagingSegmentAudio`），整章**成功后**才 `commitStagedChapter` 提交替换已提交的旧音频并重建查表；提交前取正文/合成失败或暂停则旧音色原样保留、查表照常命中，绝不先删导致阅读「未命中预制音频」回退实时合成（回归测试 `重新预制 - 取正文失败时保留旧音色音频 不白删` 锁定；`store.deleteChapter` 现仅用于用户显式删章 `deleteChapterAudio`）。任务合并的 `reuse` 仅限**同书同音色且未要求重做**（`!regenerateAll`）：「重新预制」若沿用旧任务的已完成章，生成循环会对 COMPLETED 章全 `continue` 变成空转（旧音频不删、任务瞬间收尾），并触发前台服务 start/stop 连击崩 `ForegroundServiceDidNotStartInTimeException`（回归测试 `同音色重新预制 - 已COMPLETED任务选重做必须真重新生成 而非继承空转` 锁定）。另有一道更早的闸：`startTaskLocked` 在算出 `reuse` 后直接检查「所选章是否全 COMPLETED」——是则 `Result.failure("所选章节均已预制完成，无需重复预制")`，根本不起空转任务（回归测试 `重复预制已完成章 - 直接拒绝而不是起空转任务` 锁定）
- **提交边界**：[PrefetchStore.kt:212](<../../app/src/main/java/com/mimotts/core/prefetch/PrefetchStore.kt#L212>) 的 `commitStagedChapter` 逐文件覆盖音频后才原子写索引，不是整章多文件崩溃原子提交；这里只保证进入提交前合成失败/暂停不动旧音频，不应把进程在提交中崩溃的恢复保证写成既有能力。
- UI 侧纯函数（同在 `ui/book/PrefetchBookLogic.kt`）：`staleVoiceChapterIds(completedIds, chapterVoices, effectiveVoice)` 挑出「旧音色章」（音色空串/缺失不算）；`selectedStaleVoiceIds(selectedIds, completedIds, chapterVoices, effectiveVoice)` = 全书旧音色章 ∩ 勾选章：弹窗判定只按勾选章，文案「N 章」也取勾选旧音色章数（全书有旧音色章但勾选章没有时不得弹窗，真机「0 章是冰糖旧音色」误报）；`prefetchVoiceSummary(voiceIds, nameOf)` 生成音色说明（>1 个必标「混音色」）。章节行 `completed = chapterId in completedIds || chapterId in localCompletedIds`，旧音色章徽标显示其固化音色名而非「已预制」。`requestStart` 顺序：先弹「保留 / 重新预制」，再走 >20 章的大批量确认，最后 `startAction()`

## 任务快照：音色与风格都在创建时固化

合成时语音取 `task.voiceId`，但风格此前每段实时读 `configSnapshot()`——暂停后改风格再续跑，同一本书前后段风格会不一致。现在 `PrefetchTask` 末尾带 `styleControlEnabled: Boolean?` 与 `styleSnapshot: PerVoiceStyleConfig.StyleSnapshot?`（旧任务文件缺省 null = 回退实时配置）：`startTaskLocked` 新建任务时经 `configSnapshot()` + `perVoiceStyle.styleSnapshot(voiceId)` 固化，`reuse` 同书同音色时沿用旧任务值；`processChapter` 调 `ParagraphSynthesizer.synthesize(..., styleSnapshotOverride = task.styleSnapshot, styleControlOverride = task.styleControlEnabled)`，合成器非空时走 `StyleResolver.resolve()`，否则维持原 `resolveForVoice()`。要改风格请重新开始任务，不要指望「继续」会重新取配置

## 分段与查表

- 分段规则是命中率的根基，禁止合并短行：`PrefetchTextProcessor.splitTextByNewline` 按换行切、trim、滤空行；章节标题经 `contentWithTitle` 固定为 seg_001。查询侧 `normalizeText`（去空白/全角空格/标点、留中英文数字、小写）与预制侧同构——阅读 Web 服务正文本是换行分段+段首全角空格（`BookController.getBookContent`）
- 查表策略：归一化精确等值（HashMap O(1)）→ 未命中再长度上界剪枝的 LCS 相似度扫描（≥0.95 直接命中、≥0.85 变体匹配、≥0.6 仅记日志），LCS 次数有预算上限（`MAX_FUZZY_LCS_RUNS=4000`，在 `PrefetchLookupIndex` 内）。纯标点段（如「……」）归一化后为空，永不命中。索引常驻内存并段级增量刷新——未完成（PARTIAL/暂停中）章节的已合成段落可查；`lookupSegment` 入口先 `awaitReady()`
- **书架同步是独立深模块**：`core/prefetch/PrefetchShelfSync.kt` 收口「阅读 Web 服务书架 / 章节列表 / 封面缓存 / 连接状态」的全部策略（快照落盘、失败回退、`dedupeChaptersByUrl` 并入、封面去重与 [`capCovers`](<../../app/src/main/java/com/mimotts/core/prefetch/PrefetchShelfSync.kt#L69>) 上限 `MAX_CACHED_COVERS=64`、连接失败去重日志、恢复连接回调）；连接状态 `ShelfState` 是该文件的**顶层 enum**（不再是 `PrefetchBookManager` 的嵌套类型）。`PrefetchBookManager` 只转发 `bookshelf`/`shelfState`/`bookshelfError`/`covers` 与 `refreshBookshelf`/`fetchChapters`/`cachedChapters`/`requestCover`。**不要再把书架状态机写回 manager**
- **封面缓存的键是 bookId，不是 coverUrl**（2026-11 改，改动前必读）：`_covers` 与 `requestedCovers` 一律用 `safeDirName(bookUrl)`，与磁盘 `covers/<书哈希>.img` 同键。**`requestCover(bookId, coverUrl)` 在 coverUrl 为空时照样读磁盘**——离线派生书（`resolveDisplayBooks` 造的占位元数据）本来就没有 URL，早期实现首行 `if (coverUrl.isBlank()) return` 把备份恢复回来的封面一起挡掉了（盘上明明有图，书架只显示占位图标）。纯磁盘预热走 `warmCoversFromDisk(bookIds)`（`reloadAfterRestore` 末尾调用），零网络。UI 侧取图一律 `covers[bookId]`，不许再写 `covers[book.coverUrl]`
- **正文缓存也是独立深模块**：`core/prefetch/PrefetchContentCache.kt` 只有 5 个接口（`onPlaybackHit`/`onShelfConnected`/`read`/`applyLimit`/`clear`），内部持有串行闸门、连接失败冷却、预制前沿计算、书架快照回退与 `trimContents` 裁剪；`contentPrefetchCooldownMs` 测试缝随之搬到 `PrefetchContentCache` 的 companion。改缓存策略只动这个文件，manager 侧只剩 `maybePrefetchContent`→`onPlaybackHit` 一行与 `refreshBookshelf` 成功分支的一行 `onShelfConnected` 触发
- **查表是独立深模块**：`core/prefetch/PrefetchLookupIndex.kt` 收口「文本 → 预制段落」的全部匹配逻辑（精确等值 / LCS 相似度 / 变体匹配 / 预算剪枝）与本地预制库派生；`PrefetchBookManager` 只负责「什么时候更新索引」与「把命中翻译成文件路径」。**匹配算法不要再写回 `PrefetchBookManager`**（它 1200+ 行，混进匹配逻辑后又变成上帝类）
- **全量与增量更新边界由索引模块保证**：[PrefetchLookupIndex.kt:101](<../../app/src/main/java/com/mimotts/core/prefetch/PrefetchLookupIndex.kt#L101>) 的 `replaceAll` 在写锁内加载并构造新表，完成后一次换表；回调抛异常时保留旧表。增量更新/删除共用写锁，避免重建覆盖等待中的增量写入；单次查询的精确/模糊两轮持有同一张表。[PrefetchBookManager.kt:372](<../../app/src/main/java/com/mimotts/core/prefetch/PrefetchBookManager.kt#L372>) 的 `rebuildStateFromDisk` 只在全量重建结束后派生发布一次本地库，不逐章发布；这不等于磁盘写事务，也不保证增量查询的不可变快照。[PrefetchLookupIndex.kt:87](<../../app/src/main/java/com/mimotts/core/prefetch/PrefetchLookupIndex.kt#L87>) 的 `upsertChapter` 与全量重建共用有效段判据（无 error、文件非空、实际大小等于索引值）；有效段归零时必须撤掉旧章并通知调用方刷新本地库，不能直接返回留下过期命中。
- **本地预制库的数据模型独立**：`core/prefetch/PrefetchLocalLibrary.kt` 定义 `LocalBook` / `LocalChapter`（不再是 `PrefetchBookManager` 的嵌套类），派生规则在 `PrefetchLookupIndex.localLibrary()` 内
- **界面纯逻辑独立成文件**：`ui/book/PrefetchBookLogic.kt` 收口展示集合、删除目标、音色选项、音色说明、进度标签等纯函数（无 Compose 依赖）；`ui/book/PrefetchBookScreen.kt` 只剩组件与交互。改展示口径 = 改这个小文件，回归保护直接跑纯 JVM 单测

## 调度与存储

- 实时优先让位：实时请求入口（`TtsRequestHandler`、`PrefetchRequestHandler` 回退合成、`SystemTtsEngine`）处理期间对 `core/RealtimeDemand`（enter/leave 必须配对）计数置位；预制生成循环每段开始前检测，需求存在即 500ms 轮询挂起等待。无法抢占已合成的段（`serialMutex` 不抢占），实时最多等一段
- 生成循环以 Job 抢占：`activeLoopJob` 持有当前循环；`startTask` 先 cancel+join 旧循环再开新的，`resumeTask` 在旧循环仍活跃时拒绝。绝不能靠共享布尔标志调度两个循环。暂停（`pauseRequested`）是优雅语义：跑完当前段、章节回退 pending、断点保留。处理中任务拒绝整书删除/清空（`deleteBookAudio`/`deleteAllAudio` 返回 false）
- 存储管理：各书完成计数走 `completedCounts: StateFlow`（Store 扫盘 `listCompletedCounts`）；删除整书联动删封面与正文缓存（`deleteCover`/`deleteBookContents`），清空全部联动 `clearCovers`/`clearContents`；`storageReport` 各书占用 = 音频 + 封面 + 正文缓存，`StorageReport` 另带 `audioBytes`/`coverBytes` 两个构成分项（三者相加即 `perBook`，页面抬头用它们做「音频 / 封面 / 正文缓存」拆分）；UI 展示磁盘占用（`diskUsageBytes()` 是全树 walk，须在协程里调）。UI 侧严禁在组合期间同步扫盘——计数一律经 flow 或 LaunchedEffect 异步取。存储页版式是「书架」：每本书一根书脊（厚度 = 占用线性映射 10–64dp、竖排书名、按占用降序），选中那根上 primary，下方明细行 + 清理入口；单书时书脊不印占比、明细不重复印总量（抬头已有），零值分项一律不印——改版式别把这些「不印」规则加回来
- **预制前存储预估**：`core/prefetch/PrefetchStorageEstimate.kt` 按 128kbps MP3 × 中文 TTS 约 4.5 字/秒 × 每章 3000 字 ≈ 3.6KB/字估算（含 index.json 文本的保守取整）；`ui/book/PrefetchBookLogic.pendingStorageChapterUnits` 跳过已完整预制章、半成品按剩余段数比例折算，控制卡与 >20 章确认弹窗都显示「本次新增」与 `PrefetchStore.usableSpaceBytes()` 读到的设备剩余空间。预计超过剩余只红字提醒、**不拦截开始**（估算本身是近似值），实际写盘仍由 `writeBytesChecked` 兜底；不要改成开始前扫描全书正文来精确计算
- 阅读 Web 服务请求可取消：`LegadoWebClient` 用 `suspendCancellableCoroutine + enqueue`，协程取消（暂停/抢占）立即 cancel OkHttp 调用，不必等 60s 读超时
- 循环本身仍在本类的进程级 `scope`（`Dispatchers.IO`）里，与 UI 无耦合；**后台保活与耗时可见性在下一节**（前台服务 + 唤醒锁 + ETA）

## 耗时可见性与前台服务（长跑能不能跑完）

用户反馈「预制书怎么这么慢」的真实成因有两层：**没有时间参照**（只有「12/50 章」，不知还要多久），以及**灭屏/切后台后任务会被系统掐掉**。四件配套改动，改任何一处都要同步其余几处：

- **前台服务持唤醒锁**：`MiMoTTSApplication.observePrefetchTask()` 观察 `prefetchBookManager.task` 的 `status`，`PROCESSING` 就 `PrefetchForegroundService.start()`，其余状态 `stop()`；服务持 `PARTIAL_WAKE_LOCK`（tag `mimotts:prefetch`）+ `WIFI_MODE_FULL_HIGH_PERF` 锁，并跑进度通知（channel `prefetch_task_channel`、`NOTIFICATION_ID = 4`）。**不要退回「只有 UI 协程在跑任务」**：`PrefetchBookManager.scope` 是进程级 `Dispatchers.IO`，界面销毁不影响它，但没前台服务时进程可被系统回收，长任务在灭屏后静默中断
- **服务只跟随状态，不自己维护生命周期**：`onStartCommand` 取 `manager.task.value`，非 `PROCESSING` 走带宽限的 `stop(applicationContext)` 并返回 `START_NOT_STICKY`（进程被杀时循环也一并消失，重拉没有可续的活）。判据单一 = `PrefetchTaskStatus`，别另加布尔标志。**两道闸一起防 `ForegroundServiceDidNotStartInTimeException`（真机「重新预制」空转瞬间收尾、以及 `redo=false` 全章已完成时都触发过）：① `onCreate` 也 `enterForeground(null)` 占位进前台，把 startForeground 在创建时就提交（`onStartCommand` 可能因 start/stop 竞态被系统合并掉，那时没进前台就崩）；② 所有「想让服务停」的入口（Application 观察者 `stop()` + 服务内 `onStartCommand`/`observeTask`/`enterForeground` 收尾）一律走 companion 的带宽限 `stop()`——刚 `startForegroundService` 的 `PROMOTION_GRACE_MS = 5s` 晋级窗口内不裸 `stopService`，而是延后到窗口结束再停（`start()` 会 cancel 挂起的延迟 stop）。只补 ① 不够：fast-enforcing ROM 会在 ~23ms 就判「晋级未完成就停服务」，必须靠 ② 把窗口内的 stop 全部延后**。此外观察者 `start()` 前还要先 `delay(START_RECHECK_DELAY_MS = 300ms)` 复核任务仍是 `PROCESSING`（`MiMoTTSApplication.observePrefetchTask()`）：任务创建后若在毫秒内收尾，这一延迟直接把「start 与 stop 同帧连击」掐掉，**这是第三道闸，别删**
- **ETA 由实测速率外推**（`core/prefetch/PrefetchEta.kt`，纯函数 + `Meter`）：按「秒/字」而不是「秒/段」——段长差异极大，音频长度基本正比字数。样本不足 `MIN_SAMPLE_CHARS = 200` 字时**不给估算**（宁可没数字也不编）；任务条、确认弹窗、通知三处共用 `formatDuration`，只给量级（「约 2 小时」比「1 小时 47 分」诚实）。采样在 `processChapter` 每段成功之后，`launchTaskLoop` 开头 `reset()`、`finalizeTask()` 清空
- **排查「预制很慢」的三层耗时日志（都是 D 级，只在调试模式落盘/上屏）**：`processChapter` 每段成功记一条 `段落耗时: seg_XXX(i/N) M字, 合成Xms(R秒/字), 编码落盘Yms`（段落墙钟，含串行锁排队与防抖丢弃重试的耗时，**不含让位等待**——那条自有 I 日志）；`MiMoApiClient` 每次真实请求记 `请求完成: 耗时Xms, 音频Y秒(R秒/秒)`（含重试退避，命中结果缓存的请求没有）；串行锁排队 ≥1s 另记 `串行锁排队Xms 后取得`。**内容预览每段只出现一次**——在请求进入时的画像日志里（`预置音色请求/克隆请求: 内容=30字预览, 指令长度…`，走 `textPreview` 截 30 字，长段不全文进日志），「请求完成」与「段落耗时」不再重复展示，同段内容靠上下相邻对号。读法是**差值法**：段落墙钟 ≈ 请求耗时 + 排队，差得大 = 排队久（实时朗读占用通道，让位/排队日志互相印证）；「秒/秒」超出实测正常区间 0.23–0.32 才是服务端变慢（见 [mimo-api](mimo-api.md)）；克隆音色「秒/秒」天然约为预置 2 倍，先看日志里的 tag 前缀（`克隆` vs `HTTP`）。「章节完成」日志追加本章实测汇总（`本次合成N字X秒(R秒/字), 编码落盘合计Y秒`，续跑章节只算本次新做的段）；请求画像还带 `指令长度/历史段数`（风格指令实测每段多 ~1 秒）
- **批量合成跳过 300ms 防抖**（`core/BatchSynthesisMode`）：预制段调 `ParagraphSynthesizer` 时包 `withContext(BatchSynthesisMode())`，`MiMoApiClient.dispatch` 见到它就 `mine = null`——不做「被更新请求取代」判定，也不白等 300ms（一章几十段，每段白等就是十几秒）。**串行锁 `serialMutex` 照旧**（防 429 的根本）。防抖治的是阅读器翻页/改语速连发同一段；预制是自己排着发相邻段落，互相顶掉会让整章静默哑掉
- **大批量确认弹窗给整批预估 + 「先做前 10 章」**（`START_BATCH_SIZE = 10`）：`startAction(limit: Int?)` 只取按章序的前 N 章，让用户先听一小批确认音色音质，而不是面对「数小时」直接取消

## 断点续传三重

| 级 | 判据 |
|---|---|
| 段落级 | 章节索引中 `audioFile` 非空且 `fileSize>0` 且无 error、且盘上实际大小等于索引 `fileSize` 的段跳过（[PrefetchBookManager.kt:1239](<../../app/src/main/java/com/mimotts/core/prefetch/PrefetchBookManager.kt#L1239>)，`pending` 过滤器）；换音色重做从暂存区核对文件 |
| 章节级 | 离线预检与实际处理共用 [PrefetchBookManager.kt:759](../../app/src/main/java/com/mimotts/core/prefetch/PrefetchBookManager.kt#L759) 的 `selectChapterResume`：先选「音色一致或未要求重做」的已提交索引；仅在已有旧章且需换音色重做时，才选音色匹配的暂存索引。两者均不可用再读正文缓存（两包恒生效），最后才依赖阅读 Web 服务；不匹配或没有旧章的孤立暂存索引不能放行。`metadata.status` 只写不读，非复用判据 |
| 任务级 | 任务文件持久化，启动自愈 processing→paused；PARTIAL/FAILED 任务可重试失败章 |

连接类中止原因（`abortKind=CONNECTION`，「未连接阅读 Web 服务，无法获取章节正文」）跟着任务文件走，本来只在「继续」时清。`refreshBookshelf()` 拉取成功（书架状态翻成 `CONNECTED`）后必须调 `clearStaleConnectionAbort()` 把这条过期原因清掉并落盘——否则页头胶囊已经是「已连接」，任务条还挂着「去连接」，同一屏两处说法相反（真机反馈）。**只清连接类、且任务不在跑**：Key 缺失等 `CONFIG` / `INTERNAL` 原因和连接无关，不许一起抹掉。反向同步仍在：任务因 `LegadoApiException` 停下时把书架状态置 `FAILED`，胶囊不能还显示「已连接」。

渐进落盘：每完成一段重写一次 index.json（存全文，断点续传不必重拉正文）。

## 备份导出与恢复（`PrefetchBackup`，改动前必读）

设置页备份可勾选「预制书」，把**已预制章节状态 + 音频文件**与普通 JSON 备份一起带走（`core/prefetch/PrefetchBackup.kt`，ZIP 流式打包，BackupManager 本体不感知预制书）：

- **包结构**：`manifest.json`（版本 + 各类计数，收尾校验依据）+ `backup.json`（勾选了设置/音色时才有，普通 BackupData）+ `prefetch/books/<书哈希>/chapters/<章哈希>/{index.json, audio/seg_XXX.mp3}` + `prefetch/books/<书哈希>/book.json`（整本章节目录 + 书籍元数据）+ `prefetch/tasks/<taskId>.json` + `prefetch/covers/<书哈希>.img`（封面几十 KB/张，无封面时预制书页只有占位图标，恢复端没有 coverUrl 无法重下——它是唯一直接影响恢复后观感的缓存，随包带走）。`cache/`（书架快照与正文滚动缓存，可再生）、章节目录下 `staging/`、`.tmp` 一律不进包
- **整本章节目录单独成条（`book.json`，2026-11 补）**：`cache/` 不进包，可书架的离线章节目录偏偏只存在 `cache/shelf.json` 里——恢复后换台设备点开书，只有「已预制的那几章」有目录，后面几百章凭空消失。所以导出时按 `prefetch/books/<书哈希>/` 逐目录扫一遍，把 `readCachedBook(bookId)` + `readChapters(bookId)` 写成 `book.json`；恢复时 `store.mergeBookEntries(bookMetas)` **只补本机没有目录的书**——本机已有非空章节就保留（可能是在线刷新过的更新版本，旧包不许回退）。**导出与恢复的接受条件必须一致**：`book == null || chapters.isEmpty()` 两头都拒收，否则清单 `bookMeta` 计数会出现「导出有、恢复没有」而触发「备份包不完整」误报。`cache/shelf.json` 的隐式不变式是**每条都必须带 book**（`readSnapshot()` 会 `filter { it.book != null }`），所以无元数据的条目一律不写
- **流式与安全**：ZipOutputStream/ZipInputStream 全程流式，音频条目直接 stream copy，几百 MB 不进内存；包内路径过 16 位 hex 白名单（`HASH_DIR_REGEX`）防穿越；文本条目 16MB 上限、音频条目 512MB 上限
- **恢复 = 按章合并**：磁盘上已 `isCompleteOnDisk`（复用 `PrefetchStore` 同一判据，口径不许漂移）的章整章跳过、音频不覆盖；索引条目**先于**音频条目入包是约定（先读索引才知道该章是否跳过、音频该不该丢）。封面条目直接覆盖写（同书哈希的封面内容幂等，同一 URL 下载结果）
- **任务文件按更新时间取新**：同 `taskId` 不直接覆盖——读本机任务比较 `updatedAt`，本机较新则保留（计入 `RestoreResult.tasksSkipped`），否则写入包内版本；包内任务音色本机不存在时计入 `tasksVoiceMissing`（恢复后需重新选音色，摘要必须提示）
- **两阶段恢复**：`restore(input, commit)`——`commit=false` 只验清单/计数、解析 backup.json、统计章节数不落盘（确认对话框预览）；`commit=true` 真正落盘。调用方对同一备份**重开输入流**调两次，两次间磁盘可变、跳过判定以本次为准
- **恢复收尾**：UI 落盘成功后调 `backupManager.apply(backupData)`（若有）再 `prefetchBookManager.reloadAfterRestore()`（`pauseRequested` 复位 + 任务自愈 + 重建查表索引/完成计数/本地库；调用方保证此刻没有生成循环在写盘）。`restore` 落盘了书籍或任务后要 `store.clearContents()` 清空正文缓存——`cache/` 不进包，旧缓存可能和新音频/新章节表对不上；摘要同时说明「正文缓存需联网重新生成」。导入的 ZIP 拒收走 `PrefetchBackupFormatException` 逐字文案，UI 直接 Toast
- **正文漂移必须在导入前说清**：音频查表按**预制当时的正文**做键（`PrefetchLookupIndex` 归一化全等 + LCS 模糊），备份只带音频不带正文，恢复端也无从知道书源是否改过章。所以恢复确认弹窗在有章节要落盘时（`chaptersImported > 0`）必须挂 `PrefetchTextMismatchWarning`——说清「书源改过章节则这些音频匹配不上，朗读自动回退实时合成（离线则静音），不会放错内容，但等于白预制，建议恢复后先播几章确认」。这是**告知不是检测**：不要在导入时做正文比对（此时未必联网，也不能替用户下结论）。别把它合并进摘要正文（`prefetchRestoreSummarySections`）里——警示要独立成块才看得见
- **恢复弹窗按组分节、不平铺**：`BackupRestoreScreen.RestoreSummaryView` 渲染 `List<RestoreSummarySection>`（title + 一行 content + 次级 notes），分「预制书 / 应用内容 / 文件」三组；预制书组把章节数（含跳过数）、目录、封面、任务压成一行「3 章音频 · 1 本书目录 · 4 张封面 · 1 个预制任务」，跳过与音色缺失退成 11sp 说明行；「正文缓存需联网重新生成」只在真落盘章节/任务时作为脚注（`prefetchRestoreFootnote`）。全程不弹字符串拼接——旧版九行同层级平铺，用户原话「信息量有些杂乱」（2026-11）。两处入口（设置页 + 欢迎引导）必须同步改
- **导入入口不止设置页**：首次启动的欢迎引导（`ui/onboarding/WelcomeOnboardingScreen.kt`）也有「从备份文件导入」，与设置页共用 `isZipPayload` 头嗅探 + 两阶段恢复 + `PrefetchTextMismatchWarning`，两处必须同步改。漏掉这里时 ZIP 包会被当文本读成乱码、报「不是有效的 JSON」（2026-11 用户报障）
- **运行互斥**：导出（勾选预制书时）与恢复前，UI 必须检查 `PrefetchBookManager.task.status == PROCESSING` 并提示「请先暂停」——`writeSegmentAudio` 直接写文件非原子，导出可能打包半截 MP3，恢复也可能与生成循环抢写
- **备份支持预制书音频（已放开：`PREFETCH_NEW_FEATURES_ENABLED` 钉死 true，见「显隐开关」节）**：导出勾选「预制书」即含 `prefetch/` 条目，恢复按章合并落盘；两包行为一致。开关保留为紧急回退口，关掉后导出不含预制书条目、恢复含条目的包时静默丢弃（不计数、不落盘）且 UI 文案不透露该能力。体积标签注明「不含正文缓存」（正文缓存不进包，避免与存储页「含正文缓存」口径对不上）
- **恢复时「跟随应用内」的空串引用直接放行**：`prefetch_voice` 的空串是合法持久值（= 跟随应用内音色），`BackupManager.apply` 里走 `considerFollowVoiceString`（空串写回、非空才按音色引用校验），不能套 `considerVoiceString`——否则恢复到没有克隆音色的设备上「跟随」状态恢复不了，还虚增 `settingsSkipped`。（`system_tts_voice` 已随系统 TTS 设置页删除、退出备份结构，不再是这里的例子。）

## 失败兜底语义

查表未命中 → 回退实时合成；回退也失败 → 2160 字节静音（与 `/api/tts` 同一兜底，Legado 销毁服务时自动清缓存）。段落间隔静音拼接语义同上。

## 磁盘写满（ENOSPC，改动前必读）

真机/模拟器反馈「听预制突然中断，之后连不上，翻两页又好了」，根因是**磁盘写满**，三条路径都从同一处发起（MuMu 等模拟器配额远小于真机，预制 512 章后必现）：

- **预制任务中止**：`writeSegmentAudio` 里裸 `File.writeBytes` 抛 `IOException: write failed: ENOSPC (No space left on device)`，英文原文被生成循环兜底 catch 拼进 `abortReason`，用户只看到一行英文、不知道要清空间
- **阅读侧突然中断**：Legado `HttpReadAloudService.downloadAndPlayAudios()` 把每段 mp3 写进自己的 `httpTTS/`，写盘 IOException 走 `onFailure { pauseReadAloud() }`——**第 1 段就暂停朗读**，不走它「连续 5 次」的重试额度。用户看到的就是「突然中断」
- **之后连不上**：`TtsForegroundService.startServer()` 里 `setServerRunning(true)`（DataStore 落盘）与 `server.start()` 在同一个 try 里，磁盘满抛 IOException 被当成「启动失败」→ `stopSelf()` → `onDestroy` 关端口。**端口明明已 listen 成功却自杀**，阅读侧只能拿到 `ConnectException`，重试 6 次后同样 `pauseReadAloud()`；提示文案还甩锅「端口被其它应用占用」
- **「翻两页又好了」**：Legado 已缓存段落（`hasSpeakFile`）不发请求，翻到的页正好命中此前成功落盘的段，跳过下载直接播

约束：

- **写盘一律走 `PrefetchStore.writeBytesChecked`**（`core/prefetch/PrefetchStore.kt`）：写前用注入的 `freeSpaceBytes`（默认 `File.usableSpace`，不用 `StatFs`——本类是纯 JVM 类，单测要在临时目录跑）预检「本次字节 + `MIN_FREE_SPACE_BYTES`（2MB）」。余量不是保险起见：只判本次字节的话，刚好写满后紧接着写 index.json / 任务文件同样失败，那才是把任务卡住的元凶。不足抛 `PrefetchStore.InsufficientStorageException`，**绝不写半截文件**。文案只陈述事实——`设备存储空间不足（仅剩 356 KB）`，**不给清理建议、不报「需要约多少」**：任务条副行只有 11sp×2 行（`PrefetchBookScreen.kt:852-866`），多加半句就会被省略号吃掉后半截。体积经 `formatSpace` 格式化，不足 1MB 显示 KB 而非整数 MB（否则「仅剩 400 KB」会显示成「仅剩 0 MB」）。新增任何落盘点（音频/JSON/封面/暂存提交）都必须接它，`File.writeBytes` / `File.writeText` 在本类内视为违规
- **`InsufficientStorageException` 必须穿透到任务层，不许被段级/章节级 catch 吞成「本章失败」**：`processChapter` 段级与章节外层各有一条专门 catch，章节回退 PENDING（断点保留）后上抛，`launchTaskLoop` 落成 PAUSED + `abortKind=INTERNAL` + 中文原因。否则会一路跑完几百章、每章白拉一遍正文
- **空间不足时改内存 + 尽力落盘**：`updateChapterStateBestEffort`（不是 `updateChapterState`）——后者先 `saveTask` 后改内存，磁盘满时章节永远停在 PROCESSING（任务条说已暂停，章节还像在跑）
- **服务启动不许因状态落盘失败而自杀**：`startServer()` 把 `server.start()` 与 `setServerRunning(true)` 分两段 try；后者失败只记日志 + 通知「端口 4000 已在监听，但存储空间不足，服务状态未能保存。朗读仍可继续使用。」，**端口保持监听**（`stopServer()` 里的 `setServerRunning(false)` 同样 `runCatching` 包住）。三种失败提示必须分因：端口绑定失败说「端口被占用/正在启动中」，状态落盘失败只报存储不足、「朗读仍可继续使用」，收尾失败单独一条
- **建任务也可能失败**：`startTask` 包 `try/catch` 返回 `Result.failure`（先上抛 `CancellationException`），否则 UI 线程上的调用方会被 IOException 崩掉

## 章内补跑与失败反馈（`PrefetchBookManager.processChapter`，改动前必读）

段落合成失败**不是「记个 error 就翻下一章」**：首轮跑完全部待补段后，仍失败的段在**本章内**再补跑，最多 `MAX_SEGMENT_RETRY_ROUNDS = 3` 轮，每轮只带上一轮仍失败的段；冷却按指数退避（`SEGMENT_RETRY_DELAY_BASE_MS` × 2^(n-1) = 3s→6s→12s），实际值走 `segmentRetryDelayBaseMs`（`@Volatile internal var` 测试缝，单测压到 10ms）——**不要改回 const**，否则单测要真实等 21s。补完仍失败的才算本章未完成（PARTIAL/FAILED），留给「继续」时的断点续跑。没有这套补跑，瞬时失败会把本章直接拖成 PARTIAL、循环径直去做下一章（真机反馈「第一章 101/108 没做完，第二章已经开始做了」）。

- **内容审核硬拒不补跑**：`SynthesisException.ContentRejected` 单独成支，落 error 后**不进**补跑队列——同一段重试多少次都会被再判，补跑只是空转
- **失败必须让用户看得见**：补跑开始前把「N 段合成失败，第 k/3 轮补跑中」写进章节状态 `error`，任务条 running 副行显示「正在补跑 · 章节 · 原因」（否则界面看起来像卡死）；章末未完成时写「N 段合成失败（首条错误原文）」，任务条 PARTIAL/FAILED 副行经 `ui/book/PrefetchBookLogic.unfinishedChapterFailureNote` 汇总（单章点名、多章报数取首条原因，口径由 `ui/book/PrefetchFailureNoteTest` 锁定）。暂停时清空该字段，别让「补跑中」变成过期文案

## 书架分类筛选与搜索（`Book.group` 位掩码 + 本地命名，改动前必读）

阅读书架一多（几十本）就找不到书。找书入口只有两样：**分类筛选** + **关键词搜索**，全部本地过滤，不请求阅读。

- **分类名拿不到，只能拿编号**：阅读的 Web 服务只暴露 `Book.group`（上游 `HapeLee/legado-with-MD3` 的 `app/src/main/java/io/legado/app/data/entities/Book.kt:82` 中 `var group: Long = 0`，位掩码；本地副本不入库），`BookController.bookshelf`（`.../api/controller/BookController.kt:46-64`）直接序列化整份 Book 列表所以 `group` 必在 JSON 里；但**分组名**存在它的 Room 表 `book_groups`（`BookGroupDao` 有 `flowAll()` 等现成读法），而 `KtorServer.kt:121-133` 的 12 条 GET 路由里**没有任何分组接口**（上游最新版 `HapeLee/legado-with-MD3` master 同样没有；真机对 20 个候选路径全返回静态资源兜底）。不要再花时间找「读分组名的接口」，它不存在。
- **位下标作键，不是分组 id 数值**：`BookGroupDao.getUnusedId()` 是 `var id = 1L; while (id and idsSum != 0L) { id = id.shl(1) }`，所以第一个新建分组 id=1（真机实测「完美世界」group=1 吻合）。`core/prefetch/PrefetchGroupNames.kt` 的 `bitIndices(mask)` 把掩码拆成**位下标**（0/1/2…），默认名 `分类 N = 位下标+1`；用 id 数值会显示成「分类 2」让人以为数错。负数掩码（阅读内置虚拟分组 `IdAll=-1` 等）与 0（未分类）不产生分类。
- **名字本机起、本机存**：`ConfigManager.prefetchGroupNames`（DataStore key `prefetch_group_names`，格式 `下标:名字` 换行分隔，见 `PrefetchGroupNames.serialize/deserialize`，坏行逐行丢弃）；写入只有 `setPrefetchGroupNames`（整份覆盖）与 `setPrefetchGroupName(bitIndex, name)`（读改写，空白=删除该名字退回默认）。界面读它走 `uiSnapshot.prefetchGroupNames` 热快照。弹窗文案必须写明「只保存在本机」，否则用户会以为阅读 APP 里也改了。
- **纯逻辑在 `ui/book/PrefetchBookLogic.kt`**（无 Compose 依赖，直接 JVM 单测）：`ShelfGroupFilter`、`buildShelfGroupFilters(books, names)`（顺序固定 **全部 → 未分类（仅当真有 group==0 的书）→ 各分类位下标升序**，count 按位累加所以一本书可计入多个分类）、`filterBooksByGroup`（位与命中）、`searchBooks`（书名或作者，大小写不敏感，空白关键词原样返回）。
- **界面**：`ShelfFilterRow`（`ShelfSearchBar` + chips 一行）只在**在线态**出现（离线态的书是「盘上已有」，分类无意义，调用方传空列表）；`ShelfFilterChip` 选中=主色实底、未选中=主色淡底；**chip 上不显示任何数量**（`ShelfFilterChip` 没有 `count` 参数）——分类 chip 的标签本身就是数字（「分类 1」），后面再跟数量会变成「分类 1 1」，用户反馈「两个数字糊在一起很难看」；「全部」chip 那个数量随后也被否掉（「不好看感觉还是」），**不要给任何 chip 加回计数**；**改名只有长按 chip 一条入口**（真分组才有；行尾「重命名」按钮已按用户反馈删除——两个入口只会让人犹豫，不要再加回）。网格 `items(visibleBooks)`。
- **顶部不再有任何数量读数**：独立的「书架 N 本 · 筛出 M 本」小节行用户反馈「重复 + 占地方」已整行删除；搜索条同一行右侧的「筛出 M / N」小字（`ShelfFilterRow(countText = …)`）随后也被用户否掉（m01190「顺手注意到的也是需要处理的」），`countText` 参数已彻底移除。**chip 上也不再有任何数量**（「全部」那个数字同样被用户否掉）。**不要把独立小节行、行内读数或 chip 计数加回来**；筛空时的信息由 `EmptyFilterHint` 承担（点名是「搜索无结果」还是「分类下没书」，并给「清除筛选」一键入口）。
- **搜索条刻意很薄（40dp 单行胶囊）**：用 `BasicTextField` 自绘，**不要换回 `AppTextField`**——后者是带 label 的表单输入框（56dp + 浮动标签 + 焦点边框），放进书架顶部会把首屏网格压掉一大块（用户反馈「搜索框的位置占用太夸张」）。占位文案是叠在输入框下方的 `Text`，不是 label。
- **筛空不能只留空白**：`EmptyFilterHint(keyword, hasGroupFilter, onClearKeyword, onClearFilter)` 按两种原因分别写标题与建议（顶部没有数量读数可对照，纯空白会被当成书架坏了），有任一筛选生效时给「清除筛选」按钮。
- **快照兼容**：`LegadoWebClient.LegadoBook.group` 是末位字段默认 `0`，旧 `cache/shelf.json` 反序列化不会炸；解析用 `longOr("group", 0L)`（不走 `intOr`，位掩码可能超出 Int）。
- 回归保护：`app/src/test/java/com/mimotts/core/prefetch/PrefetchGroupNamesTest.kt`（位拆解/序列化往返/坏行丢弃）与 `app/src/test/java/com/mimotts/ui/book/ShelfFilterTest.kt`（筛选顺序、计数、位与、搜索、组合）。

## 章节 url 去重（坏数据防御，改动前必读）

章节页 LazyColumn 的 key 与 `safeDirName` 目录名都来自章节 `url`，阅读侧书源/目录损坏时 `getChapterList` 可能返回**重复 url**——重复 key 会让 Compose 直接抛「key was already used」崩溃，用户感知是「这本书一点开就闪退，再也进不去」（真机踩过）。防线有三层，**一层都不许删**：

1. `LegadoWebClient.getChapterList` 出口不动（保持原始数据语义）；
2. `PrefetchBookManager.fetchChapters` 在线分支拿到的列表先过 `com.mimotts.ui.book.dedupeChaptersByUrl`（纯逻辑函数在 `ui/book/PrefetchBookLogic.kt`，core→ui 引用是刻意的单模块 internal，勿挪）；
3. UI 离线快照赋值处（`PrefetchBookScreen` 章节页 LaunchedEffect offline 分支）同样过 `dedupeChaptersByUrl`；LazyColumn key 写成 `"${item.url}#$position"` 兜底（防任何未来新增入口漏过滤）。

去重**保首次出现**（同一 url 指向同一正文）；回归测试：`PrefetchChapterDedupeTest`（纯函数口径）与 `PrefetchBookManagerTest` 的 `fetchChapters - 重复章节url去重保首次 不落坏数据`（含落盘快照无重复断言）。

另：阅读侧 `BookController.refreshToc` 的 `delByBook→insert` 非事务，书源失败会**清空目录**；`getChapterList` 遇空目录会自动重刷。本应用不代刷 `/refreshToc`（写阅读数据库，越权），目录为空/不全时由章节页 `chaptersIncomplete` 提示条引导用户回阅读刷新。

## 章节页先渲染快照再后台刷新（stale-while-revalidate，别删）

阅读侧 `getChapterList`（`BookController.kt:165-167`）遇空目录会**自动触发 `refreshToc`**，而 `refreshToc` 对在线书是 `runBlocking { WebBook.getChapterListAwait }` 且书源请求**无超时**——书源慢/坏时该 HTTP 请求长时间不返回，MiMoTTS 侧要等满 `callTimeout = 90s`（`LegadoWebClient` OkHttp 配置）才拿到失败。若章节页在线分支干等网络，用户看到的就是「一直转圈拿不到章节」（退出重进又是一个 90s，体感即「永远连不上」）。

因此章节页在线分支**必须先用本地快照立刻渲染**（`cachedChapters ?: localChapters`，预制过的书快照必然存在），后台刷新成功才替换目录、失败不打断浏览（有快照时失败不落错误态，目录不全交给 `chaptersIncomplete` 提示条）；没有快照的书（从未在线拉过目录）才真的转圈等结果。落点：`PrefetchBookScreen` 章节页 LaunchedEffect 在线分支（快照先行 + onFailure 里 `if (chapters == null)` 才记错误）。

## 阅读 Web 服务契约

vendored 源码 `web/KtorServer.kt`：默认端口 **1122**（以 `service/WebService.kt:187` 的 `getPrefInt(PreferKey.webPort, 1122)` 为准）、无鉴权、需用户在阅读 App「我的」页手动开启；`{isSuccess, errorMsg, data}` 包装，正文 `data` 为纯字符串（`\n` 分段、段首两个 U+3000）；异常时可能回纯文本/404，一律容错为 `LegadoApiException`；`getBookContent` 遇未缓存章节最长等 30s → 读超时 60s。bookUrl/chapterUrl 经 md5 前 16 位作目录名。

## UI 与导航

tab 2 挂载点在 `MainActivity.kt` 的 `else` 分支（原 `PREFETCH_BOOK_ENABLED` 条件分支已随常量删除简化为直挂；占位卡片 `ui/preview/BookScreenPreview.kt` 已删除，回退时需重建）；章节选择是 tab 内全屏覆盖页（非 NavHost），打开时经 `onPickerVisibilityChange` 让 MainActivity 隐藏底栏，关闭/切 tab 复位。视觉复用 `DesignSystem`。
