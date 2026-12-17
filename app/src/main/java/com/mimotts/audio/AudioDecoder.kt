package com.mimotts.audio

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 通用音频解码器。
 *
 * 使用 [MediaExtractor] + [MediaCodec] 将系统支持的任意音频格式（MP3/AAC/FLAC/OGG/M4A/WAV 等）
 * 解码为 PCM16LE，并重采样到 24kHz / mono，与 TTS 流水线及 [BackgroundAudioPlayer] 一致。
 *
 * 重采样采用线性插值，质量足够背景音用途；声道合并取平均值。
 */
object AudioDecoder {
    private const val TAG = "AudioDecoder"
    // 与 TTS 全链路采样率一致（AudioConverter.SAMPLE_RATE，24 kHz）
    private const val TARGET_SAMPLE_RATE = 24000
    private const val TARGET_CHANNELS = 1

    /** 可配置的日志接口，测试时可替换为 fake */
    var logger: AudioLogger = AudioLogger.default()

    /** 支持导入的音频扩展名（小写，不含点）。 */
    val SUPPORTED_EXTENSIONS = setOf("mp3", "wav", "aac", "m4a", "flac", "ogg", "opus", "wma", "amr", "3gp")

    /** 判断文件名是否为支持的音频格式。 */
    fun isSupported(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return ext in SUPPORTED_EXTENSIONS
    }

