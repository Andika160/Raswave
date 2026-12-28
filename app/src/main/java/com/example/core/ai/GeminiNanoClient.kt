package com.example.core.ai

import android.os.Build
import android.util.Log
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf

private const val NANO_TAG = "GeminiNanoClient"
private const val NANO_MAX_PROMPT_CHARS = 4_800
private const val NANO_MAX_HISTORY_TURNS = 4

interface OnDeviceNanoEngine {
    suspend fun checkStatus(): OnDeviceNanoState
    fun downloadModel(): Flow<OnDeviceNanoState>
    suspend fun streamAnswer(
        prompt: String,
        history: List<AiChatMessage>,
        systemInstructionText: String,
        onChunk: (accumulatedText: String, modelId: String, partialSources: List<AiSource>) -> Unit
    ): GeminiStreamResult
    fun close() {}
}

/**
 * On-device Gemini Nano client backed by Google ML Kit GenAI Prompt API (Android AICore).
 * Zero cloud quota, zero API key, fully offline when downloaded on supported API 26+ devices.
 * On API 24-25 or unsupported devices, cleanly reports UNSUPPORTED_OS / UNAVAILABLE so the
 * controller can transparently fall back to cloud Gemini Flash-Lite.
 */
class MlKitGeminiNanoClient : OnDeviceNanoEngine {

    private var cachedClient: GenerativeModel? = null

