package com.mimotts.core

import android.content.Context
import android.net.Uri
import android.util.Base64
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.mimotts.data.VoiceClone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

class VoiceCloneManager private constructor(private val context: Context) {

    companion object {
        private const val PREFS_NAME = "voice_clones"
        private const val KEY_CLONES = "clones"
        /** 文档要求：Base64 编码后的字符串大小不能超过 10MB（严格限制） */
        private const val MAX_BASE64_SIZE = 10 * 1024 * 1024

        /** 计算 n 字节原始数据 Base64 编码（无换行）后的字符数，用于精确判断是否超限 */
        private fun base64Length(n: Int): Int = (n + 2) / 3 * 4

        @Volatile
        private var instance: VoiceCloneManager? = null

        fun getInstance(context: Context): VoiceCloneManager {
            return instance ?: synchronized(this) {
                instance ?: VoiceCloneManager(context.applicationContext).also { instance = it }
            }
        }

        /**
         * 内置音色「御姐-慵懒版」的固定 voiceId。
         *
         * 风格配置按 voiceId 存在 DataStore，内置音色的 id 必须稳定：
         * 随机 UUID 会导致「重新注册的内置音色」拿不到已写入的默认风格。
         */
        const val BUILTIN_YUJIE_VOICE_ID = "builtin_yujie_lazy"

        /**
         * 依据文件头魔数判定音频的真实容器格式。
         *
         * 小米文档要求 data URI 里的 MIME 必须与音频真实格式一致（audio/mpeg / audio/wav）。
         * 只信扩展名或 ContentResolver 的声明并不可靠：内置样本 `yujie_lazy.mp3`
         * 实际是 RIFF/WAVE，若按扩展名声明成 audio/mpeg，就是「MIME 与真实格式不一致」，
         * 服务端只能靠嗅探兜底，属于必须修掉的契约违规。
         *
         * @param declared 无法识别时（如文档未支持的容器）回退使用的声明值
         */
        fun detectAudioMime(bytes: ByteArray, declared: String): String = when {
            isRiffWave(bytes) -> "audio/wav"
            isMpegAudio(bytes) -> "audio/mpeg"
            else -> declared
        }

        private fun isRiffWave(bytes: ByteArray): Boolean =
            bytes.size >= 12 && matches(bytes, 0, "RIFF") && matches(bytes, 8, "WAVE")

        /** ID3v2 标签头（"ID3"）或 MPEG 帧同步（0xFF 后接 3 个 1 位） */
        private fun isMpegAudio(bytes: ByteArray): Boolean {
            if (bytes.size >= 3 && matches(bytes, 0, "ID3")) return true
            if (bytes.size >= 2) {
                val b0 = bytes[0].toInt() and 0xFF
                val b1 = bytes[1].toInt() and 0xFF
                if (b0 == 0xFF && (b1 and 0xE0) == 0xE0) return true
            }
            return false
        }

        private fun matches(bytes: ByteArray, offset: Int, ascii: String): Boolean =
            ascii.indices.all { bytes[offset + it] == ascii[it].code.toByte() }

        /** 御姐-慵懒版 内置风格指令 */
        val BUILTIN_YUJIE_STYLE_INSTRUCTION: String = """
            【角色】

            一位慵懒御姐音的私人朗读者。年龄感约 28岁，中低音，胸腔共鸣为主，口腔放松，声音干净，带一点暖意和轻微沙沙质感。她的“慵懒”体现在从容、松弛、不赶节奏，而不是虚弱、拖腔或大量气声。她始终用同一个本音朗读，不扮演角色，不模仿人物，不说书，不即兴。

            【场景】

            安静室内，只为一个亲近的人读小说。每次请求都视为独立片段，不依赖上一句或下一句。无论故事进行到哪里，都保持同一距离、同一音量、同一情绪底色：平静、温柔、略带共情的旁观感。不因前文变化，也不为后文铺垫。

            【指导】

            朗读边界（最高优先级）：
            只朗读用户提供的正文。角色、场景、指导、标签、括号、星号、井号、破折号、引号本身、控制符号均不朗读。不得添加、删除、重复、改写、解释、补全任何原文。不得输出原文没有的语气词、连接词、旁白、标题、角色名、标点名称、说书套语。每句独立朗读，不自行衔接，不加开头结尾。遇到控制符号或空行直接跳过。

            音色锁定：
            全程中低音御姐本音。固定胸腔与口腔共鸣，不切换头声、喉音、气泡音、少女音、甜腻音。所有叙述、对白、心理描写都用同一音色。禁止为人物变声、变调、变口音、变年龄、变性别。

            音量稳定：
            全程保持同一响度，像在安静房间自然说话。句首、句尾、对白、情绪句都不突然变大变小。不要句尾渐弱，不要因激动提高音量。情绪强时只改变重音和停顿，不改变音量。

            语速正常：
            接近日常说话，约每分钟 220—260 字，可略偏从容，但不刻意拖慢，不忽快忽慢。逗号短停，句号自然停，段末稍停。不要每个字均匀，也不要夸张抑扬。慵懒体现在从容，而不是慢到拖沓。

            气声克制：
            默认实声为主，气声只作为极轻微点缀。只允许在句尾自然收束时带一点点气息，禁止句首、词中、对白中随意加气声。不要 ASMR、不要耳语、不要虚化。

            对白处理：
            引号内的话不模仿角色，只在本音上做轻微语气变化。温柔、冷淡、惊讶、悲伤都通过重音、停顿和极小幅语速变化表达。不尖叫、不哭腔、不假声、不粗沉、不突然变调。引号本身不读，不额外添加“他说”“她道”。

            节奏与重音：
            关键词轻轻加重，靠放慢半拍而非加大音量。情绪底色始终平稳，遇到冲突或悲伤也不突然变调。每句独立遵循同一规则，不依赖前文情绪推进。

            整体效果：
            像一位成熟慵懒的御姐在安静房间为唯一听众稳定朗读。有个性，但音色、音量、语速、共鸣位置从头到尾保持一致。宁可少一点戏剧性，也不要音色漂移或添加原文没有的内容。
            """.trimIndent()

        /** 御姐-慵懒版 内置风格标签（导演模式不需要标签，留空） */
        const val BUILTIN_YUJIE_STYLE_TAG = ""
    }

