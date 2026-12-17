package com.mimotts.service

import com.mimotts.core.LogManager
import com.mimotts.core.SilentAudioGenerator
import com.mimotts.core.UpdateCheckResult
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayInputStream

/**
 * NanoHTTPD adapter：监听端口，分发 /api/tts 与 /api/tts-prefetch 请求。
 * 从 TtsForegroundService 内部类提取为独立 module。
 */
class TtsNanoHttpd(
    port: Int,
    private val ttsRequestHandler: TtsRequestHandler,
    private val prefetchRequestHandler: PrefetchRequestHandler,
    private val silentGenerator: SilentAudioGenerator,
    private val getUpdateCheckResult: () -> UpdateCheckResult?,
    private val onForceUpdate: () -> Unit,
) : NanoHTTPD(port) {

    override fun serve(session: IHTTPSession): Response {
        if (session.uri != "/api/tts" && session.uri != "/api/tts-prefetch") {
            LogManager.d("TtsServer", "未知路径: ${session.uri}")
            return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Not Found")
        }
        return try {
            if (session.uri == "/api/tts-prefetch") servePrefetch(session) else serveTts(session)
        } catch (e: kotlinx.coroutines.CancellationException) {
            // 取消不是失败：原样抛出
            LogManager.d("TtsServer", "请求已取消")
            throw e
        } catch (e: Exception) {
            LogManager.e("TtsServer", "请求处理异常，返回静音", e)
            silentMp3Response()
        }
    }

    private fun silentMp3Response(): Response {
        val silentMp3 = silentGenerator.generateSilentMp3()
        return newFixedLengthResponse(
            Response.Status.OK,
            "audio/mpeg",
            ByteArrayInputStream(silentMp3),
            silentMp3.size.toLong()
        )
    }

    private fun mp3Response(mp3: ByteArray): Response =
        newFixedLengthResponse(
            Response.Status.OK,
            "audio/mpeg",
            ByteArrayInputStream(mp3),
            mp3.size.toLong()
        )

    private fun servePrefetch(session: IHTTPSession): Response {
        getUpdateCheckResult()?.let { result ->
            if (result.forceUpdate) {
                LogManager.w("TtsServer", "版本过低，拒绝预制端点请求: current=${result.currentVersion}, required=${result.version}")
                onForceUpdate()
                return silentMp3Response()
            }
        }

        val params = session.parms
        val text = extractTextParam(params)
        // 与实时引擎同源：speed={{speakSpeed}}（预制段落原速落盘，此处本地变速）
        val speed = params["speed"]?.toIntOrNull() ?: 10

        val mp3 = runBlocking { prefetchRequestHandler.handle(text, speed) }
        return mp3Response(mp3)
    }

    private fun serveTts(session: IHTTPSession): Response {
        getUpdateCheckResult()?.let { result ->
            if (result.forceUpdate) {
                LogManager.w("TtsServer", "版本过低，拒绝TTS请求: current=${result.currentVersion}, required=${result.version}")
                onForceUpdate()
                return silentMp3Response()
            }
        }

        val params = session.parms
        val text = extractTextParam(params)
        val voice = params["voice"]?.takeIf { it.isNotBlank() } ?: ""
        val speed = params["speed"]?.toIntOrNull() ?: 10

        val result = runBlocking {
            ttsRequestHandler.handle(
                TtsRequestHandler.TtsRequest(text = text, voice = voice, speed = speed)
            )
        }

        return when (result) {
            is TtsRequestHandler.TtsResult.Ok -> mp3Response(result.mp3)
            is TtsRequestHandler.TtsResult.BadRequest -> newFixedLengthResponse(
                Response.Status.BAD_REQUEST,
                "text/plain",
                result.reason
            )
        }
    }
}

/**
 * 从请求参数中提取 TTS 文本。
 * 只取原始值，绝不做二次 URL 解码。
 */
internal fun extractTextParam(params: Map<String, String>): String = params["text"] ?: ""
