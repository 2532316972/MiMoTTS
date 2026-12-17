package com.mimotts.text

/** 克隆音色弹窗（添加/编辑、时长提醒、删除确认）的界面文案。 */
object VoiceText {

    // ---- 添加/编辑弹窗 ----

    const val titleEdit = "编辑克隆音色"
    const val titleAdd = "添加克隆音色"
    const val nameLabel = "音色名称"

    /** 音频选择器没给文件名时的兜底显示名。 */
    const val audioFileFallback = "音频文件"

    fun audioPicked(name: String) = "已选择: $name"
    const val pickNewAudio = "选择新音频（可选）"
    const val pickAudio = "选择音频文件"
    const val audioHint = "建议音频时长 5s~30s，支持 mp3/wav，Base64 编码后不超过 10MB"

    const val confirmAdd = "添加"
    const val saveFailed = "保存失败，请检查音频格式或大小"

    // ---- 时长提醒弹窗 ----

    const val durationTitle = "音频时长建议"
    const val durationBody = "建议上传 5~30s 的音频，这是 MIMO 官方的建议值，否则可能出现无法预估的朗读问题。"
    const val dontShowAgain = "下次不再显示"
    const val continueNow = "继续"
    fun continueCountdown(seconds: Int) = "继续（${seconds}s）"
    const val repick = "重新选择"

    // ---- 删除确认弹窗 ----

    const val deleteTitle = "删除克隆音色"
    fun deleteConfirm(name: String) = "确定要删除「$name」吗？"
}
