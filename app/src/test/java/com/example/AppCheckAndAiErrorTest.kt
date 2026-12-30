package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.AppLanguage
import com.example.core.BrowserDatabase
import com.example.core.BrowserSettings
import com.example.core.TabItem
import com.example.core.ThemeMode
import com.example.core.ai.AiChatMessage
import com.example.core.ai.AiCoreEngine
import com.example.core.ai.AiGenerationStatus
import com.example.core.ai.AiImageAttachment
import com.example.core.ai.AiInferenceBackend
import com.example.core.ai.AiModeController
import com.example.core.ai.AiModeController.AiErrorCategory
import com.example.core.ai.AiModeUiState
import com.example.core.ai.AiSource
import com.example.core.ai.AppCheckReadiness
import com.example.core.ai.AppCheckTokenUnavailableException
import com.example.core.ai.ExtractedPageContext
import com.example.core.ai.GeminiModelOption
import com.example.core.ai.GeminiStreamResult
import com.example.core.ai.GroundingStatus
import com.example.core.ai.isValidAppCheckToken
import com.example.ui.screens.AiModeScreen
import com.example.ui.theme.RustLightTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.UnknownHostException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppCheckAndAiErrorTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var db: BrowserDatabase
    private lateinit var testScope: CoroutineScope

    @Before
    fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, BrowserDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .build()
        testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        AiCoreEngine.resetRateLimitForTests()
    }

    @After
    fun tearDown() {
        testScope.cancel()
        db.close()
        AiCoreEngine.resetRateLimitForTests()
    }

    private fun resolveAppDir(): File {
        val direct = File("src/main")
        return if (direct.isDirectory) File(".") else File("app")
    }

    @Test
    fun `isValidAppCheckToken rejects blank and placeholder error tokens`() {
        assertFalse(isValidAppCheckToken(null))
        assertFalse(isValidAppCheckToken(""))
        assertFalse(isValidAppCheckToken("   "))
        assertFalse(isValidAppCheckToken("eyJlcnJvciI6InVua25vd24ifQ=="))
        assertTrue(isValidAppCheckToken("eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9.valid.token"))
    }

    @Test
    fun `error classifier distinguishes all required categories in EN and ID`() {
        val cases = listOf(
            IllegalStateException("Default FirebaseApp is not initialized") to AiErrorCategory.FIREBASE_INIT_FAILURE,
            AppCheckTokenUnavailableException("App Check returned an empty or placeholder attestation token.") to AiErrorCategory.APP_CHECK_TOKEN_UNAVAILABLE,
            IllegalStateException("ServerException: Firebase App Check token is invalid (HTTP 403).") to AiErrorCategory.APP_CHECK_TOKEN_INVALID,
            UnknownHostException("Unable to resolve host generativelanguage.googleapis.com") to AiErrorCategory.NETWORK_ERROR,
            AppCheckTokenUnavailableException("FirebaseNetworkException: Unable to resolve host") to AiErrorCategory.NETWORK_ERROR,
            IllegalStateException("QuotaExceededException: 429 RESOURCE_EXHAUSTED quota exceeded") to AiErrorCategory.GEMINI_QUOTA_EXCEEDED,
            IllegalStateException("HTTP 404 NOT_FOUND: Model gemini-4-hydrogen is not found") to AiErrorCategory.MODEL_UNAVAILABLE,
            IllegalStateException("HTTP 403 PERMISSION_DENIED: Generative Language API has not been used") to AiErrorCategory.GEMINI_PERMISSION_DENIED
        )

        for ((throwable, expected) in cases) {
            assertEquals("Wrong category for ${throwable.message}", expected, AiModeController.classifyAiError(throwable))
            val idMsg = AiModeController.formatUserFacingError(throwable, AppLanguage.INDONESIAN)
            val enMsg = AiModeController.formatUserFacingError(throwable, AppLanguage.ENGLISH)
            assertTrue("Indonesian message blank for $expected", idMsg.isNotBlank())
            assertTrue("English message blank for $expected", enMsg.isNotBlank())
        }

        // Verify distinct wording between token invalid, token unavailable, and permission denied
        val invalidId = AiModeController.formatUserFacingError(
            IllegalStateException("ServerException: Firebase App Check token is invalid."),
            AppLanguage.INDONESIAN
        )
        val unavailableId = AiModeController.formatUserFacingError(
            AppCheckTokenUnavailableException("Token timed out"),
            AppLanguage.INDONESIAN
        )
        val permissionId = AiModeController.formatUserFacingError(
            IllegalStateException("HTTP 403 PERMISSION_DENIED: API disabled"),
            AppLanguage.INDONESIAN
        )
        assertTrue(invalidId.contains("tidak valid") && invalidId.contains("HTTP 403"))
        assertTrue(unavailableId.contains("belum tersedia"))
        assertTrue(permissionId.contains("izin proyek/API"))
    }

    @Test
    fun `pre-flight App Check readiness blocks AI call and surfaces retryable error`() {
        runBlocking {
            var backendCalls = 0
            val backend = object : AiInferenceBackend {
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
            }

            var readiness: AppCheckReadiness = AppCheckReadiness.TokenUnavailable("Provider returned placeholder")
            val controller = AiModeController(
                scope = testScope,
                dao = db.aiConversationDao(),
                inferenceBackend = backend,
                settingsProvider = { BrowserSettings(language = AppLanguage.INDONESIAN) },
                pageExtractor = { tab -> ExtractedPageContext(tab.title, tab.url, "", "", "", tab.isPrivate) },
                ensureAppCheckReady = { readiness }
            )

            controller.submitSearchPrompt("Apa kabar?")
            delay(80)

            assertEquals(0, backendCalls)
            assertTrue(controller.state.value.canRetryLastError)
            assertTrue(controller.state.value.messages.last().isError)
            assertTrue(controller.state.value.messages.last().content.contains("belum tersedia"))

            // Now readiness recovers; user taps Retry once and gets answer without duplicate user bubble
            readiness = AppCheckReadiness.Ready
            AiCoreEngine.resetRateLimitForTests()
            controller.retryLastFailedRequest()
            delay(80)

            assertEquals(1, backendCalls)
            assertFalse(controller.state.value.canRetryLastError)
            assertEquals(2, controller.state.value.messages.size)
            assertEquals("user", controller.state.value.messages[0].role)
            assertEquals("Apa kabar?", controller.state.value.messages[0].content)
            assertEquals("model", controller.state.value.messages[1].role)
            assertEquals("ok", controller.state.value.messages[1].content)
            assertFalse(controller.state.value.messages[1].isError)

            // Calling retry again when nothing failed is a no-op (no infinite loop)
            controller.retryLastFailedRequest()
            delay(40)
            assertEquals(1, backendCalls)
            Unit
        }
    }

    @Test
    fun `source sets strictly isolate debug provider from main and release and enable limited-use tokens`() {
        val appDir = resolveAppDir()
        val mainDir = File(appDir, "src/main")
        val releaseDir = File(appDir, "src/release")
        val debugInstaller = File(appDir, "src/debug/java/com/example/core/ai/AppCheckProviderInstaller.kt")
        val releaseInstaller = File(appDir, "src/release/java/com/example/core/ai/AppCheckProviderInstaller.kt")
        val appCheckHelper = File(appDir, "src/main/java/com/example/core/ai/AppCheckHelper.kt")
        val geminiClient = File(appDir, "src/main/java/com/example/core/ai/GeminiAiClient.kt")

        val mainKtFiles = mainDir.walkTopDown().filter { it.extension == "kt" }.toList()
        assertTrue(mainKtFiles.isNotEmpty())
        for (file in mainKtFiles) {
            val content = file.readText()
            assertFalse("DebugAppCheckProviderFactory leaked into ${file.path}", content.contains("DebugAppCheckProviderFactory"))
        }

        val releaseKtFiles = releaseDir.walkTopDown().filter { it.extension == "kt" }.toList()
        assertTrue(releaseKtFiles.isNotEmpty())
        for (file in releaseKtFiles) {
            val content = file.readText()
            assertFalse("DebugAppCheckProviderFactory leaked into ${file.path}", content.contains("DebugAppCheckProviderFactory"))
            assertFalse("Debug token extra leaked into ${file.path}", content.contains("FIREBASE_APPCHECK_DEBUG_TOKEN"))
        }

        val debugText = debugInstaller.readText()
        assertTrue(debugText.contains("DebugAppCheckProviderFactory"))
        assertTrue(debugText.contains(".commit()"))

        val releaseText = releaseInstaller.readText()
        assertTrue(releaseText.contains("PlayIntegrityAppCheckProviderFactory"))

        val helperText = appCheckHelper.readText()
        assertTrue(helperText.contains("useLimitedUseAppCheckTokens = useLimitedUseTokens"))
        assertTrue(helperText.contains("setTokenAutoRefreshEnabled(true)"))

        val clientText = geminiClient.readText()
        assertFalse("GeminiAiClient must reuse getSharedFirebaseAi()", clientText.contains("Firebase.ai.generativeModel"))
        assertTrue(clientText.contains("getSharedFirebaseAi()"))
    }

    @Test
    fun `error bubble renders retry button when retryable and invokes callback on click`() {
        var retried = 0
        val errorState = AiModeUiState(
            messages = listOf(
                AiChatMessage(id = 1L, role = "user", content = "Ringkas halaman ini"),
                AiChatMessage(
                    id = 2L,
                    role = "model",
                    content = "Token Firebase App Check tidak valid (HTTP 403).",
                    isError = true
                )
            ),
            generationStatus = AiGenerationStatus.Error("HTTP 403"),
            canRetryLastError = true
        )

        composeTestRule.setContent {
            RustLightTheme(darkTheme = true) {
                AiModeScreen(
                    aiState = errorState,
                    conversations = emptyList(),
                    activeTab = TabItem(id = 1L, title = "Example", url = "https://example.com"),
                    allTabs = emptyList(),
                    settings = BrowserSettings(themeMode = ThemeMode.DARK, language = AppLanguage.INDONESIAN),
                    onBack = {},
                    onSubmitPrompt = {},
                    onRequestPageAssistant = { _, _ -> },
                    onRequestCompareTabs = {},
                    onStopGeneration = {},
                    onNewChat = {},
                    onOpenHistorySheet = {},
                    onDismissHistorySheet = {},
                    onOpenComparePicker = {},
                    onDismissComparePicker = {},
                    onOpenConversation = {},
                    onDeleteConversation = {},
                    onClearAllHistory = {},
                    onApproveConsent = {},
                    onDismissConsent = {},
                    onDismissStatusNote = {},
                    onOpenSourceUrl = {},
                    onRetryLastError = { retried++ }
                )
            }
        }

        composeTestRule.onNodeWithTag("ai_error_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("ai_retry_button").assertIsDisplayed().performClick()
        assertEquals(1, retried)
    }
}
