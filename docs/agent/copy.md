# 文案集中管理（com.mimotts.text）

> 触发条件：改界面文案、加新页面、想知道「这句话在哪」时必读。
> 状态：**已落地**（2026-11-26 完成 20 个批次）。改文案前先看 §三 找对应 `XxxText.kt`。

## 一、为什么做

全项目中文字面量 1100+ 条，**全部硬编码在 .kt 里**，`res/values/strings.xml` 只有 `app_name` 一条，`stringResource` 使用量为 0。改一句话要在 2700 行的文件里翻半天，也容易改漏（同一个词在五处出现）。

## 二、方案（2026-11-26 与用户确定）

| 决定 | 结论 |
|---|---|
| 多语言 | **不做**。不进 `strings.xml`，不出 `values-en/` |
| 载体 | 新建 Kotlin 包 `com.mimotts.text`，纯 `object` 常量 |
| 拆分 | 按页面一个文件 + `CommonText`（确定/取消/保存等通用词） |
| 命名 | 语义化 camelCase；带插值的写成**函数**，不用 `%1$s` |
| 范围 | 用户可见的全部：Compose 界面 + 通知/悬浮窗 + 会弹给用户的错误 |
| 不迁 | 纯日志文本（`LogManager.*`）、`data/VoiceData.kt` 的音色名与描述 |
| 措辞 | **原样搬，一个字不改**，只换位置。改措辞是迁移完成后的独立动作 |
| 节奏 | 按批次迁移，每批跑 `:app:compileDebugKotlin` 验证，迁完用户直接读新文件改措辞 |

### 为什么不用 stringResource

```
"预制音色：$name"   →  xml 要写成 "预制音色：%1$s" + stringResource(R.string.x, name)
                        →  Kotlin 里只是 PrefetchText.voiceSelected(name)
```

全项目有 **309 条**带 `${}` 插值。走 xml 就得逐条改成位置占位符并核对顺序；而且通知、前台服务、NanoHTTPD handler 这些非 Compose 的地方还得额外拿 `Context`。既然不做多语言，资源系统的收益为零、成本很高。

## 三、目录结构

```
app/src/main/java/com/mimotts/text/
├── CommonText.kt          确定/取消/保存/返回/删除/重试/已复制…
├── PrefetchText.kt        预制书（ui/book/* + core/prefetch 会透到界面的原因）
├── SettingsText.kt        设置主页 + 存储管理 + 备份恢复 + 风格控制 + 背景音 + 关于
├── HomeText.kt            首页音色卡片、导入引擎
├── SynthesisText.kt       文字转语音页 + SynthesisViewModel
├── VoiceText.kt           克隆音色弹窗
├── OnboardingText.kt      引导页 + 引导步骤 + 重播卡 + 遮罩
├── LogText.kt             日志页
├── AnnouncementText.kt    公告列表/详情/更新弹窗
├── CrashText.kt           崩溃弹窗
└── ServiceText.kt         通知、悬浮窗、系统 TTS 引擎的对外文字
```

### 命名示例

```kotlin
object PrefetchText {
    // 静态文案
    const val selectVoice = "选择音色"
    const val wholeBook = "整本"
    const val goConnect = "去连接"
    const val goSettings = "去设置"

    // 带插值 → 函数
    fun chapterProgress(done: Int, total: Int) = "第 ${done + 1}/$total 章"
    fun eta(remain: String) = "约剩 $remain"
    fun paused(currentChapter: String) = "已暂停 · $currentChapter"
    fun partialDone(note: String) = "部分完成 · $note · 可继续补完"
}
```

- **纯常量用 `const val`**（编译期常量，无开销）
- **需要参数的一律写 `fun`**，参数名要能读出顺序，不用 `a`/`b`
- 不写 Javadoc 解释文案含义，看变量名就知道
- 一个 object 内按**界面位置**分组加注释（`// 任务卡`、`// 章节行`），不按字母序

## 四、迁移中不许动的字符串

这些**长得像文案、实际是逻辑**，搬了会出事：

