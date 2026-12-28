package com.example.core.ai

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.Tool
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout

private const val TAG = "GeminiAiClient"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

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
    "deadline exceeded"
)

data class GeminiStreamResult(
    val text: String,
    val groundingStatus: GroundingStatus,
    val sources: List<AiSource>,
    val followUps: List<String>,
    val modelUsed: String,
    val groundingFallbackReason: String? = null,
    val isOnDevice: Boolean = false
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
 * Firebase AI Logic (Gemini + App Check) streaming client.
 * Requires NO client-side API key, supports Google Search Grounding metadata extraction,
 * explicit ThinkingLevel tuning, cooperative cancellation, and split-timeout failover.
 */
class GeminiAiClient : AiInferenceBackend {

    private fun thinkingLevelFor(modelOption: GeminiModelOption): ThinkingLevel = when (modelOption) {
        // gemini-4-hydrogen and gemini-3.8-flash reject MINIMAL with HTTP 400.
        GeminiModelOption.HYDROGEN -> ThinkingLevel.LOW
        GeminiModelOption.FLASH -> ThinkingLevel.LOW
        GeminiModelOption.FLASH_LITE -> ThinkingLevel.MINIMAL
        GeminiModelOption.GEMINI_NANO -> ThinkingLevel.MINIMAL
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

    private fun isTransientFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val msg = e.message.orEmpty().lowercase()
            if ("app check" in msg || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(msg)) return false
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(msg) ||
                TRANSIENT_PHRASES.any { it in msg }
        }
        return false
    }

    private fun isGroundingQuotaOrUnsupportedFailure(e: Exception): Boolean {
        if (e is QuotaExceededException) return true
        val msg = e.message.orEmpty().lowercase()
        if ("app check" in msg) return false
        return "429" in msg ||
            "quota" in msg ||
            "resource_exhausted" in msg ||
            "resource exhausted" in msg ||
            "billing" in msg ||
            "grounding" in msg ||
            "google_search" in msg ||
            "google search" in msg ||
            "search retrieval" in msg
    }

    private fun buildChatHistory(history: List<AiChatMessage>): List<Content> =
        history
            .filter { !it.isError && it.content.isNotBlank() && (it.role == "user" || it.role == "model") }
            .takeLast(16)
            .map { msg ->
                content(role = msg.role) { text(msg.content) }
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
                image(attachedImage.bitmap)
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
                val safeReason = e.message?.take(140)?.trim().orEmpty()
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
    }
}
