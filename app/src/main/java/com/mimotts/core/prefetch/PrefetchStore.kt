package com.mimotts.core.prefetch

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 预制书文件存储层：章节索引（index.json）+ 段落 MP3 + 任务文件 + 封面缓存。
 *
 * 目录布局（bookId/chapterId 均经 [PrefetchTextProcessor.safeDirName] 哈希为 16 位 hex，
 * 规避非法字符与超长路径）：
 * ```
 * <root>/books/<bookHash>/chapters/<chapterHash>/{index.json, audio/seg_XXX.mp3}
 * <root>/tasks/<taskId>.json
 * <root>/covers/<bookHash>.img
 * <root>/cache/shelf.json
 * ```
 *
 * 所有方法为同步阻塞 IO，调用方负责在 IO 调度器上执行；
 * 纯文件操作不依赖 Android，可在 JVM 单测中以临时目录覆盖。
 */
class PrefetchStore(
    rootDir: File,
    private val gson: Gson = GsonBuilder().setPrettyPrinting().create(),
    /**
     * 剩余空间探测（字节）。默认用 [File.usableSpace]（JVM 与 Android 都有，避免把
     * Android 的 StatFs 引进纯 JVM 存储层）；单测可注入固定值模拟磁盘写满。
     */
    private val freeSpaceBytes: (File) -> Long = { it.usableSpace },
) {

    private val booksDir = File(rootDir, "books")
    private val tasksDir = File(rootDir, "tasks")
    private val coversDir = File(rootDir, "covers")
    private val cacheDir = File(rootDir, "cache")

    /** 书架快照文件（书籍元数据 + 章节列表全量覆盖写，离线书架数据源） */
    private val shelfFile = File(cacheDir, "shelf.json")

    /** 音频根目录（供测试断言目录布局） */
    fun booksRoot(): File = booksDir

    companion object {
        /** 章节目录下的音频子目录名（索引里 `audioFile` 的相对路径前缀） */
        private const val AUDIO_DIR_NAME = "audio"

        /** 换音色重做暂存子目录：新音色音频先合成到章节目录下的 `staging/`，整章成功后才原子替换旧音色 */
        private const val STAGING_DIR_NAME = "staging"

        /** 段落的索引相对路径（索引里的 `audioFile` 与磁盘清单用同一个拼法） */
        fun segmentAudioPath(segmentId: String): String = "$AUDIO_DIR_NAME/$segmentId.mp3"

        /**
         * 写音频前必须留出的额外余量。
         *
         * 判据是「本次字节 + 本余量」而不是仅本次字节：磁盘刚好写满后，紧接着写
         * index.json / 任务文件同样会失败，那才是把任务卡在 PROCESSING 的元凶
         * （见 PrefetchBookManager 兜底 catch 的注释）。
         */
        private const val MIN_FREE_SPACE_BYTES = 2L * 1024 * 1024
    }

    /**
     * 剩余空间不足时抛出的异常。
     *
     * 为什么要自己判：底层 `File.writeBytes` 在磁盘满时抛的是
     * `IOException: write failed: ENOSPC (No space left on device)`——英文原文会被
     * [PrefetchBookManager] 的兜底 catch 原样拼进任务中止原因，用户只看到一行英文，
     * 根本不知道要清空间。这里统一换成中文原因，且在**写之前**判定，避免留下半截音频。
     */
    class InsufficientStorageException(
        val requiredBytes: Long,
        val availableBytes: Long,
        message: String,
    ) : IOException(message)

    /** 目标所在卷的剩余空间（目标目录尚不存在时沿父目录向上找最近的已存在目录） */
    private fun usableSpaceFor(target: File): Long {
        var dir: File? = target
        while (dir != null && !dir.exists()) dir = dir.parentFile
        return runCatching { freeSpaceBytes(dir ?: target) }.getOrDefault(Long.MAX_VALUE)
    }

    /** 带空间预检的字节写入：不足则抛 [InsufficientStorageException]，绝不写半截文件 */
    private fun writeBytesChecked(file: File, bytes: ByteArray) {
        val available = usableSpaceFor(file.parentFile ?: file)
        val required = bytes.size.toLong() + MIN_FREE_SPACE_BYTES
        if (available < required) {
            throw InsufficientStorageException(
                requiredBytes = required,
                availableBytes = available,
                // 文案会被拼进任务条副行（11sp、最多 2 行、约 26 字/行）：只说「空间不足」
                // 和还剩多少，不给清理建议——用户看见红字就知道该做什么，多说反而啰嗦
                message = "设备存储空间不足（仅剩 ${formatSpace(available)}）",
            )
        }
        file.writeBytes(bytes)
    }

    /**
     * 给用户看的体积写法。
     *
     * 不用整数 MB：可用空间永远小于「本次字节 + 2 MB」，最常见就是几百 KB，
     * 整除成 0 会显示「仅剩 0 MB」，用户以为一点空间都没有。
     */
    private fun formatSpace(bytes: Long): String {
        val mb = 1024L * 1024
        return if (bytes < mb) {
            "${bytes / 1024} KB"
        } else {
            String.format(java.util.Locale.US, "%.1f MB", bytes.toDouble() / mb)
        }
    }

    // ---- 章节索引与段落音频 ----

    private fun chapterDir(bookId: String, chapterId: String): File =
        File(File(booksDir, PrefetchTextProcessor.safeDirName(bookId)), "chapters")
            .let { File(it, PrefetchTextProcessor.safeDirName(chapterId)) }

    private fun indexFile(bookId: String, chapterId: String): File =
        File(chapterDir(bookId, chapterId), "index.json")

    /** 换音色重做暂存区目录（章节目录下的 `staging/`） */
    private fun stagingDir(bookId: String, chapterId: String): File =
        File(chapterDir(bookId, chapterId), STAGING_DIR_NAME)

    /**
     * 原子写文本：先写同目录临时文件再 rename 覆盖目标。
     *
     * 为什么必须这样写：`File.writeText` 是「先截断再写」，写到一半被打断（进程被系统
     * 回收、断电、磁盘写满、写入抛异常）就留下**半截 JSON**。索引/任务/书架快照都是
     * 整份 JSON，半截内容解析必然失败，而所有读取路径都把解析失败吞成 null：
     * - index.json 半截 → 该章在离线书架消失、查表索引缺这一章、续传判为「无索引」→
     *   重新拉正文整章重做，盘上旧 mp3 全部变成查不到的孤儿；
     * - 任务文件半截 → 任务「丢了」，进度归零；
     * - shelf.json 半截 → 离线书架整份空白。
     * rename 在同一文件系统上是原子操作，要么是旧内容、要么是新内容，不会有中间态。
     *
     * ATOMIC_MOVE 在极少数文件系统上不被支持，退化为普通覆盖 move（仍比原地截断好：
     * 只有 rename 那一刻失败才会留下旧文件，而不是半截文件）。
     */
    private fun writeTextAtomically(file: File, text: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        writeBytesChecked(tmp, text.toByteArray(Charsets.UTF_8))
        val moved = runCatching {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }.recoverCatching {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }.isSuccess
        if (!moved) {
            // 两次 move 都失败（目标被占用 / 只读）：退回原地写，至少不丢本次数据
            tmp.delete()
            writeBytesChecked(file, text.toByteArray(Charsets.UTF_8))
        }
    }

    /** 写入整份章节索引（渐进落盘：每完成一段都会重写一次，必须原子写） */
    fun writeIndex(index: PrefetchChapterIndex) {
        writeTextAtomically(indexFile(index.bookId, index.chapterId), gson.toJson(index))
    }

    fun readIndex(bookId: String, chapterId: String): PrefetchChapterIndex? {
        val file = indexFile(bookId, chapterId)
        if (!file.isFile) return null
        return runCatching { gson.fromJson(file.readText(), PrefetchChapterIndex::class.java) }
            .getOrNull()
    }

    /** 删除章节目录（索引 + 全部段落音频） */
    fun deleteChapter(bookId: String, chapterId: String): Boolean =
        chapterDir(bookId, chapterId).deleteRecursively()

    /** 删除整书目录（全部章节） */
    fun deleteBook(bookId: String): Boolean =
        File(booksDir, PrefetchTextProcessor.safeDirName(bookId)).deleteRecursively()

    /** 清空全部预制音频（保留任务文件与封面） */
    fun deleteAllAudio(): Boolean = booksDir.deleteRecursively()

    /**
     * 落盘一段 MP3，返回文件大小（用于写入段落条目）。
     * 写入失败（大小为 0）时抛异常，由调用方计为该段失败。
     */
    fun writeSegmentAudio(bookId: String, chapterId: String, segmentId: String, mp3: ByteArray): Long {
        if (mp3.isEmpty()) error("段落音频为空: $segmentId")
        val audioDir = File(chapterDir(bookId, chapterId), AUDIO_DIR_NAME)
        audioDir.mkdirs()
        val file = File(audioDir, "$segmentId.mp3")
        writeBytesChecked(file, mp3)
        return file.length()
    }

    /** 读取段落音频（audioFile 为索引中的相对路径，如 `audio/seg_001.mp3`） */
    fun readSegmentAudio(bookId: String, chapterId: String, audioFile: String): ByteArray? {
        if (audioFile.isBlank()) return null
        val file = File(chapterDir(bookId, chapterId), audioFile)
        if (!file.isFile || file.length() <= 0) return null
        return runCatching { file.readBytes() }.getOrNull()
    }

    /**
     * 解析段落音频文件（存在且非空才返回）。
     *
     * 变速回放需要文件路径（AudioDecoder 按 MediaExtractor 路径解码），
     * 不走字节往返。
     */
    fun resolveSegmentFile(bookId: String, chapterId: String, audioFile: String): File? {
        if (audioFile.isBlank()) return null
        val file = File(chapterDir(bookId, chapterId), audioFile)
        return if (file.isFile && file.length() > 0) file else null
    }

    /**
     * 章节音频目录里「确实存在且非空」的文件名 → 字节大小。
     *
     * 断点/查表判据只看 index.json 里的 `fileSize` 是不够的：索引记着 seg_007.mp3
     * 有 42 KB，但文件可能已被删掉（清过存储、手工删过、被系统清理）、或上次写入
     * 只落了一半。只信索引就会把「查得到但读不出」的段落当成已完成——离线书架
     * 显示已预制、查表索引也收录它，播放时却读不出字节。
     *
     * 一次 listFiles 拿到整章的真实清单（附带长度），避免逐段 stat。
     * key 与索引里的 `audioFile` 同构（相对章节目录的路径，如 `audio/seg_001.mp3`）。
     */
    fun audioFilesWithSize(bookId: String, chapterId: String): Map<String, Long> {
        val audioDir = File(chapterDir(bookId, chapterId), AUDIO_DIR_NAME)
        return audioDir.listFiles()
            ?.filter { it.isFile && it.length() > 0 }
            ?.associate { "$AUDIO_DIR_NAME/${it.name}" to it.length() }
            ?: emptyMap()
    }

    // ---- 换音色重做暂存区：新音色先合成到 staging/，整章成功后才原子替换旧音色 ----

    /** 读换音色重做的暂存区索引（上次暂停留下的新音色进度）；没有则 null */
    fun readStagingIndex(bookId: String, chapterId: String): PrefetchChapterIndex? {
        val file = File(stagingDir(bookId, chapterId), "index.json")
        if (!file.isFile) return null
        return runCatching { gson.fromJson(file.readText(), PrefetchChapterIndex::class.java) }
            .getOrNull()
    }

    /** 原子写暂存区章节索引（重做进度渐进落盘，暂停后续传接得上） */
    fun writeStagingIndex(index: PrefetchChapterIndex) {
        writeTextAtomically(File(stagingDir(index.bookId, index.chapterId), "index.json"), gson.toJson(index))
    }

    /** 把一段新音色 MP3 写进暂存区（旧音色音频不动），返回字节数供段落条目记录 */
    fun writeStagingSegmentAudio(bookId: String, chapterId: String, segmentId: String, mp3: ByteArray): Long {
        if (mp3.isEmpty()) error("段落音频为空: $segmentId")
        val audioDir = File(stagingDir(bookId, chapterId), AUDIO_DIR_NAME)
        audioDir.mkdirs()
        val file = File(audioDir, "$segmentId.mp3")
        writeBytesChecked(file, mp3)
        return file.length()
    }

    /** 暂存区音频目录里「确实存在且非空」的文件名 → 字节大小（重做断点判据，同 [audioFilesWithSize]） */
    fun stagingAudioFilesWithSize(bookId: String, chapterId: String): Map<String, Long> {
        val audioDir = File(stagingDir(bookId, chapterId), AUDIO_DIR_NAME)
        return audioDir.listFiles()
            ?.filter { it.isFile && it.length() > 0 }
            ?.associate { "$AUDIO_DIR_NAME/${it.name}" to it.length() }
            ?: emptyMap()
    }

    /**
     * 换音色重做整章成功后的收尾：把暂存区（新音色）提交到已提交音频目录。
     * 新旧音色段落同 segmentId，逐个用新文件覆盖旧文件，再原子写新音色索引、删掉暂存区。
     * 仅索引文件原子写入；整章多文件替换不具备崩溃原子性。
     *
     * 关键：旧音色音频只在整章新音色全部合成成功时（[PrefetchBookManager] 调本方法）才被替换。
     * 合成失败/暂停走不到这一步，旧音色原样保留、阅读查表照常命中——这就是「先预制再改」的落点。
     */
    fun commitStagedChapter(bookId: String, chapterId: String, index: PrefetchChapterIndex) {
        val dir = chapterDir(bookId, chapterId)
        val staging = stagingDir(bookId, chapterId)
        index.segments.forEach { seg ->
            val rel = seg.audioFile
            if (rel == null || rel.isBlank()) return@forEach
            val src = File(staging, rel)   // staging/audio/seg_X.mp3
            if (!src.isFile) return@forEach
            val dst = File(dir, rel)       // audio/seg_X.mp3（旧音色同名文件被新音色覆盖）
            dst.parentFile?.mkdirs()
            runCatching {
                Files.move(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }.onFailure {
                writeBytesChecked(dst, src.readBytes()); src.delete()   // 跨文件系统兜底：复制再删
            }
        }
        writeIndex(index)                // 原子写新音色 index.json（覆盖旧）
        staging.deleteRecursively()      // 清暂存区
    }

    /** 扫描全部章节索引（启动时重建内存索引用；单文件损坏只跳过该章） */
    fun listAllIndexes(): List<PrefetchChapterIndex> {
        val result = mutableListOf<PrefetchChapterIndex>()
        val bookDirs = booksDir.listFiles()?.filter { it.isDirectory } ?: return result
        for (bookDir in bookDirs) {
            val chapterDirs = File(bookDir, "chapters").listFiles()?.filter { it.isDirectory } ?: continue
            for (chapterDir in chapterDirs) {
                val file = File(chapterDir, "index.json")
                if (!file.isFile) continue
                runCatching { gson.fromJson(file.readText(), PrefetchChapterIndex::class.java) }
                    .getOrNull()
                    ?.let(result::add)
            }
        }
        return result
    }

    /** 已完整预制章节的概况（供「盘上有什么」口径的展示与任务保留判定使用） */
    data class CompletedChapter(
        val chapterId: String,
        /** 该章预制时固化的音色（一章只可能有一种音色，换音色重跑会整章替换） */
        val voiceId: String,
        val totalSegments: Int,
    )

    /**
     * 章节是否「盘上真的完整」：索引登记为全部完成，且每段音频在盘上实际存在、大小与索引一致。
     *
     * 只看 `metadata.completedSegments >= totalSegments` 会把「索引说有、文件已被删」的章节仍算作
     * 已完成——列表与「已预制 N 章」角标显示已预制，朗读却因查表不命中而回退实时合成。查表索引
     * 与断点续传判据都已改成以磁盘为准，完成度统计必须同口径，否则同一件事有三种说法。
     *
     * 代价是每章一次 `listFiles()`（只列目录、不读文件内容），调用方都在 IO 线程。
     */
    // 供 PrefetchBackup 的合并恢复复用同一判据（口径不许漂移）
    internal fun isCompleteOnDisk(index: PrefetchChapterIndex, chapterDir: File): Boolean {
        val total = index.metadata.totalSegments
        if (total <= 0 || index.metadata.completedSegments < total) return false
        val onDisk = File(chapterDir, AUDIO_DIR_NAME).listFiles()
            ?.filter { it.isFile && it.length() > 0 }
            ?.associate { it.name to it.length() }
            ?: return false
        val valid = index.segments.count { seg ->
            val name = seg.audioFile ?: return@count false
            seg.error == null && seg.fileSize > 0 && onDisk[name.substringAfterLast('/')] == seg.fileSize
        }
        return valid >= total
    }

    /**
     * 某本书已完整预制的章节（completedSegments == totalSegments > 0，且磁盘文件齐备）。
     *
     * **不按音色过滤**：换音色后旧音色章节仍在盘上、也仍会被查表命中播放
     * （[PrefetchBookManager.lookupSegment] 优先当前音色、未命中再回退其他音色），
     * 所以「已预制」的口径是「盘上有什么」，音色随 [CompletedChapter.voiceId] 交给 UI 标注。
     * 按音色筛选的调用方走 [listCompletedChapterIds] 的 voice 参数。
     */
    fun listCompletedChapters(bookId: String): List<CompletedChapter> {
        val chaptersRoot = File(File(booksDir, PrefetchTextProcessor.safeDirName(bookId)), "chapters")
        val chapterDirs = chaptersRoot.listFiles()?.filter { it.isDirectory } ?: return emptyList()
        return chapterDirs.mapNotNull { chapterDir ->
            val file = File(chapterDir, "index.json")
            if (!file.isFile) return@mapNotNull null
            runCatching { gson.fromJson(file.readText(), PrefetchChapterIndex::class.java) }
                .getOrNull()
                ?.takeIf { isCompleteOnDisk(it, chapterDir) }
                ?.let { CompletedChapter(it.chapterId, it.voiceId, it.metadata.totalSegments) }
        }
    }

    /** 某本书已完整预制的章节 id 集合；[voice] 非空时只取该音色的章（默认不限音色） */
    fun listCompletedChapterIds(bookId: String, voice: String? = null): Set<String> =
        listCompletedChapters(bookId)
            .filter { voice == null || it.voiceId == voice }
            .map { it.chapterId }
            .toSet()

    /**
     * 全部书籍的已完整预制章节数（key = 书籍目录哈希名）。
     *
     * 与 [listCompletedChapterIds] 同一判定标准；一次扫盘拿全量，供 UI 的
     * 「已预制 n 章」角标异步消费（避免在主线程逐书扫描）。
     */
    fun listCompletedCounts(voice: String? = null): Map<String, Int> {
        val result = mutableMapOf<String, Int>()
        booksDir.listFiles()?.filter { it.isDirectory }?.forEach { bookDir ->
            var count = 0
            File(bookDir, "chapters").listFiles()?.filter { it.isDirectory }?.forEach { chapterDir ->
                val file = File(chapterDir, "index.json")
                if (!file.isFile) return@forEach
                val index = runCatching { gson.fromJson(file.readText(), PrefetchChapterIndex::class.java) }
                    .getOrNull() ?: return@forEach
                if ((voice == null || index.voiceId == voice) && isCompleteOnDisk(index, chapterDir)) {
                    count++
                }
            }
            result[bookDir.name] = count
        }
        return result
    }

    /** 预制内容磁盘占用（字节），供存储统计展示 */
    fun diskUsageBytes(): Long = booksDir.takeIf { it.exists() }?.walkBottomUp()
        ?.filter { it.isFile }?.sumOf { it.length() } ?: 0L

    /**
     * 预制书所在卷的当前可用空间（字节）。
     *
     * 供章节选择页的预制前容量提示使用；读盘失败或无法判定时返回 null，调用方
     * 只显示预计大小、不显示「剩余 X」，避免把异常值（含 [Long.MAX_VALUE] 兜底）
     * 当成真实空间造成误报。
     */
    fun usableSpaceBytes(): Long? = runCatching { usableSpaceFor(booksDir) }
        .getOrNull()
        ?.takeIf { it > 0 && it < Long.MAX_VALUE }

    /** 各书音频占用（key = 书籍目录哈希名；逐书 walk，设置-存储管理用） */
    fun bookAudioUsage(): Map<String, Long> =
        booksDir.listFiles()?.filter { it.isDirectory }?.associate { dir ->
            dir.name to dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
        } ?: emptyMap()

    /** 封面缓存占用（字节） */
    fun coversUsageBytes(): Long = coversDir.takeIf { it.exists() }?.walkBottomUp()
        ?.filter { it.isFile }?.sumOf { it.length() } ?: 0L

    /** 书籍离线缓存（元数据 + 章节列表）占用（字节） */
    fun cacheUsageBytes(): Long = cacheDir.takeIf { it.exists() }?.walkBottomUp()
        ?.filter { it.isFile }?.sumOf { it.length() } ?: 0L

    /** 各书封面缓存占用（key = 书籍目录哈希名，与 [bookAudioUsage] 同口径；无封面的书不出现） */
    fun bookCoverUsage(): Map<String, Long> =
        coversDir.listFiles()?.filter { it.isFile && it.length() > 0L }?.associate { file ->
            file.nameWithoutExtension to file.length()
        } ?: emptyMap()

    // ---- 正文缓存（有界滚动，供离线续跑预制）----
    //
    // 早期版本曾把全书正文逐章下载到 texts/ 供离线预制使用，已整体移除；现在这里是
    // **有界滚动窗口**：朗读命中预制音频后，把预制进度之后（最新任务最后一个完成章起，
    // 正在预制的章也算）的 N 章正文（设置项
    // 「预制正文缓存」，默认 10，0 = 关闭）缓存在 cache/contents/<bookHash>/ 下，
    // 之后预制未缓存的下一章时不再依赖阅读 Web 服务在线。与当初 texts/ 的区别：
    // - 数量有界（只跟预制进度走，超出窗口的旧章按章号淘汰），不会攒下整本书；
    // - 可清可统计（清空全部/删整书联动删除，占用并入存储管理的各书合计）。
    // 内容存 contentWithTitle 处理后的含标题全文，与 index.json 的 `content` 同一形态，
    // 断点续跑取到后可直接分段，不必再包一次标题。

    /** 正文缓存根目录（cache/contents/<bookHash>/<chapterHash>.txt） */
    private val contentsDir: File get() = File(cacheDir, "contents")

    private fun contentFile(bookId: String, chapterId: String): File =
        File(File(contentsDir, PrefetchTextProcessor.safeDirName(bookId)), "${PrefetchTextProcessor.safeDirName(chapterId)}.txt")

    /** 缓存一章正文（含标题全文）；空文本直接忽略 */
    fun saveContent(bookId: String, chapterId: String, text: String) {
        if (text.isBlank()) return
        writeTextAtomically(contentFile(bookId, chapterId), text)
    }

    /** 读取一章正文（未缓存或损坏返回 null；空文件视为未缓存） */
    fun readContent(bookId: String, chapterId: String): String? {
        val file = contentFile(bookId, chapterId)
        if (!file.isFile) return null
        return runCatching { file.readText() }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    /** 某本书正文缓存里已缓存的章节数（按文件计；损坏文件也计入，淘汰逻辑会覆盖它） */
    fun countContents(bookId: String): Int =
        File(contentsDir, PrefetchTextProcessor.safeDirName(bookId)).listFiles()
            ?.count { it.isFile } ?: 0

    /**
     * 某本书正文缓存里已缓存的章节 id 集合（文件名即 safeDirName 后的 chapterId）。
     *
     * 离线章节页用它把「有正文缓存」的章计入可勾选集：这类章离线也能预制
     * （web 连不上时章节处理回退这份缓存）。无缓存的书返回空集。
     */
    fun listContentIds(bookId: String): Set<String> =
        File(contentsDir, PrefetchTextProcessor.safeDirName(bookId)).listFiles()
            ?.filter { it.isFile && it.name.endsWith(".txt") }
            ?.map { it.name.removeSuffix(".txt") }
            ?.toSet()
            ?: emptySet()

    /**
     * 删除某本书正文缓存里最旧的几章，直到剩余数量不超过 [keep]。
     *
     * 滚动窗口的淘汰端：文件名是 chapterId 的哈希，没有顺序可言，
     * 以文件修改时间（最后写入时间）为「最旧」判据。count ≤ keep 时不动。
     * [keep] ≤ 0 表示关闭缓存，直接清空该书（不能 return：用户把章数改成 0
     * 就是要把已有缓存删掉）。
     */
    fun trimContents(bookId: String, keep: Int) {
        val dir = File(contentsDir, PrefetchTextProcessor.safeDirName(bookId))
        if (keep <= 0) {
            dir.deleteRecursively()
            return
        }
        val files = dir.listFiles()?.filter { it.isFile } ?: return
        if (files.size <= keep) return
        files.sortedBy { it.lastModified() }
            .take(files.size - keep)
            .forEach { it.delete() }
    }

    /** 删除单章正文缓存（随单章音频删除联动） */
    fun deleteContent(bookId: String, chapterId: String) {
        contentFile(bookId, chapterId).delete()
    }

    /** 删除整本书的正文缓存（随整书音频删除联动） */
    fun deleteBookContents(bookId: String): Boolean =
        File(contentsDir, PrefetchTextProcessor.safeDirName(bookId)).deleteRecursively()

    /** 清空全部正文缓存（随「清空全部预制音频」联动） */
    fun clearContents(): Boolean = contentsDir.deleteRecursively()

    /** 各书正文缓存占用（key = 书籍目录哈希名，与 [bookAudioUsage] 同口径；无缓存的书不出现） */
    fun bookContentUsage(): Map<String, Long> =
        contentsDir.listFiles()?.filter { it.isDirectory }?.associate { dir ->
            dir.name to dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
        } ?: emptyMap()

    // ---- 任务文件 ----

    private fun taskFile(taskId: String): File = File(tasksDir, "$taskId.json")

    fun saveTask(task: PrefetchTask) {
        writeTextAtomically(taskFile(task.taskId), gson.toJson(task))
    }

    fun loadTask(taskId: String): PrefetchTask? {
        val file = taskFile(taskId)
        if (!file.isFile) return null
        return runCatching { gson.fromJson(file.readText(), PrefetchTask::class.java) }
            .getOrNull()
    }

    /** 全部任务文件（按创建时间倒序），启动自愈时取最新一份作为可续传任务 */
    fun listTasks(): List<PrefetchTask> {
        val files = tasksDir.listFiles()?.filter { it.isFile && it.extension == "json" } ?: return emptyList()
        return files.mapNotNull { file ->
            runCatching { gson.fromJson(file.readText(), PrefetchTask::class.java) }.getOrNull()
        }.sortedByDescending { it.createdAt }
    }

    fun deleteTask(taskId: String) {
        taskFile(taskId).delete()
    }

    // ---- 书架快照 ----
    // 每次成功拉取阅读书架时**全量覆盖**写入（含每本书的章节列表）。
    // 离线书架的数据源就是它；与音频缓存（books/）相互独立——删音频不删书架快照，
    // 删书架快照只影响离线浏览，不影响已预制音频的查表播放。
    //
    // 两个写入口（全量覆盖 / 单书更新）都是「读-改-写」或「写时继承旧值」，
    // 必须共用一把锁：刷新书架（全量）与打开某本书拉章节（单书）会并发，
    // 不加锁时后写的一方会用自己读到的旧快照把对方的改动抹掉。

    private fun cacheFile(name: String): File = File(cacheDir, name)

    /** 书架快照的读改写互斥锁（[saveBookshelf] 与 [updateBookChapters] 共用） */
    private val shelfLock = Any()

    /**
     * 覆盖写整份书架快照：每本书的元数据 + 章节列表。
     *
     * 全量覆盖而非逐本累积：失联期间用户在阅读里换书/删书，本地快照与实况的
     * 差异无从判断，累积会让离线书架永久显示已删掉的书。章节列表一并落盘，
     * 离线时也能浏览章节（不含预制新章节的能力）。
     *
     * 但「全量」只针对**书目集合**：本次没有提供章节列表的书，沿用快照里已有的
     * 章节列表（[chapters] 里没有该书的键 ⇒ 继承，键对应空列表 ⇒ 清空）。
     */
    fun saveBookshelf(books: List<LegadoWebClient.LegadoBook>, chapters: Map<String, List<LegadoWebClient.LegadoChapter>>) {
        synchronized(shelfLock) {
            // 章节列表就地继承：调用方只提供「本次真的拉到了」的那些（刷新书架时通常是空的，
            // 章节是用户打开某本书时才拉的）。若把没提供的书一律写成空列表，
            // 每次刷新书架都会把离线浏览用的章节列表清空。
            val previous = readSnapshot().associateBy { PrefetchTextProcessor.safeDirName(it.book?.bookUrl ?: "") }
            val payload = BookshelfSnapshot(
                books = books.map { book ->
                    CachedBookEntry(
                        book = book,
                        chapters = chapters[book.bookUrl]
                            ?: previous[PrefetchTextProcessor.safeDirName(book.bookUrl)]?.chapters.orEmpty(),
                    )
                }
            )
            writeTextAtomically(shelfFile, gson.toJson(payload))
        }
    }

    /** 读取书架快照（无快照或损坏返回空列表；单本书损坏只跳过该书） */
    fun readCachedBooks(): List<LegadoWebClient.LegadoBook> =
        readSnapshot().mapNotNull { it.book }

    /**
     * 只更新一本书的条目（元数据 + 章节列表），其余条目原样保留。
     *
     * 必须有这个「单书更新」入口：[saveBookshelf] 是全量覆盖，拿它写单本会把
     * 其它书的章节列表一起清掉——章节列表是用户打开某本书时才拉取的，清了就没了。
     */
    fun updateBookChapters(book: LegadoWebClient.LegadoBook, chapters: List<LegadoWebClient.LegadoChapter>) {
        synchronized(shelfLock) {
            val entries = readSnapshot().toMutableList()
            val hash = PrefetchTextProcessor.safeDirName(book.bookUrl)
            val entry = CachedBookEntry(book = book, chapters = chapters)
            val index = entries.indexOfFirst { PrefetchTextProcessor.safeDirName(it.book?.bookUrl ?: "") == hash }
            if (index >= 0) entries[index] = entry else entries.add(entry)
            writeTextAtomically(shelfFile, gson.toJson(BookshelfSnapshot(entries)))
        }
    }

    /**
     * 把备份包里的书架条目并回快照（[PrefetchBackup] 恢复时调用），返回真正写入本数的数量。
     *
     * **合并语义**：本机该书已有非空章节列表就保留本机——本机目录可能是用户刚刚在线
     * 刷新过的更新版本，旧备份包不许把它回退。只有本机没有目录（换机、清过缓存）时才落包内的。
     *
     * 只接受带元数据的条目：快照读回时[readSnapshot]会丢掉 `book == null` 的条目
     * （书架就是元数据列表），写进去等于写了条读不到的数据。包内条目缺元数据的，
     * 导出端（PrefetchBackup.addBookSnapshotEntry）本来也不会生成。
     *
     * 与 [updateBookChapters] 共用 [shelfLock]：恢复时后台可能正在刷新书架。
     */
    fun mergeBookEntries(entries: List<BookSnapshotEntry>): Int {
        if (entries.isEmpty()) return 0
        return synchronized(shelfLock) {
            val current = readSnapshot().toMutableList()
            var written = 0
            entries.forEach { incoming ->
                val book = incoming.book ?: return@forEach
                val hash = incoming.bookId.takeIf { it.isNotBlank() }
                    ?: PrefetchTextProcessor.safeDirName(book.bookUrl)
                    .takeIf { it.isNotBlank() } ?: return@forEach
                if (incoming.chapters.isEmpty()) return@forEach
                val index = current.indexOfFirst {
                    PrefetchTextProcessor.safeDirName(it.book?.bookUrl ?: "") == hash
                }
                // 本机已有目录：保留本机（可能是在线刷新过的更新版本，旧包不许回退）
                if (current.getOrNull(index)?.chapters.orEmpty().isNotEmpty()) return@forEach
                val merged = CachedBookEntry(book = book, chapters = incoming.chapters)
                if (index >= 0) current[index] = merged else current.add(merged)
                written++
            }
            if (written > 0) writeTextAtomically(shelfFile, gson.toJson(BookshelfSnapshot(current)))
            written
        }
    }

    /** 某书快照内的章节列表（未缓存或损坏返回 null） */
    fun readChapters(bookId: String): List<LegadoWebClient.LegadoChapter>? =
        findEntry(bookId)?.chapters?.takeIf { it.isNotEmpty() }

    /** 某书在书架快照里的元数据（离线书籍详情页用；无快照返回 null） */
    fun readCachedBook(bookId: String): LegadoWebClient.LegadoBook? = findEntry(bookId)?.book

    /**
     * 按 bookUrl 或书籍哈希定位条目。
     *
     * 两种键都要认：UI 侧拿到的是 `safeDirName(bookUrl)` 后的哈希，而网络侧是原始
     * URL；`safeDirName` 对 16 位 hex 幂等，所以同一个哈希两种写法都指向同一条。
     */
    private fun findEntry(bookId: String): CachedBookEntry? =
        readSnapshot().firstOrNull {
            it.book?.bookUrl == bookId || PrefetchTextProcessor.safeDirName(it.book?.bookUrl ?: "") == bookId
        }

    private fun readSnapshot(): List<CachedBookEntry> {
        if (!shelfFile.isFile) return emptyList()
        val snapshot = runCatching {
            gson.fromJson(shelfFile.readText(), BookshelfSnapshot::class.java)
        }.getOrNull() ?: return emptyList()
        // Gson 走 Unsafe 分配：字段缺失时非空类型的 List 也会是 null（Kotlin 默认参数
        // 对它无效），这里一律按可空处理，避免整份快照因一条坏数据变成异常
        return snapshot.books.orEmpty()
            .map { CachedBookEntry(book = it.book, chapters = it.chapters.orEmpty()) }
            .filter { it.book != null }
    }

    /** 清空书架快照（随「清空全部预制音频」联动） */
    fun clearCachedBooks() {
        shelfFile.delete()
        cacheDir.listFiles()?.forEach { file ->
            // 兼容旧版逐本缓存文件（升级后不再写入，顺手清掉）
            if (file.name.startsWith("book_") || file.name.startsWith("chapters_")) file.delete()
        }
    }

    // ---- 封面缓存 ----

    /** 封面缓存读写（同样过空间预检：磁盘满时不留半截图片） */
    fun saveCover(bookId: String, bytes: ByteArray) {
        coversDir.mkdirs()
        writeBytesChecked(File(coversDir, "${PrefetchTextProcessor.safeDirName(bookId)}.img"), bytes)
    }

    fun readCover(bookId: String): ByteArray? {
        val file = File(coversDir, "${PrefetchTextProcessor.safeDirName(bookId)}.img")
        if (!file.isFile || file.length() <= 0) return null
        return runCatching { file.readBytes() }.getOrNull()
    }

    /** 删除单本书的封面缓存（随整书音频删除联动） */
    fun deleteCover(bookId: String) {
        File(coversDir, "${PrefetchTextProcessor.safeDirName(bookId)}.img").delete()
    }

    /** 清空全部封面缓存 */
    fun clearCovers(): Boolean = coversDir.deleteRecursively()
}