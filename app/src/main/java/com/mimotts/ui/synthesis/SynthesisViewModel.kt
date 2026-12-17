package com.mimotts.ui.synthesis

import android.app.Application
import android.media.MediaPlayer
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.mimotts.MiMoTTSApplication
import com.mimotts.core.ConfigManager
import com.mimotts.core.LogManager
import com.mimotts.core.MiMoApiClient
import com.mimotts.core.StyleResolver
import com.mimotts.core.SynthesisException
import com.mimotts.core.TtsSynthesizer
import com.mimotts.core.VoiceCloneManager
import com.mimotts.core.VoiceDisplayNameResolver
import com.mimotts.data.VoiceClone
import com.mimotts.data.VoiceItem
import com.mimotts.data.presetVoices
import com.mimotts.text.CommonText
import com.mimotts.text.SynthesisText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * 合成页面 ViewModel：管理合成状态、播放控制、下载逻辑。
 * Composable 只读状态并触发事件，不持有 MediaPlayer 等 Android 资源。
 */
class SynthesisViewModel(
    application: Application,
    private val ttsSynthesizer: TtsSynthesizer
) : AndroidViewModel(application) {

    private val configManager = (application as MiMoTTSApplication).configManager
    private val perVoiceStyle = (application as MiMoTTSApplication).perVoiceStyleManager
    private val voiceCloneManager = VoiceCloneManager.getInstance(application)

    // ---- UI 状态 ----

    private val _text = MutableStateFlow("")
    val text: StateFlow<String> = _text.asStateFlow()

    private val _selectedMode = MutableStateFlow(SynthesisMode.PRESET)
    val selectedMode: StateFlow<SynthesisMode> = _selectedMode.asStateFlow()

    private val _selectedVoiceIndex = MutableStateFlow(0)
    val selectedVoiceIndex: StateFlow<Int> = _selectedVoiceIndex.asStateFlow()

    private val _selectedCloneIndex = MutableStateFlow(0)
    val selectedCloneIndex: StateFlow<Int> = _selectedCloneIndex.asStateFlow()

    private val _voiceDesignText = MutableStateFlow("")
    val voiceDesignText: StateFlow<String> = _voiceDesignText.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _isSynthesizing = MutableStateFlow(false)
    val isSynthesizing: StateFlow<Boolean> = _isSynthesizing.asStateFlow()

    private val _hasSynthesized = MutableStateFlow(false)
    val hasSynthesized: StateFlow<Boolean> = _hasSynthesized.asStateFlow()

    private val _playbackProgress = MutableStateFlow(0f)
    val playbackProgress: StateFlow<Float> = _playbackProgress.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _warningMessage = MutableStateFlow<String?>(null)
    val warningMessage: StateFlow<String?> = _warningMessage.asStateFlow()

    val cloneVoices: StateFlow<List<VoiceClone>> = voiceCloneManager.clones
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val voices: List<VoiceItem> = presetVoices

    private var mediaPlayer: MediaPlayer? = null
    private var audioFilePath: String? = null

    init {
        viewModelScope.launch {
            val lastUsed = withContext(Dispatchers.IO) {
                configManager.synthesisLastUsedPresetVoice.first()
            }
            val index = voices.indexOfFirst { it.id == lastUsed }.takeIf { it >= 0 } ?: 0
            _selectedVoiceIndex.value = index
        }
    }

    fun updateText(value: String) { _text.value = value }
    fun updateMode(mode: SynthesisMode) { _selectedMode.value = mode }
    fun updateVoiceIndex(index: Int) { _selectedVoiceIndex.value = index }
    fun updateCloneIndex(index: Int) { _selectedCloneIndex.value = index }
    fun updateVoiceDesignText(text: String) { _voiceDesignText.value = text }
    fun clearError() { _errorMessage.value = null }
    fun clearWarning() { _warningMessage.value = null }

    fun getCurrentVoiceName(): String = resolveCurrentVoiceName(
        mode = _selectedMode.value,
        voices = voices,
        voiceIndex = _selectedVoiceIndex.value,
        cloneVoices = cloneVoices.value,
        cloneIndex = _selectedCloneIndex.value,
        voiceDesignText = _voiceDesignText.value,
        cloneLookup = { voiceCloneManager.getClone(it) }
    )

    fun synthesizeAndPlay(onNeedSetApiKey: () -> Unit) {
        if (_isSynthesizing.value) return
        if (_text.value.isBlank()) {
            _errorMessage.value = SynthesisText.textRequired
            return
        }

        val validationError = when (_selectedMode.value) {
            SynthesisMode.VOICE_DESIGN -> if (_voiceDesignText.value.isBlank()) SynthesisText.voiceDesignRequired else null
            SynthesisMode.VOICE_CLONE -> if (cloneVoices.value.getOrElse(_selectedCloneIndex.value) { null } == null) SynthesisText.cloneRequired else null
            else -> null
        }
        if (validationError != null) {
            _errorMessage.value = validationError
            return
        }

        _isSynthesizing.value = true
        LogManager.i("Synthesis", "开始合成: mode=${_selectedMode.value}, voice=${getCurrentVoiceName()}, textLen=${_text.value.length}")

        viewModelScope.launch {
            try {
                // 应用内合成与 HTTP 请求共用同一套风格规则（此处来源为「应用内」）
                val decision = resolveStyleDecision()

                decision.scopeWarning?.let { LogManager.w("Synthesis", it) }
                if (decision.rejectedReason != null) {
                    _errorMessage.value = decision.rejectedReason
                    return@launch
                }

                val audioData = withContext(Dispatchers.IO) {
                    when (_selectedMode.value) {
                        SynthesisMode.PRESET -> {
                            val voice = voices[_selectedVoiceIndex.value]
                            ttsSynthesizer.synthesize(
                                text = decision.text,
                                voice = voice.id,
                                styleInstruction = decision.styleInstruction
                            ).also {
                                configManager.setSynthesisLastUsedPresetVoice(voice.id)
                            }
                        }
                        SynthesisMode.VOICE_DESIGN -> {
                            ttsSynthesizer.synthesizeWithVoiceDesign(decision.text, _voiceDesignText.value)
                        }
                        SynthesisMode.VOICE_CLONE -> {
                            val clone = cloneVoices.value.getOrElse(_selectedCloneIndex.value) { null }
                                ?: throw SynthesisException.UnknownError(SynthesisText.cloneRequired)
                            ttsSynthesizer.synthesizeWithClone(decision.text, clone.id, decision.styleInstruction)
                        }
                    }
                }

                val context = getApplication<Application>()
                val tempFile = File(context.cacheDir, "tts_output.mp3")
                FileOutputStream(tempFile).use { it.write(audioData) }

                mediaPlayer?.release()
                mediaPlayer = MediaPlayer().apply {
                    setDataSource(tempFile.absolutePath)
                    prepare()
                    start()
                    setOnCompletionListener {
                        _isPlaying.value = false
                        _playbackProgress.value = 1f
                    }
                }
                _isPlaying.value = true
                _hasSynthesized.value = true
                audioFilePath = tempFile.absolutePath
                LogManager.i("Synthesis", "音频合成并播放成功: size=${audioData.size} bytes")

                // 检查是否有耗时警告
                if (ttsSynthesizer is MiMoApiClient) {
                    val warning = ttsSynthesizer.slowResponseWarning.value
                    if (warning != null) {
                        _warningMessage.value = warning
                        ttsSynthesizer.clearSlowResponseWarning()
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                LogManager.d("Synthesis", "合成已取消")
            } catch (e: SynthesisException) {
                LogManager.e("Synthesis", "合成失败: ${e.message}")
                if (e.isApiKeyError) {
                    onNeedSetApiKey()
                }
                _errorMessage.value = e.message
            } catch (e: Exception) {
                _errorMessage.value = SynthesisText.synthesizeFailed(e.message ?: CommonText.unknownError)
                LogManager.e("Synthesis", "合成异常", e)
            } finally {
                _isSynthesizing.value = false
            }
        }
    }

    /**
     * 解析本次应用内合成的风格决策。
     *
     * 文字设计音色没有固定 voiceId，不参与风格控制；其余音色按各自的风格配置生效。
     * 与 HTTP 朗读路径共用 [StyleResolver]，只是来源为 [StyleResolver.StyleSource.APP]。
     */
    private suspend fun resolveStyleDecision(): StyleResolver.Decision {
        val voiceId = resolveStyleVoiceId(
            mode = _selectedMode.value,
            voices = voices,
            voiceIndex = _selectedVoiceIndex.value,
            cloneVoices = cloneVoices.value,
            cloneIndex = _selectedCloneIndex.value,
        )

        return StyleResolver.resolveForVoice(
            text = _text.value,
            voiceId = voiceId,
            styleControlEnabled = configManager.styleControlEnabled.first(),
            source = StyleResolver.StyleSource.APP,
            perVoiceStyle = perVoiceStyle,
        )
    }

    fun togglePlayback() {
        val mp = mediaPlayer ?: return
        if (_isPlaying.value) {
            mp.pause()
            _isPlaying.value = false
        } else {
            if (_playbackProgress.value >= 1f) {
                mp.seekTo(0)
                _playbackProgress.value = 0f
            }
            mp.start()
            _isPlaying.value = true
        }
    }

    fun seekTo(progress: Float) {
        _playbackProgress.value = progress
        val mp = mediaPlayer
        if (mp != null && mp.duration > 0) {
            mp.seekTo((progress * mp.duration).toInt())
        }
    }

    fun downloadAudio() {
        val srcPath = audioFilePath ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val srcFile = File(srcPath)
                    if (!srcFile.exists()) return@withContext
                    val context = getApplication<Application>()
                    val displayName = "mimo_tts_${System.currentTimeMillis()}.mp3"

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val values = android.content.ContentValues().apply {
                            put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                            put(MediaStore.Downloads.MIME_TYPE, "audio/mpeg")
                            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                        }
                        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        uri?.let {
                            context.contentResolver.openOutputStream(it)?.use { out ->
                                srcFile.inputStream().use { input -> input.copyTo(out) }
                            }
                        }
                    } else {
                        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                        srcFile.copyTo(File(downloadsDir, displayName), overwrite = true)
                    }
                }
            } catch (e: Exception) {
                _errorMessage.value = SynthesisText.downloadFailed(e.message)
                LogManager.e("Synthesis", "下载失败", e)
            }
        }
    }

    fun updatePlaybackProgress() {
        val mp = mediaPlayer
        if (mp != null && mp.isPlaying) {
            _playbackProgress.value = computePlaybackProgress(mp.currentPosition, mp.duration)
        }
    }

    fun getCurrentPosition(): Int = mediaPlayer?.currentPosition ?: 0
    fun getDuration(): Int = mediaPlayer?.duration ?: 0

    override fun onCleared() {
        super.onCleared()
        mediaPlayer?.release()
        mediaPlayer = null
    }

    companion object {
        fun factory(application: Application, ttsSynthesizer: TtsSynthesizer): ViewModelProvider.Factory {
            return object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return SynthesisViewModel(application, ttsSynthesizer) as T
                }
            }
        }
    }
}

