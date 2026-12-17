# MiMoTTS

为开源阅读 APP 提供小米 MiMo-V2.5-TTS 语音合成服务的 Android 应用。

MiMoTTS 在设备上启动一个本地 HTTP 服务，把阅读 APP 的朗读请求转发到 MiMo 云端 API，
再将返回的 WAV 本地变速、编码成 MP3 回给阅读 APP —— 阅读 APP 无需任何改造即可用上 MiMo 的音色。

## 工作原理

```
┌─────────────┐   GET /api/tts    ┌──────────────┐   HTTPS POST   ┌─────────────┐
│  阅读 APP   │ ────────────────▶ │   MiMoTTS    │ ─────────────▶ │  MiMo API   │
│  (播放器)   │ ◀─── audio/mpeg ─ │  HTTP Server │ ◀─── wav ───── │   (云端)    │
└─────────────┘                   └──────────────┘                └─────────────┘
                                         │
                                         ▼
                              变速 → PCM16 → MP3 编码
```

- 监听端口 **4000**，接口 `GET /api/tts?text=...&voice=...&speed=...`；`voice` 可省略，缺省使用 App 内选中的音色
- 失败**绝不返回错误响应**：任何合成/编码异常都兜底成一段可播放的静音 MP3，避免阅读 APP 断连停止朗读
- 音频全链路采样率 **24 kHz**；语速 `speakSpeed`（10–50）由本地 Sonic 变速不变调实现；`speed == 10`（原速）走旁路跳过变速

除 HTTP 模式外，MiMoTTS 同时注册为 **Android 系统语音引擎**（`tts/MimoTtsEngineService`）：
在系统设置「文字转语音输出」中选择 MiMoTTS，阅读 APP 等任何应用即可经系统 TTS 直接使用
（含预置音色与克隆音色、按音色风格指令、逐字翻页同步）。两种模式相互独立、可同时可用。

## 环境要求

| 项 | 版本 |
|---|---|
| JDK | 17 |
| Android SDK | compileSdk 34 / minSdk 26 / targetSdk 34 |
| Gradle | 8.7 |
| Kotlin | 1.9.20（Compose 编译器扩展必须匹配 1.5.5） |
| AGP | 8.2.0 |

## 构建与测试

```bash
# 快速编译检查（不打 dex，最快）
.\gradlew.bat :app:compileDebugKotlin

# 完整 debug 构建
.\gradlew.bat assembleDebug

# 全部单元测试
.\gradlew.bat test

# 只跑某个类
.\gradlew.bat :app:testDebugUnitTest --tests "com.mimotts.ui.home.ImportConfigTest"
```

Linux/macOS 把 `.\gradlew.bat` 换成 `./gradlew` 即可。

> 全量 `test` 会比较慢（数分钟）：`core` 下有几个用 MockWebServer 跑真实请求、
> 带重试退避与防抖等待的用例（如 `MiMoApiDebounceTest`、`MiMoApiSerializationTest`、
> `RetryPolicyTest`），时间主要花在这些 sleep 上。日常改动建议用 `--tests` 过滤。

## 签名（可选）

项目根目录的 `keystore.properties`（已加入 `.gitignore`，绝不入库）可配置 release 签名，
四键为 `storeFile` / `keyAlias` / `storePassword` / `keyPassword`（`storeFile` 相对项目根）。
存在且有效时 debug 与 release 共用同一把密钥，可原地覆盖升级；
**缺失时也能正常构建**：debug 使用 Android 默认调试签名，release 产出未签名 APK。
密钥库 `keystore/` 与口令务必自行备份，丢失后已安装设备只能卸载重装。

## 本地私密配置（可选）

公告地址、网盘下载地址与 QQ 群链接不写死在源码里，统一从项目根目录的
`local.properties`（已加入 `.gitignore`，不会入库）或同名环境变量读取；
不配置时更新检查会直接跳过，QQ 群卡片点击无动作。

在 `local.properties` 中按需补充：

