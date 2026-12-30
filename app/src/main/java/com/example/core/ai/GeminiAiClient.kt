package com.example.core.ai

import android.util.Log
import com.example.core.AppLanguage
import com.google.firebase.ai.GenerativeModel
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
import kotlinx.serialization.SerializationException
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

private const val TAG = "GeminiAiClient"
private const val PRIMARY_TIMEOUT_MS = 22_000L
private const val FALLBACK_TIMEOUT_MS = 38_000L
private const val SPEECH_TIMEOUT_MS = 25_000L
private const val AUDIO_STT_TIMEOUT_MS = 25_000L
private const val TTS_MODEL_ID = "gemini-3.1-flash-tts-preview"
private const val MAX_HISTORY_TURNS = 10
private const val MAX_HISTORY_MSG_CHARS = 1_200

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
class GeminiAiClient(
    private val webSearchProvider: suspend (String, AppLanguage) -> WebGroundingResult = { q, lang ->
        WebGroundingSearchClient.search(q, lang)
    },
    private val appCheckRefresher: suspend () -> Boolean = { false }
) : AiInferenceBackend {

    private var customStreamExecutor: (suspend (
        modelOption: GeminiModelOption,
        prompt: String,
        history: List<Content>,
        groundingEnabled: Boolean,
        groundingWasRequested: Boolean,
        groundingFallbackReason: String?,
        systemInstructionText: String,
        attachedImage: AiImageAttachment?,
        extraVerifiedSources: List<AiSource>,
        onChunk: (accumulatedText: String, modelId: String, partialSources: List<AiSource>) -> Unit
    ) -> GeminiStreamResult)? = null

    internal constructor(
        webSearchProvider: suspend (String, AppLanguage) -> WebGroundingResult,
        appCheckRefresher: suspend () -> Boolean,
        customStreamExecutor: suspend (
            modelOption: GeminiModelOption,
            prompt: String,
            history: List<Content>,
            groundingEnabled: Boolean,
            groundingWasRequested: Boolean,
            groundingFallbackReason: String?,
            systemInstructionText: String,
            attachedImage: AiImageAttachment?,
            extraVerifiedSources: List<AiSource>,
            onChunk: (accumulatedText: String, modelId: String, partialSources: List<AiSource>) -> Unit
        ) -> GeminiStreamResult
    ) : this(webSearchProvider, appCheckRefresher) {
        this.customStreamExecutor = customStreamExecutor
    }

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
        return getSharedFirebaseAi().generativeModel(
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
        if (isAppCheckFailure(e)) return false
        val chain = collectCauseChain(e)
        if (chain.any { it is RequestTimeoutException || it is QuotaExceededException || it is SocketTimeoutException }) {
            return true
        }
        val combined = combinedCauseMessages(chain).lowercase()
        if (NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(combined)) {
            return false
        }
        if (chain.any { it is ServerException }) {
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(combined) ||
                TRANSIENT_PHRASES.any { it in combined }
        }
        return isStreamDecodeOrTruncatedFailure(e) ||
            TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(combined) ||
            TRANSIENT_PHRASES.any { it in combined }
    }

    private fun isGroundingQuotaOrUnsupportedFailure(e: Throwable): Boolean {
        if (isAppCheckFailure(e)) return false
        val chain = collectCauseChain(e)
        if (chain.any { it is QuotaExceededException }) return true
        val combined = combinedCauseMessages(chain).lowercase()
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

    private fun extractCandidateSources(
        candidates: List<com.google.firebase.ai.type.Candidate>,
        into: MutableList<AiSource>
    ) {
        val groundingChunks = candidates
            .firstOrNull()
            ?.groundingMetadata
            ?.groundingChunks
            .orEmpty()
        for (gc in groundingChunks) {
            val web = gc.web ?: continue
            val uri = web.uri?.trim().orEmpty()
            if (uri.isNotEmpty()) {
                into.add(
                    AiSource(
                        title = web.title?.trim().orEmpty(),
                        url = uri,
                        host = "",
                        snippet = web.domain?.trim().orEmpty()
                    )
                )
            }
        }
    }

    private fun buildMediaContent(attachedImage: AiImageAttachment, prompt: String): Content = content {
        if (attachedImage.jpegBytes.isNotEmpty()) {
            inlineData(attachedImage.jpegBytes, attachedImage.mimeType.ifBlank { "image/jpeg" })
        } else {
            image(attachedImage.bitmap)
        }
        text(prompt)
    }

    private suspend fun executeUnary(
        model: GenerativeModel,
        modelOption: GeminiModelOption,
        prompt: String,
        history: List<Content>,
        groundingWasRequested: Boolean,
        groundingFallbackReason: String?,
        attachedImage: AiImageAttachment?,
        extraVerifiedSources: List<AiSource>,
        onChunk: (accumulatedText: String, modelId: String, partialSources: List<AiSource>) -> Unit
    ): GeminiStreamResult {
        val response = if (attachedImage != null) {
            val mediaContent = buildMediaContent(attachedImage, prompt)
            if (history.isNotEmpty()) {
                model.startChat(history = history).sendMessage(mediaContent)
            } else {
                model.generateContent(mediaContent)
            }
        } else if (history.isNotEmpty()) {
            model.startChat(history = history).sendMessage(prompt)
        } else {
            model.generateContent(prompt)
        }

        val rawSources = mutableListOf<AiSource>().apply { addAll(extraVerifiedSources) }
        extractCandidateSources(response.candidates, rawSources)
        val rawText = response.text.orEmpty()
        val (displayText, followUps) = splitAnswerAndFollowUps(rawText)
        val (groundingStatus, validatedSources) = AiCoreEngine.validateAndDedupeSources(
            rawSources = rawSources,
            groundingRequested = groundingWasRequested
        )
        if (displayText.isNotEmpty()) {
            onChunk(displayText.trim(), modelOption.modelId, validatedSources)
        }
        return GeminiStreamResult(
            text = displayText.trim(),
            groundingStatus = groundingStatus,
            sources = validatedSources,
            followUps = followUps,
            modelUsed = modelOption.modelId,
            groundingFallbackReason = groundingFallbackReason
        )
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
        extraVerifiedSources: List<AiSource> = emptyList(),
        onChunk: (accumulatedText: String, modelId: String, partialSources: List<AiSource>) -> Unit
    ): GeminiStreamResult {
        val model = buildModel(modelOption, groundingEnabled, systemInstructionText)
        val buffer = StringBuilder()
        val rawSources = mutableListOf<AiSource>().apply { addAll(extraVerifiedSources) }

        val flow = if (attachedImage != null) {
            val mediaContent = buildMediaContent(attachedImage, prompt)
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

        try {
            flow.collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                }
                extractCandidateSources(chunk.candidates, rawSources)

                if (!delta.isNullOrEmpty()) {
                    val (_, validatedPartial) = AiCoreEngine.validateAndDedupeSources(
                        rawSources = rawSources,
                        groundingRequested = groundingWasRequested
                    )
                    onChunk(buffer.toString(), modelOption.modelId, validatedPartial)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // If SSE chunk parsing truncated (e.g., JsonDecodingException: EOF on JSON input: {)
            // before delivering a full answer, cleanly fall back to unary HTTP response.
            if (isStreamDecodeOrTruncatedFailure(e) || buffer.isEmpty()) {
                if (isAppCheckFailure(e) || isGroundingQuotaOrUnsupportedFailure(e)) {
                    throw e
                }
                Log.w(TAG, "Stream aborted on ${modelOption.modelId} (${e.javaClass.simpleName}); retrying unary", e)
                return executeUnary(
                    model = model,
                    modelOption = modelOption,
                    prompt = prompt,
                    history = history,
                    groundingWasRequested = groundingWasRequested,
                    groundingFallbackReason = groundingFallbackReason,
                    attachedImage = attachedImage,
                    extraVerifiedSources = extraVerifiedSources,
                    onChunk = onChunk
                )
            }
            throw e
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

    private suspend fun runStreamingAttempt(
        modelOption: GeminiModelOption,
        prompt: String,
        history: List<Content>,
        groundingEnabled: Boolean,
        groundingWasRequested: Boolean,
        groundingFallbackReason: String?,
        systemInstructionText: String,
        attachedImage: AiImageAttachment?,
        extraVerifiedSources: List<AiSource> = emptyList(),
        onChunk: (accumulatedText: String, modelId: String, partialSources: List<AiSource>) -> Unit
    ): GeminiStreamResult {
        val override = customStreamExecutor
        if (override != null) {
            return override(
                modelOption,
                prompt,
                history,
                groundingEnabled,
                groundingWasRequested,
                groundingFallbackReason,
                systemInstructionText,
                attachedImage,
                extraVerifiedSources,
                onChunk
            )
        }
        return executeStreaming(
            modelOption = modelOption,
            prompt = prompt,
            history = history,
            groundingEnabled = groundingEnabled,
            groundingWasRequested = groundingWasRequested,
            groundingFallbackReason = groundingFallbackReason,
            systemInstructionText = systemInstructionText,
            attachedImage = attachedImage,
            extraVerifiedSources = extraVerifiedSources,
            onChunk = onChunk
        )
    }

    private suspend fun executeWithWebGroundingFallback(
        modelOption: GeminiModelOption,
        rawPrompt: String,
        history: List<Content>,
        systemInstructionText: String,
        attachedImage: AiImageAttachment?,
        language: AppLanguage,
        unavailableReason: String?,
        onChunk: (accumulatedText: String, modelId: String, partialSources: List<AiSource>) -> Unit
    ): GeminiStreamResult {
        val webResult = runCatching { webSearchProvider(rawPrompt, language) }
            .getOrDefault(WebGroundingResult(emptyList(), "", ""))
        val finalPrompt = if (webResult.sources.isNotEmpty()) {
            WebGroundingSearchClient.augmentPromptWithWebResults(rawPrompt, webResult, language)
        } else {
            rawPrompt
        }
        val fallbackNoteReason = if (webResult.sources.isNotEmpty()) {
            null
        } else {
            unavailableReason?.ifBlank { "Search grounding quota unavailable" }
                ?: "Live web grounding unavailable"
        }

        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) {
                runStreamingAttempt(
                    modelOption = modelOption,
                    prompt = finalPrompt,
                    history = history,
                    groundingEnabled = false,
                    groundingWasRequested = true,
                    groundingFallbackReason = fallbackNoteReason,
                    systemInstructionText = systemInstructionText,
                    attachedImage = attachedImage,
                    extraVerifiedSources = webResult.sources,
                    onChunk = onChunk
                )
            }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            if (modelOption == GeminiModelOption.FLASH_LITE) throw e
            Log.w(TAG, "Web-grounded fallback on ${modelOption.modelId} timed out; failing over to Flash-Lite", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isAppCheckFailure(e) || !isTransientFailure(e) || modelOption == GeminiModelOption.FLASH_LITE) {
                throw e
            }
            Log.w(TAG, "Web-grounded fallback on ${modelOption.modelId} hit transient/quota error; failing over to Flash-Lite", e)
        }

        return withTimeout(FALLBACK_TIMEOUT_MS) {
            runStreamingAttempt(
                modelOption = GeminiModelOption.FLASH_LITE,
                prompt = finalPrompt,
                history = history,
                groundingEnabled = false,
                groundingWasRequested = true,
                groundingFallbackReason = fallbackNoteReason,
                systemInstructionText = systemInstructionText,
                attachedImage = attachedImage,
                extraVerifiedSources = webResult.sources,
                onChunk = onChunk
            )
        }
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
        val lang = if ("natural Indonesian" in systemInstructionText) {
            AppLanguage.INDONESIAN
        } else {
            AppLanguage.ENGLISH
        }
        return streamAnswerInternal(
            prompt = prompt,
            chatHistory = chatHistory,
            lang = lang,
            modelOption = modelOption,
            groundingEnabled = groundingEnabled,
            systemInstructionText = systemInstructionText,
            attachedImage = attachedImage,
            allowAppCheckRefresh = true,
            onChunk = onChunk
        )
    }

    private suspend fun streamAnswerInternal(
        prompt: String,
        chatHistory: List<Content>,
        lang: AppLanguage,
        modelOption: GeminiModelOption,
        groundingEnabled: Boolean,
        systemInstructionText: String,
        attachedImage: AiImageAttachment?,
        allowAppCheckRefresh: Boolean,
        onChunk: (accumulatedText: String, modelId: String, partialSources: List<AiSource>) -> Unit
    ): GeminiStreamResult {
        try {
            // If Google Search tool already hit Spark/quota unavailability this session, skip the
            // doomed server round-trip and go straight to Raswave Live Web Grounding (with Flash-Lite failover).
            if (groundingEnabled && attachedImage == null && googleSearchQuotaUnavailable) {
                return executeWithWebGroundingFallback(
                    modelOption = modelOption,
                    rawPrompt = prompt,
                    history = chatHistory,
                    systemInstructionText = systemInstructionText,
                    attachedImage = null,
                    language = lang,
                    unavailableReason = "Google Search grounding quota unavailable",
                    onChunk = onChunk
                )
            }

            try {
                return withTimeout(PRIMARY_TIMEOUT_MS) {
                    runStreamingAttempt(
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
                if (isAppCheckFailure(e)) {
                    throw e
                }
                // If Google Search Grounding itself hits quota / free-tier limits, remember it for the
                // session and seamlessly ground via Raswave Live Web Search (failing over to Flash-Lite
                // if the primary model itself also hit quota limits).
                if (groundingEnabled && isGroundingQuotaOrUnsupportedFailure(e)) {
                    googleSearchQuotaUnavailable = true
                    Log.w(TAG, "Grounded request on ${modelOption.modelId} hit quota/grounding limit; switching to Raswave Live Web Grounding", e)
                    val safeReason = extractBestErrorDetail(e).take(140)
                    return executeWithWebGroundingFallback(
                        modelOption = modelOption,
                        rawPrompt = prompt,
                        history = chatHistory,
                        systemInstructionText = systemInstructionText,
                        attachedImage = attachedImage,
                        language = lang,
                        unavailableReason = safeReason,
                        onChunk = onChunk
                    )
                }
                if (!isTransientFailure(e) || modelOption == GeminiModelOption.FLASH_LITE) {
                    throw e
                }
                Log.w(TAG, "Primary model ${modelOption.modelId} hit transient error; failing over to Flash-Lite", e)
            }

            return if (groundingEnabled && attachedImage == null) {
                executeWithWebGroundingFallback(
                    modelOption = GeminiModelOption.FLASH_LITE,
                    rawPrompt = prompt,
                    history = chatHistory,
                    systemInstructionText = systemInstructionText,
                    attachedImage = null,
                    language = lang,
                    unavailableReason = null,
                    onChunk = onChunk
                )
            } else {
                withTimeout(FALLBACK_TIMEOUT_MS) {
                    runStreamingAttempt(
                        modelOption = GeminiModelOption.FLASH_LITE,
                        prompt = prompt,
                        history = chatHistory,
                        groundingEnabled = false,
                        groundingWasRequested = groundingEnabled,
                        groundingFallbackReason = null,
                        systemInstructionText = systemInstructionText,
                        attachedImage = attachedImage,
                        onChunk = onChunk
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (allowAppCheckRefresh && isAppCheckFailure(e)) {
                Log.w(TAG, "App Check token rejected on ${modelOption.modelId}; forcing single token refresh and retrying same model", e)
                val refreshed = runCatching { appCheckRefresher() }.getOrDefault(false)
                if (refreshed) {
                    return streamAnswerInternal(
                        prompt = prompt,
                        chatHistory = chatHistory,
                        lang = lang,
                        modelOption = modelOption,
                        groundingEnabled = groundingEnabled,
                        systemInstructionText = systemInstructionText,
                        attachedImage = attachedImage,
                        allowAppCheckRefresh = false,
                        onChunk = onChunk
                    )
                }
            }
            throw e
        }
    }

    companion object {
        const val FOLLOWUPS_MARKER = "<<<FOLLOWUPS>>>"

        @Volatile
        internal var googleSearchQuotaUnavailable: Boolean = false

        internal fun resetGroundingCacheForTests() {
            googleSearchQuotaUnavailable = false
        }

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
            return pairs.takeLast(MAX_HISTORY_TURNS)
        }

        fun buildChatHistory(history: List<AiChatMessage>): List<Content> =
            buildPairedHistoryMessages(history).map { msg ->
                val compact = if (msg.content.length > MAX_HISTORY_MSG_CHARS) {
                    msg.content.take(MAX_HISTORY_MSG_CHARS) + "..."
                } else {
                    msg.content
                }
                content(role = msg.role) { text(compact) }
            }

        internal fun collectCauseChain(e: Throwable): List<Throwable> =
            generateSequence(e) { it.cause }.take(8).toList()

        internal fun combinedCauseMessages(chain: List<Throwable>): String =
            chain.joinToString(" | ") { t ->
                "${t.javaClass.simpleName}: ${t.localizedMessage ?: t.message.orEmpty()}"
            }

        internal fun isStreamDecodeOrTruncatedFailure(e: Throwable): Boolean {
            val chain = collectCauseChain(e)
            if (chain.any { it is SerializationException || it is EOFException }) {
                return true
            }
            val msg = combinedCauseMessages(chain).lowercase()
            return "jsondecodingexception" in msg ||
                "had 'eof'" in msg ||
                "unexpected end" in msg ||
                "json input" in msg ||
                "end of input" in msg
        }

        internal fun isAppCheckFailure(e: Throwable): Boolean {
            if (e is AppCheckTokenUnavailableException) return true
            val chain = collectCauseChain(e)
            if (chain.any { it is AppCheckTokenUnavailableException }) return true
            val combined = combinedCauseMessages(chain).lowercase()
            return "app check" in combined ||
                "appcheck" in combined ||
                ("403" in combined && ("token" in combined || "attestation" in combined))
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
                "firebasenetworkexception" in msg ||
                "network error" in msg ||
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
        suspend fun synthesizeSpeech(
            text: String,
            language: AppLanguage,
            onAppCheckRefresh: suspend () -> Boolean = { false }
        ): ByteArray = withContext(Dispatchers.IO) {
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

            suspend fun callOnce(): ByteArray {
                val model = getSharedFirebaseAi().generativeModel(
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
                return audioPart.inlineData
            }

            try {
                callOnce()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isAppCheckFailure(e) && runCatching { onAppCheckRefresh() }.getOrDefault(false)) {
                    callOnce()
                } else {
                    throw e
                }
            }
        }

        /**
         * Transcribes recorded AAC/M4A voice input via Firebase AI Logic Gemini multimodal audio.
         */
        suspend fun transcribeAudio(
            audioBytes: ByteArray,
            mimeType: String = "audio/mp4",
            language: AppLanguage,
            onAppCheckRefresh: suspend () -> Boolean = { false }
        ): String = withContext(Dispatchers.IO) {
            require(audioBytes.isNotEmpty()) { "Empty audio bytes" }
            val instruction = if (language == AppLanguage.INDONESIAN) {
                "Transkripsikan ucapan pada audio ini secara akurat menjadi teks biasa sesuai bahasa yang diucapkan, tanpa komentar tambahan atau tanda kutip."
            } else {
                "Transcribe the speech in this audio accurately as plain text in the spoken language, with no extra commentary or quotes."
            }
            val prompt = content {
                inlineData(audioBytes, mimeType)
                text(instruction)
            }

            suspend fun callOnce(): String {
                val model = getSharedFirebaseAi().generativeModel(
                    modelName = GeminiModelOption.FLASH_LITE.modelId,
                    generationConfig = generationConfig {
                        temperature = 0.0f
                        maxOutputTokens = 512
                        thinkingConfig = thinkingConfig {
                            thinkingLevel = ThinkingLevel.MINIMAL
                        }
                    }
                )
                val response = withTimeout(AUDIO_STT_TIMEOUT_MS) {
                    model.generateContent(prompt)
                }
                return response.text.orEmpty().trim()
            }

            try {
                callOnce()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isAppCheckFailure(e) && runCatching { onAppCheckRefresh() }.getOrDefault(false)) {
                    callOnce()
                } else {
                    throw e
                }
            }
        }
    }
}