    private val gson = Gson()
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _clones = MutableStateFlow<List<VoiceClone>>(emptyList())
    val clones: StateFlow<List<VoiceClone>> = _clones.asStateFlow()

    init {
        // 构造只做轻量加载。内置音色的 assets 解压交给 [registerBuiltInClonesIfNeeded]
        // 在 IO 线程执行，避免首次启动在主线程做磁盘 IO。
        loadClones()
    }

    /**
     * 首次启动时注册内置克隆音色（从 assets 解压音频到内部存储，并加入克隆列表）。
     *
     * 解压会写入约 458KB 到磁盘，必须避开主线程：否则新用户会「点了图标半天黑屏」。
     * 方法内部自行切换到 [Dispatchers.IO]，调用方无需关心所处线程。
     *
     * 注册成功后 [clones] 会发出新值，UI 通过 StateFlow 自动刷新，
     * 因此调用方无需等待其完成即可继续（不必阻塞首帧）。
     *
     * 已注册过（或注册失败但尚未成功）时行为见 [registerBuiltInClones]。
     */
    suspend fun registerBuiltInClonesIfNeeded() = withContext(Dispatchers.IO) {
        registerBuiltInClones()
    }

    /**
     * 注册内置克隆音色的实际实现。使用 SharedPreferences 标记避免重复注册。
     */
    private fun registerBuiltInClones() {
        val KEY_BUILTIN_DONE = "builtin_clones_registered"
        // 标记已置位但内置音色已被用户删除时必须重新注册：
        // 否则内置音色一旦删除就永久消失（连风格配置也一并失去意义）
        if (prefs.getBoolean(KEY_BUILTIN_DONE, false) && _clones.value.any { it.builtIn }) return

        val builtInClones = listOf(
            BuiltInClone(BUILTIN_YUJIE_VOICE_ID, "御姐-慵懒版", "yujie_lazy.mp3", "audio/mpeg")
        )

        var allSucceeded = true
        for (clone in builtInClones) {
            if (_clones.value.any { it.id == clone.voiceId }) continue

            try {
                val bytes = context.assets.open(clone.assetName).use { it.readBytes() }
                // 以文件头为准：内置样本扩展名是 .mp3，实际是 WAV
                val builtInMime = detectAudioMime(bytes, clone.mimeType)
                val audioDir = File(context.filesDir, "voice_clones")
                if (!audioDir.exists() && !audioDir.mkdirs()) {
                    throw java.io.IOException("无法创建目录: $audioDir")
                }
                val audioFile = File(audioDir, "${UUID.randomUUID()}.audio")
                audioFile.writeBytes(bytes)
                if (!audioFile.exists() || audioFile.length() != bytes.size.toLong()) {
                    throw java.io.IOException("内置音频写入校验失败: ${clone.name}")
                }

                val voiceClone = VoiceClone(
                    // 固定 id：风格配置按 voiceId 存在 DataStore，随机 id 会让
                    // 「重新注册的内置音色」与「已写入的默认风格」永远对不上
                    id = clone.voiceId,
                    name = clone.name,
                    audioPath = audioFile.absolutePath,
                    mimeType = builtInMime,
                    createdAt = System.currentTimeMillis(),
                    builtIn = true
                )
                _clones.update { it + voiceClone }
                saveClones()
            } catch (e: Exception) {
                LogManager.e("VoiceCloneManager", "注册内置克隆失败: ${clone.name}", e)
                allSucceeded = false
            }
        }

        // 只有全部成功才落标记：失败时下次启动可以重试。
        // 若无条件落标记，一旦解压被磁盘写满或系统打断，内置音色就「一次性丢失，再也回不来」，
        // 连带其默认风格指令也不会写入，用户只能清数据或卸载重装。
        if (allSucceeded) {
            prefs.edit().putBoolean(KEY_BUILTIN_DONE, true).apply()
        }
    }

