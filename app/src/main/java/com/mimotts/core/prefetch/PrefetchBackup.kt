package com.mimotts.core.prefetch

import com.google.gson.Gson
import com.mimotts.core.BackupData
import com.mimotts.core.BackupManager
import com.mimotts.core.LogManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 预制书备份：导出/恢复「已预制的书籍状态与音频文件」。
 *
 * 与「应用设置 + 音色库」的 JSON 备份（[BackupManager]）分开打包：整本书的音频动辄
 * 上百 MB，塞进 JSON 的 Base64 会先在内存里膨胀 4/3 倍，因此这里走 ZIP 流式打包，
 * 音频原样进包/落盘，全程不整块驻留内存。
 *
 * ZIP 布局（`manifest.json` 最后写入；恢复端按条目流式校验，缺清单即拒收）：
 * ```
 * manifest.json                —— 包格式版本与条目计数（防半包/串包）
 * backup.json                  —— BackupData（勾了设置/音色库才有，复用既有备份格式）
 * prefetch/books/<书哈希>/book.json  —— 该书在书架快照里的条目（元数据 + 全量章节目录）
 * prefetch/books/<书哈希>/chapters/<章哈希>/index.json
 * prefetch/books/<书哈希>/chapters/<章哈希>/audio/seg_XXX.mp3
 * prefetch/tasks/<任务id>.json  —— 断点续传任务文件
 * prefetch/covers/<书哈希>.img  —— 书籍封面缓存（几十 KB/张，无封面时预制书页只有占位图标）
 * ```
 *
 * `book.json` 是**整本书的目录**（与 cache/shelf.json 里的单书条目同构），不是可再生的派生数据：
 * 它要用户在线打开过这本书才会有，换机/清缓存后离线打开章节页就只剩盘上那几章，
 * 看上去像丢了整本书（2026-11 用户报障）。所以每本书带一份自己的条目进包，恢复时并回快照。
 *
 * 刻意不打包的内容：`cache/` 的其余部分（正文滚动缓存是可再生的派生数据，恢复端联网按需重建）；
 * 章节目录下的 `staging/`（换音色重做半成品，不属于成品状态）。打包器若不认识某个文件，跳过并记日志。
 *
 * 恢复是**合并语义**：磁盘已有完整章节（[PrefetchStore.isCompleteOnDisk] 口径）的整章
 * 跳过，其余按包内条目落盘——换机迁移与增量补齐共用一条路径。
 *
 * 章节条目顺序约定：每个章节目录内 `index.json` 先于 `audio/` 下的分段 MP3（导出按此顺序写入）；
 * 恢复时先读索引判定该章去留，被跳过章的音频随之丢弃，不留半章残留。
 */