    /**
     * 快速校验文件是否包含可播放的音频轨道。
     *
     * 仅解析文件头（MediaExtractor 读取 track 信息），不解码，
     * 用于导入时的轻量校验，耗时与文件时长无关。
     *
     * @param filePath 文件绝对路径
     * @return true 表示存在平台可识别的音频轨道
     */
    fun hasAudioTrack(filePath: String): Boolean {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(filePath)
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) return true
            }
            false
        } catch (e: Exception) {
            logger.w(TAG, "校验音频轨道失败: $filePath: ${e.message}")
            false
        } finally {
            try { extractor.release() } catch (_: Exception) {}
        }
    }

    /**
     * 解码音频文件为 PCM16LE 字节（24kHz / mono）。
     *
     * @param filePath 文件绝对路径
     * @return PCM16LE 字节；失败返回空 ByteArray
     */
    fun decodeToPcm16(filePath: String): ByteArray {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        return try {
            extractor.setDataSource(filePath)
            val audioTrackIndex = findAudioTrack(extractor) ?: run {
                logger.w(TAG, "未找到音频轨道: $filePath")
                return ByteArray(0)
            }
            extractor.selectTrack(audioTrackIndex)
            val inputFormat = extractor.getTrackFormat(audioTrackIndex)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME) ?: run {
                logger.w(TAG, "无法获取 MIME: $filePath")
                return ByteArray(0)
            }

            decoder = MediaCodec.createDecoderByType(mime)
            decoder.configure(inputFormat, null, null, 0)
            decoder.start()
            val decodeStartedAt = System.currentTimeMillis()

            val pcmChunks = ArrayList<ShortArray>(1024)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var outputSampleRate = TARGET_SAMPLE_RATE
            var outputChannels = TARGET_CHANNELS

            while (!outputDone) {
                var progressed = false
                // 先把输入队列喂满：旧实现每轮只喂一帧再等 10ms 输出，真机解码一首 3 分半的
                // MP3 要 25 秒；批量投喂后解码器可以连续工作
                if (!inputDone) {
                    while (true) {
                        val inputBufferIndex = decoder.dequeueInputBuffer(0)
                        if (inputBufferIndex < 0) break
                        val inputBuffer = decoder.getInputBuffer(inputBufferIndex)!!
                        val sampleSize = extractor.readSampleData(inputBuffer, 0)
                        if (sampleSize < 0) {
                            decoder.queueInputBuffer(
                                inputBufferIndex, 0, 0, 0,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                            break
                        }
                        decoder.queueInputBuffer(inputBufferIndex, 0, sampleSize, extractor.sampleTime, 0)
                        extractor.advance()
                        progressed = true
                    }
                }

                // 再排空所有已就绪的输出；本轮已喂过数据就不等待，避免每帧白等 10ms。
                // 输入队列已满（没有可喂的帧）时才真正阻塞等输出——同步模式下一帧一等地
                // 轮询会把解码拖成 10ms/帧，真机上一首 3 分半的 MP3 要十几秒
                while (true) {
                    val outputBufferIndex = decoder.dequeueOutputBuffer(info, if (progressed) 0 else 5_000)
                    if (outputBufferIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val fmt = decoder.outputFormat
                        try { outputSampleRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) } catch (_: Exception) {}
                        try { outputChannels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) } catch (_: Exception) {}
                        progressed = true
                    } else if (outputBufferIndex >= 0) {
                        val outputBuffer = decoder.getOutputBuffer(outputBufferIndex)
                        if (outputBuffer != null && info.size > 0) {
                            val samples = readPcm16Shorts(outputBuffer, info.offset, info.size)
                            if (samples.isNotEmpty()) pcmChunks.add(samples)
                        }
                        decoder.releaseOutputBuffer(outputBufferIndex, false)
                        progressed = true
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            outputDone = true
                            break
                        }
                    } else {
                        break
                    }
                }
            }

            // 合并所有 chunk
            val decodeCostMs = System.currentTimeMillis() - decodeStartedAt
            val totalLen = pcmChunks.sumOf { it.size }
            val allSamples = ShortArray(totalLen)
            var pos = 0
            for (chunk in pcmChunks) {
                System.arraycopy(chunk, 0, allSamples, pos, chunk.size)
                pos += chunk.size
            }

            logger.d(TAG, "解码完成: $filePath, raw=${allSamples.size} samples, ${outputSampleRate}Hz/${outputChannels}ch, 解码=${decodeCostMs}ms")

            // 重采样到 24kHz mono
            val mono = mergeChannels(allSamples, outputChannels)
            val resampled = linearResample(mono, outputSampleRate, TARGET_SAMPLE_RATE)
            val result = shortsToBytes(resampled)
            result
        } catch (e: Exception) {
            logger.e(TAG, "解码失败: $filePath: ${e.message}", e)
            ByteArray(0)
        } finally {
            try { decoder?.stop() } catch (_: Exception) {}
            try { decoder?.release() } catch (_: Exception) {}
            try { extractor.release() } catch (_: Exception) {}
        }
    }

    private fun findAudioTrack(extractor: MediaExtractor): Int? {
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) return i
        }
        return null
    }

    /** 从 ByteBuffer 读取 PCM16LE 为 ShortArray。 */
    private fun readPcm16Shorts(buffer: ByteBuffer, offset: Int, size: Int): ShortArray {
        val sampleCount = size / 2
        if (sampleCount <= 0) return ShortArray(0)
        val samples = ShortArray(sampleCount)
        buffer.position(offset)
        buffer.order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until sampleCount) {
            samples[i] = buffer.short
        }
        return samples
    }

    /** 合并多声道为 mono（取平均值）。 */
    private fun mergeChannels(samples: ShortArray, channels: Int): ShortArray {
        if (channels <= 1) return samples
        val outLen = samples.size / channels
        val out = ShortArray(outLen)
        for (i in 0 until outLen) {
            var sum = 0
            for (c in 0 until channels) {
                sum += samples[i * channels + c]
            }
            out[i] = (sum / channels).toShort()
        }
        return out
    }

    /** 线性插值重采样。 */
    private fun linearResample(samples: ShortArray, srcRate: Int, dstRate: Int): ShortArray {
        if (srcRate == dstRate || samples.isEmpty()) return samples
        val ratio = dstRate.toDouble() / srcRate
        val outLen = (samples.size * ratio).toInt().coerceAtLeast(1)
        val out = ShortArray(outLen)
        for (i in 0 until outLen) {
            val srcPos = i / ratio
            val idx = srcPos.toInt()
            val frac = srcPos - idx
            if (idx + 1 < samples.size) {
                out[i] = ((samples[idx] * (1.0 - frac)) + (samples[idx + 1] * frac)).toInt().toShort()
            } else {
                out[i] = samples.getOrElse(idx) { 0 }
            }
        }
        return out
    }

    /** ShortArray → PCM16LE ByteArray。 */
    private fun shortsToBytes(samples: ShortArray): ByteArray {
        val bytes = ByteArray(samples.size * 2)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(samples)
        return bytes
    }
}
