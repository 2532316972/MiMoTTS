package com.mimotts.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 纯字节级 WAV 解析器。
 *
 * 支持标准 RIFF/WAVE 格式，遍历 chunk 查找 `fmt ` 与 `data` chunk，
 * 提供采样率、声道数读取以及 PCM16LE 数据提取。
 */
object WavDecoder {

    private const val RIFF = "RIFF"
    private const val WAVE = "WAVE"
    private const val CHUNK_FMT = "fmt "
    private const val CHUNK_DATA = "data"

    /**
     * 从 [wavBytes] 中提取 PCM16LE 数据。
     *
     * @return data chunk 中的原始字节；解析失败返回空数组
     */
    fun decodePcm16(wavBytes: ByteArray): ByteArray {
        return findChunk(wavBytes, CHUNK_DATA)?.second ?: ByteArray(0)
    }

    /**
     * 读取 [wavBytes] 中的采样率。
     *
     * @return 采样率；解析失败返回 0
     */
    fun getSampleRate(wavBytes: ByteArray): Int {
        val fmt = findChunk(wavBytes, CHUNK_FMT)?.second ?: return 0
        // fmt chunk 内 offset 4 起是 4 字节采样率，至少要 8 字节才读得到
        if (fmt.size < 8) return 0
        return ByteBuffer.wrap(fmt).order(ByteOrder.LITTLE_ENDIAN).getInt(4)
    }

    /**
     * 读取 [wavBytes] 中的声道数。
     *
     * @return 声道数；解析失败返回 0
     */
    fun getChannels(wavBytes: ByteArray): Int {
        val fmt = findChunk(wavBytes, CHUNK_FMT)?.second ?: return 0
        // fmt chunk 内 offset 2 起是 2 字节声道数，至少要 4 字节才读得到
        if (fmt.size < 4) return 0
        return ByteBuffer.wrap(fmt).order(ByteOrder.LITTLE_ENDIAN).getShort(2).toInt()
    }

    /**
     * 遍历 RIFF/WAVE 中的 chunk，返回第一个匹配 [chunkId] 的 chunk。
     *
     * @return Pair(chunk 头之后的数据长度, chunk 数据)
     */
    private fun findChunk(wavBytes: ByteArray, chunkId: String): Pair<Int, ByteArray>? {
        if (wavBytes.size < 12) return null
        if (!matches(wavBytes, 0, RIFF)) return null
        if (!matches(wavBytes, 8, WAVE)) return null

        var offset = 12
        val buffer = ByteBuffer.wrap(wavBytes).order(ByteOrder.LITTLE_ENDIAN)

        while (offset + 8 <= wavBytes.size) {
            val id = String(wavBytes, offset, 4, Charsets.US_ASCII)
            val size = buffer.getInt(offset + 4)
            val dataStart = offset + 8
            // 畸形/流式 WAV 的 size 可能是负数或 0xFFFFFFFF（未知长度）：越界时不能继续
            // 往后算 offset，否则 dataEnd 溢出成负数、下一轮 offset 变负，
            // 随后的 String(bytes, offset, 4) 会抛 StringIndexOutOfBounds
            if (size < 0) return null
            val dataEnd = dataStart.toLong() + size.toLong()
            if (dataEnd > wavBytes.size) return null

            if (id == chunkId) {
                return Pair(size, wavBytes.copyOfRange(dataStart, dataEnd.toInt()))
            }

            offset = dataEnd.toInt()
            if (size and 1 == 1) offset += 1 // 奇数长度补_padding byte
        }

        return null
    }

    private fun matches(bytes: ByteArray, offset: Int, text: String): Boolean {
        val textBytes = text.toByteArray(Charsets.US_ASCII)
        if (offset + textBytes.size > bytes.size) return false
        for (i in textBytes.indices) {
            if (bytes[offset + i] != textBytes[i]) return false
        }
        return true
    }
}
