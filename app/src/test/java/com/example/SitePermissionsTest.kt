package com.example

import android.app.Application
import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import android.Manifest
import android.webkit.PermissionRequest
import com.example.core.AppLanguage
import com.example.core.BrowserDatabase
import com.example.core.BrowserSettings
import com.example.core.BrowserUiState
import com.example.core.BrowserViewModel
import com.example.core.MicrophoneDiagnosticStatus
import com.example.core.MicrophoneEnvironmentInspector
import com.example.core.PendingAndroidPermissionGrant
import com.example.core.PendingWebPermissionPrompt
import com.example.core.PermissionDiagnosticAlert
import com.example.core.PermissionState
import com.example.core.PolicyAction
import com.example.core.ProtectionLevel
import com.example.core.SitePermissionCategory
import com.example.core.SitePermissionEntity
import com.example.core.SitePermissionOriginValidator
import com.example.core.SitePermissionPolicyEngine
import com.example.core.SitePermissionSnapshot
import com.example.core.TabItem
import com.example.core.WebPermissionPromptType
import com.example.core.WebViewCapabilitySupport
import com.example.core.WebViewPool
import com.example.ui.screens.PermissionDiagnosticDialog
import com.example.ui.screens.ShieldsBottomSheet
import com.example.ui.screens.SiteSettingsScreen
import com.example.ui.screens.WebPermissionPromptOverlay
import com.example.ui.theme.IndonesianStrings
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.RustLightTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class SitePermissionsTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `origin validator canonicalizes scheme host port and rejects unsafe urls`() {
        val httpsDefault = SitePermissionOriginValidator.canonicalize("HTTPS://Example.COM:443/path?x=1#hash")
        assertNotNull(httpsDefault)
        assertEquals("https://example.com", httpsDefault!!.origin)
        assertEquals("example.com", httpsDefault.host)
        assertNull(httpsDefault.port)
        assertTrue(httpsDefault.isHttps)
        assertTrue(httpsDefault.isSecureContext)
        assertFalse(httpsDefault.isSuspiciousPunycode)

        val customPort = SitePermissionOriginValidator.canonicalize("https://example.com:8443/meet")
        assertNotNull(customPort)
        assertEquals("https://example.com:8443", customPort!!.origin)
        assertEquals(8443, customPort.port)
        assertFalse(SitePermissionOriginValidator.isSameOrigin("https://example.com/", "https://example.com:8443/"))

        val httpLocal = SitePermissionOriginValidator.canonicalize("http://127.0.0.1:8080/app")
        assertNotNull(httpLocal)
        assertEquals("http://127.0.0.1:8080", httpLocal!!.origin)
        assertFalse(httpLocal.isHttps)
        assertTrue(httpLocal.isSecureContext)

        val httpPublic = SitePermissionOriginValidator.canonicalize("http://example.com:80/index.html")
        assertNotNull(httpPublic)
        assertEquals("http://example.com", httpPublic!!.origin)
        assertFalse(httpPublic.isSecureContext)

        val punycode = SitePermissionOriginValidator.canonicalize("https://xn--pple-43d.com/login")
        assertNotNull(punycode)
        assertTrue(punycode!!.isSuspiciousPunycode)

        // Rejected unsafe or opaque URLs
        assertNull(SitePermissionOriginValidator.canonicalize("javascript:alert(1)"))
        assertNull(SitePermissionOriginValidator.canonicalize("file:///etc/passwd"))
        assertNull(SitePermissionOriginValidator.canonicalize("about:blank"))
        assertNull(SitePermissionOriginValidator.canonicalize("data:text/html,hi"))
        assertNull(SitePermissionOriginValidator.canonicalize("https://user:secret@example.com/"))
        assertNull(SitePermissionOriginValidator.canonicalize(""))
    }

    @Test
    fun `policy engine enforces honest capabilities insecure origins runtime checks and private mode`() {
        // Unsupported resource -> DENY
        val unknown = SitePermissionPolicyEngine.evaluate(
            originUrl = "https://example.com",
            permissionCode = "MIDI_SYSEX",
            siteState = PermissionState.ALLOW,
            defaultState = PermissionState.ALLOW,
            isPrivate = false,
            androidRuntimeGranted = true
        )
        assertEquals(PolicyAction.DENY, unknown.action)

        // Notifications -> supported for active pages via PARTIAL_JS (ASK/PROMPT_ANDROID/ALLOW/DENY)
        assertEquals(WebViewCapabilitySupport.PARTIAL_JS, SitePermissionCategory.NOTIFICATIONS.capabilitySupport)
        assertEquals(
            PolicyAction.PROMPT_SITE,
            SitePermissionPolicyEngine.evaluate(
                originUrl = "https://example.com",
                permissionCode = "NOTIFICATIONS",
                siteState = PermissionState.ASK,
                defaultState = PermissionState.ASK,
                isPrivate = false,
                androidRuntimeGranted = true
            ).action
        )
        assertEquals(
            PolicyAction.PROMPT_ANDROID,
            SitePermissionPolicyEngine.evaluate(
                originUrl = "https://example.com",
                permissionCode = "NOTIFICATIONS",
                siteState = PermissionState.ALLOW,
                defaultState = PermissionState.ASK,
                isPrivate = false,
                androidRuntimeGranted = false
            ).action
        )
        assertEquals(
            PolicyAction.ALLOW,
            SitePermissionPolicyEngine.evaluate(
                originUrl = "https://example.com",
                permissionCode = "NOTIFICATIONS",
                siteState = PermissionState.ALLOW,
                defaultState = PermissionState.ASK,
                isPrivate = false,
                androidRuntimeGranted = true
            ).action
        )
        assertEquals(
            PolicyAction.DENY,
            SitePermissionPolicyEngine.evaluate(
                originUrl = "http://example.com",
                permissionCode = "NOTIFICATIONS",
                siteState = PermissionState.ALLOW,
                defaultState = PermissionState.ALLOW,
                isPrivate = false,
                androidRuntimeGranted = true
            ).action
        )

        // Insecure HTTP -> DENY sensitive permissions
        val httpCam = SitePermissionPolicyEngine.evaluate(
            originUrl = "http://example.com/call",
            permissionCode = "CAMERA",
            siteState = PermissionState.ALLOW,
            defaultState = PermissionState.ALLOW,
            isPrivate = false,
            androidRuntimeGranted = true
        )
        assertEquals(PolicyAction.DENY, httpCam.action)

        // Punycode origin -> DENY sensitive permissions
        val punyMic = SitePermissionPolicyEngine.evaluate(
            originUrl = "https://xn--80ak6aa92e.com/",
            permissionCode = "MICROPHONE",
            siteState = PermissionState.ALLOW,
            defaultState = PermissionState.ALLOW,
            isPrivate = false,
            androidRuntimeGranted = true
        )
        assertEquals(PolicyAction.DENY, punyMic.action)

        // Allowed site missing OS runtime permission -> PROMPT_ANDROID
        val needOs = SitePermissionPolicyEngine.evaluate(
            originUrl = "https://meet.example.com",
            permissionCode = "CAMERA",
            siteState = PermissionState.ALLOW,
            defaultState = PermissionState.ASK,
            isPrivate = false,
            androidRuntimeGranted = false
        )
        assertEquals(PolicyAction.PROMPT_ANDROID, needOs.action)

        // Allowed site with OS runtime permission -> ALLOW
        val allowOs = SitePermissionPolicyEngine.evaluate(
            originUrl = "https://meet.example.com",
            permissionCode = "CAMERA",
            siteState = PermissionState.ALLOW,
            defaultState = PermissionState.ASK,
            isPrivate = false,
            androidRuntimeGranted = true
        )
        assertEquals(PolicyAction.ALLOW, allowOs.action)

        // Private mode downgrades default ALLOW to ASK (PROMPT_SITE) when no explicit override
        val privateDowngrade = SitePermissionPolicyEngine.evaluate(
            originUrl = "https://meet.example.com",
            permissionCode = "GEOLOCATION",
            siteState = null,
            defaultState = PermissionState.ALLOW,
            isPrivate = true,
            androidRuntimeGranted = true
        )
        assertEquals(PolicyAction.PROMPT_SITE, privateDowngrade.action)

        // Private mode denies PROTECTED_MEDIA
        val privateDrm = SitePermissionPolicyEngine.evaluate(
            originUrl = "https://video.example.com",
            permissionCode = "PROTECTED_MEDIA",
            siteState = null,
            defaultState = PermissionState.ALLOW,
            isPrivate = true,
            androidRuntimeGranted = true
        )
        assertEquals(PolicyAction.DENY, privateDrm.action)
    }

    @Test
    fun `room site permission dao supports per origin upsert query and host cleanup`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, BrowserDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            runBlocking {
                val dao = db.sitePermissionDao()
                val snapA = SitePermissionSnapshot(
                    origin = "https://app.example.com",
                    host = "app.example.com",
                    camera = PermissionState.ALLOW,
                    microphone = PermissionState.BLOCK,
                    updatedAt = 1000L
                )
                val snapB = SitePermissionSnapshot(
                    origin = "https://app.example.com:8443",
                    host = "app.example.com",
                    camera = PermissionState.BLOCK,
                    location = PermissionState.ALLOW,
                    updatedAt = 2000L
                )
                dao.upsert(SitePermissionEntity.fromSnapshot(snapA))
                dao.upsert(SitePermissionEntity.fromSnapshot(snapB))

                val all = dao.observeAll().first()
                assertEquals(2, all.size)
                assertEquals("ALLOW", dao.getByOrigin("https://app.example.com")?.camera)
                assertEquals("BLOCK", dao.getByOrigin("https://app.example.com:8443")?.camera)

                dao.deleteByOrigin("https://app.example.com")
                assertNull(dao.getByOrigin("https://app.example.com"))
                assertNotNull(dao.getByOrigin("https://app.example.com:8443"))

                dao.deleteByHost("app.example.com")
                assertTrue(dao.observeAll().first().isEmpty())
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun `viewmodel isolates origins enforces private session scope and clears data on reset`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = BrowserViewModel(app)
        vm.clearAllSitePermissions()

        val originA = "https://video.example.com/room"
        val originB = "https://video.example.com:8443/room"

        vm.setSitePermissionState(originA, SitePermissionCategory.CAMERA, PermissionState.ALLOW, isPrivateTab = false)
        vm.setSitePermissionState(originB, SitePermissionCategory.CAMERA, PermissionState.BLOCK, isPrivateTab = false)

        val map = vm.uiState.value.sitePermissionsMap
        assertEquals(PermissionState.ALLOW, map["https://video.example.com"]?.camera)
        assertEquals(PermissionState.BLOCK, map["https://video.example.com:8443"]?.camera)

        // Notifications can be configured per origin and globally
        vm.setSitePermissionState(originA, SitePermissionCategory.NOTIFICATIONS, PermissionState.ALLOW, isPrivateTab = false)
        assertEquals(PermissionState.ALLOW, vm.uiState.value.sitePermissionsMap["https://video.example.com"]?.notifications)
        vm.updateDefaultPermission(SitePermissionCategory.NOTIFICATIONS, PermissionState.BLOCK)
        assertEquals(PermissionState.BLOCK, vm.uiState.value.settings.defaultPermNotifications)
        vm.updateDefaultPermission(SitePermissionCategory.NOTIFICATIONS, PermissionState.ASK)

        // Private tab permission edits must stay session-only and never leak to persistent map
        vm.createNewTab(url = "https://private-meet.example.com/call", isPrivate = true)
        val privateTab = vm.uiState.value.activeTab
        assertTrue(privateTab.isPrivate)

        vm.setSitePermissionState(
            originUrl = "https://private-meet.example.com",
            category = SitePermissionCategory.MICROPHONE,
            newState = PermissionState.ALLOW,
            isPrivateTab = true,
            tabId = privateTab.id
        )
        assertEquals(
            PermissionState.ALLOW,
            vm.uiState.value.privateSessionPermissions[privateTab.id]?.get("https://private-meet.example.com")?.microphone
        )
        assertNull(vm.uiState.value.sitePermissionsMap["https://private-meet.example.com"])

        // Closing private tab destroys private session permissions
        vm.closeTab(privateTab.id)
        assertNull(vm.uiState.value.privateSessionPermissions[privateTab.id])

        // Reset & clear removes persistent origin data
        vm.resetSitePermissions("https://video.example.com", isPrivateTab = false)
        assertNull(vm.uiState.value.sitePermissionsMap["https://video.example.com"])
        vm.clearSitePermissionData("https://video.example.com:8443")
        assertNull(vm.uiState.value.sitePermissionsMap["https://video.example.com:8443"])
    }

    @Test
    fun `viewmodel download handler honors per origin auto download policy`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = BrowserViewModel(app)
        val tabId = vm.uiState.value.activeTabId
        val origin = "https://files.example.com"

        // BLOCK suppresses download dialog
        vm.setSitePermissionState(origin, SitePermissionCategory.AUTO_DOWNLOAD, PermissionState.BLOCK, isPrivateTab = false)
        vm.onDownloadRequested(
            url = "$origin/report.pdf",
            contentDisposition = null,
            mimeType = "application/pdf",
            contentLength = 1024L,
            userAgent = "Mozilla/5.0",
            referer = "$origin/docs",
            isPrivate = false
        )
        assertNull(vm.uiState.value.pendingDownload)

        // ASK queues pendingDownload confirmation
        vm.setSitePermissionState(origin, SitePermissionCategory.AUTO_DOWNLOAD, PermissionState.ASK, isPrivateTab = false)
        vm.onDownloadRequested(
            url = "$origin/report.pdf",
            contentDisposition = null,
            mimeType = "application/pdf",
            contentLength = 1024L,
            userAgent = "Mozilla/5.0",
            referer = "$origin/docs",
            isPrivate = false
        )
        assertNotNull(vm.uiState.value.pendingDownload)
        vm.dismissPendingDownload()
        vm.clearSitePermissionData(origin)
    }

    @Test
    fun `site settings screen renders honest capabilities and navigates to origin detail`() {
        val origin = "https://meet.example.com"
        val uiState = BrowserUiState(
            settings = BrowserSettings(language = AppLanguage.INDONESIAN),
            tabs = listOf(TabItem(id = 1L, url = "$origin/room", isHttps = true)),
            activeTabId = 1L,
            sitePermissionsMap = mapOf(
                origin to SitePermissionSnapshot(
                    origin = origin,
                    host = "meet.example.com",
                    camera = PermissionState.ALLOW,
                    microphone = PermissionState.BLOCK,
                    updatedAt = 5000L
                )
            )
        )

        var selectedOrigin: String? = null
        composeRule.setContent {
            RustLightTheme(darkTheme = true, dynamicColor = false) {
                CompositionLocalProvider(LocalAppStrings provides IndonesianStrings) {
                    SiteSettingsScreen(
                        state = uiState,
                        onBack = {},
                        onSelectOrigin = { selectedOrigin = it },
                        onSetSitePermission = { _, _, _, _, _ -> },
                        onUpdateDefaultPermission = { _, _ -> },
                        onResetOriginPermissions = { _, _, _ -> },
                        onDeleteOriginData = {},
                        onClearAllPermissions = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("site_settings_screen").assertIsDisplayed()
        composeRule.onNodeWithText(IndonesianStrings.permNotificationsTitle).assertIsDisplayed()
        composeRule.onNodeWithText(IndonesianStrings.permNotificationsPartialNote).assertIsDisplayed()

        // Clicking Notifications opens picker with Allow / Ask / Block options
        composeRule.onNodeWithTag("site_default_cat_notifications").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("perm_pick_allow").assertIsDisplayed()
        composeRule.onNodeWithTag("perm_pick_block").assertIsDisplayed()
        composeRule.onNodeWithTag("perm_pick_ask").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // Switch to Sites tab and select saved origin
        composeRule.onNodeWithTag("site_settings_tab_sites").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(origin, substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("site_origin_row_meet.example.com").assertIsDisplayed().performClick()
        assertEquals(origin, selectedOrigin)
    }

    @Test
    fun `quick site settings sheet and web permission prompt render controls and handle clicks`() {
        val origin = "https://meet.example.com"
        val uiState = BrowserUiState(
            settings = BrowserSettings(language = AppLanguage.INDONESIAN),
            tabs = listOf(TabItem(id = 1L, url = "$origin/room", isHttps = true)),
            activeTabId = 1L,
            sitePermissionsMap = mapOf(
                origin to SitePermissionSnapshot(
                    origin = origin,
                    host = "meet.example.com",
                    camera = PermissionState.ALLOW
                )
            )
        )
        var openedAll = false
        var dismissed = false

        composeRule.setContent {
            RustLightTheme(darkTheme = true, dynamicColor = false) {
                CompositionLocalProvider(LocalAppStrings provides IndonesianStrings) {
                    ShieldsBottomSheet(
                        state = uiState,
                        onDismiss = { dismissed = true },
                        onToggleSiteShields = {},
                        onToggleSiteJs = {},
                        onSelectLevel = { _: ProtectionLevel -> },
                        onOpenPrivacyDashboard = {},
                        onSetSitePermission = { _, _, _, _, _ -> },
                        onOpenAllSiteSettings = { openedAll = true }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("quick_site_settings_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_perm_camera").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_perm_microphone").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_perm_geolocation").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_perm_notifications").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_all_site_settings_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertTrue(openedAll)
        assertTrue(dismissed)
    }

    @Test
    fun `web permission prompt overlay invokes allow and block callbacks accurately`() {
        val prompt = PendingWebPermissionPrompt(
            requestId = 99L,
            tabId = 1L,
            origin = "https://studio.example.com",
            host = "studio.example.com",
            isHttps = true,
            isPrivate = false,
            promptType = WebPermissionPromptType.MEDIA_CAPTURE,
            categories = listOf(SitePermissionCategory.CAMERA, SitePermissionCategory.MICROPHONE),
            missingAndroidPermissions = listOf(android.Manifest.permission.CAMERA)
        )
        var capturedAllow: Boolean? = null
        var capturedPersist: Boolean? = null

        composeRule.setContent {
            RustLightTheme(darkTheme = false, dynamicColor = false) {
                CompositionLocalProvider(LocalAppStrings provides IndonesianStrings) {
                    WebPermissionPromptOverlay(
                        prompt = prompt,
                        onRespond = { allow, persist ->
                            capturedAllow = allow
                            capturedPersist = persist
                        }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("web_permission_prompt_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("https://studio.example.com").assertIsDisplayed()
        composeRule.onNodeWithTag("perm_prompt_allow_button").assertIsDisplayed().performClick()
        assertEquals(true, capturedAllow)
        assertEquals(true, capturedPersist)
    }

    @Test
    fun `web permission prompt overlay supports notifications prompt and js bridge script builds safely`() {
        val jsDefault = com.example.core.FingerprintShield.buildNotificationBridgeScript("default")
        assertTrue(jsDefault.contains("window.__rwNotifPermState = 'default'"))
        assertTrue(jsDefault.contains("Notification"))
        assertTrue(jsDefault.contains("requestPermission"))

        val notifPrompt = PendingWebPermissionPrompt(
            requestId = 100L,
            tabId = 1L,
            origin = "https://news.example.com",
            host = "news.example.com",
            isHttps = true,
            isPrivate = false,
            promptType = WebPermissionPromptType.NOTIFICATIONS,
            categories = listOf(SitePermissionCategory.NOTIFICATIONS),
            missingAndroidPermissions = listOf(android.Manifest.permission.POST_NOTIFICATIONS)
        )
        var allowed: Boolean? = null
        composeRule.setContent {
            RustLightTheme(darkTheme = true, dynamicColor = false) {
                CompositionLocalProvider(LocalAppStrings provides IndonesianStrings) {
                    WebPermissionPromptOverlay(
                        prompt = notifPrompt,
                        onRespond = { allow, _ -> allowed = allow }
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(IndonesianStrings.permWebPromptTitleNotifications).assertIsDisplayed()
        composeRule.onNodeWithText("https://news.example.com").assertIsDisplayed()
        composeRule.onNodeWithTag("perm_prompt_allow_button").performClick()
        assertEquals(true, allowed)
    }

    @Test
    fun `permissions api bridge script exposes promptable states for microphone and camera`() {
        val permBridgeJs = com.example.core.FingerprintShield.buildPermissionsBridgeScript()
        assertTrue(permBridgeJs.contains("__rwPermBridge.getPermissionState"))
        assertTrue(permBridgeJs.contains("'microphone': 'MICROPHONE'"))
        assertTrue(permBridgeJs.contains("'camera': 'CAMERA'"))
        assertTrue(permBridgeJs.contains("__rwRefreshPermStatuses"))
        assertTrue(permBridgeJs.contains("navigator"))
    }

    @Test
    fun `microphone diagnostic covers first ask permanent denial hardware privacy busy and insecure http`() {
        // 1. Website asks for mic first time -> PROMPT_SITE
        val firstAsk = SitePermissionPolicyEngine.diagnoseMicrophone(
            originUrl = "https://chatgpt.com/chat",
            siteState = null,
            defaultState = PermissionState.ASK,
            isPrivate = false,
            hasMicHardware = true,
            androidPermGranted = false,
            androidPermPermanentlyDenied = false,
            androidPrivacyBlocked = false,
            micInUseByOtherApp = false
        )
        assertEquals(MicrophoneDiagnosticStatus.PROMPT_SITE, firstAsk.status)
        assertFalse(firstAsk.canGrantWebView)

        // 2 & 5. Site ALLOW + OS granted + ready hardware -> READY
        val ready = SitePermissionPolicyEngine.diagnoseMicrophone(
            originUrl = "https://gemini.google.com/app",
            siteState = PermissionState.ALLOW,
            defaultState = PermissionState.ASK,
            isPrivate = false,
            hasMicHardware = true,
            androidPermGranted = true,
            androidPermPermanentlyDenied = false,
            androidPrivacyBlocked = false,
            micInUseByOtherApp = false
        )
        assertEquals(MicrophoneDiagnosticStatus.READY, ready.status)
        assertTrue(ready.canGrantWebView)

        // 3. Site blocked -> SITE_BLOCKED
        val blocked = SitePermissionPolicyEngine.diagnoseMicrophone(
            originUrl = "https://claude.ai/",
            siteState = PermissionState.BLOCK,
            defaultState = PermissionState.ASK,
            isPrivate = false,
            hasMicHardware = true,
            androidPermGranted = true,
            androidPermPermanentlyDenied = false,
            androidPrivacyBlocked = false,
            micInUseByOtherApp = false
        )
        assertEquals(MicrophoneDiagnosticStatus.SITE_BLOCKED, blocked.status)
        assertFalse(blocked.canGrantWebView)

        // 4. Permanently denied -> ANDROID_PERM_PERMANENTLY_DENIED with Settings CTA
        val permDenied = SitePermissionPolicyEngine.diagnoseMicrophone(
            originUrl = "https://chatgpt.com/",
            siteState = PermissionState.ALLOW,
            defaultState = PermissionState.ASK,
            isPrivate = false,
            hasMicHardware = true,
            androidPermGranted = false,
            androidPermPermanentlyDenied = true,
            androidPrivacyBlocked = false,
            micInUseByOtherApp = false
        )
        assertEquals(MicrophoneDiagnosticStatus.ANDROID_PERM_PERMANENTLY_DENIED, permDenied.status)
        assertTrue(permDenied.shouldOpenAppSettings)

        // 7. Non-HTTPS site -> INSECURE_HTTP
        val httpDenied = SitePermissionPolicyEngine.diagnoseMicrophone(
            originUrl = "http://voice.example.com/",
            siteState = PermissionState.ALLOW,
            defaultState = PermissionState.ALLOW,
            isPrivate = false,
            hasMicHardware = true,
            androidPermGranted = true,
            androidPermPermanentlyDenied = false,
            androidPrivacyBlocked = false,
            micInUseByOtherApp = false
        )
        assertEquals(MicrophoneDiagnosticStatus.INSECURE_HTTP, httpDenied.status)

        // 10. Hardware unavailable, OS privacy toggle off, mic in use by other app
        assertEquals(
            MicrophoneDiagnosticStatus.NO_HARDWARE,
            SitePermissionPolicyEngine.diagnoseMicrophone(
                originUrl = "https://meet.example.com/",
                siteState = PermissionState.ALLOW,
                defaultState = PermissionState.ASK,
                isPrivate = false,
                hasMicHardware = false,
                androidPermGranted = true,
                androidPermPermanentlyDenied = false,
                androidPrivacyBlocked = false,
                micInUseByOtherApp = false
            ).status
        )
        assertEquals(
            MicrophoneDiagnosticStatus.PRIVACY_CONTROLS_DISABLED,
            SitePermissionPolicyEngine.diagnoseMicrophone(
                originUrl = "https://meet.example.com/",
                siteState = PermissionState.ALLOW,
                defaultState = PermissionState.ASK,
                isPrivate = false,
                hasMicHardware = true,
                androidPermGranted = true,
                androidPermPermanentlyDenied = false,
                androidPrivacyBlocked = true,
                micInUseByOtherApp = false
            ).status
        )
        assertEquals(
            MicrophoneDiagnosticStatus.MIC_IN_USE,
            SitePermissionPolicyEngine.diagnoseMicrophone(
                originUrl = "https://meet.example.com/",
                siteState = PermissionState.ALLOW,
                defaultState = PermissionState.ASK,
                isPrivate = false,
                hasMicHardware = true,
                androidPermGranted = true,
                androidPermPermanentlyDenied = false,
                androidPrivacyBlocked = false,
                micInUseByOtherApp = true
            ).status
        )

        // 11. Private tab ignores inherited ALLOW unless explicitly set in session
        assertEquals(
            MicrophoneDiagnosticStatus.PROMPT_SITE,
            SitePermissionPolicyEngine.diagnoseMicrophone(
                originUrl = "https://chatgpt.com/",
                siteState = null,
                defaultState = PermissionState.ALLOW,
                isPrivate = true,
                hasMicHardware = true,
                androidPermGranted = true,
                androidPermPermanentlyDenied = false,
                androidPrivacyBlocked = false,
                micInUseByOtherApp = false
            ).status
        )
    }

    @Test
    fun `webview resource filter grants strictly approved microphone resource only`() {
        val micOnly = WebViewPool.filterApprovedMediaResources(
            requestedResources = listOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE),
            audioApproved = true,
            videoApproved = false,
            protectedMediaApproved = false
        )
        assertEquals(listOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE), micOnly)

        // When site requested both camera & mic, never blanket-grant video if only audio is approved
        val micApprovedVideoDenied = WebViewPool.filterApprovedMediaResources(
            requestedResources = listOf(
                PermissionRequest.RESOURCE_AUDIO_CAPTURE,
                PermissionRequest.RESOURCE_VIDEO_CAPTURE
            ),
            audioApproved = true,
            videoApproved = false,
            protectedMediaApproved = false
        )
        assertEquals(listOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE), micApprovedVideoDenied)

        // Unknown / unrequested resources are never granted
        val unknownIgnored = WebViewPool.filterApprovedMediaResources(
            requestedResources = listOf(PermissionRequest.RESOURCE_MIDI_SYSEX),
            audioApproved = true,
            videoApproved = true,
            protectedMediaApproved = true
        )
        assertTrue(unknownIgnored.isEmpty())
    }

    @Test
    fun `microphone prompt ui displays purpose remember choice status pills and permanent denial settings cta`() {
        val prompt = PendingWebPermissionPrompt(
            requestId = 202L,
            tabId = 1L,
            origin = "https://chatgpt.com",
            host = "chatgpt.com",
            isHttps = true,
            isPrivate = false,
            promptType = WebPermissionPromptType.MEDIA_CAPTURE,
            categories = listOf(SitePermissionCategory.MICROPHONE),
            requestedResources = listOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE),
            missingAndroidPermissions = listOf(Manifest.permission.RECORD_AUDIO),
            currentSiteState = PermissionState.ASK
        )
        var onceAllowed = false
        var oncePersist = true

        composeRule.setContent {
            RustLightTheme(darkTheme = true, dynamicColor = false) {
                CompositionLocalProvider(LocalAppStrings provides IndonesianStrings) {
                    WebPermissionPromptOverlay(
                        prompt = prompt,
                        onRespond = { allow, persist ->
                            onceAllowed = allow
                            oncePersist = persist
                        }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(IndonesianStrings.permWebPromptTitleMic).assertIsDisplayed()
        composeRule.onNodeWithText(IndonesianStrings.permWebPromptPurposeMic).assertIsDisplayed()
        composeRule.onNodeWithText(IndonesianStrings.permWebPromptRememberChoice).assertIsDisplayed()
        composeRule.onNodeWithText(IndonesianStrings.permStatusAsk).assertIsDisplayed()
        composeRule.onNodeWithTag("perm_prompt_allow_once_button").performClick()
        assertTrue(onceAllowed)
        assertFalse(oncePersist)
    }

    @Test
    fun `permanent denial diagnostic dialog opens app settings and prompt dismissal cancels cleanly`() {
        var openedAppSettings = false
        var dismissed = false
        val alert = PermissionDiagnosticAlert(
            originUrl = "https://gemini.google.com",
            statusCode = MicrophoneDiagnosticStatus.ANDROID_PERM_PERMANENTLY_DENIED.code,
            categories = listOf(SitePermissionCategory.MICROPHONE),
            shouldOpenAppSettings = true
        )

        composeRule.setContent {
            RustLightTheme(darkTheme = false, dynamicColor = false) {
                CompositionLocalProvider(LocalAppStrings provides IndonesianStrings) {
                    PermissionDiagnosticDialog(
                        alert = alert,
                        onOpenAppSettings = { openedAppSettings = true },
                        onDismiss = { dismissed = true }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("permission_diagnostic_dialog").assertIsDisplayed()
        composeRule.onNodeWithText(IndonesianStrings.permDiagPermanentDeniedTitle).assertIsDisplayed()
        composeRule.onNodeWithTag("permission_open_app_settings_button")
            .assertIsDisplayed()
            .performClick()
        assertTrue(openedAppSettings)

        // Scenario 9: ViewModel prompt cancellation & permanent denial state clearance
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = BrowserViewModel(app)
        vm.onRequestWebPermissionPrompt(
            PendingWebPermissionPrompt(
                requestId = 555L,
                tabId = 1L,
                origin = "https://claude.ai",
                host = "claude.ai",
                isHttps = true,
                isPrivate = false,
                promptType = WebPermissionPromptType.MEDIA_CAPTURE,
                categories = listOf(SitePermissionCategory.MICROPHONE),
                requestedResources = listOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE),
                missingAndroidPermissions = listOf(Manifest.permission.RECORD_AUDIO)
            )
        )
        assertNotNull(vm.uiState.value.pendingWebPermissionPrompt)
        vm.onDismissWebPermissionPrompt(555L)
        assertNull(vm.uiState.value.pendingWebPermissionPrompt)

        // Scenario 6: Microphone permission change and reset in Site Settings
        vm.setSitePermissionState("https://claude.ai", SitePermissionCategory.MICROPHONE, PermissionState.BLOCK, isPrivateTab = false)
        assertEquals(PermissionState.BLOCK, vm.uiState.value.sitePermissionsMap["https://claude.ai"]?.microphone)
        vm.resetSitePermissions("https://claude.ai", isPrivateTab = false)
        assertNull(vm.uiState.value.sitePermissionsMap["https://claude.ai"])

        // Scenario 4: ViewModel records PermissionDiagnosticAlert when Android reports permanent denial
        vm.onRequestWebPermissionPrompt(
            PendingWebPermissionPrompt(
                requestId = 556L,
                tabId = 1L,
                origin = "https://claude.ai",
                host = "claude.ai",
                isHttps = true,
                isPrivate = false,
                promptType = WebPermissionPromptType.MEDIA_CAPTURE,
                categories = listOf(SitePermissionCategory.MICROPHONE),
                requestedResources = listOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE),
                missingAndroidPermissions = listOf(Manifest.permission.RECORD_AUDIO)
            )
        )
        vm.respondToWebPermissionPrompt(allow = true, persistChoice = true)
        val pendingGrant = vm.uiState.value.pendingAndroidPermissionGrant
        if (pendingGrant != null) {
            vm.onAndroidPermissionsResultForPrompt(
                grantedMap = mapOf(Manifest.permission.RECORD_AUDIO to false),
                permanentlyDeniedPermissions = setOf(Manifest.permission.RECORD_AUDIO)
            )
            assertEquals(
                MicrophoneDiagnosticStatus.ANDROID_PERM_PERMANENTLY_DENIED.code,
                vm.uiState.value.permissionDiagnosticAlert?.statusCode
            )
            assertTrue(vm.uiState.value.permissionDiagnosticAlert?.shouldOpenAppSettings == true)
            vm.dismissPermissionDiagnosticAlert()
            assertNull(vm.uiState.value.permissionDiagnosticAlert)
        }
    }

    @Test
    fun `manifest declares modify audio settings and environment inspector avoids false positives`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pm = context.packageManager
        val pkgInfo = pm.getPackageInfo(context.packageName, android.content.pm.PackageManager.GET_PERMISSIONS)
        val perms = pkgInfo.requestedPermissions?.toSet().orEmpty()
        assertTrue(perms.contains(Manifest.permission.RECORD_AUDIO))
        assertTrue(perms.contains(Manifest.permission.MODIFY_AUDIO_SETTINGS))

        assertFalse(MicrophoneEnvironmentInspector.isMicrophonePrivacySilenced(context))
        val am = context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
        am.mode = android.media.AudioManager.MODE_NORMAL
        assertFalse(MicrophoneEnvironmentInspector.isMicrophoneBusyByOtherApp(context, ownBrowserHasActiveMic = false))
        am.mode = android.media.AudioManager.MODE_IN_COMMUNICATION
        assertFalse(MicrophoneEnvironmentInspector.isMicrophoneBusyByOtherApp(context, ownBrowserHasActiveMic = false))
        am.mode = android.media.AudioManager.MODE_IN_CALL
        assertTrue(MicrophoneEnvironmentInspector.isMicrophoneBusyByOtherApp(context, ownBrowserHasActiveMic = false))
        am.mode = android.media.AudioManager.MODE_NORMAL
    }
}

