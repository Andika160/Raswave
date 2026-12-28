package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.AppLanguage
import com.example.core.BrowserDatabase
import com.example.core.BrowserSettings
import com.example.core.TabItem
import android.graphics.Bitmap
import com.example.core.ai.AiChatMessage
import com.example.core.ai.AiCoreEngine
import com.example.core.ai.AiGenerationStatus
import com.example.core.ai.AiImageAttachment
import com.example.core.ai.AiImagePrepareResult
import com.example.core.ai.AiInferenceBackend
import com.example.core.ai.AiMediaHelper
import java.io.File
import java.io.FileOutputStream
import com.example.core.ai.AiMode
import com.example.core.ai.AiModeController
import com.example.core.ai.AiServerQuotaStatus
import com.example.core.ai.AiSource
import com.example.core.ai.AiUsageStore
import com.example.core.ai.ExtractedPageContext
import com.example.core.ai.GeminiAiClient
import com.example.core.ai.GeminiModelOption
import com.example.core.ai.GeminiStreamResult
import com.example.core.ai.GroundingStatus
import com.example.core.ai.MlKitGeminiNanoClient
import com.example.core.ai.OnDeviceNanoEngine
import com.example.core.ai.OnDeviceNanoState
import com.example.core.ai.OnDeviceNanoStatus
import com.example.core.ai.PageContextExtractor
import com.example.core.ai.PersistedAiUsage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AiModeTest {

    private lateinit var db: BrowserDatabase
    private lateinit var testScope: CoroutineScope

    @Before
    fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, BrowserDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        AiCoreEngine.resetRateLimitForTests()
    }

    @After
    fun tearDown() {
        testScope.cancel()
        db.close()
    }

    @Test
    fun `policy blocks empty prompt, long prompt, disallowed model, private tab, missing consent, and rate limit`() {
        val empty = AiCoreEngine.evaluateRequestPolicy(
            prompt = "   \u0000\u0007  ",
            mode = AiMode.SEARCH,
            modelId = "gemini-4-hydrogen",
            isPrivateTab = false,
            includesPageContext = false,
            userConsentedPageSend = false,
            nowMs = 10_000L
        )
        assertFalse(empty.allowed)
        assertEquals("EMPTY_PROMPT", empty.errorCode)

        val tooLong = AiCoreEngine.evaluateRequestPolicy(
            prompt = "a".repeat(AiCoreEngine.MAX_PROMPT_CHARS + 1),
            mode = AiMode.SEARCH,
            modelId = "gemini-4-hydrogen",
            isPrivateTab = false,
            includesPageContext = false,
            userConsentedPageSend = false,
            nowMs = 10_000L
        )
        assertFalse(tooLong.allowed)
        assertEquals("PROMPT_TOO_LONG", tooLong.errorCode)

        val badModel = AiCoreEngine.evaluateRequestPolicy(
            prompt = "hello",
            mode = AiMode.SEARCH,
            modelId = "gemini-1.5-pro",
            isPrivateTab = false,
            includesPageContext = false,
            userConsentedPageSend = false,
            nowMs = 10_000L
        )
        assertFalse(badModel.allowed)
        assertEquals("MODEL_NOT_ALLOWED", badModel.errorCode)

        val priv = AiCoreEngine.evaluateRequestPolicy(
            prompt = "summarize",
            mode = AiMode.SUMMARIZE_PAGE,
            modelId = "gemini-4-hydrogen",
            isPrivateTab = true,
            includesPageContext = true,
            userConsentedPageSend = true,
            nowMs = 10_000L
        )
        assertFalse(priv.allowed)
        assertEquals("PRIVATE_TAB_BLOCKED", priv.errorCode)

        val noConsent = AiCoreEngine.evaluateRequestPolicy(
            prompt = "summarize",
            mode = AiMode.SUMMARIZE_PAGE,
            modelId = "gemini-4-hydrogen",
            isPrivateTab = false,
            includesPageContext = true,
            userConsentedPageSend = false,
            nowMs = 10_000L
        )
        assertFalse(noConsent.allowed)
        assertEquals("CONSENT_REQUIRED", noConsent.errorCode)

        val firstOk = AiCoreEngine.evaluateRequestPolicy(
            prompt = "Explain DoH",
            mode = AiMode.SEARCH,
            modelId = "gemini-4-hydrogen",
            isPrivateTab = false,
            includesPageContext = false,
            userConsentedPageSend = false,
            nowMs = 10_000L
        )
        assertTrue(firstOk.allowed)

        val tooSoon = AiCoreEngine.evaluateRequestPolicy(
            prompt = "Second query",
            mode = AiMode.SEARCH,
            modelId = "gemini-4-hydrogen",
            isPrivateTab = false,
            includesPageContext = false,
            userConsentedPageSend = false,
            nowMs = 10_300L
        )
        assertFalse(tooSoon.allowed)
        assertEquals("RATE_LIMITED", tooSoon.errorCode)
        assertTrue(tooSoon.retryAfterMs > 0L)
    }

    @Test
    fun `sanitizer strips scripts, redacts secrets, sanitizes URL query params, and wraps untrusted delimiters`() {
        val rawHtml = """
            <html><head><style>.a{color:red}</style></head>
            <body><script>alert('xss')</script>
            <h1>News</h1><p>Contact user@example.com with Bearer secret_token_1234567890</p>
            <p>Cookie: sid=abcdef1234567890</p>
            <p>password: mySuperSecretPassword</p>
            </body></html>
        """.trimIndent()
        val ctx = AiCoreEngine.sanitizePageContext(
            title = "Test Page",
            url = "https://example.com/post?token=abc&utm_source=x&page=2",
            metaDescription = "Summary",
            content = rawHtml,
            selectedText = "",
            isPrivate = false
        )
        assertFalse(ctx.isPrivate)
        assertFalse(ctx.content.contains("alert("))
        assertFalse(ctx.content.contains("color:red"))
        assertFalse(ctx.content.contains("user@example.com"))
        assertFalse(ctx.content.contains("secret_token_1234567890"))
        assertFalse(ctx.content.contains("mySuperSecretPassword"))
        assertFalse(ctx.url.contains("token="))
        assertFalse(ctx.url.contains("utm_source="))
        assertTrue(ctx.url.contains("page=2"))
        assertTrue(ctx.redactionsApplied >= 3)
        assertTrue(ctx.formattedBlock.contains("<untrusted_webpage_data>"))
        assertTrue(ctx.formattedBlock.contains("</untrusted_webpage_data>"))
    }

    @Test
    fun `response parser validates public https urls, blocks local and dangerous schemes, dedupes, and detects unverified grounding`() {
        assertNull(AiCoreEngine.validateSourceUrl("javascript:alert(1)"))
        assertNull(AiCoreEngine.validateSourceUrl("data:text/html,hi"))
        assertNull(AiCoreEngine.validateSourceUrl("file:///etc/passwd"))
        assertNull(AiCoreEngine.validateSourceUrl("http://localhost:8080/secret"))
        assertNull(AiCoreEngine.validateSourceUrl("http://127.0.0.1/admin"))
        assertNull(AiCoreEngine.validateSourceUrl("http://192.168.1.1/router"))
        assertNull(AiCoreEngine.validateSourceUrl("https://user:pass@example.com"))
        assertNotNull(AiCoreEngine.validateSourceUrl("https://developer.android.com/jetpack"))

        val (statusVerified, deduped) = AiCoreEngine.validateAndDedupeSources(
            rawSources = listOf(
                AiSource("Android Docs", "https://developer.android.com/jetpack", "", "developer.android.com"),
                AiSource("Android Docs Dup", "https://developer.android.com/jetpack", "", "developer.android.com"),
                AiSource("Evil", "javascript:alert(1)", "", "evil"),
                AiSource("Local", "http://127.0.0.1/api", "", "127.0.0.1")
            ),
            groundingRequested = true
        )
        assertEquals(GroundingStatus.GROUNDED_VERIFIED, statusVerified)
        assertEquals(1, deduped.size)

        val (statusMissing, emptySources) = AiCoreEngine.validateAndDedupeSources(
            rawSources = emptyList(),
            groundingRequested = true
        )
        assertEquals(GroundingStatus.UNVERIFIED_MODEL_ONLY, statusMissing)
        assertTrue(emptySources.isEmpty())

        val (statusOff, offSources) = AiCoreEngine.validateAndDedupeSources(
            rawSources = emptyList(),
            groundingRequested = false
        )
        assertEquals(GroundingStatus.GROUNDING_UNAVAILABLE, statusOff)
        assertTrue(offSources.isEmpty())
    }

    @Test
    fun `splitAnswerAndFollowUps extracts clean body and up to 3 suggestions`() {
        val raw = """
            Rust offers zero-cost abstractions and predictable latency.
            <<<FOLLOWUPS>>>
            - How does JNI overhead compare?
            - When should Kotlin stay in charge?
            3. How big is the native .so?
            - Extra item ignored
        """.trimIndent()
        val (body, followUps) = GeminiAiClient.splitAnswerAndFollowUps(raw)
        assertEquals("Rust offers zero-cost abstractions and predictable latency.", body)
        assertEquals(3, followUps.size)
        assertEquals("How does JNI overhead compare?", followUps[0])
    }

    @Test
    fun `page context extractor unwraps Android evaluateJavascript json, blocks private, and truncates huge content`() {
        val huge = "x".repeat(AiCoreEngine.MAX_PAGE_CONTEXT_CHARS + 500)
        val innerJson = org.json.JSONObject().apply {
            put("title", "Long Article")
            put("url", "https://example.org/news")
            put("meta", "Desc")
            put("content", huge)
            put("selected", "key snippet")
        }.toString()
        val quoted = org.json.JSONObject.quote(innerJson)

        val parsed = PageContextExtractor.parseAndSanitizeRawJsResult(
            rawEvalResult = quoted,
            fallbackTitle = "Fallback",
            fallbackUrl = "https://fallback.example",
            isPrivate = false
        )
        assertEquals("Long Article", parsed.title)
        assertTrue(parsed.truncated)
        assertTrue(parsed.content.length <= AiCoreEngine.MAX_PAGE_CONTEXT_CHARS)

        val blocked = PageContextExtractor.parseAndSanitizeRawJsResult(
            rawEvalResult = quoted,
            fallbackTitle = "Secret",
            fallbackUrl = "https://secret.example",
            isPrivate = true
        )
        assertTrue(blocked.isPrivate)
        assertTrue(blocked.content.isEmpty())
    }

    @Test
    fun `controller streams answer, persists history, restores, deletes, and handles missing grounding`() = runBlocking {
        val fakeBackend = object : AiInferenceBackend {
            override suspend fun streamAnswer(
                prompt: String,
                history: List<AiChatMessage>,
                modelOption: GeminiModelOption,
                groundingEnabled: Boolean,
                systemInstructionText: String,
                attachedImage: AiImageAttachment?,
                onChunk: (String, String, List<AiSource>) -> Unit
            ): GeminiStreamResult {
                onChunk("Hello ", modelOption.modelId, emptyList())
                onChunk("Hello Raswave", modelOption.modelId, emptyList())
                return GeminiStreamResult(
                    text = "Hello Raswave",
                    groundingStatus = GroundingStatus.UNVERIFIED_MODEL_ONLY,
                    sources = emptyList(),
                    followUps = listOf("Tell me more?"),
                    modelUsed = modelOption.modelId
                )
            }
        }

        val controller = AiModeController(
            scope = testScope,
            dao = db.aiConversationDao(),
            inferenceBackend = fakeBackend,
            settingsProvider = { BrowserSettings(language = AppLanguage.ENGLISH, aiSaveHistoryEnabled = true) },
            pageExtractor = { tab -> ExtractedPageContext(tab.title, tab.url, "", "Article text", "", tab.isPrivate) }
        )

        controller.submitSearchPrompt("Explain Raswave architecture")
        delay(80)

        val st = controller.state.value
        assertFalse(st.isBusy)
        assertEquals(2, st.messages.size)
        assertEquals("Hello Raswave", st.messages.last().content)
        assertEquals(GroundingStatus.UNVERIFIED_MODEL_ONLY, st.messages.last().groundingStatus)
        assertEquals(listOf("Tell me more?"), st.messages.last().followUps)

        val savedList = db.aiConversationDao().observeConversations().first()
        assertEquals(1, savedList.size)
        val convId = savedList.first().id

        controller.newConversation()
        assertTrue(controller.state.value.messages.isEmpty())

        controller.openConversation(convId)
        delay(50)
        assertEquals(2, controller.state.value.messages.size)

        controller.deleteConversation(convId)
        delay(50)
        assertTrue(db.aiConversationDao().observeConversations().first().isEmpty())
    }

    @Test
    fun `controller blocks private tab page assistant and enforces consent gate for regular tabs`() = runBlocking {
        var backendCalls = 0
        val fakeBackend = object : AiInferenceBackend {
            override suspend fun streamAnswer(
                prompt: String,
                history: List<AiChatMessage>,
                modelOption: GeminiModelOption,
                groundingEnabled: Boolean,
                systemInstructionText: String,
                attachedImage: AiImageAttachment?,
                onChunk: (String, String, List<AiSource>) -> Unit
            ): GeminiStreamResult {
                backendCalls++
                return GeminiStreamResult(
                    text = "Summary done",
                    groundingStatus = GroundingStatus.GROUNDING_UNAVAILABLE,
                    sources = emptyList(),
                    followUps = emptyList(),
                    modelUsed = modelOption.modelId
                )
            }
        }

        val controller = AiModeController(
            scope = testScope,
            dao = db.aiConversationDao(),
            inferenceBackend = fakeBackend,
            settingsProvider = { BrowserSettings(language = AppLanguage.ENGLISH) },
            pageExtractor = { tab ->
                ExtractedPageContext(
                    title = tab.title,
                    url = tab.url,
                    metaDescription = "meta",
                    content = "Clean article content",
                    selectedText = "",
                    isPrivate = tab.isPrivate
                )
            }
        )

        val privateTab = TabItem(id = 1L, title = "Private Doc", url = "https://private.example", isPrivate = true)
        controller.requestPageAssistant(AiMode.SUMMARIZE_PAGE, privateTab)
        delay(50)
        assertEquals(0, backendCalls)
        assertTrue(controller.state.value.generationStatus is AiGenerationStatus.Error)

        val normalTab = TabItem(id = 2L, title = "Public Article", url = "https://example.com/news", isPrivate = false)
        controller.requestPageAssistant(AiMode.SUMMARIZE_PAGE, normalTab)
        delay(50)
        assertNotNull(controller.state.value.pendingConsent)
        assertEquals(0, backendCalls)

        controller.dismissConsent()
        assertNull(controller.state.value.pendingConsent)
        assertEquals(0, backendCalls)

        controller.requestPageAssistant(AiMode.SUMMARIZE_PAGE, normalTab)
        delay(50)
        controller.approvePendingPageConsent()
        delay(80)
        assertEquals(1, backendCalls)
        assertEquals("Summary done", controller.state.value.messages.last().content)
    }

    @Test
    fun `controller supports cancelling active generation and reports backend errors cleanly`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val cancellingBackend = object : AiInferenceBackend {
            override suspend fun streamAnswer(
                prompt: String,
                history: List<AiChatMessage>,
                modelOption: GeminiModelOption,
                groundingEnabled: Boolean,
                systemInstructionText: String,
                attachedImage: AiImageAttachment?,
                onChunk: (String, String, List<AiSource>) -> Unit
            ): GeminiStreamResult {
                onChunk("Partial...", modelOption.modelId, emptyList())
                gate.await()
                return GeminiStreamResult("Done", GroundingStatus.GROUNDING_UNAVAILABLE, emptyList(), emptyList(), modelOption.modelId)
            }
        }
        val controller = AiModeController(
            scope = testScope,
            dao = db.aiConversationDao(),
            inferenceBackend = cancellingBackend,
            settingsProvider = { BrowserSettings(language = AppLanguage.ENGLISH) },
            pageExtractor = { tab -> ExtractedPageContext(tab.title, tab.url, "", "", "", tab.isPrivate) }
        )
        controller.submitSearchPrompt("Slow question")
        delay(30)
        controller.cancelGeneration()
        assertFalse(controller.state.value.isBusy)
        assertFalse(controller.state.value.messages.any { it.isStreaming })

        AiCoreEngine.resetRateLimitForTests()
        val errorBackend = object : AiInferenceBackend {
            override suspend fun streamAnswer(
                prompt: String,
                history: List<AiChatMessage>,
                modelOption: GeminiModelOption,
                groundingEnabled: Boolean,
                systemInstructionText: String,
                attachedImage: AiImageAttachment?,
                onChunk: (String, String, List<AiSource>) -> Unit
            ): GeminiStreamResult {
                throw IllegalStateException("App Check token rejected (403)")
            }
        }
        val errController = AiModeController(
            scope = testScope,
            dao = db.aiConversationDao(),
            inferenceBackend = errorBackend,
            settingsProvider = { BrowserSettings(language = AppLanguage.ENGLISH) },
            pageExtractor = { tab -> ExtractedPageContext(tab.title, tab.url, "", "", "", tab.isPrivate) }
        )
        errController.submitSearchPrompt("Check error path")
        delay(80)
        assertTrue(errController.state.value.messages.last().isError)
        assertTrue(errController.state.value.generationStatus is AiGenerationStatus.Error)
    }

    @Test
    fun `controller surfaces honest status note when search grounding falls back due to quota`() = runBlocking {
        val fallbackBackend = object : AiInferenceBackend {
            override suspend fun streamAnswer(
                prompt: String,
                history: List<AiChatMessage>,
                modelOption: GeminiModelOption,
                groundingEnabled: Boolean,
                systemInstructionText: String,
                attachedImage: AiImageAttachment?,
                onChunk: (String, String, List<AiSource>) -> Unit
            ): GeminiStreamResult = GeminiStreamResult(
                text = "Here is a general overview.",
                groundingStatus = GroundingStatus.UNVERIFIED_MODEL_ONLY,
                sources = emptyList(),
                followUps = emptyList(),
                modelUsed = modelOption.modelId,
                groundingFallbackReason = "Quota exceeded for Google Search grounding"
            )
        }
        val controller = AiModeController(
            scope = testScope,
            dao = db.aiConversationDao(),
            inferenceBackend = fallbackBackend,
            settingsProvider = { BrowserSettings(language = AppLanguage.INDONESIAN) },
            pageExtractor = { tab -> ExtractedPageContext(tab.title, tab.url, "", "", "", tab.isPrivate) }
        )
        controller.submitSearchPrompt("Berita teknologi hari ini")
        delay(80)
        val st = controller.state.value
        assertEquals("Here is a general overview.", st.messages.last().content)
        assertEquals(GroundingStatus.UNVERIFIED_MODEL_ONLY, st.messages.last().groundingStatus)
        assertNotNull(st.statusNote)
        assertTrue(st.statusNote!!.contains("Google Search Grounding"))
    }

    @Test
    fun `quota snapshot tracks rpm, daily rollover, persisted server outcomes, and reset`() = runBlocking {
        // 1. Local rate-limit snapshot
        val initial = AiCoreEngine.getLocalQuotaSnapshot(nowMs = 20_000L)
        assertEquals(0, initial.usedRpm)
        assertEquals(AiCoreEngine.MAX_REQUESTS_PER_MINUTE, initial.remainingRpm)
        assertEquals(0L, initial.cooldownRemainingMs)

        val allowed = AiCoreEngine.evaluateRequestPolicy(
            prompt = "Hello quota",
            mode = AiMode.SEARCH,
            modelId = "gemini-4-hydrogen",
            isPrivateTab = false,
            includesPageContext = false,
            userConsentedPageSend = false,
            nowMs = 20_000L
        )
        assertTrue(allowed.allowed)
        val afterOne = AiCoreEngine.getLocalQuotaSnapshot(nowMs = 20_400L)
        assertEquals(1, afterOne.usedRpm)
        assertEquals(AiCoreEngine.MAX_REQUESTS_PER_MINUTE - 1, afterOne.remainingRpm)
        assertTrue(afterOne.cooldownRemainingMs > 0L)
        assertTrue(afterOne.windowResetMs > 0L)

        // 2. Daily rollover keeps all-time total and resets daily counters
        val yesterday = PersistedAiUsage(
            usageDate = "2020-01-01",
            requestsToday = 14,
            groundedRequestsToday = 9,
            totalRequestsAllTime = 42L,
            lastServerStatus = AiServerQuotaStatus.GROUNDING_QUOTA_FALLBACK,
            lastServerDetail = "quota 0",
            lastServerEventMs = 1_000L
        )
        val rolled = yesterday.normalizedForToday("2026-12-28")
        assertEquals("2026-12-28", rolled.usageDate)
        assertEquals(0, rolled.requestsToday)
        assertEquals(0, rolled.groundedRequestsToday)
        assertEquals(42L, rolled.totalRequestsAllTime)
        assertEquals(AiServerQuotaStatus.GROUNDING_QUOTA_FALLBACK, rolled.lastServerStatus)

        // 3. Controller persists usage counts and server outcomes via AiUsageStore
        AiCoreEngine.resetRateLimitForTests()
        var stored = PersistedAiUsage()
        val fakeStore = object : AiUsageStore {
            override suspend fun loadUsage(): PersistedAiUsage = stored
            override suspend fun saveUsage(usage: PersistedAiUsage) { stored = usage }
            override suspend fun resetUsage() { stored = PersistedAiUsage() }
        }
        var shouldThrow429 = false
        val fakeBackend = object : AiInferenceBackend {
            override suspend fun streamAnswer(
                prompt: String,
                history: List<AiChatMessage>,
                modelOption: GeminiModelOption,
                groundingEnabled: Boolean,
                systemInstructionText: String,
                attachedImage: AiImageAttachment?,
                onChunk: (String, String, List<AiSource>) -> Unit
            ): GeminiStreamResult {
                if (shouldThrow429) {
                    throw IllegalStateException("HTTP 429 RESOURCE_EXHAUSTED: quota exceeded")
                }
                return GeminiStreamResult(
                    text = "Fallback response",
                    groundingStatus = GroundingStatus.UNVERIFIED_MODEL_ONLY,
                    sources = emptyList(),
                    followUps = emptyList(),
                    modelUsed = modelOption.modelId,
                    groundingFallbackReason = "Grounding quota exhausted"
                )
            }
        }
        val controller = AiModeController(
            scope = testScope,
            dao = db.aiConversationDao(),
            inferenceBackend = fakeBackend,
            settingsProvider = { BrowserSettings(language = AppLanguage.INDONESIAN, aiSearchGroundingEnabled = true) },
            pageExtractor = { tab -> ExtractedPageContext(tab.title, tab.url, "", "", "", tab.isPrivate) },
            usageStore = fakeStore
        )
        delay(30)
        controller.submitSearchPrompt("Cek kuota fallback")
        delay(80)
        assertEquals(1, stored.requestsToday)
        assertEquals(1, stored.groundedRequestsToday)
        assertEquals(1L, stored.totalRequestsAllTime)
        assertEquals(AiServerQuotaStatus.GROUNDING_QUOTA_FALLBACK, stored.lastServerStatus)

        // Trigger HTTP 429 server status
        AiCoreEngine.resetRateLimitForTests()
        shouldThrow429 = true
        controller.submitSearchPrompt("Cek kuota 429")
        delay(80)
        assertEquals(2, stored.requestsToday)
        assertEquals(2L, stored.totalRequestsAllTime)
        assertEquals(AiServerQuotaStatus.RATE_LIMITED_429, controller.state.value.quotaSnapshot.lastServerStatus)

        // Reset local counter
        controller.resetLocalUsageStats()
        delay(50)
        assertEquals(0, controller.state.value.quotaSnapshot.requestsToday)
        assertEquals(0L, controller.state.value.quotaSnapshot.totalRequestsAllTime)
        assertEquals(AiServerQuotaStatus.NORMAL, controller.state.value.quotaSnapshot.lastServerStatus)
    }

    @Test
    fun `app version is bumped to 1_19_2 following Raswave versioning scheme`() {
        assertEquals("1.19.2", BuildConfig.VERSION_NAME)
        assertEquals(1_019_002, BuildConfig.VERSION_CODE)
    }

    @Test
    fun `gemini nano runs on-device with zero cloud quota when available and falls back to flash-lite when unavailable`() = runBlocking {
        assertTrue(AiCoreEngine.isAllowedModel("gemini-nano-ondevice"))
        assertTrue(GeminiModelOption.GEMINI_NANO.isOnDevice)

        val compact = MlKitGeminiNanoClient.buildCompactPrompt(
            prompt = "A".repeat(8_000),
            history = (1..8).map { AiChatMessage(id = it.toLong(), role = "user", content = "Turn $it") },
            systemInstructionText = "Be concise."
        )
        assertTrue(compact.length <= 5_200)
        assertFalse(compact.contains("Turn 1"))
        assertTrue(compact.contains("Turn 8"))

        var nanoAvailable = true
        var cloudCalls = 0
        var lastCloudModel: GeminiModelOption? = null
        var stored = PersistedAiUsage()
        val fakeStore = object : AiUsageStore {
            override suspend fun loadUsage(): PersistedAiUsage = stored
            override suspend fun saveUsage(usage: PersistedAiUsage) { stored = usage }
            override suspend fun resetUsage() { stored = PersistedAiUsage() }
        }
        val fakeNano = object : OnDeviceNanoEngine {
            override suspend fun checkStatus(): OnDeviceNanoState =
                OnDeviceNanoState(
                    status = if (nanoAvailable) OnDeviceNanoStatus.AVAILABLE else OnDeviceNanoStatus.UNAVAILABLE
                )
            override fun downloadModel(): Flow<OnDeviceNanoState> = flowOf(OnDeviceNanoState(status = OnDeviceNanoStatus.AVAILABLE))
            override suspend fun streamAnswer(
                prompt: String,
                history: List<AiChatMessage>,
                systemInstructionText: String,
                onChunk: (String, String, List<AiSource>) -> Unit
            ): GeminiStreamResult {
                onChunk("Offline answer", GeminiModelOption.GEMINI_NANO.modelId, emptyList())
                return GeminiStreamResult(
                    text = "Offline answer",
                    groundingStatus = GroundingStatus.GROUNDING_UNAVAILABLE,
                    sources = emptyList(),
                    followUps = emptyList(),
                    modelUsed = GeminiModelOption.GEMINI_NANO.modelId,
                    isOnDevice = true
                )
            }
        }
        val fakeCloud = object : AiInferenceBackend {
            override suspend fun streamAnswer(
                prompt: String,
                history: List<AiChatMessage>,
                modelOption: GeminiModelOption,
                groundingEnabled: Boolean,
                systemInstructionText: String,
                attachedImage: AiImageAttachment?,
                onChunk: (String, String, List<AiSource>) -> Unit
            ): GeminiStreamResult {
                cloudCalls++
                lastCloudModel = modelOption
                return GeminiStreamResult(
                    text = "Cloud fallback answer",
                    groundingStatus = GroundingStatus.UNVERIFIED_MODEL_ONLY,
                    sources = emptyList(),
                    followUps = emptyList(),
                    modelUsed = modelOption.modelId
                )
            }
        }

        val controller = AiModeController(
            scope = testScope,
            dao = db.aiConversationDao(),
            inferenceBackend = fakeCloud,
            settingsProvider = {
                BrowserSettings(
                    language = AppLanguage.INDONESIAN,
                    aiModelId = GeminiModelOption.GEMINI_NANO.modelId,
                    aiSearchGroundingEnabled = true
                )
            },
            pageExtractor = { tab -> ExtractedPageContext(tab.title, tab.url, "", "", "", tab.isPrivate) },
            usageStore = fakeStore,
            nanoEngine = fakeNano
        )
        delay(30)
        controller.submitSearchPrompt("Ringkas artikel ini secara offline")
        delay(80)
        assertEquals(0, cloudCalls)
        assertEquals(0, stored.requestsToday)
        assertEquals(1, stored.onDeviceRequestsToday)
        assertEquals(1L, stored.onDeviceTotalAllTime)
        assertEquals(AiServerQuotaStatus.ON_DEVICE_LOCAL, controller.state.value.quotaSnapshot.lastServerStatus)
        assertEquals("Offline answer", controller.state.value.messages.last().content)

        // Now mark Nano unavailable -> should transparently fall back to FLASH_LITE cloud
        AiCoreEngine.resetRateLimitForTests()
        nanoAvailable = false
        controller.submitSearchPrompt("Coba saat Nano tidak tersedia")
        delay(80)
        assertEquals(1, cloudCalls)
        assertEquals(GeminiModelOption.FLASH_LITE, lastCloudModel)
        assertEquals(1, stored.requestsToday)
        assertEquals("Cloud fallback answer", controller.state.value.messages.last().content)
        assertTrue(controller.state.value.statusNote.orEmpty().contains("Gemini Nano"))
    }

    @Test
    fun `image validation, tts markdown stripping, and multimodal photo-only routing work cleanly`() = runBlocking {
        // 1. Validate image attachments (Rust-parity Kotlin fallback)
        assertEquals("OK", AiCoreEngine.validateImageAttachment("image/jpeg", 2048L))
        assertEquals("OK", AiCoreEngine.validateImageAttachment("IMAGE/PNG", 1024L))
        assertEquals("OK", AiCoreEngine.validateImageAttachment("image/webp", AiCoreEngine.MAX_IMAGE_BYTES))
        assertEquals("UNSUPPORTED_IMAGE_TYPE", AiCoreEngine.validateImageAttachment("application/pdf", 1024L))
        assertEquals("EMPTY_IMAGE", AiCoreEngine.validateImageAttachment("image/jpeg", 0L))
        assertEquals("IMAGE_TOO_LARGE", AiCoreEngine.validateImageAttachment("image/jpeg", AiCoreEngine.MAX_IMAGE_BYTES + 1L))

        // 2. Strip markdown for TTS read-aloud
        val rawMarkdown = "## **Halo Raswave**\n- Buka [Panduan](https://example.com)\n- Jalankan `uji`\n<<<FOLLOWUPS>>>\n- Pertanyaan lanjutan?"
        assertEquals("Halo Raswave. Buka Panduan. Jalankan uji", AiMediaHelper.stripMarkdownForSpeech(rawMarkdown))

        // 3. Photo-only prompt with Gemini Nano selected routes to cloud FLASH_LITE and clears composer image
        var capturedImage: AiImageAttachment? = null
        var capturedModel: GeminiModelOption? = null
        var capturedPrompt = ""
        val fakeCloud = object : AiInferenceBackend {
            override suspend fun streamAnswer(
                prompt: String,
                history: List<AiChatMessage>,
                modelOption: GeminiModelOption,
                groundingEnabled: Boolean,
                systemInstructionText: String,
                attachedImage: AiImageAttachment?,
                onChunk: (String, String, List<AiSource>) -> Unit
            ): GeminiStreamResult {
                capturedImage = attachedImage
                capturedModel = modelOption
                capturedPrompt = prompt
                return GeminiStreamResult(
                    text = "Ini adalah foto uji.",
                    groundingStatus = GroundingStatus.GROUNDING_UNAVAILABLE,
                    sources = emptyList(),
                    followUps = emptyList(),
                    modelUsed = modelOption.modelId
                )
            }
        }
        val controller = AiModeController(
            scope = testScope,
            dao = db.aiConversationDao(),
            inferenceBackend = fakeCloud,
            settingsProvider = {
                BrowserSettings(
                    language = AppLanguage.INDONESIAN,
                    aiModelId = GeminiModelOption.GEMINI_NANO.modelId
                )
            },
            pageExtractor = { tab -> ExtractedPageContext(tab.title, tab.url, "", "", "", tab.isPrivate) }
        )

        val testBitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val photo = AiImageAttachment(
            mimeType = "image/jpeg",
            sizeBytes = 1024L,
            label = "sample.jpg",
            bitmap = testBitmap
        )
        controller.setAttachmentSheetVisible(true)
        assertTrue(controller.state.value.attachmentSheetVisible)

        controller.setAttachedImage(photo)
        assertFalse(controller.state.value.attachmentSheetVisible)
        assertNotNull(controller.state.value.attachedImage)

        controller.submitSearchPrompt("")
        delay(80)

        assertNull(controller.state.value.attachedImage)
        assertNotNull(capturedImage)
        assertEquals(GeminiModelOption.FLASH_LITE, capturedModel)
        assertTrue(capturedPrompt.isNotBlank())
        assertEquals("sample.jpg", controller.state.value.messages.first().attachmentLabel)
        assertEquals("Ini adalah foto uji.", controller.state.value.messages.last().content)
        assertTrue(controller.state.value.statusNote.orEmpty().contains("Vision"))
    }

    @Test
    fun `heic validation, camera file decode, fallback thumbnail, and firebase uninitialized message work cleanly`() = runBlocking {
        // 1. HEIC/HEIF allowed before JPEG re-encode
        assertEquals("OK", AiCoreEngine.validateImageAttachment("image/heic", 1024L))
        assertEquals("OK", AiCoreEngine.validateImageAttachment("IMAGE/HEIF", 2048L))

        // 2. Direct camera File decode succeeds even without ContentResolver URI
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val tempFile = File(ctx.cacheDir, "test_cam_${System.nanoTime()}.jpg")
        val sampleBmp = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        FileOutputStream(tempFile).use { out ->
            sampleBmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
        }
        val fileResult = AiMediaHelper.decodeAndCompressCameraResult(
            context = ctx,
            filePath = tempFile.absolutePath,
            uri = null,
            fallbackThumbnail = null,
            fallbackLabel = "Foto Kamera"
        )
        assertTrue(fileResult is AiImagePrepareResult.Success)
        assertEquals("image/jpeg", (fileResult as AiImagePrepareResult.Success).attachment.mimeType)
        tempFile.delete()

        // 3. Fallback data URI (OEM camera returning URI in intent.data instead of writing EXTRA_OUTPUT) succeeds
        val oemDataFile = File(ctx.cacheDir, "test_oem_data_${System.nanoTime()}.png")
        FileOutputStream(oemDataFile).use { out ->
            sampleBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        val oemDataResult = AiMediaHelper.decodeAndCompressCameraResult(
            context = ctx,
            filePath = null,
            uri = null,
            fallbackThumbnail = null,
            fallbackLabel = "Foto OEM",
            fallbackDataUri = android.net.Uri.fromFile(oemDataFile)
        )
        assertTrue(oemDataResult is AiImagePrepareResult.Success)
        assertEquals("image/jpeg", (oemDataResult as AiImagePrepareResult.Success).attachment.mimeType)
        oemDataFile.delete()

        // 4. Fallback thumbnail succeeds if OEM camera returned empty file + Intent extra bitmap
        val thumbResult = AiMediaHelper.decodeAndCompressCameraResult(
            context = ctx,
            filePath = null,
            uri = null,
            fallbackThumbnail = sampleBmp,
            fallbackLabel = "Foto Kamera"
        )
        assertTrue(thumbResult is AiImagePrepareResult.Success)

        // 5. Missing file + no thumbnail returns Failed with diagnostic detail
        val emptyResult = AiMediaHelper.decodeAndCompressCameraResult(
            context = ctx,
            filePath = null,
            uri = null,
            fallbackThumbnail = null
        )
        assertTrue(emptyResult is AiImagePrepareResult.Failed)
        assertTrue((emptyResult as AiImagePrepareResult.Failed).detail.isNotBlank())

        // 5. ensureCloudReady=false shows clear Indonesian guidance instead of cryptic crash message
        var backendCalls = 0
        val controller = AiModeController(
            scope = testScope,
            dao = db.aiConversationDao(),
            inferenceBackend = object : AiInferenceBackend {
                override suspend fun streamAnswer(
                    prompt: String,
                    history: List<AiChatMessage>,
                    modelOption: GeminiModelOption,
                    groundingEnabled: Boolean,
                    systemInstructionText: String,
                    attachedImage: AiImageAttachment?,
                    onChunk: (String, String, List<AiSource>) -> Unit
                ): GeminiStreamResult {
                    backendCalls++
                    return GeminiStreamResult("ok", GroundingStatus.GROUNDING_UNAVAILABLE, emptyList(), emptyList(), modelOption.modelId)
                }
            },
            settingsProvider = { BrowserSettings(language = AppLanguage.INDONESIAN) },
            pageExtractor = { tab -> ExtractedPageContext(tab.title, tab.url, "", "", "", tab.isPrivate) },
            ensureCloudReady = { false }
        )
        controller.submitSearchPrompt("tes firebase")
        delay(80)
        assertEquals(0, backendCalls)
        assertTrue(controller.state.value.messages.last().isError)
        assertTrue(controller.state.value.messages.last().content.contains("google-services.json"))
    }
}