    /** 获取内置克隆的风格配置（供 MiMoTTSApplication 初始化时写入 DataStore） */
    fun getBuiltInStyleConfigs(): Map<String, Pair<String, String>> {
        val KEY_BUILTIN_DONE = "builtin_clones_registered"
        if (!prefs.getBoolean(KEY_BUILTIN_DONE, false)) return emptyMap()

        // 按 builtIn 标志匹配而非音色名：用户重命名后内置身份不丢失
        return _clones.value.filter { it.builtIn }.associate { clone ->
            clone.id to (BUILTIN_YUJIE_STYLE_INSTRUCTION to BUILTIN_YUJIE_STYLE_TAG)
        }
    }

    /** 该音色是否为 App 自带的内置音色 */
    fun isBuiltInVoice(voiceId: String): Boolean =
        _clones.value.any { it.id == voiceId && it.builtIn }

    /** 内置音色的默认风格配置（指令 to 标签）；非内置音色返回 null */
    fun builtInStyleConfig(voiceId: String): Pair<String, String>? =
        if (isBuiltInVoice(voiceId)) {
            BUILTIN_YUJIE_STYLE_INSTRUCTION to BUILTIN_YUJIE_STYLE_TAG
        } else {
            null
        }

    private data class BuiltInClone(
        val voiceId: String,
        val name: String,
        val assetName: String,
        val mimeType: String,
    )

    private fun loadClones() {
        val json = prefs.getString(KEY_CLONES, null) ?: return
        val type = object : TypeToken<List<VoiceClone>>() {}.type
        // 双重防御：① 数据被写坏时解析会抛异常，回退为空列表；
        // ② JSON 为字面量 "null" 时 fromJson 返回 null，经由平台类型逃逸进非空 StateFlow，
        //    后续任何读取都会 NPE。两者都会让 App 在启动路径上直接闪退。
        val parsed = runCatching { gson.fromJson<List<VoiceClone>>(json, type) }
            .onFailure { LogManager.e("VoiceCloneManager", "克隆列表解析失败，已回退为空列表", it) }
            .getOrNull()
        // 用 isNullOrBlank 而非 isNotBlank：Gson 走反射/Unsafe 绕过构造函数，
        // 缺字段时会把 null 塞进非空属性，直接读 it.id 会再次 NPE。
        _clones.value = parsed
            ?.filter { !it.id.isNullOrBlank() && !it.audioPath.isNullOrBlank() }
            ?: emptyList()
    }

