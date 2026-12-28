package com.example.core.ai

import android.graphics.Bitmap
import org.json.JSONArray
import org.json.JSONObject

enum class AiMode(val code: String) {
    SEARCH("SEARCH"),
    ASK_PAGE("ASK_PAGE"),
    SUMMARIZE_PAGE("SUMMARIZE_PAGE"),
    EXPLAIN_PAGE("EXPLAIN_PAGE"),
    EXPLAIN_SELECTION("EXPLAIN_SELECTION"),
    COMPARE_PAGES("COMPARE_PAGES"),
    FOLLOW_UP("FOLLOW_UP");

    val requiresPageContext: Boolean
        get() = this != SEARCH && this != FOLLOW_UP
}

enum class GeminiModelOption(
    val modelId: String,
    val labelEn: String,
    val labelId: String,
    val summaryEn: String,
    val summaryId: String,
    val isOnDevice: Boolean = false
) {
    GEMINI_NANO(
        modelId = "gemini-nano-ondevice",
        labelEn = "Gemini Nano (On-Device)",
        labelId = "Gemini Nano (Di Perangkat)",
        summaryEn = "Runs offline via Android AICore with zero cloud quota. Falls back to Flash-Lite if unavailable on your device.",
        summaryId = "Berjalan offline via Android AICore (0 kuota server). Otomatis beralih ke Flash-Lite jika perangkat belum mendukung.",
        isOnDevice = true
    ),
    HYDROGEN(
        modelId = "gemini-4-hydrogen",
        labelEn = "Gemini Hydrogen (Balanced)",
        labelId = "Gemini Hydrogen (Seimbang)",
        summaryEn = "Default flagship model with fast low-latency thinking and automatic fallback.",
        summaryId = "Model utama cepat dengan penalaran rendah latensi dan failover otomatis."
    ),
    FLASH_LITE(
        modelId = "gemini-3.5-flash-lite",
        labelEn = "Gemini 3.5 Flash-Lite (Fastest)",
        labelId = "Gemini 3.5 Flash-Lite (Tercepat)",
        summaryEn = "Ultra-fast responses ideal for quick searches and summaries.",
        summaryId = "Respons sangat cepat untuk pencarian dan ringkasan instan."
    ),
    FLASH(
        modelId = "gemini-3.8-flash",
        labelEn = "Gemini 3.8 Flash",
        labelId = "Gemini 3.8 Flash",
        summaryEn = "Alternative balanced model for deeper explanations and comparisons.",
        summaryId = "Model alternatif seimbang untuk penjelasan dan perbandingan halaman."
    );

    companion object {
        fun fromModelId(id: String?): GeminiModelOption =
            entries.firstOrNull { it.modelId == id?.trim() } ?: HYDROGEN
    }
}

enum class OnDeviceNanoStatus {
    UNKNOWN,
    UNSUPPORTED_OS,
    UNAVAILABLE,
    DOWNLOADABLE,
    DOWNLOADING,
    AVAILABLE,
    ERROR
}

data class OnDeviceNanoState(
    val status: OnDeviceNanoStatus = OnDeviceNanoStatus.UNKNOWN,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val message: String = ""
)

enum class GroundingStatus(val code: String) {
    GROUNDED_VERIFIED("GROUNDED_VERIFIED"),
    UNVERIFIED_MODEL_ONLY("UNVERIFIED_MODEL_ONLY"),
    GROUNDING_UNAVAILABLE("GROUNDING_UNAVAILABLE");

    companion object {
        fun fromCode(code: String?): GroundingStatus =
            entries.firstOrNull { it.code == code?.trim() } ?: GROUNDING_UNAVAILABLE
    }
}

data class AiSource(
    val title: String,
    val url: String,
    val host: String,
    val snippet: String = ""
)

data class ExtractedPageContext(
    val title: String,
    val url: String,
    val metaDescription: String,
    val content: String,
    val selectedText: String,
    val isPrivate: Boolean,
    val truncated: Boolean = false,
    val redactionsApplied: Int = 0,
    val formattedBlock: String = ""
)

data class AiImageAttachment(
    val id: Long = System.nanoTime(),
    val mimeType: String,
    val sizeBytes: Long,
    val label: String,
    val bitmap: Bitmap
)