| 位置 | 内容 | 原因 |
|---|---|---|
| `data/VoiceData.kt` 全部 | `VoiceItem.id`（= 冰糖/茉莉/苏打/白桦） | id 是 DataStore 持久化值（`selected_voice`/`prefetch_voice`/`LAST_USED_*`），改了就丢用户配置 |
| `data/VoiceData.kt:38-45` | displayName / subtitle | 与 id 绑定的显示名，按「数据」处理，4 个单测直接断言 |
| `ui/log/LogScreen.kt:480` | `entry.message.contains("Exception")` | 过滤日志的判断条件 |
| `ui/settings/BackgroundAudioSettingsScreen.kt:147-150` | `label.contains("阅读"/"听书"/"朗读"/"有声"/"小说")` + `pkg.contains("legado"/"reader"/"novel")` | 识别**第三方 App**，不是本应用文案 |
| `core/DirectorFields.kt:23` | `raw.contains("【角色】")`… | 解析用户输入的格式标记 |
| `ui/book/PrefetchBookScreen.kt:277/281` | `raw.contains("连接阅读 Web 服务失败")` / `raw.startsWith("HTTP 4")` | **跨文件耦合**：比对的是 `LegadoWebClient` 抛出的 message |
| `ui/settings/BackupRestoreScreen.kt:1104` | `it.startsWith("已恢复")` 后 `removePrefix("已恢复 ")` | 同上，比对的是导出文件里写入的字段名 |
| `ui/home/HomeScreen.kt:423` | `demo.target == "克隆音色"` | 引导演示的内部标识 |

**处理原则**：跨文件耦合的那几对，要么两边都不动，要么两边一起换成同一个 `const`（`PrefetchText.connectionFailed` 之类）。优先「都不动」，减少风险。

## 五、迁移批次

按文件表从上往下，每批一个提交（`refactor(copy): ...`）。条数是文件内中文字面量总数（含日志，实际可见的更少）。

| 批次 | 文件 | 条数 | 备注 |
|---|---|---|---|
| 0 | 新建 `text/` 包 + `CommonText.kt` | - | 只建骨架，不改任何调用点 |
| 1 | `ui/book/PrefetchBookScreen.kt` | 151 | 最大，可见约 68 条，其余是界面内的状态拼接 |
| 2 | `ui/book/PrefetchBookLogic.kt` + `PrefetchVoicePicker.kt` | 16 | 「预制音色：xxx」这类拼接在此 |
| 3 | `core/prefetch/PrefetchBookManager.kt` | 65 | **需逐条甄别**：`abortReason`/`error` 会显示在任务卡，`LogManager` 不动 |
| 4 | `ui/settings/SettingsScreen.kt` | 34 | |
| 5 | `ui/settings/StorageManagementScreen.kt` | 34 | |
| 6 | `ui/settings/BackupRestoreScreen.kt` | 101 | 含 14 条 Toast，注意与批次 3 的「已恢复」耦合 |
| 7 | `ui/settings/StyleControlScreen.kt` | 32 | |
| 8 | `ui/settings/BackgroundAudioSettingsScreen.kt` | 40 | 跳过 147-150 的 App 识别词 |
| 9 | `ui/settings/AboutScreen.kt` | 14 | |
| 10 | `ui/home/HomeScreen.kt` | 25 | 跳过 423 的 `demo.target` |
| 11 | `ui/synthesis/SynthesisScreen.kt` + `SynthesisViewModel.kt` | 37 | ViewModel 里的 `_errorMessage` 是用户可见的 |
| 12 | `ui/voice/VoiceCloneDialogs.kt` | 24 | |
| 13 | `ui/onboarding/WelcomeOnboardingScreen.kt` | 58 | |
| 14 | `ui/onboarding/GuideSteps.kt` | 80 | 38 段 markdown，含 `**加粗**`，原样保留 |
| 15 | `ui/onboarding/GuideReplayCard.kt` + `GuideOverlay.kt` + `GuideDemonstration.kt` | 12 | |
| 16 | `ui/log/LogScreen.kt` | 16 | 界面文案迁；480 行判断不动 |
| 17 | `ui/announcement/*`（BottomSheet/Screen/UpdateDialog） | 40 | 公告**正文**来自远端 json，不在仓库 |
| 18 | `ui/crash/CrashDialog.kt` | 10 | |
| 19 | `service/TtsNotificationManager.kt` + `PrefetchForegroundService.kt` + `TtsForegroundService.kt` + `LogFloatWindowContent.kt` | 55 | 通知标题/正文在非 Compose 层，Kotlin object 直接可用 |
| 20 | `tts/*`（引擎对系统的提示） + `core/MiMoApiClient.kt` 会弹给用户的错误 | 50 | 最后的收尾 |