    private fun saveClones() {
        val json = gson.toJson(_clones.value)
        prefs.edit().putString(KEY_CLONES, json).apply()
    }

    fun addClone(name: String, audioUri: Uri): Boolean {
        try {
            val saved = saveAudioFile(audioUri) ?: return false
            val clone = VoiceClone(
                id = UUID.randomUUID().toString(),
                name = name,
                audioPath = saved.first.absolutePath,
                mimeType = saved.second
            )

            _clones.update { it + clone }
            saveClones()
            LogManager.i("VoiceCloneManager", "添加克隆音色: $name")
            return true
        } catch (e: Exception) {
            LogManager.e("VoiceCloneManager", "添加克隆音色失败", e)
            return false
        }
    }

    /**
     * 以显式 id 导入克隆音色（配置备份恢复专用）。
     *
     * 与 [addClone] 的关键差异：id 由调用方指定而非随机生成——风格配置按
     * MD5(voiceId) 存在 DataStore，换 id 会让备份里的风格配置永远对不上。
     * 同 id 已存在时覆盖旧条目（旧音频文件一并删除）。
     *
     * @return 导入是否成功
     */
    fun importClone(id: String, name: String, audioBytes: ByteArray, mimeType: String): Boolean {
        if (id.isBlank() || name.isBlank() || audioBytes.isEmpty()) return false

        try {
            // 严格限制与 addClone 一致：Base64 编码后不能超过 10MB（MiMo API 契约）
            if (base64Length(audioBytes.size) > MAX_BASE64_SIZE) {
                LogManager.e("VoiceCloneManager", "导入音频过大：Base64 编码后将超过 10MB 限制")
                return false
            }

            // 以文件头为准：备份里的 mimeType 可能是旧版本误记的扩展名推断值
            val normalizedMime = detectAudioMime(audioBytes, mimeType)

            val audioDir = File(context.filesDir, "voice_clones")
            if (!audioDir.exists() && !audioDir.mkdirs()) {
                throw java.io.IOException("无法创建目录: $audioDir")
            }
            val audioFile = File(audioDir, "${UUID.randomUUID()}.audio")
            audioFile.writeBytes(audioBytes)

            val imported = VoiceClone(
                id = id,
                name = name,
                audioPath = audioFile.absolutePath,
                mimeType = normalizedMime,
                // createdAt 用当前时间：它只影响音色库的展示排序，不值得为此破坏覆盖语义
                createdAt = System.currentTimeMillis(),
                builtIn = false
            )

            // 覆盖同 id 旧条目并删除其旧音频，防止孤儿文件残留
            val oldFile = _clones.value.find { it.id == id }?.let { File(it.audioPath) }
            _clones.update { list -> list.filter { it.id != id } + imported }
            if (oldFile != null && oldFile.exists() && oldFile.absolutePath != audioFile.absolutePath) {
                oldFile.delete()
            }
            saveClones()
            LogManager.i("VoiceCloneManager", "导入克隆音色: $name (id=$id)")
            return true
        } catch (e: Exception) {
            LogManager.e("VoiceCloneManager", "导入克隆音色失败: $name", e)
            return false
        }
    }

    fun updateClone(cloneId: String, name: String, audioUri: Uri?): Boolean {
        val clone = _clones.value.find { it.id == cloneId } ?: return false

        var audioPath = clone.audioPath
        var mimeType = clone.mimeType
        if (audioUri != null) {
            val saved = try {
                saveAudioFile(audioUri)
            } catch (e: Exception) {
                LogManager.e("VoiceCloneManager", "更换克隆音色音频失败", e)
                null
            } ?: return false

            val oldFile = File(clone.audioPath)
            if (oldFile.exists()) {
                oldFile.delete()
            }
            audioPath = saved.first.absolutePath
            mimeType = saved.second
        }

        try {
            val updated = clone.copy(
                name = name,
                audioPath = audioPath,
                mimeType = mimeType
            )
            _clones.update { list -> list.map { if (it.id == cloneId) updated else it } }
            saveClones()
            LogManager.i("VoiceCloneManager", "更新克隆音色: ${updated.name}")
            return true
        } catch (e: Exception) {
            LogManager.e("VoiceCloneManager", "更新克隆音色失败", e)
            return false
        }
    }