```properties
mimotts.announcementUrl=https://example.com/announcement.json
mimotts.announcementQuarkUrl=https://example.com/quark
mimotts.announcementBaiduUrl=https://example.com/baidu
mimotts.qqGroupUrl=https://example.com/qq-group
```

对应环境变量：`MIMOTTS_ANNOUNCEMENT_URL`、`MIMOTTS_ANNOUNCEMENT_QUARK_URL`、
`MIMOTTS_ANNOUNCEMENT_BAIDU_URL`、`MIMOTTS_QQ_GROUP_URL`。

## 接入阅读 APP

在首页点「一键导入」，或手动在阅读 APP 中添加 httpTTS 引擎：

```json
{
  "concurrentRate": "1",
  "contentType": "audio/mpeg",
  "header": "",
  "name": "MiMoTTS",
  "url": "http://127.0.0.1:4000/api/tts?text={{java.encodeURI(speakText)}}&speed={{speakSpeed}}"
}
```

手机与阅读设备在同一局域网时，把 `127.0.0.1` 换成设备 IP。

## 目录结构

```
app/src/main/java/com/mimotts/
├── MainActivity.kt         # 单 Activity 入口：底部 3 tab + 二级页栈式导航
├── core/                   # 配置、MiMo API 客户端、段落合成、文本预处理、音色管理、
│                           # 日志、崩溃处理、公告与更新检查、预制书（prefetch/）
├── service/                # 前台服务、NanoHTTPD adapter、请求业务处理、通知
├── tts/                    # 系统 TTS 引擎（TextToSpeechService 适配、音色目录）
├── audio/                  # 音频管线(WAV→变速→MP3)、Sonic 变速变调、背景音播放
├── data/                   # 音色数据模型
└── ui/                     # Compose 界面
    ├── home/               # 首页：音色选择 + 一键导入
    ├── book/               # 预制书：书架、任务、批量合成
    ├── synthesis/          # 应用内合成试听
    ├── settings/           # 设置、风格控制、背景音、备份恢复、存储管理、关于
    ├── voice/              # 音色管理（克隆音色增删）
    ├── log/                # 日志查看
    ├── onboarding/         # 首次启动引导
    ├── announcement/       # 公告与更新弹窗
    ├── crash/              # 崩溃提示
    ├── preview/            # 主题、底部导航、预览用页面
    └── designsystem/       # 通用组件
```

文档见 [`docs/agent/`](docs/agent/)（架构、配置、导航、MiMo API、HTTP 响应、系统 TTS、
预制书、新手引导、主题、崩溃、Legado 契约、测试等主题）；`docs/reference/` 是小米官方 TTS 文档、
Legado 阅读等本地参考资料，不随仓库发布。

## 测试

- **单元测试**（`app/src/test`，JVM 直接跑，无需设备，debug 变体共 866 个用例）：
  覆盖 API 客户端、音频管线、请求处理、配置、日志、预制书，以及 UI 层抽出的纯逻辑
  （导入配置生成、时长/文件大小格式化、播放进度换算、音色回退下标、播放模式轮转、音色名解析）
- **仪器测试**（`app/src/androidTest`）：需连接设备或模拟器（现仅剩前台服务清单校验一例）

UI 层的可测逻辑统一抽成 `internal` 纯函数（Composable 只负责把状态喂进去），
因此绝大多数 UI 行为都能在 JVM 单测里覆盖，不必依赖真机。

## 注意事项

- 端口 4000 硬编码在 `ConfigManager.serverPort`，改动需同步更新阅读 APP 的引擎配置
- Gradle 用户目录用默认的 `~/.gradle`，不在 `gradle.properties` 中覆盖。这样所有 Gradle 工程共用一份缓存，clone 到任何位置也不会因硬编码路径而失效
- `settings.gradle.kts` 设了 `repositoriesMode = FAIL_ON_PROJECT_REPOS`，所有仓库只能在 `settings.gradle.kts` 声明
- 未启用 R8/Proguard（`isMinifyEnabled = false`）
- 代码注释、UI 文案、文档统一使用简体中文

## 许可证

本项目采用 [MIT 许可证](LICENSE)。
