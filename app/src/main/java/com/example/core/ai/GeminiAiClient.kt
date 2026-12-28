package com.example.core.ai

import android.util.Log
import com.example.core.AppLanguage
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.SpeechConfig
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.Tool
import com.google.firebase.ai.type.Voice
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

private const val TAG = "GeminiAiClient"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val SPEECH_TIMEOUT_MS = 25_000L
private const val AUDIO_STT_TIMEOUT_MS = 25_000L
private const val TTS_MODEL_ID = "gemini-3.1-flash-tts-preview"

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
    "timed out",
    "timeout"
)

data class GeminiStreamResult(
    val text: String,
    val groundingStatus: GroundingStatus,
    val sources: List<AiSource>,
    val followUps: List<String>,
    val modelUsed: String,
    val groundingFallbackReason: String? = null
)

interface AiInferenceBackend {
    suspend fun streamAnswer(
        prompt: String,
        history: List<AiChatMessage>,
        modelOption: GeminiModelOption,
        groundingEnabled: Boolean,
        systemInstructionText: String,
        attachedImage: AiImageAttachment? = null,
        onChunk: (accumulatedText: String, modelId: String, partialSources: List<AiSource>) -> Unit
    ): GeminiStreamResult
}

/**
 * Firebase AI Logic (Gemini + App Check) streaming & multimodal client.
 * Requires NO client-side API key, supports Google Search Grounding metadata extraction,
 * Vision inline JPEG payloads, Audio Speech-to-Text, Gemini TTS audio synthesis,
 * explicit ThinkingLevel tuning, cooperative cancellation, and split-timeout failover.
 */
class GeminiAiClient : AiInferenceBackend {

    private fun thinkingLevelFor(modelOption: GeminiModelOption): ThinkingLevel = when (modelOption) {
        // gemini-4-hydrogen and gemini-3.8-flash reject MINIMAL with HTTP 400.
        GeminiModelOption.HYDROGEN -> ThinkingLevel.LOW
        GeminiModelOption.FLASH -> ThinkingLevel.LOW
        GeminiModelOption.FLASH_LITE -> ThinkingLevel.MINIMAL
    }

    private fun buildModel(
        modelOption: GeminiModelOption,
        groundingEnabled: Boolean,
        systemInstructionText: String
    ): GenerativeModel {
        val sysContent = content { text(systemInstructionText) }
        val toolsList = if (groundingEnabled) listOf(Tool.googleSearch()) else null
        return Firebase.ai.generativeModel(
            modelName = modelOption.modelId,
            generationConfig = generationConfig {
                temperature = 0.4f
                maxOutputTokens = 4096
                thinkingConfig = thinkingConfig {
                    thinkingLevel = thinkingLevelFor(modelOption)
                }
            },
            tools = toolsList,
            systemInstruction = sysContent
        )
    }

    private fun isTransientFailure(e: Throwable): Boolean {
        val chain = collectCauseChain(e)
        if (chain.any { it is RequestTimeoutException || it is QuotaExceededException || it is SocketTimeoutException }) {
            return true
        }
        val combined = combinedCauseMessages(chain).lowercase()
        if ("app check" in combined || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(combined)) {
            return false
        }
        if (chain.any { it is ServerException }) {
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(combined) ||
                TRANSIENT_PHRASES.any { it in combined }
        }
        return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(combined) ||
            TRANSIENT_PHRASES.any { it in combined }
    }

    private fun isGroundingQuotaOrUnsupportedFailure(e: Throwable): Boolean {
        val chain = collectCauseChain(e)
        if (chain.any { it is QuotaExceededException }) return true
        val combined = combinedCauseMessages(chain).lowercase()
        if ("app check" in combined) return false
        return "429" in combined ||
            "quota" in combined ||
            "resource_exhausted" in combined ||
            "resource exhausted" in combined ||
            "billing" in combined ||
            "grounding" in combined ||
            "google_search" in combined ||
            "google search" in combined ||
            "search retrieval" in combined
    }

