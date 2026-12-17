package com.mimotts.core

import com.mimotts.text.SynthesisText

sealed class SynthesisException(message: String) : RuntimeException(message) {
    class ApiKeyMissing : SynthesisException(SynthesisText.apiKeyMissing)
    class ApiKeyInvalid : SynthesisException(SynthesisText.apiKeyInvalid)

    /** 是否属于「用户侧 API Key 配置问题」：各合成出口据此引导用户去设置页 / 回 INVALID_REQUEST */
    val isApiKeyError: Boolean
        get() = this is ApiKeyMissing || this is ApiKeyInvalid

    class NetworkError(cause: Throwable?) : SynthesisException(SynthesisText.networkError)
    class ParseError : SynthesisException(SynthesisText.audioParseError)

    /**
     * 克隆音色的参考音频不可用（音色已删除 / 音频文件丢失 / 超过 Base64 10MB 上限）。
     *
     * 与 API Key 同类：**重试无意义**——每个段落都会在同一处毫秒级必败。
     * 预制循环据此立即停任务（见 PrefetchBookManager.fatalReason），
     * 否则会逐段空转把整本书刷成 FAILED（与 Key 缺失同一形态的 bug）。
     */
    class CloneAudioMissing : SynthesisException(SynthesisText.cloneAudioMissing)

    /**
     * 服务端内容安全审核拒绝（HTTP 200 + `finish_reason=content_filter`，无音频）。
     *
     * 这类失败**不重试**：同一段文本重试多少次都会被判（判据在服务端）。
     * 它也不是程序故障，所以日志记 WARN 而非 ERROR。预制书里反复踩到它，
     * 常见诱因是段落里夹了图片 `<img src="…">`／网址这类非自然语言
     * —— 分段与朗读入口现在会用 [TextPreprocessor.spokeableText] 先把这类标记剥掉。
     */
    class ContentRejected : SynthesisException(SynthesisText.contentRejected)

    class UnknownError(message: String?) : SynthesisException(message ?: SynthesisText.unknownErrorFallback)
}
