package com.mimotts.data

data class VoiceClone(
    val id: String,
    val name: String,
    val audioPath: String,
    val mimeType: String,
    val createdAt: Long = System.currentTimeMillis(),
    /** 是否为 App 自带的内置音色（内置音色不可删除，可在风格控制页一键重置） */
    val builtIn: Boolean = false
)