    /**
     * 读取 Uri 音频并保存到内部存储。
     *
     * @return Pair<File, String>，第一个为保存后的音频文件，第二个为归一化后的 MIME 类型；失败返回 null。
     */
    private fun saveAudioFile(audioUri: Uri): Pair<File, String>? {
        // 必须用 use{}：readBytes() 在「文件已被删除 / 云盘文件没下载完 / OOM」时会抛异常，
        // 手动 close() 会被跳过，导致文件描述符泄漏，攒多了会让整个 App 的文件读写全部失败。
        val bytes = context.contentResolver.openInputStream(audioUri)?.use { it.readBytes() }
            ?: return null

        // 严格限制：Base64 编码后的字符串大小不能超过 10MB
        if (base64Length(bytes.size) > MAX_BASE64_SIZE) {
            LogManager.e("VoiceCloneManager", "音频文件过大：Base64 编码后将超过 10MB 限制")
            return null
        }

        val mimeType = context.contentResolver.getType(audioUri) ?: "audio/mpeg"
        val declaredFormat = when {
            mimeType.contains("wav") -> "audio/wav"
            mimeType.contains("mp3") || mimeType.contains("mpeg") -> "audio/mpeg"
            else -> "audio/mpeg"
        }
        // 部分文件选择器会把 wav 报成 audio/mpeg（或反过来），以文件头为准
        val audioFormat = detectAudioMime(bytes, declaredFormat)

        // 保存音频文件到内部存储
        val audioDir = File(context.filesDir, "voice_clones")
        audioDir.mkdirs()
        val audioFile = File(audioDir, "${UUID.randomUUID()}.audio")
        audioFile.writeBytes(bytes)
        return audioFile to audioFormat
    }

    /**
     * 删除克隆音色（仅音频与列表项）。
     *
     * 该音色的风格配置必须一并清理，否则会按其 voiceId 的 MD5 永久残留在 DataStore 中；
     * 请改用 [VoiceRemovalCoordinator.remove] 完成「音色 + 风格」的原子删除。
     */
    fun removeClone(cloneId: String) {
        val clone = _clones.value.find { it.id == cloneId } ?: return
        val audioFile = File(clone.audioPath)
        if (audioFile.exists()) {
            audioFile.delete()
        }
        // update{} 是原子的（CAS 重试），避免「读旧值 → 算新值 → 写回」被并发写入覆盖
        _clones.update { list -> list.filter { it.id != cloneId } }
        saveClones()
        LogManager.i("VoiceCloneManager", "删除克隆音色: ${clone.name}")
    }

    fun getAudioBase64(cloneId: String): String? {
        val clone = _clones.value.find { it.id == cloneId } ?: return null
        val audioFile = File(clone.audioPath)
        if (!audioFile.exists()) return null

        return try {
            val bytes = audioFile.readBytes()
            // 防御性校验：历史数据或异常文件也可能超限，拒绝上传
            if (base64Length(bytes.size) > MAX_BASE64_SIZE) {
                LogManager.e("VoiceCloneManager", "音频文件超过 Base64 10MB 限制，拒绝上传")
                return null
            }
            val base64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            "data:${clone.mimeType};base64,$base64"
        } catch (e: Exception) {
            LogManager.e("VoiceCloneManager", "读取音频文件失败", e)
            null
        }
    }

    /** 读取克隆音色的音频原始字节（供备份导出）；音色不存在或音频文件缺失返回 null */
    fun getAudioBytes(cloneId: String): ByteArray? {
        val clone = _clones.value.find { it.id == cloneId } ?: return null
        val audioFile = File(clone.audioPath)
        if (!audioFile.exists()) return null

        return try {
            audioFile.readBytes()
        } catch (e: Exception) {
            LogManager.e("VoiceCloneManager", "读取音频文件失败: ${clone.name}", e)
            null
        }
    }

    fun getClone(cloneId: String): VoiceClone? {
        return _clones.value.find { it.id == cloneId }
    }
}