## 六、每批的验收

```bash
./gradlew.bat :app:compileDebugKotlin
```

- 编译过 = 没漏 import、没写错签名
- 相关单测（`PrefetchVoiceOptionsTest` 等 4 个断言音色名的）**不应需要改动**；要改就说明动到不该动的地方了
- 不跑全量 `test`，涉及哪个模块跑哪个
- 迁完告诉用户「去读 `text/XxxText.kt`」，措辞由用户定

## 七、实际落地结果（2026-11-26）

11 个常量文件、共 1355 行（`app/src/main/java/com/mimotts/text/`）：

| 文件 | 行数 | 主要覆盖 |
|---|---|---|
| `PrefetchText.kt` | 354 | 预制书页面 + 任务卡 + 章节行 + `PrefetchBookManager` 透到界面的原因 |
| `SettingsText.kt` | 354 | 设置主页 / 存储管理 / 备份恢复 / 风格控制 / 背景音 / 关于 |
| `OnboardingText.kt` | 208 | 引导页 + 38 段 markdown 步骤 + 重播卡 + 遮罩 |
| `ServiceText.kt` | 96 | 通知、悬浮窗、系统 TTS 对系统的提示、`ttsSample` |
| `SynthesisText.kt` | 94 | 文字转语音页 + ViewModel 错误 + 合成异常 message + 耗时警告 |
| `AnnouncementText.kt` | 66 | 公告列表 / 详情 / 更新弹窗 |
| `HomeText.kt` | 49 | 首页音色卡片、导入引擎 |
| `LogText.kt` | 45 | 日志页界面文案（480 行判断不动） |
| `VoiceText.kt` | 36 | 克隆音色弹窗 |
| `CrashText.kt` | 30 | 崩溃弹窗 |
| `CommonText.kt` | 23 | 确定 / 取消 / 保存 / 返回 / 删除 / 重试 / 已复制 |

**有意留在原地的（不迁）**：`data/VoiceData.kt` 的音色 id 与显示名、`tts/TtsVoiceCatalog.kt` 的 `"冰糖"`（FALLBACK_VOICE_ID）、全部 `LogManager.*` 日志文本、`MiMoApiClient` 的 `AudioParseResult.Failed` 诊断串与重试日志、`BackgroundAudioSettingsScreen:149-150` 的 App 识别词（`"阅读"`/`"听书"`…是匹配逻辑不是文案）、`HomeScreen.kt:424` 的 `demo.target`、`GuideSteps.kt:229` 的 `SelectTab("克隆音色")`、`SynthesisScreen.kt:160-161` 的模式名分支、`PrefetchBookScreen.kt:279/283` 的错误串匹配。

**批次 20 判定**：`tts/*` 与 `MiMoApiClient` 会弹给用户的错误只迁了 `SynthesisException` 7 个 class 的 message、`PcmWriter`/`AudioPipeline` 的空音频与 WAV 解析失败、`MimoTtsEngineService` 的 API Key 通知兜底、`TtsEngineContractActivities.SAMPLE_TEXT`；其余是诊断日志，留在原地。

## 八、不做什么

- 不合并相邻文案、不改语气、不加标点 —— 迁移就是搬家
- 不动 `VoiceData.kt`
- 不碰日志文本
- 不顺手重构 UI 结构