    private suspend fun executeStreaming(
        modelOption: GeminiModelOption,
        prompt: String,
        history: List<Content>,
        groundingEnabled: Boolean,
        groundingWasRequested: Boolean,
        groundingFallbackReason: String?,
        systemInstructionText: String,
        attachedImage: AiImageAttachment?,
        onChunk: (accumulatedText: String, modelId: String, partialSources: List<AiSource>) -> Unit
    ): GeminiStreamResult {
        val model = buildModel(modelOption, groundingEnabled, systemInstructionText)
        val buffer = StringBuilder()
        val rawSources = mutableListOf<AiSource>()

        val flow = if (attachedImage != null) {
            val mediaContent = content {
                if (attachedImage.jpegBytes.isNotEmpty()) {
                    inlineData(attachedImage.jpegBytes, attachedImage.mimeType.ifBlank { "image/jpeg" })
                } else {
                    image(attachedImage.bitmap)
                }
                text(prompt)
            }
            if (history.isNotEmpty()) {
                model.startChat(history = history).sendMessageStream(mediaContent)
            } else {
                model.generateContentStream(mediaContent)
            }
        } else if (history.isNotEmpty()) {
            model.startChat(history = history).sendMessageStream(prompt)
        } else {
            model.generateContentStream(prompt)
        }

        flow.collect { chunk ->
            val delta = chunk.text
            if (!delta.isNullOrEmpty()) {
                buffer.append(delta)
            }

            // Extract real Google Search Grounding citations only when actually returned by API.
            val groundingChunks = chunk.candidates
                .firstOrNull()
                ?.groundingMetadata
                ?.groundingChunks
                .orEmpty()
            for (gc in groundingChunks) {
                val web = gc.web ?: continue
                val uri = web.uri?.trim().orEmpty()
                if (uri.isNotEmpty()) {
                    rawSources.add(
                        AiSource(
                            title = web.title?.trim().orEmpty(),
                            url = uri,
                            host = "",
                            snippet = web.domain?.trim().orEmpty()
                        )
                    )
                }
            }

            if (!delta.isNullOrEmpty()) {
                val (_, validatedPartial) = AiCoreEngine.validateAndDedupeSources(
                    rawSources = rawSources,
                    groundingRequested = groundingWasRequested
                )
                onChunk(buffer.toString(), modelOption.modelId, validatedPartial)
            }
        }

        val (displayText, followUps) = splitAnswerAndFollowUps(buffer.toString())
        val (groundingStatus, validatedSources) = AiCoreEngine.validateAndDedupeSources(
            rawSources = rawSources,
            groundingRequested = groundingWasRequested
        )
        return GeminiStreamResult(
            text = displayText.trim(),
            groundingStatus = groundingStatus,
            sources = validatedSources,
            followUps = followUps,
            modelUsed = modelOption.modelId,
            groundingFallbackReason = groundingFallbackReason
        )
    }

    override suspend fun streamAnswer(
        prompt: String,
        history: List<AiChatMessage>,
        modelOption: GeminiModelOption,
        groundingEnabled: Boolean,
        systemInstructionText: String,
        attachedImage: AiImageAttachment?,
        onChunk: (accumulatedText: String, modelId: String, partialSources: List<AiSource>) -> Unit
    ): GeminiStreamResult {
        val chatHistory = buildChatHistory(history)
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) {
                executeStreaming(
                    modelOption = modelOption,
                    prompt = prompt,
                    history = chatHistory,
                    groundingEnabled = groundingEnabled,
                    groundingWasRequested = groundingEnabled,
                    groundingFallbackReason = null,
                    systemInstructionText = systemInstructionText,
                    attachedImage = attachedImage,
                    onChunk = onChunk
                )
            }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            if (modelOption == GeminiModelOption.FLASH_LITE) throw e
            Log.w(TAG, "Primary model ${modelOption.modelId} timed out; failing over to Flash-Lite", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // If Google Search Grounding itself hits quota / free-tier limits, retry cleanly without
            // the search tool on the same model and report the result honestly as unverified.
            if (groundingEnabled && isGroundingQuotaOrUnsupportedFailure(e)) {
                Log.w(TAG, "Grounded request on ${modelOption.modelId} hit quota/grounding limit; retrying without Google Search tool", e)
                val safeReason = extractBestErrorDetail(e).take(140)
                return withTimeout(FALLBACK_TIMEOUT_MS) {
                    executeStreaming(
                        modelOption = modelOption,
                        prompt = prompt,
                        history = chatHistory,
                        groundingEnabled = false,
                        groundingWasRequested = true,
                        groundingFallbackReason = safeReason.ifEmpty { "Search grounding quota reached" },
                        systemInstructionText = systemInstructionText,
                        attachedImage = attachedImage,
                        onChunk = onChunk
                    )
                }
            }
            if (!isTransientFailure(e) || modelOption == GeminiModelOption.FLASH_LITE) {
                throw e
            }
            Log.w(TAG, "Primary model ${modelOption.modelId} hit transient error; failing over to Flash-Lite", e)
        }

