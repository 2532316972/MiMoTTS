# HTTP 响应装配（ParagraphAudioResponder）

> 由 `AGENTS.md` 拆分而来（渐进披露 / progressive disclosure）。触发条件：改 /api/tts 或 /api/tts-prefetch 的失败语义、静音兜底时，必读。
> 只读与当前任务相关的文档；不要一次全读。

## HTTP 响应装配（`core/ParagraphAudioResponder`，改动失败语义前必读）

策略收口在 `core/ParagraphAudioResponder`，`/api/tts`（`TtsRequestHandler`）与 `/api/tts-prefetch`（`PrefetchRequestHandler`）共用。**不要在 handler 里再写一套**：预制端点有 `catch (DebounceDropException)`，`/api/tts` 没有，防抖放弃落进 `catch (Exception)` 被记成 `LogManager.e("TtsServer", "请求异常")`，违反「被放弃的请求不记错误日志」。

`respond()` 六条不变量：

- **空文本短路**：返回裸静音，不查表不合成。判据是 `silenceIfBlank` 里的「空/空白 **或** 清洗后无可朗读文本」（只有 `<img src="…">`/裸链接的段落）——两者同一条通路，图片段因此永不进合成（否则必被 `content_filter` 拒）
- **成功响应才拼段落间隔**：`withPause` 只在成功路径拼接（0 间隔原样返回）
- **失败兜底必须是裸静音**：恒 2160 字节（阅读 App 只认「恰好 2160」为可清理静音缓存），拼间隔就清不掉
- **防抖放弃 ≠ 失败**：只记 debug，不回调 `onSynthesisError`，不记 ERROR
- **策略性拒绝单独成支**（`Result.Rejected`）：不是失败，由调用方决定映射 400 或静音
- **取消原样抛出**：`CancellationException` 不被兜底成静音

三种归宿：`Result.Playable`（成功）、`Result.Silence`（兜底静音）、`Result.Rejected`（策略拒绝）。查表命中走 `playable(mp3)`；空文本用 `silenceIfBlank(text)` 在**查表之前**短路。`onStart`/`onSuccess` 让 handler 保留日志与副作用（请求日志、背景音预热、API Key 通知）。