/**
 * 解析当前参与风格控制的音色 ID（纯函数，便于单测）。
 *
 * 文字设计音色没有固定音色 ID，不参与风格控制，返回 null。
 */
internal fun resolveStyleVoiceId(
    mode: SynthesisMode,
    voices: List<VoiceItem>,
    voiceIndex: Int,
    cloneVoices: List<VoiceClone>,
    cloneIndex: Int,
): String? = when (mode) {
    SynthesisMode.PRESET -> voices.getOrNull(voiceIndex)?.id
    SynthesisMode.VOICE_CLONE -> cloneVoices.getOrNull(cloneIndex)?.id
    SynthesisMode.VOICE_DESIGN -> null
}

/**
 * 解析当前选中音色的显示名（纯函数，便于单测）。
 *
 * [SynthesisViewModel.getCurrentVoiceName] 只负责把 ViewModel 状态喂进来。
 *
 * @param cloneLookup 按 ID 查克隆音色，查不到时显示名回退为原始 ID
 */
internal fun resolveCurrentVoiceName(
    mode: SynthesisMode,
    voices: List<VoiceItem>,
    voiceIndex: Int,
    cloneVoices: List<VoiceClone>,
    cloneIndex: Int,
    voiceDesignText: String,
    cloneLookup: (String) -> VoiceClone? = { null }
): String = when (mode) {
    SynthesisMode.PRESET -> {
        val voiceId = voices.getOrElse(voiceIndex) { voices.first() }.id
        VoiceDisplayNameResolver.resolve(voiceId)
    }
    SynthesisMode.VOICE_CLONE -> {
        val cloneId = cloneVoices.getOrElse(cloneIndex) { null }?.id
        if (cloneId != null) {
            VoiceDisplayNameResolver.resolve(cloneId, cloneLookup)
        } else {
            SynthesisText.voiceNameUnknown
        }
    }
    SynthesisMode.VOICE_DESIGN -> voiceDesignText.ifBlank { SynthesisText.modeVoiceDesign }
}

/**
 * 换算播放进度（纯函数，便于单测）。
 *
 * 结果始终落在 0..1：时长未知（MediaPlayer 返回 -1）或为 0 时返回 0，
 * 播放位置越界时截断，避免把负数或 NaN 交给 Slider。
 */
internal fun computePlaybackProgress(currentPositionMs: Int, durationMs: Int): Float {
    if (durationMs <= 0) return 0f
    return (currentPositionMs.coerceAtLeast(0).toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
}