data class AiChatMessage(
    val id: Long = 0L,
    val role: String, // "user" | "model"
    val content: String,
    val groundingStatus: GroundingStatus = GroundingStatus.GROUNDING_UNAVAILABLE,
    val sources: List<AiSource> = emptyList(),
    val followUps: List<String> = emptyList(),
    val isError: Boolean = false,
    val isStreaming: Boolean = false,
    val modelUsed: String = "",
    val attachmentLabel: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

data class AiPolicyResult(
    val allowed: Boolean,
    val errorCode: String,
    val retryAfterMs: Long,
    val reason: String,
    val normalizedPrompt: String
)

data class PendingAiPageConsent(
    val mode: AiMode,
    val prompt: String,
    val pageContexts: List<ExtractedPageContext>
)

sealed interface AiGenerationStatus {
    data object Idle : AiGenerationStatus
    data class PreparingPage(val mode: AiMode) : AiGenerationStatus
    data object Searching : AiGenerationStatus
    data class Streaming(val modelId: String) : AiGenerationStatus
    data class Error(val message: String) : AiGenerationStatus
}

enum class AiServerQuotaStatus(val code: String) {
    NORMAL("NORMAL"),
    ON_DEVICE_LOCAL("ON_DEVICE_LOCAL"),
    GROUNDING_QUOTA_FALLBACK("GROUNDING_QUOTA_FALLBACK"),
    RATE_LIMITED_429("RATE_LIMITED_429"),
    ERROR("ERROR");

    companion object {
        fun fromCode(code: String?): AiServerQuotaStatus =
            entries.firstOrNull { it.code == code?.trim() } ?: NORMAL
    }
}

/**
 * Combines real in-app local rate-limit consumption with persisted daily/all-time device counts
 * and the latest real server quota status. Never invents server-side remaining quotas.
 */
data class AiQuotaSnapshot(
    val usedRpm: Int = 0,
    val maxRpm: Int = AiCoreEngine.MAX_REQUESTS_PER_MINUTE,
    val remainingRpm: Int = AiCoreEngine.MAX_REQUESTS_PER_MINUTE,
    val cooldownRemainingMs: Long = 0L,
    val windowResetMs: Long = 0L,
    val requestsToday: Int = 0,
    val groundedRequestsToday: Int = 0,
    val onDeviceRequestsToday: Int = 0,
    val totalRequestsAllTime: Long = 0L,
    val onDeviceTotalAllTime: Long = 0L,
    val usageDate: String = "",
    val lastServerStatus: AiServerQuotaStatus = AiServerQuotaStatus.NORMAL,
    val lastServerDetail: String = "",
    val lastServerEventMs: Long = 0L,
    val isFromRustCore: Boolean = false
)

data class AiModeUiState(
    val activeConversationId: Long? = null,
    val activeMode: AiMode = AiMode.SEARCH,
    val messages: List<AiChatMessage> = emptyList(),
    val generationStatus: AiGenerationStatus = AiGenerationStatus.Idle,
    val statusNote: String? = null,
    val pendingConsent: PendingAiPageConsent? = null,
    val attachedPageSummary: String? = null,
    val historySheetVisible: Boolean = false,
    val comparePickerVisible: Boolean = false,
    val quotaSheetVisible: Boolean = false,
    val attachmentSheetVisible: Boolean = false,
    val attachedImage: AiImageAttachment? = null,
    val quotaSnapshot: AiQuotaSnapshot = AiQuotaSnapshot(),
    val nanoState: OnDeviceNanoState = OnDeviceNanoState(),
    val isUsingRustCore: Boolean = false
) {
    val isBusy: Boolean
        get() = generationStatus is AiGenerationStatus.PreparingPage ||
            generationStatus is AiGenerationStatus.Searching ||
            generationStatus is AiGenerationStatus.Streaming
}

object AiJsonCodec {
    fun encodeSources(sources: List<AiSource>): String {
        val arr = JSONArray()
        sources.forEach { s ->
            arr.put(
                JSONObject().apply {
                    put("title", s.title)
                    put("url", s.url)
                    put("host", s.host)
                    put("snippet", s.snippet)
                }
            )
        }
        return arr.toString()
    }

    fun decodeSources(json: String?): List<AiSource> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val url = obj.optString("url").trim()
                    if (url.isEmpty()) continue
                    add(
                        AiSource(
                            title = obj.optString("title").ifBlank { obj.optString("host") },
                            url = url,
                            host = obj.optString("host"),
                            snippet = obj.optString("snippet")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun encodeFollowUps(items: List<String>): String {
        val arr = JSONArray()
        items.forEach { arr.put(it) }
        return arr.toString()
    }

    fun decodeFollowUps(json: String?): List<String> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val item = arr.optString(i).trim()
                    if (item.isNotEmpty()) add(item)
                }
            }
        }.getOrDefault(emptyList())
    }
}