        return withTimeout(FALLBACK_TIMEOUT_MS) {
            executeStreaming(
                modelOption = GeminiModelOption.FLASH_LITE,
                prompt = prompt,
                history = chatHistory,
                groundingEnabled = groundingEnabled,
                groundingWasRequested = groundingEnabled,
                groundingFallbackReason = null,
                systemInstructionText = systemInstructionText,
                attachedImage = attachedImage,
                onChunk = onChunk
            )
        }
    }

    companion object {
        const val FOLLOWUPS_MARKER = "<<<FOLLOWUPS>>>"

        fun splitAnswerAndFollowUps(rawText: String): Pair<String, List<String>> {
            val idx = rawText.indexOf(FOLLOWUPS_MARKER)
            if (idx < 0) return rawText.trim() to emptyList()
            val body = rawText.substring(0, idx).trim()
            val trailing = rawText.substring(idx + FOLLOWUPS_MARKER.length).trim()
            val followUps = AiCoreEngine.parseFollowUps(trailing, maxItems = 3)
            return body to followUps
        }

        /**
         * Selects strictly alternating (user, non-error model) turn pairs so a failed turn
         * never leaves an unpaired trailing "user" message that breaks subsequent chat turns.
         */
        internal fun buildPairedHistoryMessages(history: List<AiChatMessage>): List<AiChatMessage> {
            val pairs = mutableListOf<AiChatMessage>()
            var pendingUser: AiChatMessage? = null
            for (msg in history) {
                when (msg.role) {
                    "user" -> {
                        if (!msg.isError && msg.content.isNotBlank()) {
                            pendingUser = msg
                        }
                    }
                    "model" -> {
                        val user = pendingUser
                        pendingUser = null
                        if (user != null && !msg.isError && !msg.isStreaming && msg.content.isNotBlank()) {
                            pairs.add(user)
                            pairs.add(msg)
                        }
                    }
                }
            }
            return pairs.takeLast(16)
        }

        fun buildChatHistory(history: List<AiChatMessage>): List<Content> =
            buildPairedHistoryMessages(history).map { msg ->
                content(role = msg.role) { text(msg.content) }
            }

        internal fun collectCauseChain(e: Throwable): List<Throwable> =
            generateSequence(e) { it.cause }.take(8).toList()

        internal fun combinedCauseMessages(chain: List<Throwable>): String =
            chain.joinToString(" | ") { t ->
                "${t.javaClass.simpleName}: ${t.localizedMessage ?: t.message.orEmpty()}"
            }

        internal fun isNetworkFailure(e: Throwable): Boolean {
            val chain = collectCauseChain(e)
            if (chain.any {
                    it is UnknownHostException ||
                        it is ConnectException ||
                        it is SocketException ||
                        it is SocketTimeoutException ||
                        it is IOException
                }
            ) {
                // Distinguish generic IOException wrapping non-network JSON/HTTP errors
                val msg = combinedCauseMessages(chain).lowercase()
                if (chain.any {
                        it is UnknownHostException ||
                            it is ConnectException ||
                            it is SocketException ||
                            it is SocketTimeoutException
                    } ||
                    "unable to resolve host" in msg ||
                    "failed to connect" in msg ||
                    "network is unreachable" in msg ||
                    "no address associated" in msg ||
                    "connection reset" in msg ||
                    "software caused connection abort" in msg ||
                    "unresolved" in msg
                ) {
                    return true
                }
            }
            val msg = combinedCauseMessages(chain).lowercase()
            return "unable to resolve host" in msg ||
                "failed to connect" in msg ||
                "network unavailable" in msg ||
                "network is unreachable" in msg ||
                "internet connection" in msg
        }

        internal fun extractBestErrorDetail(e: Throwable): String {
            val chain = collectCauseChain(e)
            val specific = chain.asReversed().firstOrNull { t ->
                val m = (t.localizedMessage ?: t.message).orEmpty().trim()
                m.isNotBlank() && !m.equals("Something unexpected happened.", ignoreCase = true)
            }
            if (specific != null) {
                val msg = (specific.localizedMessage ?: specific.message).orEmpty().trim()
                return "${specific.javaClass.simpleName}: $msg"
            }
            val root = chain.lastOrNull() ?: e
            val fallbackMsg = (root.localizedMessage ?: root.message).orEmpty().trim()
            return if (fallbackMsg.isNotBlank()) {
                "${root.javaClass.simpleName}: $fallbackMsg"
            } else {
                root.javaClass.simpleName
            }
        }

        /**
         * Synthesizes spoken WAV audio (24kHz mono 16-bit PCM) via Firebase AI Logic Gemini TTS
         * when Android's local TextToSpeech engine is unavailable or fails on OEM ROMs.
         */
        @OptIn(PublicPreviewAPI::class)
        suspend fun synthesizeSpeech(text: String, language: AppLanguage): ByteArray = withContext(Dispatchers.IO) {
            val spokenText = text.trim().take(1_600)
            require(spokenText.isNotEmpty()) { "Empty TTS text" }
            val langCode = if (language == AppLanguage.INDONESIAN) "id-ID" else "en-US"
            val config = generationConfig {
                responseModalities = listOf(ResponseModality.AUDIO)
                speechConfig = SpeechConfig(
                    voice = Voice("Kore"),
                    languageCode = langCode
                )
            }

            val model = Firebase.ai.generativeModel(
                modelName = TTS_MODEL_ID,
                generationConfig = config
            )
            val response = withTimeout(SPEECH_TIMEOUT_MS) {
                model.generateContent(spokenText)
            }
            val audioPart = response.candidates
                .firstOrNull()
                ?.content
                ?.parts
                ?.filterIsInstance<InlineDataPart>()
                ?.firstOrNull()
                ?: throw IllegalStateException("Gemini TTS returned no inline audio part")
            audioPart.inlineData
        }

        /**
         * Transcribes recorded AAC/M4A voice input via Firebase AI Logic Gemini multimodal audio.
         */
        suspend fun transcribeAudio(
            audioBytes: ByteArray,
            mimeType: String = "audio/mp4",
            language: AppLanguage
        ): String = withContext(Dispatchers.IO) {
            require(audioBytes.isNotEmpty()) { "Empty audio bytes" }
            val model = Firebase.ai.generativeModel(
                modelName = GeminiModelOption.FLASH_LITE.modelId,
                generationConfig = generationConfig {
                    temperature = 0.0f
                    maxOutputTokens = 512
                    thinkingConfig = thinkingConfig {
                        thinkingLevel = ThinkingLevel.MINIMAL
                    }
                }
            )
            val instruction = if (language == AppLanguage.INDONESIAN) {
                "Transkripsikan ucapan pada audio ini secara akurat menjadi teks biasa sesuai bahasa yang diucapkan, tanpa komentar tambahan atau tanda kutip."
            } else {
                "Transcribe the speech in this audio accurately as plain text in the spoken language, with no extra commentary or quotes."
            }
            val prompt = content {
                inlineData(audioBytes, mimeType)
                text(instruction)
            }
            val response = withTimeout(AUDIO_STT_TIMEOUT_MS) {
                model.generateContent(prompt)
            }
            response.text.orEmpty().trim()
        }
    }
}