class PrefetchBackup(
    private val store: PrefetchStore,
    private val backupManager: BackupManager,
    /** 音色是否仍存在（预置 ∪ 克隆）；用于恢复时统计「音色已不存在」的任务数 */
    private val isKnownVoice: (String) -> Boolean = { true },
) {

    companion object {
        private const val TAG = "PrefetchBackup"

        /** 包格式版本；未来布局变更时递增，恢复端按此拒绝不认识的包 */
        const val MANIFEST_VERSION = 1

        const val ENTRY_MANIFEST = "manifest.json"
        const val ENTRY_BACKUP_JSON = "backup.json"

        private const val BOOKS_PREFIX = "prefetch/books/"
        private const val TASKS_PREFIX = "prefetch/tasks/"
        private const val COVERS_PREFIX = "prefetch/covers/"

        // 与 PrefetchStore.safeDirName 的输出对齐：16 位小写十六进制目录名。
        // 恢复端按此白名单校验包内路径，挡住构造出来的 ../ 路径穿越。
        private val HASH_DIR_REGEX = Regex("^[0-9a-f]{16}$")

        /** 封面文件名 = <书哈希>.img（PrefetchStore.saveCover 的落盘布局） */
        private val COVER_FILE_REGEX = Regex("^[0-9a-f]{16}\\.img$")

        /** 单书快照条目（元数据 + 全量章节目录）在书目录里的文件名 */
        const val ENTRY_BOOK_JSON = "book.json"
        private val TASK_FILE_REGEX = Regex("^[A-Za-z0-9_-]+\\.json$")

        /** 单条目打包上限：远超该值的文件不属于预制存储布局，跳过并记日志 */
        private const val MAX_ENTRY_BYTES = 512L * 1024 * 1024

        /** 文本条目（manifest/backup.json/index.json）读取上限，防恶意超大条目撑爆内存 */
        private const val MAX_TEXT_ENTRY_BYTES = 16 * 1024 * 1024
    }

    /** store 根目录（booksRoot 的上一级，tasks 与 books 平级） */
    private val rootDir: File = store.booksRoot().parentFile ?: File(".")

    private val gson = Gson()

    /** 导出/恢复的勾选项；设置/音色库进 backup.json，预制书进 prefetch/ 镜像 */
    data class PrefetchOptions(
        val includeSettings: Boolean = true,
        val includeVoices: Boolean = true,
        val includePrefetch: Boolean = true,
    )

    /** 导出结果摘要：给 Toast 的计数与体积 */
    data class ExportSummary(
        val bookCount: Int,
        val chapterCount: Int,
        val audioCount: Int,
        val taskCount: Int,
        val coverCount: Int,
        val totalBytes: Long,
        /** 带上了书架条目（元数据 + 全量目录）的书数：恢复后离线也能看完整目录 */
        val bookMetaCount: Int = 0,
    )

    /** 恢复结果摘要：跳过 = 磁盘已有完整章节（合并语义） */
    data class RestoreResult(
        val chaptersImported: Int,
        val chaptersSkipped: Int,
        val tasksImported: Int,
        val coversImported: Int,
        /** 包内 backup.json 的解析结果（未打包设置/音色库时为 null），调用方走 BackupManager.apply */
        val backupData: BackupData?,
        /** 本机任务比包内新而保留的条数（不覆盖更新进度） */
        val tasksSkipped: Int = 0,
        /** 包内任务引用的音色在本机已不存在（任务恢复了也无法合成） */
        val tasksVoiceMissing: Int = 0,
        /** 并回书架快照的书数（本机已有目录的书保留本机，不计入） */
        val bookMetaImported: Int = 0,
    )

    /** 包格式不符（缺 manifest / 版本不认识 / 计数对不上 / 条目超大） */
    class PrefetchBackupFormatException(message: String) : Exception(message)

    /** manifest.json 的持久化载体（Gson 反序列化缺字段归零：version=0 必然版本不符被拒） */
    private data class Manifest(
        val version: Int = 0,
        val backupJson: Boolean = false,
        val books: Int = 0,
        val chapters: Int = 0,
        val audio: Int = 0,
        val tasks: Int = 0,
        val covers: Int = 0,
        /**
         * `book.json`（书架条目）条目数。
         *
         * **不加就进包**：旧版应用读新包时 Gson 忽略这个字段、book.json 因
         * `segs.size == 2` 落进「布局外条目」分支被跳过，只丢目录列表不崩；
         * 新版读旧包时这里是 0，与实际见到的 0 条相等，计数校验照过——
         * 两边都不会弹「请先升级应用」。
         */
        val bookMeta: Int = 0,
    )

    /** 单本书打包计数（index.json 数 + 音频数 + 字节） */
    private class BookCounts(var chapters: Int = 0, var audios: Int = 0, var bytes: Long = 0L)

    // ---- 导出 ----

    /**
     * 流式导出 ZIP 到 [output]；写完由 ZipOutputStream 收口（会连带关闭 [output]，
     * 调用方外层 use 的二次关闭无害）。
     */
    suspend fun export(output: OutputStream, options: PrefetchOptions): ExportSummary =
        withContext(Dispatchers.IO) {
            val includeJson = options.includeSettings || options.includeVoices
            var books = 0
            var bookMetas = 0
            var chapters = 0
            var audios = 0
            var tasks = 0
            var covers = 0
            var written = 0L

            ZipOutputStream(BufferedOutputStream(output)).use { zip ->
                if (includeJson) {
                    val json = backupManager.serialize(
                        backupManager.collect(options.includeSettings, options.includeVoices)
                    ).toByteArray(Charsets.UTF_8)
                    zip.putNextEntry(ZipEntry(ENTRY_BACKUP_JSON))
                    zip.write(json)
                    zip.closeEntry()
                    written += json.size
                }

                // 开关保留为紧急回退口（见 PREFETCH_NEW_FEATURES_ENABLED）：关掉时导出只含设置/音色 JSON
                if (options.includePrefetch && PREFETCH_NEW_FEATURES_ENABLED) {
                    store.booksRoot().takeIf { it.isDirectory }?.listFiles()
                        ?.filter { it.isDirectory }?.sortedBy { it.name }
                        ?.forEach { bookDir ->
                            books++
                            // 目录条目写在章节之前：恢复端流式处理，顺序稳定便于排查包结构
                            val metaBytes = addBookSnapshotEntry(zip, bookDir)
                            if (metaBytes != null) {
                                bookMetas++
                                written += metaBytes
                            }
                            val counts = addBookEntries(zip, bookDir)
                            chapters += counts.chapters
                            audios += counts.audios
                            written += counts.bytes
                        }
                    File(rootDir, "tasks").takeIf { it.isDirectory }?.listFiles()
                        ?.filter { it.isFile && it.extension == "json" }?.sortedBy { it.name }
                        ?.forEach { file ->
                            tasks++
                            written += addFile(zip, file, "$TASKS_PREFIX${file.name}")
                        }
                    // 封面缓存：几十 KB/张、最多 64 张，随包带走——没有它恢复端的书架只有占位图标
                    File(rootDir, "covers").takeIf { it.isDirectory }?.listFiles()
                        ?.filter { it.isFile && COVER_FILE_REGEX.matches(it.name) }?.sortedBy { it.name }
                        ?.forEach { file ->
                            covers++
                            written += addFile(zip, file, "$COVERS_PREFIX${file.name}")
                        }
                }

                val manifestBytes = gson.toJson(
                    Manifest(
                        version = MANIFEST_VERSION,
                        backupJson = includeJson,
                        books = books,
                        chapters = chapters,
                        audio = audios,
                        tasks = tasks,
                        covers = covers,
                        bookMeta = bookMetas,
                    )
                ).toByteArray(Charsets.UTF_8)
                zip.putNextEntry(ZipEntry(ENTRY_MANIFEST))
                zip.write(manifestBytes)
                zip.closeEntry()
                written += manifestBytes.size
            }

            ExportSummary(
                bookCount = books,
                chapterCount = chapters,
                audioCount = audios,
                taskCount = tasks,
                coverCount = covers,
                totalBytes = written,
                bookMetaCount = bookMetas,
            )
        }

    /**
     * 打包一本书在书架快照里的条目（元数据 + 全量章节目录），返回写入字节数；不满足条件返回 null。
     *
     * 为什么必须进包：整本书的目录只存在于 `cache/shelf.json`（用户在线打开过这本书才有），
     * 而 `cache/` 不进包。换机恢复后离线打开章节页只剩盘上预制过的那几章，用户看到的是
     * 「整本书的目录丢了」（2026-11 报障）。这里按书目录名（= 书哈希）取快照条目，
     * 快照里没有这本书就**不写**——不额外造数据，降级为旧行为（只有音频，目录等联网重建）。
     */
    private fun addBookSnapshotEntry(zip: ZipOutputStream, bookDir: File): Long? {
        val bookId = bookDir.name
        val book = runCatching { store.readCachedBook(bookId) }.getOrNull()
        val chapters = runCatching { store.readChapters(bookId) }.getOrNull().orEmpty()
        // 与恢复端 mergeBookEntries 的接受条件一致：缺元数据或空目录的条目恢复时会被丢掉，
        // 那就干脆不打包，免得清单里多一个「导出有、恢复没有」的计数
        if (book == null || chapters.isEmpty()) return null
        val json = gson.toJson(BookSnapshotEntry(bookId = bookId, book = book, chapters = chapters))
            .toByteArray(Charsets.UTF_8)
        if (json.size > MAX_TEXT_ENTRY_BYTES) {
            LogManager.w(TAG, "跳过超大目录条目: $bookId, ${json.size} 字节")
            return null
        }
        zip.putNextEntry(ZipEntry("$BOOKS_PREFIX$bookId/$ENTRY_BOOK_JSON"))
        zip.write(json)
        zip.closeEntry()
        return json.size.toLong()
    }

    /** 打包一本书的全部章节；每章 index.json 在前、audio 在后，staging/ 与布局外文件跳过 */
    private fun addBookEntries(zip: ZipOutputStream, bookDir: File): BookCounts {
        val counts = BookCounts()
        val bookPrefix = "$BOOKS_PREFIX${bookDir.name}"
        File(bookDir, "chapters").takeIf { it.isDirectory }?.listFiles()
            ?.filter { it.isDirectory }?.sortedBy { it.name }
            ?.forEach { chapterDir ->
                val chapterPrefix = "$bookPrefix/chapters/${chapterDir.name}"
                val indexFile = File(chapterDir, "index.json")
                if (indexFile.isFile) {
                    counts.chapters++
                    counts.bytes += addFile(zip, indexFile, "$chapterPrefix/index.json")
                }
                // 音频子目录（PrefetchStore.AUDIO_DIR_NAME，该常量私有，此处按布局字面量）
                File(chapterDir, "audio").takeIf { it.isDirectory }?.listFiles()
                    ?.filter { it.isFile }?.sortedBy { it.name }
                    ?.forEach { audio ->
                        if (audio.name.endsWith(".mp3")) {
                            counts.audios++
                            counts.bytes += addFile(zip, audio, "$chapterPrefix/audio/${audio.name}")
                        } else {
                            LogManager.w(TAG, "跳过布局外文件: ${audio.name}")
                        }
                    }
                // 其余子目录：staging/（换音色重做半成品）等，不属于成品状态，跳过
            }
        return counts
    }

    /** 写入单个文件条目，返回计入体积的字节数 */
    private fun addFile(zip: ZipOutputStream, file: File, entryName: String): Long {
        if (file.length() > MAX_ENTRY_BYTES) {
            LogManager.w(TAG, "跳过超大文件（疑似布局外产物）: $entryName, ${file.length()} 字节")
            return 0L
        }
        zip.putNextEntry(ZipEntry(entryName))
        FileInputStream(file).use { input -> input.copyTo(zip) }
        zip.closeEntry()
        return file.length()
    }

    // ---- 预估 ----

    /** 勾选「预制书」时的磁盘预估体积（字节，未压缩口径；跳过 staging 与 .tmp） */
    suspend fun estimatePrefetchBytes(): Long = withContext(Dispatchers.IO) {
        fun File.sizedFiles() = takeIf { it.isDirectory }?.walkBottomUp()
            ?.filter { it.isFile && it.parentFile?.name != "staging" && !it.name.endsWith(".tmp") }

        val books = store.booksRoot().sizedFiles()?.sumOf { it.length() } ?: 0L
        val tasks = File(rootDir, "tasks").sizedFiles()?.sumOf { it.length() } ?: 0L
        val covers = File(rootDir, "covers").sizedFiles()?.sumOf { it.length() } ?: 0L
        books + tasks + covers
    }

    /** 已打包 index.json 的章节数（勾选行 sizeLabel 的「N 章」口径） */
    suspend fun prefetchChapterCount(): Int = withContext(Dispatchers.IO) {
        store.booksRoot().takeIf { it.isDirectory }?.walkBottomUp()
            ?.count { it.isFile && it.name == "index.json" && it.parentFile?.name != "staging" } ?: 0
    }

    // ---- 恢复 ----

    /**
     * 从 [input] 流式读取 ZIP 并处理预制内容（合并语义）。读完后由 ZipInputStream
     * 收口（会连带关闭 [input]）。
     *
     * 两阶段使用：
     * - [commit] = false：只验证清单/计数、解析 backup.json、按磁盘现状统计章节数，
     *   **不写任何文件**——供导入确认对话框预览。
     * - [commit] = true：真正落盘。调用方对同一备份重开输入流再调一次；
     *   两次调用间磁盘可能变化，跳过判定以本次为准（预览数与实际数允许有差）。
     *
     * 包内 backup.json 解析后随结果返回（可能抛 [com.mimotts.core.BackupFormatException]），
     * 由调用方在确认后走 [BackupManager.apply]。
     *
     * 开关 [PREFETCH_NEW_FEATURES_ENABLED] 保留为紧急回退口：关掉时导出不含预制书条目，
     * 恢复含预制书条目的包时静默丢弃这些条目（不计数、不落盘，清单的预制书计数不参与
     * 校验），包内设置/音色部分照常恢复。默认（钉死 true）两包都完整支持。
     *
     * 任务文件按 updatedAt 取新：本机任务比包内新时保留本机（不被旧包回退进度）。
     * 真正落盘了书籍/任务后清空正文缓存——正文按章节 URL 缓存，恢复可能换了书源或
     * 章节内容，旧正文交给联网重读按需重建，避免「音频新、正文旧」。
     */
    suspend fun restore(input: InputStream, commit: Boolean): RestoreResult = withContext(Dispatchers.IO) {
        val prefetchActive = PREFETCH_NEW_FEATURES_ENABLED
        var manifest: Manifest? = null
        val backupJson = StringBuilder()
        // 导出保证每章 index.json 先于 audio/*；被跳过章的哈希记下来，音频条目随之丢弃
        val skippedChapters = HashSet<Pair<String, String>>()
        var seenChapters = 0
        var seenAudios = 0
        var seenBookMetas = 0
        var seenTasks = 0
        var seenCovers = 0
        var chaptersImported = 0
        var chaptersSkipped = 0
        var tasksImported = 0
        var tasksSkipped = 0
        var tasksVoiceMissing = 0
        var coversImported = 0
        // 包内目录条目（无关 commit：预览也要如实报告「会补齐几本书的目录」）
        val bookMetas = ArrayList<BookSnapshotEntry>(8)

        ZipInputStream(BufferedInputStream(input)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                // ZIP 规范用 / 分隔；容忍 Windows 打包器的反斜杠
                val name = entry.name.replace('\\', '/').trimStart('/')
                if (!entry.isDirectory) {
                    when {
                        name == ENTRY_MANIFEST ->
                            manifest = runCatching { gson.fromJson(readCapped(zip), Manifest::class.java) }
                                .getOrNull()
                        name == ENTRY_BACKUP_JSON -> backupJson.append(readCapped(zip))
                        prefetchActive && name.startsWith(BOOKS_PREFIX) -> {
                            val segs = name.removePrefix(BOOKS_PREFIX).split('/')
                            val bookOk = segs.size >= 2 && HASH_DIR_REGEX.matches(segs[0])
                            when {
                                // 目录条目：该书的书架快照条目（元数据 + 全量目录），
                                // 校验通过后并回 cache/shelf.json（见下方 bookMetaImported）
                                bookOk && segs.size == 2 && segs[1] == ENTRY_BOOK_JSON -> {
                                    seenBookMetas++
                                    val meta = runCatching {
                                        gson.fromJson(readCapped(zip), BookSnapshotEntry::class.java)
                                    }.getOrNull()?.takeIf { it.bookId.isNotBlank() }
                                    // 坏条目只丢这本的目录，不影响音频落盘
                                    if (meta == null) {
                                        LogManager.w(TAG, "包内目录条目损坏，跳过: $name")
                                    } else {
                                        bookMetas.add(meta)
                                    }
                                }
                                bookOk && segs.size == 4 && segs[1] == "chapters" &&
                                    HASH_DIR_REGEX.matches(segs[2]) && segs[3] == "index.json" -> {
                                    seenChapters++
                                    val bookHash = segs[0]
                                    val chapterHash = segs[2]
                                    val indexJson = readCapped(zip)
                                    val index = runCatching {
                                        gson.fromJson(indexJson, PrefetchChapterIndex::class.java)
                                    }.getOrNull()
                                    val targetDir = File(File(File(rootDir, "books"), bookHash), "chapters/$chapterHash")
                                    val complete = index != null && isChapterCompleteOnDisk(bookHash, chapterHash)
                                    if (index == null || complete) {
                                        skippedChapters.add(bookHash to chapterHash)
                                        chaptersSkipped++
                                        if (index == null) LogManager.w(TAG, "包内索引损坏，整章跳过: $name")
                                    } else {
                                        if (commit) {
                                            // 索引直接覆盖写：中途失败留下损坏索引时 readIndex 会返回 null，
                                            // 下次恢复仍按未导入处理，不会误判成「磁盘已有」
                                            writeFile(indexJson.toByteArray(Charsets.UTF_8), File(targetDir, "index.json"))
                                        }
                                        // 预览计「将导入」，落盘计「已导入」——确认对话框才有可读的数字
                                        chaptersImported++
                                    }
                                }
                                bookOk && segs.size == 5 && segs[1] == "chapters" &&
                                    HASH_DIR_REGEX.matches(segs[2]) && segs[3] == "audio" &&
                                    segs[4].endsWith(".mp3") -> {
                                    seenAudios++
                                    if (segs[0] to segs[2] in skippedChapters) {
                                        // 所在章磁盘已完整：丢弃包内音频，不留半章残留
                                    } else if (commit) {
                                        val target = File(
                                            File(File(File(rootDir, "books"), segs[0]), "chapters/${segs[2]}"),
                                            "audio/${segs[4]}",
                                        )
                                        target.parentFile?.mkdirs()
                                        FileOutputStream(target).use { out -> zip.copyTo(out) }
                                    }
                                }
                                else -> LogManager.w(TAG, "跳过布局外条目: $name")
                            }
                        }
                        prefetchActive && name.startsWith(TASKS_PREFIX) -> {
                            val fileName = name.removePrefix(TASKS_PREFIX)
                            if (!fileName.contains('/') && TASK_FILE_REGEX.matches(fileName)) {
                                seenTasks++
                                val bytes = zip.readBytes()
                                val incoming = runCatching {
                                    gson.fromJson(String(bytes, Charsets.UTF_8), PrefetchTask::class.java)
                                }.getOrNull()
                                val target = File(File(rootDir, "tasks"), fileName)
                                val local = target.takeIf { it.isFile }?.let { file ->
                                    runCatching {
                                        gson.fromJson(file.readText(), PrefetchTask::class.java)
                                    }.getOrNull()
                                }
                                // 本机进度更新时不回退：旧备份包不能覆盖新任务
                                val keepLocal = local != null && incoming != null &&
                                    local.updatedAt > incoming.updatedAt
                                if (keepLocal) {
                                    tasksSkipped++
                                } else {
                                    if (commit) writeFile(bytes, target)
                                    tasksImported++
                                    if (incoming != null && !isKnownVoice(incoming.voiceId)) {
                                        tasksVoiceMissing++
                                        LogManager.w(
                                            TAG,
                                            "任务 ${incoming.taskId} 的音色 ${incoming.voiceId} 在本机不存在",
                                        )
                                    }
                                }
                            } else {
                                LogManager.w(TAG, "跳过布局外任务条目: $name")
                            }
                        }
                        prefetchActive && name.startsWith(COVERS_PREFIX) -> {
                            // 封面直接覆盖写：同书哈希的封面内容本身是幂等的（同一 URL 下载结果）
                            val fileName = name.removePrefix(COVERS_PREFIX)
                            if (!fileName.contains('/') && COVER_FILE_REGEX.matches(fileName)) {
                                seenCovers++
                                if (commit) {
                                    writeFile(zip.readBytes(), File(File(rootDir, "covers"), fileName))
                                }
                                coversImported++
                            } else {
                                LogManager.w(TAG, "跳过布局外封面条目: $name")
                            }
                        }
                        name.startsWith(BOOKS_PREFIX) || name.startsWith(TASKS_PREFIX) ||
                            name.startsWith(COVERS_PREFIX) ->
                            // 走到这里说明开关被关掉（prefetchActive=false），或包内路径
                            // 布局不合法：静默丢弃（不计数、不落盘），设置/音色照常恢复
                            LogManager.d(TAG, "跳过预制书条目（开关已关闭）: $name")
                        else -> LogManager.w(TAG, "跳过未知条目: $name")
                    }
                }
                zip.closeEntry()
            }
        }

        val m = manifest
            ?: throw PrefetchBackupFormatException("备份包缺少清单（manifest.json），不是本应用导出的备份")
        if (m.version != MANIFEST_VERSION) {
            throw PrefetchBackupFormatException("不支持的备份包版本: ${m.version}，请先升级应用")
        }
        // 开关关闭时不计数预制书条目（见上方丢弃分支），清单里的预制书计数不参与校验，
        // 只校验 backup.json 与实际内容的一致性
        val prefetchCountsOk = !prefetchActive ||
            (
                m.chapters == seenChapters && m.audio == seenAudios &&
                    m.tasks == seenTasks && m.covers == seenCovers &&
                    m.bookMeta == seenBookMetas
                )
        if (!prefetchCountsOk || m.backupJson != backupJson.isNotEmpty()) {
            throw PrefetchBackupFormatException("备份包不完整（清单与实际内容不符），请重新导出")
        }

        val backupData = if (backupJson.isNotEmpty()) backupManager.parse(backupJson.toString()) else null

        // 目录条目并回书架快照：这是「恢复后离线能看完整目录」的唯一来源（cache/ 不进包）。
        // 预览阶段（commit=false）只报会补几本，不动盘。
        val bookMetaImported = if (prefetchActive && bookMetas.isNotEmpty()) {
            if (commit) {
                runCatching { store.mergeBookEntries(bookMetas) }
                    .onFailure { LogManager.w(TAG, "书架快照并回失败: ${it.message}") }
                    .getOrElse { 0 }
            } else {
                // 预览：本机已有目录的书会被保留，这里按同一口径估算
                bookMetas.count { meta ->
                    runCatching { store.readChapters(meta.bookId).isNullOrEmpty() }.getOrElse { false }
                }
            }
        } else {
            0
        }
        if (bookMetaImported > 0) {
            LogManager.i(TAG, "已补齐 $bookMetaImported 本书的章节目录: 离线章节页可看整本目录")
        }

        if (commit && prefetchActive && (chaptersImported > 0 || tasksImported > 0)) {
            // 恢复可能换了书源/章节内容：旧正文缓存作废，交给联网重读按需重建
            store.clearContents()
            LogManager.i(TAG, "已清空正文缓存：恢复后按需重新获取")
        }
        RestoreResult(
            chaptersImported = chaptersImported,
            chaptersSkipped = chaptersSkipped,
            tasksImported = tasksImported,
            coversImported = coversImported,
            backupData = backupData,
            tasksSkipped = tasksSkipped,
            tasksVoiceMissing = tasksVoiceMissing,
            bookMetaImported = bookMetaImported,
        )
    }

    /**
     * 磁盘该章是否已完整预制（复用 PrefetchStore 的唯一判据，口径不许漂移）。
     * 按目录哈希直读磁盘索引，不经过 readIndex 的 bookId 再哈希：safeDirName 幂等时等价，
     * 且不受包内 index.json 携带的 bookId 字段影响。
     */
    private fun isChapterCompleteOnDisk(bookHash: String, chapterHash: String): Boolean {
        val chapterDir = File(File(File(store.booksRoot(), bookHash), "chapters"), chapterHash)
        val diskIndexFile = File(chapterDir, "index.json")
        if (!diskIndexFile.isFile) return false
        val diskIndex = runCatching {
            gson.fromJson(diskIndexFile.readText(), PrefetchChapterIndex::class.java)
        }.getOrNull() ?: return false
        return store.isCompleteOnDisk(diskIndex, chapterDir)
    }

    private fun writeFile(bytes: ByteArray, target: File) {
        target.parentFile?.mkdirs()
        target.writeBytes(bytes)
    }

    /** 带上限读文本条目：超出 [capBytes] 视为包损坏，防恶意超大条目撑爆内存 */
    private fun readCapped(zip: ZipInputStream, capBytes: Int = MAX_TEXT_ENTRY_BYTES): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0
        while (true) {
            val n = zip.read(buf)
            if (n < 0) break
            total += n
            if (total > capBytes) throw PrefetchBackupFormatException("备份包内条目异常过大")
            out.write(buf, 0, n)
        }
        return out.toString("UTF-8")
    }
}
