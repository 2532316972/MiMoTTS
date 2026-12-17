package com.mimotts.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast

/**
 * 复制文本到系统剪贴板并弹「已复制」提示。
 *
 * 收口全仓重复的「getSystemService + ClipData.newPlainText + setPrimaryClip + Toast」四连
 * （日志复制、崩溃堆栈复制、配置导出、公告链接等入口共用）；文案不同时传 [toastLabel]，
 * 传 null 表示不弹提示。
 */
fun copyToClipboard(context: Context, label: String, text: String, toastLabel: String? = "已复制") {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
    toastLabel?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
}
