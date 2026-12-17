package com.mimotts.audio

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * 背景音资源加载器。
 *
 * 音源标识：`custom:<fileName>`，从 context.filesDir/background_audio/<fileName> 加载。
 *
 * 解码后的 PCM16 字节缓存于内存，避免重复 IO 与解码。
 */
class BackgroundAudioProvider(
    private val logger: AudioLogger = AudioLogger.default()
) {

    companion object {
        private const val TAG = "BgAudioProvider"
        private const val CUSTOM_DIR = "background_audio"
        /** 单文件导入大小上限（50MB），超过则拒绝导入，避免解码 OOM */
        private const val MAX_IMPORT_SIZE = 50L * 1024 * 1024
        /** 超过该字节数的 PCM 不进内存缓存，避免大文件解码结果撑爆内存 */
        private const val MAX_CACHE_PCM_BYTES = 32 * 1024 * 1024
        /** 播放端固定格式（`AudioPlaybackEngine` 的 AudioTrack）：WAV 直出前必须与之一致 */
        private const val PLAYBACK_SAMPLE_RATE = 24000
        private const val PLAYBACK_CHANNELS = 1
        /** 解码 PCM 的磁盘缓存目录（cacheDir 下），避免每次进程重启重解码 */
        private const val PCM_CACHE_DIR = "background_audio_pcm"
        private const val MAX_PCM_CACHE_FILES = 3
        private const val MAX_PCM_CACHE_BYTES = 64L * 1024 * 1024
    }

    /** 内存缓存：source → PCM16 字节。上限 4 项。 */
    private val cache = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
    private val maxCacheEntries = 4

    /**
     * 已确认「加载不了」的音源（文件被删 / 解码失败）：**负缓存**。
     *
     * 播放循环在拿不到 PCM 时每 50ms 重试一次（`AudioPlaybackEngine.playbackLoop`），
     * 而 [getBackgroundPcm] 每次都 stat + 解码 + 记一条 W——真机实测一个已删除的自定义
     * 背景音能在 3 天里刷出 1138 条同样的 `自定义背景音文件不存在`（最长连续 92 条）。
     * 失败一次即记住，后续调用直接返回 null（不 stat、不记日志）；重新导入/删除文件时
     * 由 [invalidate] 清掉，用户修好文件后自然恢复。
     */
    private val failedSources: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /**
     * 获取背景音 PCM16LE 字节。
     *
     * @param source 音源标识，形如 `custom:foo.wav`
     * @return PCM16LE 字节流；加载失败返回 null
     */
    fun getBackgroundPcm(source: String, context: Context): ByteArray? {
        if (source.isBlank()) return null
        cache[source]?.let { return it }
        if (source in failedSources) return null

        val pcm = if (source.startsWith("custom:")) {
            loadFromCustomFile(source.removePrefix("custom:"), context)
        } else {
            logger.w(TAG, "无法识别的音源标识: $source")
            null
        }
        if (pcm == null) {
            failedSources.add(source)
            return null
        }

        if (pcm.size > MAX_CACHE_PCM_BYTES) {
            logger.d(TAG, "PCM 过大（${pcm.size} bytes），跳过内存缓存: $source")
            return pcm
        }
        if (cache.size >= maxCacheEntries) {
            cache.clear()
        }
        cache[source] = pcm
        return pcm
    }

    /** 清掉某音源的缓存与失败标记（导入/删除自定义文件后调用） */
    fun invalidate(source: String) {
        cache.remove(source)
        failedSources.remove(source)
    }

    /** 从 filesDir/background_audio/ 读取音频并解码为 PCM16（WAV 先走 WavDecoder，失败回退 AudioDecoder） */
    private fun loadFromCustomFile(fileName: String, context: Context): ByteArray? {
        val file = getCustomFile(context, fileName) ?: run {
            logger.w(TAG, "自定义背景音文件不存在: $fileName")
            return null
        }
        readPcmDiskCache(context, fileName, file)?.let {
            logger.d(TAG, "命中磁盘 PCM 缓存: $fileName")
            return it
        }
        return try {
            val pcm = decodeFile(file, fileName)
            if (pcm.isEmpty()) {
                logger.w(TAG, "音频解码失败: ${file.absolutePath}")
                null
            } else {
                writePcmDiskCache(context, fileName, file, pcm)
                pcm
            }
        } catch (e: Exception) {
            logger.w(TAG, "读取自定义文件失败: ${file.absolutePath}: ${e.message}")
            null
        }
    }

    /**
     * 解码结果落盘缓存。
     *
     * 一首 3 分半的 MP3 解码成 24kHz mono PCM 要十几秒（真机实测 13~25 秒），进程每次重启
     * 都会重新解码；而 PCM 本身只有 10MB 左右，读盘只要几十毫秒。缓存键带文件大小与
     * 修改时间，重新导入/覆盖同名文件后自然失效。
     */
    private fun pcmDiskCacheFile(context: Context, fileName: String, file: File): File {
        val key = md5Hex("$fileName:${file.length()}:${file.lastModified()}:v1")
        return File(File(context.cacheDir, PCM_CACHE_DIR), "$key.pcm")
    }

    private fun readPcmDiskCache(context: Context, fileName: String, file: File): ByteArray? {
        return try {
            val cacheFile = pcmDiskCacheFile(context, fileName, file)
            if (cacheFile.isFile && cacheFile.length() > 0) cacheFile.readBytes() else null
        } catch (e: Exception) {
            logger.w(TAG, "读磁盘 PCM 缓存失败: ${e.message}")
            null
        }
    }

    private fun writePcmDiskCache(context: Context, fileName: String, file: File, pcm: ByteArray) {
        try {
            val dir = File(context.cacheDir, PCM_CACHE_DIR).apply { mkdirs() }
            val target = pcmDiskCacheFile(context, fileName, file)
            val tmp = File(dir, "${target.name}.tmp")
            FileOutputStream(tmp).use { it.write(pcm) }
            if (!tmp.renameTo(target)) {
                target.delete()
                if (!tmp.renameTo(target)) {
                    logger.w(TAG, "磁盘 PCM 缓存重命名失败: ${target.name}")
                    tmp.delete()
                    return
                }
            }
            trimPcmDiskCache(dir)
        } catch (e: Exception) {
            logger.w(TAG, "写磁盘 PCM 缓存失败: ${e.message}")
        }
    }

    /** 磁盘 PCM 缓存只保留最近的若干份，避免 cacheDir 被大文件撑爆 */
    private fun trimPcmDiskCache(dir: File) {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".pcm") }
            ?.sortedByDescending { it.lastModified() } ?: return
        var total = 0L
        files.forEachIndexed { index, f ->
            total += f.length()
            if (index >= MAX_PCM_CACHE_FILES || total > MAX_PCM_CACHE_BYTES) {
                f.delete()
            }
        }
    }

    private fun md5Hex(value: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(value.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    /**
     * 解码音频文件为 PCM16。
     * WAV 扩展名先尝试 WavDecoder（快速），失败回退到 AudioDecoder（MediaCodec，兼容非标准 WAV）。
     * 其他格式直接用 AudioDecoder。
     */
    private fun decodeFile(file: java.io.File, fileName: String): ByteArray {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext == "wav") {
            val bytes = file.readBytes()
            val wavPcm = WavDecoder.decodePcm16(bytes)
            if (wavPcm.isNotEmpty()) {
                // 播放端 AudioTrack 固定 24000 Hz / 单声道，WAV 直出前必须核对头部：
                // 44.1 kHz 素材会被当成 24 kHz 播成快 1.84 倍且升调，立体声交错数据
                // 按单声道播就是一片噪声爆音。不匹配时交给 AudioDecoder 走重采样 + 混声道。
                val rate = WavDecoder.getSampleRate(bytes)
                val channels = WavDecoder.getChannels(bytes)
                if (rate == PLAYBACK_SAMPLE_RATE && channels == PLAYBACK_CHANNELS) return wavPcm
                logger.d(
                    TAG,
                    "WAV 格式与播放端不一致（${rate}Hz/${channels}ch），回退重采样: $fileName"
                )
            } else {
                logger.d(TAG, "WavDecoder 失败，回退到 MediaCodec: $fileName")
            }
        }
        return AudioDecoder.decodeToPcm16(file.absolutePath)
    }

    /** 导入结果。 */
    sealed class ImportResult {
        /** 导入成功，含最终文件名。 */
        data class Success(val fileName: String) : ImportResult()

        /** 文件格式不支持。 */
        data object UnsupportedFormat : ImportResult()

        /** 文件超过大小上限。 */
        data object FileTooLarge : ImportResult()

        /** 读取/解码失败。 */
        data object Failed : ImportResult()
    }

    /**
     * 导入自定义背景音文件。
     *
     * 通过 contentResolver 读取选中文件，拷贝到 filesDir/background_audio/<原始文件名>，
     * 并做轻量校验（仅解析文件头，不全量解码，避免大文件导入卡顿）：
     * WAV 用 WavDecoder 头部解析，失败回退 MediaExtractor 头校验（兼容非标准 WAV）；
     * 其他格式用 MediaExtractor 校验是否存在可播放的音频轨道。
     * 拷贝过程中校验大小，超过 [MAX_IMPORT_SIZE] 立即中止并删除残留文件。
     * 注意：本方法涉及 IO，耗时与文件大小成正比，调用方应在后台线程执行。
     *
     * @param context 上下文
     * @param uri 文件选择器返回的 Uri
     * @return 导入结果
     */
    fun importCustomFile(context: Context, uri: Uri): ImportResult {
        val rawName = queryFileName(context, uri) ?: "custom_${System.currentTimeMillis()}.mp3"
        if (!AudioDecoder.isSupported(rawName)) {
            logger.w(TAG, "不支持的文件格式: $rawName")
            return ImportResult.UnsupportedFormat
        }
        val targetDir = File(context.filesDir, CUSTOM_DIR).apply { mkdirs() }
        val targetFile = File(targetDir, rawName)

        return try {
            context.contentResolver.openInputStream(uri).use { input ->
                if (input == null) {
                    logger.w(TAG, "无法打开输入流: $uri")
                    return ImportResult.Failed
                }
                FileOutputStream(targetFile).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > MAX_IMPORT_SIZE) {
                            logger.w(TAG, "文件过大，已中止导入: $rawName ($total bytes)")
                            targetFile.delete()
                            return ImportResult.FileTooLarge
                        }
                        output.write(buffer, 0, n)
                    }
                }
            }
            val valid = validateFile(targetFile, rawName)
            if (!valid) {
                targetFile.delete()
                logger.w(TAG, "导入文件校验失败，已删除: ${targetFile.absolutePath}")
                ImportResult.Failed
            } else {
                logger.d(TAG, "导入成功: $rawName")
                invalidate("custom:$rawName")
                ImportResult.Success(rawName)
            }
        } catch (e: Exception) {
            logger.e(TAG, "导入文件失败", e)
            if (targetFile.exists()) targetFile.delete()
            ImportResult.Failed
        }
    }

    /**
     * 轻量校验音频文件是否可播放（仅解析文件头，不解码）。
     * WAV 用 WavDecoder 解析，失败回退 MediaExtractor 头校验；其他格式直接走 MediaExtractor。
     */
    private fun validateFile(file: File, fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext == "wav") {
            try {
                val wavBytes = file.readBytes()
                if (WavDecoder.decodePcm16(wavBytes).isNotEmpty()) return true
                logger.d(TAG, "WavDecoder 头校验失败，回退 MediaExtractor: $fileName")
            } catch (e: Exception) {
                logger.w(TAG, "读取 WAV 校验失败: $fileName: ${e.message}")
            }
        }
        return AudioDecoder.hasAudioTrack(file.absolutePath)
    }

    /** 删除自定义背景音文件并清理缓存。 */
    fun deleteCustomFile(context: Context, fileName: String) {
        val file = File(context.filesDir, "$CUSTOM_DIR/$fileName")
        if (file.exists()) {
            val deleted = file.delete()
            logger.d(TAG, "删除自定义文件 $fileName: $deleted")
        }
        invalidate("custom:$fileName")
    }

    /** 返回自定义音频文件（若存在），否则返回 null。用于 UI 试听播放。 */
    fun getCustomFile(context: Context, fileName: String): File? {
        val file = File(context.filesDir, "$CUSTOM_DIR/$fileName")
        return if (file.exists()) file else null
    }

    /** 判断自定义音频文件是否存在。 */
    fun customFileExists(context: Context, fileName: String): Boolean {
        return File(context.filesDir, "$CUSTOM_DIR/$fileName").exists()
    }

    /**
     * 列出所有已导入的自定义背景音文件（支持 MP3/AAC/FLAC/OGG/WAV 等格式）。
     *
     * @return 文件信息列表（按修改时间倒序，最新在前）
     */
    fun listCustomFiles(context: Context): List<CustomAudioFile> {
        val dir = File(context.filesDir, CUSTOM_DIR)
        if (!dir.exists()) return emptyList()
        return dir.listFiles()
            ?.filter { it.isFile && AudioDecoder.isSupported(it.name) }
            ?.sortedByDescending { it.lastModified() }
            ?.map { CustomAudioFile(name = it.name, sizeBytes = it.length(), lastModified = it.lastModified()) }
            ?: emptyList()
    }

    /** 自定义音频文件信息 */
    data class CustomAudioFile(
        val name: String,
        val sizeBytes: Long,
        val lastModified: Long
    )

    /** 查询 Uri 对应的文件名 */
    private fun queryFileName(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                null, null, null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        } catch (e: Exception) {
            logger.w(TAG, "查询文件名失败: ${e.message}")
            null
        }
    }

    /** 清空内存缓存 */
    fun clearCache() {
        cache.clear()
    }
}
