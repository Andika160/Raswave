package com.example

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.core.AppLanguage
import com.example.core.BrowserSettings
import com.example.core.PageTranslator
import com.example.core.TabTranslationState
import com.example.core.TranslateEngineSource
import com.example.core.TranslateStage
import com.example.core.TranslateStatus
import com.example.core.TranslationErrorReason
import com.example.ui.screens.ChromeTranslateBar
import com.example.ui.screens.TranslateLanguageSheet
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.RustLightTheme
import com.example.ui.theme.appStringsFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PageTranslationTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun setUp() {
        PageTranslator.cacheClear()
    }

    @Test
    fun `parses clients5 1-to-1 responses in both auto-detect and explicit source modes`() {
        val autoJson = """[["Halo","en"],["Dunia \"Baru\"","en"],["Terima kasih\nbanyak","en"]]"""
        val autoParsed = PageTranslator.parseClients5JsonResponse(autoJson, expectedCount = 3)
        assertNotNull(autoParsed)
        assertEquals("en", autoParsed?.first)
        assertEquals(listOf("Halo", "Dunia \"Baru\"", "Terima kasih\nbanyak"), autoParsed?.second)

        val explicitJson = """["Bonjour","Le monde"]"""
        val explicitParsed = PageTranslator.parseClients5JsonResponse(explicitJson, expectedCount = 2)
        assertNotNull(explicitParsed)
        assertEquals("auto", explicitParsed?.first)
        assertEquals(listOf("Bonjour", "Le monde"), explicitParsed?.second)

        assertNull(PageTranslator.parseClients5JsonResponse(explicitJson, expectedCount = 3))
        assertNull(PageTranslator.parseClients5JsonResponse("<html>blocked</html>", expectedCount = 1))
    }

    @Test
    fun `parses mymemory and gtx json responses safely`() {
        val mmOk = """{"responseData":{"translatedText":"Halo &amp; selamat datang"},"responseStatus":200}"""
        assertEquals("Halo & selamat datang", PageTranslator.parseMyMemoryJsonResponse(mmOk))

        val mmQuota = """{"responseData":{"translatedText":"MYMEMORY WARNING: YOU USED ALL AVAILABLE FREE TRANSLATIONS"},"responseStatus":200}"""
        assertNull(PageTranslator.parseMyMemoryJsonResponse(mmQuota))

        val mmError = """{"responseData":{"translatedText":"Error"},"responseStatus":429}"""
        assertNull(PageTranslator.parseMyMemoryJsonResponse(mmError))

        val gtx = """[[["Halo dunia","Hello world",null,null,1]],null,"en"]"""
        val gtxParsed = PageTranslator.parseGtxJsonResponse(gtx)
        assertNotNull(gtxParsed)
        assertEquals("en", gtxParsed?.first)
        assertEquals("Halo dunia", gtxParsed?.second)
    }

    @Test
    fun `lightweight language hint detector identifies scripts html lang and id-en text`() {
        assertEquals("ja", PageTranslator.detectSourceLangHint("こんにちは、世界のみなさん", ""))
        assertEquals("ko", PageTranslator.detectSourceLangHint("안녕하세요 반갑습니다", ""))
        assertEquals("zh-CN", PageTranslator.detectSourceLangHint("欢迎来到开发者文档", ""))
        assertEquals("ar", PageTranslator.detectSourceLangHint("مرحبا بكم في هذا الموقع", ""))
        assertEquals("ru", PageTranslator.detectSourceLangHint("Привет мир добро пожаловать", ""))
        assertEquals("hi", PageTranslator.detectSourceLangHint("नमस्ते दुनिया आपका स्वागत है", ""))
        assertEquals("th", PageTranslator.detectSourceLangHint("สวัสดีครับ ยินดีต้อนรับ", ""))
        assertEquals("fr", PageTranslator.detectSourceLangHint("Bonjour tout le monde", "fr-FR"))
        assertEquals("id", PageTranslator.detectSourceLangHint("Selamat datang di halaman ini untuk membaca berita dan informasi", ""))
        assertEquals("en", PageTranslator.detectSourceLangHint("Welcome to this page for more information about our docs", ""))
        assertEquals("auto", PageTranslator.detectSourceLangHint("OK", ""))
    }

    @Test
    fun `chunks long text and deduplicates repeated labels with exact index mapping`() {
        val longText = "This is the first paragraph sentence. Here comes the second detailed sentence! Finally the third sentence ends cleanly."
        val chunks = PageTranslator.chunkText(longText, maxChars = 48)
        assertTrue(chunks.size >= 2)
        assertTrue(chunks.all { it.length <= 48 })
        assertEquals(longText, chunks.joinToString(" "))

        val labels = listOf("Home", "Issues", "Pull requests", "Home", "Issues", "Code")
        val (unique, map) = PageTranslator.deduplicate(labels)
        assertEquals(listOf("Home", "Issues", "Pull requests", "Code"), unique)
        assertEquals(labels, map.map { unique[it] })
    }

    @Test
    fun `lru cache stores hits and clears cleanly without unbounded growth`() {
        PageTranslator.cachePut("en", "id", "Hello", "Halo")
        PageTranslator.cachePut("id", "en", "Selamat pagi", "Good morning")
        PageTranslator.cachePut("ja", "id", "こんにちは", "Halo")
        PageTranslator.cachePut("zh-CN", "id", "你好", "Halo")
        assertEquals("Halo", PageTranslator.cacheGet("en", "id", "Hello"))
        assertEquals("Good morning", PageTranslator.cacheGet("id", "en", "Selamat pagi"))
        assertEquals("Halo", PageTranslator.cacheGet("ja", "id", "こんにちは"))
        assertEquals("Halo", PageTranslator.cacheGet("zh-CN", "id", "你好"))
        assertTrue(PageTranslator.cacheSize() >= 4)

        PageTranslator.cacheClear()
        assertEquals(0, PageTranslator.cacheSize())
    }

    @Test
    fun `decodes v2 DOM extraction payload and dynamic nodes safely`() {
        val raw = """"{\"items\":[\"Welcome\",\"Docs\"],\"htmlLang\":\"en-US\",\"crossOriginIframes\":2,\"sameOriginIframes\":1,\"truncated\":true,\"hasDynamicPending\":false}""""
        val batch = PageTranslator.decodePageExtractionPayload(raw)
        assertEquals(listOf("Welcome", "Docs"), batch.items)
        assertEquals("en-US", batch.htmlLangHint)
        assertEquals(2, batch.inaccessibleIframeCount)
        assertEquals(1, batch.sameOriginIframeCount)
        assertTrue(batch.truncated)

        val dynRaw = """"{\"startIndex\":12,\"items\":[\"Loaded more\",\"Comment 2\"]}""""
        val (startIdx, dynItems) = PageTranslator.decodeDynamicNodesPayload(dynRaw)
        assertEquals(12, startIdx)
        assertEquals(listOf("Loaded more", "Comment 2"), dynItems)
    }

    @Test
    fun `dom scripts skip code hidden inputs and restore safely without overwriting site mutations`() {
        val extract = PageTranslator.EXTRACT_PAGE_V2_JS
        assertTrue(extract.contains("\"CODE\": 1"))
        assertTrue(extract.contains("\"PRE\": 1"))
        assertTrue(extract.contains("\"TEXTAREA\": 1"))
        assertTrue(extract.contains("\"INPUT\": 1"))
        assertTrue(extract.contains("notranslate"))
        assertTrue(extract.contains("aria-hidden"))
        assertTrue(extract.contains("crossOriginIframes"))
        assertFalse(extract.contains(".innerHTML"))

        val apply = PageTranslator.buildApplyTranslationsJs(listOf("Halo 'Dunia'", "Baris\n2"), startIndex = 5)
        assertTrue(apply.contains("entry.node.isConnected"))
        assertTrue(apply.contains("entry.lastApplied = nextVal"))
        assertTrue(apply.contains("var offset = 5;"))

        val restore = PageTranslator.RESTORE_ORIGINALS_JS
        assertTrue(restore.contains("entry.node.nodeValue === entry.lastApplied"))
        assertTrue(restore.contains("window.__rwTrObserver.disconnect()"))
    }

    @Test
    fun `chrome translate bar renders progress cancel retry partial iframe badge and show original`() {
        var cancelClicked = false
        var retryClicked = false
        var undoClicked = false

        val stateRef = androidx.compose.runtime.mutableStateOf(
            TabTranslationState(
                barVisible = true,
                status = TranslateStatus.TRANSLATING,
                stage = TranslateStage.TRANSLATING,
                targetLangCode = "id",
                completedItems = 12,
                totalItems = 40,
                progressPct = 42
            )
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalAppStrings provides appStringsFor(AppLanguage.INDONESIAN)) {
                RustLightTheme {
                    ChromeTranslateBar(
                        translation = stateRef.value,
                        appLanguage = AppLanguage.INDONESIAN,
                        onOpenLanguagePicker = {},
                        onUndo = { undoClicked = true },
                        onRetry = { retryClicked = true },
                        onCancel = { cancelClicked = true },
                        onDismiss = {}
                    )
                }
            }
        }

        composeRule.onNodeWithTag("translate_cancel_button").assertIsDisplayed().performClick()
        assertTrue(cancelClicked)

        composeRule.runOnIdle {
            stateRef.value = TabTranslationState(
                barVisible = true,
                status = TranslateStatus.ERROR,
                stage = TranslateStage.ERROR,
                targetLangCode = "id",
                errorReason = TranslationErrorReason.TIMEOUT,
                errorMessage = "Waktu penerjemahan habis.",
                canRetry = true
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("translate_retry_button").assertIsDisplayed().performClick()
        assertTrue(retryClicked)

        composeRule.runOnIdle {
            stateRef.value = TabTranslationState(
                barVisible = true,
                status = TranslateStatus.TRANSLATED,
                stage = TranslateStage.TRANSLATED,
                detectedSourceCode = "en",
                targetLangCode = "id",
                engineSource = TranslateEngineSource.ONLINE_GOOGLE,
                inaccessibleIframeCount = 0
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Inggris ke Indonesia · Online · Google").assertIsDisplayed()

        composeRule.runOnIdle {
            stateRef.value = TabTranslationState(
                barVisible = true,
                status = TranslateStatus.TRANSLATED,
                stage = TranslateStage.TRANSLATED,
                detectedSourceCode = "en",
                targetLangCode = "id",
                engineSource = TranslateEngineSource.ONLINE_BACKUP,
                inaccessibleIframeCount = 2
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("2 iframe lintas origin tidak dapat diterjemahkan").assertIsDisplayed()
        composeRule.onNodeWithTag("translate_undo_button").assertIsDisplayed().performClick()
        assertTrue(undoClicked)
    }

    @Test
    fun `translate language sheet stays lightweight without model download controls`() {
        var selectedLang = ""
        var toggledRemember: Boolean? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalAppStrings provides appStringsFor(AppLanguage.INDONESIAN)) {
                RustLightTheme {
                    TranslateLanguageSheet(
                        translation = TabTranslationState(
                            barVisible = true,
                            status = TranslateStatus.TRANSLATED,
                            stage = TranslateStage.TRANSLATED,
                            detectedSourceCode = "en",
                            targetLangCode = "id"
                        ),
                        appLanguage = AppLanguage.INDONESIAN,
                        rememberTargetLang = true,
                        onSelectTargetLanguage = { selectedLang = it },
                        onToggleRememberTarget = { toggledRemember = it },
                        onUndo = {},
                        onDismiss = {}
                    )
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("translate_language_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("sheet_show_original_button").assertIsDisplayed()
        composeRule.onNodeWithTag("download_model_ja").assertDoesNotExist()
        composeRule.onNodeWithTag("translate_online_fallback_switch").assertDoesNotExist()
        composeRule.onNodeWithTag("sheet_download_model_button").assertDoesNotExist()

        composeRule.onNodeWithTag("translate_remember_lang_switch").performScrollTo().performClick()
        assertEquals(false, toggledRemember)
        composeRule.onNodeWithTag("sheet_translate_now_button").performScrollTo().performClick()
        assertEquals("id", selectedLang)
        assertTrue(BrowserSettings().rememberTranslateTargetLang)
    }
}
