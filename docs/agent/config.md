# 配置读写口径

> 界面层怎么读配置、请求路径怎么读配置、风格怎么读写——三条路径各有收口，混用会直接变成用户可见的 bug。

## 三条读路径（各有收口，不要混用）

| 场景 | 读法 | 为什么 |
|---|---|---|
| **Compose 界面** | `ConfigManager.uiSnapshot`（`StateFlow<UiConfigSnapshot>`，`collectAsState()` 不带 initial） | 热流首帧即真值，切 tab 回页不闪「默认值帧」 |
| **请求路径**（HTTP / 系统 TTS / 预制回退） | `TtsRequestConfig.snapshot()`（一次取齐） | 一次请求要读多个字段，逐字段 `first()` 就是多次磁盘等待 |
| **风格**（按音色） | `PerVoiceStyleConfig.styleSnapshot(voiceId)`；决策走 `StyleResolver.resolveForVoice` | 见 [system-tts.md](system-tts.md) |

## 铁律

- **界面读配置一律走 `uiSnapshot` 热快照，不要新增冷 Flow 读法**：DataStore 的 `data` 是冷 Flow，
  `collectAsState(initial = 默认值)` 首帧必然是默认值，真值到达后整页控件集体跳一下（分类 pill
  从预置闪到克隆、设置项从默认值跳到真值）。历史上两次治标改法——「就绪前不渲染」的门控变成
  先画一帧空页、逐字段 `initial = null` 判空漏一个闪一个——都只是换了个闪烁形状，不要重开。
- **快照键与 `Defaults` 严格同源**：`ConfigManager.toUiSnapshot` 的每个键都直接落
  `Defaults.XXX`，两处默认值漂移会直接表现为界面跳变（`ConfigManagerTest` 的 uiSnapshot 同源
  测试锁定）。**新增设置项要同步三处**：`UiConfigSnapshot` 字段、`toUiSnapshot` 映射、需要界面
  读时别忘把页面从旧读法迁过来。
- **冷启动首帧的唯一等待点是 `themeDark == null`**（`MainActivity`）：读盘完成前不画界面，避免
  先按浅色画一帧再渐变成深色。除此之外不许再加「配置就绪」门控。
- **onboarding 标记读 `uiSnapshot.onboarding`**（`OnboardingState`，按 `OnboardingPage` 枚举取）；
  `ConfigManager.isOnboardingShown` 冷 Flow 已删除（无调用点），写入用 `setOnboardingShown(page)`。
  页面身份、落盘键、设置页重播清单同源于 `core/OnboardingPage.kt`，**不许再出现裸字符串页面 key**。
- **写路径不变**：各 `setXxx` 照旧，快照由 DataStore 流自动带出，写完不需要手动刷新快照。

## 快照覆盖范围

`UiConfigSnapshot` 覆盖界面会读的全部配置：API（key/url）、音色（选中/分类/最近使用/预制音色）、
风格（全局三份遗留设置项仅参与备份，**请求路径不读**）、开关（历史上下文/风格控制/
结果缓存/调试模式/背景音六项）、`serverRunning`、主题深浅、各页 onboarding 标记。
`ready` 为 false 表示还没有任何真值（冷启动首帧前），此时其余字段均为占位默认值。
