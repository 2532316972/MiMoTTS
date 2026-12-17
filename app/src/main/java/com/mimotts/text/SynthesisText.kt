package com.mimotts.text

/** 文字转语音页（SynthesisScreen）与合成 ViewModel 的界面文案。 */
object SynthesisText {

    // ---- 顶栏 ----

    const val title = "合成语音"
    const val subtitle = "选择音色，输入文字，一键合成"

    // ---- 合成模式（枚举 displayName，同时是分段控件标签） ----

    const val modePreset = "预置音色"
    const val modeVoiceDesign = "文字设计"
    const val modeVoiceClone = "音色克隆"

    // ---- 分区小标题 ----

    const val sectionMode = "合成模式"
    const val sectionVoice = "音色选择"
    const val sectionText = "合成文本"

    // ---- 音色选择区 ----

    const val voiceDesignHint = "描述你想要的音色..."
    const val cloneVoicesEmpty = "暂无克隆音色，请在设置中添加"

    // ---- 合成文本区 ----

    const val textHint = "输入要合成的文字..."
    fun charCount(count: Int) = "${count}字"

    // ---- 底部合成按钮（与顶栏标题同文案，位置不同故分开） ----

    const val synthesizeButton = "合成语音"
    const val synthesizing = "合成中..."

    // ---- 播放条 ----

    const val playbackSynthesizing = "正在合成..."
    const val playbackPlaying = "正在播放"
    const val playbackDone = "播放完成"
    const val playbackPaused = "已暂停"

    const val cdDownload = "下载"
    const val cdPause = "暂停"
    const val cdPlay = "播放"

    // ---- 校验与错误（ViewModel 弹 Toast） ----

    const val textRequired = "请输入要合成的文字"
    const val voiceDesignRequired = "请输入音色描述"
    const val cloneRequired = "请先选择克隆音色"

    /** 克隆列表为空时的音色名兜底。 */
    const val voiceNameUnknown = "未知"

    fun synthesizeFailed(reason: String) = "合成失败: $reason"
    fun downloadFailed(reason: String?) = "下载失败: $reason"

    // ---- 合成异常 message（SynthesisException，会透到通知、预制任务卡与错误提示） ----

    const val apiKeyMissing = "请先在设置中配置 MiMo API Key"
    const val apiKeyInvalid = "API Key 无效或已过期，请检查设置"
    const val networkError = "网络连接失败，请检查网络设置"
    const val audioParseError = "音频解析失败，请稍后重试"
    const val cloneAudioMissing = "克隆音色的参考音频不可用，请重新上传或更换音色"
    const val contentRejected = "该段被服务端内容安全审核拒绝（正文里可能夹了图片、网址或敏感内容），已跳过"
    const val unknownErrorFallback = "合成失败，请稍后重试"

    /** 429：并发/限流，稍后重试即可。 */
    const val serverBusy = "合成服务繁忙，请稍后重试"

    /** 服务端 200 但没给音频。 */
    const val emptyAudio = "空音频"
    const val wavParseFailed = "WAV 解析失败"

    /** 失败原因缺失时的兜底（MiMoApiClient 的 lastFailure）。 */
    const val failureFallback = "合成失败"
    const val voiceCloneNotReady = "VoiceCloneManager未初始化"

    const val requestFailed = "请求失败"
    fun requestFailedDetail(reason: String?) = "请求失败: $reason"
    fun httpError(code: Int, message: String?) = "HTTP $code: $message"

    // ---- 耗时警告（SynthesisViewModel 读到后弹提示） ----

    fun slowResponseUnknownAudio(elapsedSeconds: Long) =
        "MiMo服务器返回响应耗时过长（${elapsedSeconds}秒，音频时长未知）"

    fun slowResponseRatio(elapsedSeconds: Long, audioSeconds: Long, ratio: Double, threshold: Double) =
        "MiMo合成偏慢：耗时${elapsedSeconds}秒 / 音频${audioSeconds}秒" +
            "（%.2f 秒/秒，阈值 %.1f）".format(ratio, threshold)
}