    private fun getOrCreateClient(): GenerativeModel? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        return cachedClient ?: runCatching {
            Generation.getClient().also { cachedClient = it }
        }.onFailure { err ->
            Log.w(NANO_TAG, "Gemini Nano client unavailable on this device", err)
        }.getOrNull()
    }

    override suspend fun checkStatus(): OnDeviceNanoState {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return OnDeviceNanoState(
                status = OnDeviceNanoStatus.UNSUPPORTED_OS,
                message = "Requires Android 8.0 (API 26) or newer"
            )
        }
        val client = getOrCreateClient()
            ?: return OnDeviceNanoState(
                status = OnDeviceNanoStatus.UNAVAILABLE,
                message = "Android AICore is not available on this device"
            )

        return try {
            when (client.checkStatus()) {
                FeatureStatus.AVAILABLE -> OnDeviceNanoState(status = OnDeviceNanoStatus.AVAILABLE)
                FeatureStatus.DOWNLOADABLE -> OnDeviceNanoState(status = OnDeviceNanoStatus.DOWNLOADABLE)
                FeatureStatus.DOWNLOADING -> OnDeviceNanoState(status = OnDeviceNanoStatus.DOWNLOADING)
                else -> OnDeviceNanoState(
                    status = OnDeviceNanoStatus.UNAVAILABLE,
                    message = "Gemini Nano is not supported on this hardware"
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(NANO_TAG, "Failed to query Gemini Nano status", e)
            OnDeviceNanoState(
                status = OnDeviceNanoStatus.UNAVAILABLE,
                message = e.localizedMessage?.take(120).orEmpty()
            )
        }
    }

    override fun downloadModel(): Flow<OnDeviceNanoState> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return flowOf(
                OnDeviceNanoState(
                    status = OnDeviceNanoStatus.UNSUPPORTED_OS,
                    message = "Requires Android 8.0 (API 26) or newer"
                )
            )
        }
        val client = getOrCreateClient()
            ?: return flowOf(
                OnDeviceNanoState(
                    status = OnDeviceNanoStatus.UNAVAILABLE,
                    message = "Android AICore is not available on this device"
                )
            )

        return flow {
            var totalBytes = 0L
            emit(OnDeviceNanoState(status = OnDeviceNanoStatus.DOWNLOADING))
            client.download()
                .catch { e ->
                    if (e is CancellationException) throw e
                    Log.e(NANO_TAG, "Gemini Nano download failed", e)
                    emit(
                        OnDeviceNanoState(
                            status = OnDeviceNanoStatus.ERROR,
                            message = e.localizedMessage?.take(120).orEmpty()
                        )
                    )
                }
                .collect { st ->
                    when (st) {
                        is DownloadStatus.DownloadStarted -> {
                            totalBytes = st.bytesToDownload
                            emit(
                                OnDeviceNanoState(
                                    status = OnDeviceNanoStatus.DOWNLOADING,
                                    downloadedBytes = 0L,
                                    totalBytes = totalBytes
                                )
                            )
                        }
                        is DownloadStatus.DownloadProgress -> {
                            emit(
                                OnDeviceNanoState(
                                    status = OnDeviceNanoStatus.DOWNLOADING,
                                    downloadedBytes = st.totalBytesDownloaded,
                                    totalBytes = totalBytes
                                )
                            )
                        }
                        is DownloadStatus.DownloadCompleted -> {
                            emit(
                                OnDeviceNanoState(
                                    status = OnDeviceNanoStatus.AVAILABLE,
                                    downloadedBytes = totalBytes,
                                    totalBytes = totalBytes
                                )
                            )
                        }
                        is DownloadStatus.DownloadFailed -> {
                            emit(
                                OnDeviceNanoState(
                                    status = OnDeviceNanoStatus.ERROR,
                                    message = st.e.localizedMessage?.take(120).orEmpty()
                                )
                            )
                        }
                    }
                }
        }
    }

    override suspend fun streamAnswer(
        prompt: String,
        history: List<AiChatMessage>,
        systemInstructionText: String,
        onChunk: (accumulatedText: String, modelId: String, partialSources: List<AiSource>) -> Unit
    ): GeminiStreamResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            throw IllegalStateException("Gemini Nano requires Android 8.0 (API 26) or newer.")
        }
        val client = getOrCreateClient()
            ?: throw IllegalStateException("Gemini Nano is unavailable on this device.")

        val compactPrompt = buildCompactPrompt(
            prompt = prompt,
            history = history,
            systemInstructionText = systemInstructionText
        )
        val buffer = StringBuilder()
        client.generateContentStream(compactPrompt).collect { response ->
            val delta = response.candidates.firstOrNull()?.text.orEmpty()
            if (delta.isNotEmpty()) {
                buffer.append(delta)
                onChunk(buffer.toString(), GeminiModelOption.GEMINI_NANO.modelId, emptyList())
            }
        }

        val (displayText, followUps) = GeminiAiClient.splitAnswerAndFollowUps(buffer.toString())
        return GeminiStreamResult(
            text = displayText.trim(),
            groundingStatus = GroundingStatus.GROUNDING_UNAVAILABLE,
            sources = emptyList(),
            followUps = followUps,
            modelUsed = GeminiModelOption.GEMINI_NANO.modelId,
            isOnDevice = true
        )
    }

    override fun close() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { cachedClient?.close() }
        }
        cachedClient = null
    }

    companion object {
        /**
         * Formats a concise single-string prompt respecting Gemini Nano's smaller on-device
         * context window so summaries and quick answers stay fast and low-memory.
         */
        fun buildCompactPrompt(
            prompt: String,
            history: List<AiChatMessage>,
            systemInstructionText: String
        ): String {
            val sb = StringBuilder()
            val sysTrimmed = systemInstructionText.trim().take(600)
            if (sysTrimmed.isNotEmpty()) {
                sb.appendLine(sysTrimmed)
                sb.appendLine()
            }
            val recent = history
                .filter { !it.isError && it.content.isNotBlank() && (it.role == "user" || it.role == "model") }
                .takeLast(NANO_MAX_HISTORY_TURNS)
            if (recent.isNotEmpty()) {
                sb.appendLine("Conversation context:")
                recent.forEach { msg ->
                    val speaker = if (msg.role == "user") "User" else "Assistant"
                    sb.appendLine("$speaker: ${msg.content.trim().take(400)}")
                }
                sb.appendLine()
            }
            val remaining = (NANO_MAX_PROMPT_CHARS - sb.length).coerceAtLeast(500)
            val safePrompt = if (prompt.length > remaining) {
                prompt.take(remaining)
            } else {
                prompt
            }
            sb.appendLine("User: $safePrompt")
            sb.append("Assistant:")
            return sb.toString()
        }
    }
}
