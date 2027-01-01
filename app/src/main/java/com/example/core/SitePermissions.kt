package com.example.core

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.SensorPrivacyManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

enum class PermissionState(val code: String) {
    ASK("ASK"),
    ALLOW("ALLOW"),
    BLOCK("BLOCK"),
    NOT_SUPPORTED("NOT_SUPPORTED");

    companion object {
        fun fromCode(raw: String?): PermissionState? = when (raw?.trim()?.uppercase()) {
            "ALLOW", "ALLOWED" -> ALLOW
            "BLOCK", "DENY", "BLOCKED" -> BLOCK
            "ASK", "PROMPT" -> ASK
            "NOT_SUPPORTED", "UNSUPPORTED" -> NOT_SUPPORTED
            else -> null
        }
    }
}

enum class SitePermissionGroup {
    DEVICE,
    WEBSITE_BEHAVIOR
}

enum class WebViewCapabilitySupport {
    ENFORCED,
    PARTIAL_JS,
    GLOBAL_WEBVIEW,
    UNSUPPORTED
}

enum class SitePermissionCategory(
    val code: String,
    val group: SitePermissionGroup,
    val capabilitySupport: WebViewCapabilitySupport,
    val defaultState: PermissionState,
    val allowedStates: List<PermissionState>,
    val showInQuickSettings: Boolean = false
) {
    CAMERA(
        code = "CAMERA",
        group = SitePermissionGroup.DEVICE,
        capabilitySupport = WebViewCapabilitySupport.ENFORCED,
        defaultState = PermissionState.ASK,
        allowedStates = listOf(PermissionState.ASK, PermissionState.ALLOW, PermissionState.BLOCK),
        showInQuickSettings = true
    ),
    MICROPHONE(
        code = "MICROPHONE",
        group = SitePermissionGroup.DEVICE,
        capabilitySupport = WebViewCapabilitySupport.ENFORCED,
        defaultState = PermissionState.ASK,
        allowedStates = listOf(PermissionState.ASK, PermissionState.ALLOW, PermissionState.BLOCK),
        showInQuickSettings = true
    ),
    LOCATION(
        code = "GEOLOCATION",
        group = SitePermissionGroup.DEVICE,
        capabilitySupport = WebViewCapabilitySupport.ENFORCED,
        defaultState = PermissionState.ASK,
        allowedStates = listOf(PermissionState.ASK, PermissionState.ALLOW, PermissionState.BLOCK),
        showInQuickSettings = true
    ),
    NOTIFICATIONS(
        code = "NOTIFICATIONS",
        group = SitePermissionGroup.DEVICE,
        capabilitySupport = WebViewCapabilitySupport.PARTIAL_JS,
        defaultState = PermissionState.ASK,
        allowedStates = listOf(PermissionState.ASK, PermissionState.ALLOW, PermissionState.BLOCK),
        showInQuickSettings = true
    ),
    CLIPBOARD(
        code = "CLIPBOARD",
        group = SitePermissionGroup.WEBSITE_BEHAVIOR,
        capabilitySupport = WebViewCapabilitySupport.PARTIAL_JS,
        defaultState = PermissionState.ASK,
        allowedStates = listOf(PermissionState.ASK, PermissionState.ALLOW, PermissionState.BLOCK)
    ),
    POPUPS(
        code = "POPUPS",
        group = SitePermissionGroup.WEBSITE_BEHAVIOR,
        capabilitySupport = WebViewCapabilitySupport.ENFORCED,
        defaultState = PermissionState.BLOCK,
        allowedStates = listOf(PermissionState.ALLOW, PermissionState.BLOCK)
    ),
    AUTO_DOWNLOAD(
        code = "AUTO_DOWNLOAD",
        group = SitePermissionGroup.WEBSITE_BEHAVIOR,
        capabilitySupport = WebViewCapabilitySupport.ENFORCED,
        defaultState = PermissionState.ASK,
        allowedStates = listOf(PermissionState.ASK, PermissionState.ALLOW, PermissionState.BLOCK)
    ),
    AUTOPLAY(
        code = "AUTOPLAY",
        group = SitePermissionGroup.WEBSITE_BEHAVIOR,
        capabilitySupport = WebViewCapabilitySupport.ENFORCED,
        defaultState = PermissionState.BLOCK,
        allowedStates = listOf(PermissionState.ALLOW, PermissionState.BLOCK)
    ),
    JAVASCRIPT(
        code = "JAVASCRIPT",
        group = SitePermissionGroup.WEBSITE_BEHAVIOR,
        capabilitySupport = WebViewCapabilitySupport.ENFORCED,
        defaultState = PermissionState.ALLOW,
        allowedStates = listOf(PermissionState.ALLOW, PermissionState.BLOCK)
    ),
    COOKIES(
        code = "COOKIES",
        group = SitePermissionGroup.WEBSITE_BEHAVIOR,
        capabilitySupport = WebViewCapabilitySupport.GLOBAL_WEBVIEW,
        defaultState = PermissionState.ALLOW,
        allowedStates = listOf(PermissionState.ALLOW, PermissionState.BLOCK)
    ),
    SITE_STORAGE(
        code = "SITE_STORAGE",
        group = SitePermissionGroup.WEBSITE_BEHAVIOR,
        capabilitySupport = WebViewCapabilitySupport.ENFORCED,
        defaultState = PermissionState.ALLOW,
        allowedStates = listOf(PermissionState.ALLOW, PermissionState.BLOCK)
    ),
    FILE_ACCESS(
        code = "FILE_ACCESS",
        group = SitePermissionGroup.WEBSITE_BEHAVIOR,
        capabilitySupport = WebViewCapabilitySupport.ENFORCED,
        defaultState = PermissionState.ASK,
        allowedStates = listOf(PermissionState.ASK, PermissionState.ALLOW, PermissionState.BLOCK)
    );

    fun coerceSupportedState(candidate: PermissionState): PermissionState {
        if (capabilitySupport == WebViewCapabilitySupport.UNSUPPORTED) {
            return PermissionState.NOT_SUPPORTED
        }
        if (candidate in allowedStates) return candidate
        return when (candidate) {
            PermissionState.ASK -> if (PermissionState.ASK in allowedStates) PermissionState.ASK else defaultState
            PermissionState.ALLOW -> if (PermissionState.ALLOW in allowedStates) PermissionState.ALLOW else defaultState
            PermissionState.BLOCK -> if (PermissionState.BLOCK in allowedStates) PermissionState.BLOCK else defaultState
            PermissionState.NOT_SUPPORTED -> defaultState
        }
    }

    companion object {
        fun fromCode(code: String?): SitePermissionCategory? =
            entries.firstOrNull { it.code.equals(code?.trim(), ignoreCase = true) }

        val deviceCategories: List<SitePermissionCategory> =
            entries.filter { it.group == SitePermissionGroup.DEVICE }

        val behaviorCategories: List<SitePermissionCategory> =
            entries.filter { it.group == SitePermissionGroup.WEBSITE_BEHAVIOR }

        val quickSettingsCategories: List<SitePermissionCategory> =
            entries.filter { it.showInQuickSettings }
    }
}

data class CanonicalOriginInfo(
    val origin: String,
    val scheme: String,
    val host: String,
    val port: Int?,
    val isHttps: Boolean,
    val isSecureContext: Boolean,
    val isSuspiciousPunycode: Boolean
)

enum class PolicyAction {
    ALLOW,
    DENY,
    PROMPT_SITE,
    PROMPT_ANDROID,
    UNSUPPORTED;

    companion object {
        fun fromCode(code: String?): PolicyAction = when (code?.trim()?.uppercase()) {
            "ALLOW" -> ALLOW
            "PROMPT_SITE" -> PROMPT_SITE
            "PROMPT_ANDROID" -> PROMPT_ANDROID
            "UNSUPPORTED" -> UNSUPPORTED
            else -> DENY
        }
    }
}

data class SitePermissionPolicyOutcome(
    val action: PolicyAction,
    val canonicalOrigin: String,
    val reason: String
)

enum class MicrophoneDiagnosticStatus(val code: String) {
    READY("READY"),
    PROMPT_SITE("PROMPT_SITE"),
    PROMPT_ANDROID("PROMPT_ANDROID"),
    INVALID_ORIGIN("INVALID_ORIGIN"),
    UNTRUSTED_ORIGIN("UNTRUSTED_ORIGIN"),
    INSECURE_HTTP("INSECURE_HTTP"),
    NO_HARDWARE("NO_HARDWARE"),
    PRIVACY_CONTROLS_DISABLED("PRIVACY_CONTROLS_DISABLED"),
    SITE_BLOCKED("SITE_BLOCKED"),
    ANDROID_PERM_PERMANENTLY_DENIED("ANDROID_PERM_PERMANENTLY_DENIED"),
    MIC_IN_USE("MIC_IN_USE");

    companion object {
        fun fromCode(raw: String?): MicrophoneDiagnosticStatus =
            entries.firstOrNull { it.code.equals(raw?.trim(), ignoreCase = true) } ?: SITE_BLOCKED
    }
}

data class MicrophoneDiagnosticOutcome(
    val status: MicrophoneDiagnosticStatus,
    val canGrantWebView: Boolean,
    val shouldOpenAppSettings: Boolean,
    val canonicalOrigin: String
)

data class PermissionDiagnosticAlert(
    val originUrl: String,
    val statusCode: String,
    val categories: List<SitePermissionCategory>,
    val shouldOpenAppSettings: Boolean = false
)

enum class WebPermissionPromptType {
    MEDIA_CAPTURE,
    GEOLOCATION,
    NOTIFICATIONS,
    FILE_ACCESS,
    CLIPBOARD
}

data class PendingWebPermissionPrompt(
    val requestId: Long,
    val tabId: Long,
    val origin: String,
    val host: String,
    val isHttps: Boolean,
    val isPrivate: Boolean,
    val promptType: WebPermissionPromptType,
    val categories: List<SitePermissionCategory>,
    val requestedResources: List<String> = emptyList(),
    val missingAndroidPermissions: List<String> = emptyList(),
    val currentSiteState: PermissionState = PermissionState.ASK
)

data class PendingAndroidPermissionGrant(
    val requestId: Long,
    val tabId: Long,
    val origin: String,
    val categories: List<SitePermissionCategory>,
    val persistSiteAllow: Boolean,
    val requiredAndroidPermissions: List<String>
)

data class SitePermissionSnapshot(
    val origin: String,
    val host: String,
    val camera: PermissionState? = null,
    val microphone: PermissionState? = null,
    val location: PermissionState? = null,
    val notifications: PermissionState? = null,
    val clipboard: PermissionState? = null,
    val popups: PermissionState? = null,
    val autoDownload: PermissionState? = null,
    val autoplay: PermissionState? = null,
    val javascript: PermissionState? = null,
    val cookies: PermissionState? = null,
    val siteStorage: PermissionState? = null,
    val fileAccess: PermissionState? = null,
    val updatedAt: Long = 0L
) {
    fun stateFor(category: SitePermissionCategory): PermissionState? = when (category) {
        SitePermissionCategory.CAMERA -> camera
        SitePermissionCategory.MICROPHONE -> microphone
        SitePermissionCategory.LOCATION -> location
        SitePermissionCategory.NOTIFICATIONS -> notifications
        SitePermissionCategory.CLIPBOARD -> clipboard
        SitePermissionCategory.POPUPS -> popups
        SitePermissionCategory.AUTO_DOWNLOAD -> autoDownload
        SitePermissionCategory.AUTOPLAY -> autoplay
        SitePermissionCategory.JAVASCRIPT -> javascript
        SitePermissionCategory.COOKIES -> cookies
        SitePermissionCategory.SITE_STORAGE -> siteStorage
        SitePermissionCategory.FILE_ACCESS -> fileAccess
    }

    fun withCategoryState(
        category: SitePermissionCategory,
        state: PermissionState?,
        nowMs: Long = System.currentTimeMillis()
    ): SitePermissionSnapshot {
        val cleaned = state?.let { category.coerceSupportedState(it) }
        return when (category) {
            SitePermissionCategory.CAMERA -> copy(camera = cleaned, updatedAt = nowMs)
            SitePermissionCategory.MICROPHONE -> copy(microphone = cleaned, updatedAt = nowMs)
            SitePermissionCategory.LOCATION -> copy(location = cleaned, updatedAt = nowMs)
            SitePermissionCategory.NOTIFICATIONS -> copy(notifications = cleaned, updatedAt = nowMs)
            SitePermissionCategory.CLIPBOARD -> copy(clipboard = cleaned, updatedAt = nowMs)
            SitePermissionCategory.POPUPS -> copy(popups = cleaned, updatedAt = nowMs)
            SitePermissionCategory.AUTO_DOWNLOAD -> copy(autoDownload = cleaned, updatedAt = nowMs)
            SitePermissionCategory.AUTOPLAY -> copy(autoplay = cleaned, updatedAt = nowMs)
            SitePermissionCategory.JAVASCRIPT -> copy(javascript = cleaned, updatedAt = nowMs)
            SitePermissionCategory.COOKIES -> copy(cookies = cleaned, updatedAt = nowMs)
            SitePermissionCategory.SITE_STORAGE -> copy(siteStorage = cleaned, updatedAt = nowMs)
            SitePermissionCategory.FILE_ACCESS -> copy(fileAccess = cleaned, updatedAt = nowMs)
        }
    }

    fun hasAnyExplicitRule(): Boolean =
        SitePermissionCategory.entries.any { cat ->
            cat.capabilitySupport != WebViewCapabilitySupport.UNSUPPORTED && stateFor(cat) != null
        }

    fun customRuleCount(): Int =
        SitePermissionCategory.entries.count { cat ->
            cat.capabilitySupport != WebViewCapabilitySupport.UNSUPPORTED && stateFor(cat) != null
        }
}

object SitePermissionOriginValidator {
    private val IPV6_INNER_REGEX = Regex("^[0-9a-f:.]+$")

    private fun isValidHostnameChar(c: Char): Boolean =
        (c in 'a'..'z') || (c in '0'..'9') || c == '-' || c == '.' || c == '_'

    private fun isLocalhostName(host: String): Boolean =
        host == "localhost" ||
            host == "127.0.0.1" ||
            host == "[::1]" ||
            host == "::1" ||
            host.endsWith(".localhost")

    fun canonicalize(rawUrl: String): CanonicalOriginInfo? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return null
        NativeBridge.canonicalizeOrigin(trimmed)?.let { native ->
            return CanonicalOriginInfo(
                origin = native.origin,
                scheme = native.scheme,
                host = native.host,
                port = native.port,
                isHttps = native.isHttps,
                isSecureContext = native.isSecureContext,
                isSuspiciousPunycode = native.isSuspiciousPunycode
            )
        }

        if (trimmed.any { it.code <= 0x20 || it.code == 0x7F }) return null
        val schemeSep = trimmed.indexOf("://")
        if (schemeSep <= 0) return null
        val scheme = trimmed.substring(0, schemeSep).lowercase()
        if (scheme != "http" && scheme != "https") return null

        val afterScheme = trimmed.substring(schemeSep + 3)
        var endIdx = afterScheme.length
        for (i in afterScheme.indices) {
            val ch = afterScheme[i]
            if (ch == '/' || ch == '?' || ch == '#') {
                endIdx = i
                break
            }
        }
        val authority = afterScheme.substring(0, endIdx)
        if (authority.isEmpty() || '@' in authority) return null

        val rawHost: String
        val rawPort: String?
        if (authority.startsWith('[')) {
            val closeBracket = authority.indexOf(']')
            if (closeBracket < 0) return null
            val hostSlice = authority.substring(0, closeBracket + 1)
            val rest = authority.substring(closeBracket + 1)
            when {
                rest.isEmpty() -> {
                    rawHost = hostSlice
                    rawPort = null
                }
                rest.startsWith(':') -> {
                    rawHost = hostSlice
                    rawPort = rest.substring(1)
                }
                else -> return null
            }
        } else {
            val colon = authority.lastIndexOf(':')
            if (colon >= 0) {
                val before = authority.substring(0, colon)
                if (':' in before) return null
                rawHost = before
                rawPort = authority.substring(colon + 1)
            } else {
                rawHost = authority
                rawPort = null
            }
        }

        val host = rawHost.trimEnd('.').lowercase()
        if (host.isEmpty() || host.length > 253) return null
        if (host.startsWith('[')) {
            if (!host.endsWith(']') || host.length < 4) return null
            val inner = host.substring(1, host.length - 1)
            if (!IPV6_INNER_REGEX.matches(inner)) return null
        } else {
            if (host.startsWith('.') || ".." in host || host.any { !isValidHostnameChar(it) }) {
                return null
            }
            val labels = host.split('.')
            if (labels.any { it.isEmpty() || it.startsWith('-') || it.endsWith('-') || it.length > 63 }) {
                return null
            }
        }

        val parsedPort: Int? = if (rawPort == null) {
            null
        } else {
            if (rawPort.isEmpty() || rawPort.any { it !in '0'..'9' }) return null
            val p = rawPort.toIntOrNull() ?: return null
            if (p !in 1..65535) return null
            val isDefault = (scheme == "https" && p == 443) || (scheme == "http" && p == 80)
            if (isDefault) null else p
        }

        val origin = if (parsedPort != null) "$scheme://$host:$parsedPort" else "$scheme://$host"
        val isHttps = scheme == "https"
        val isSecureContext = isHttps || isLocalhostName(host)
        val isSuspiciousPunycode = host.contains("xn--")
        return CanonicalOriginInfo(
            origin = origin,
            scheme = scheme,
            host = host,
            port = parsedPort,
            isHttps = isHttps,
            isSecureContext = isSecureContext,
            isSuspiciousPunycode = isSuspiciousPunycode
        )
    }

    fun isSameOrigin(urlA: String?, urlB: String?): Boolean {
        if (urlA.isNullOrBlank() || urlB.isNullOrBlank()) return false
        val a = canonicalize(urlA) ?: return false
        val b = canonicalize(urlB) ?: return false
        return a.origin == b.origin
    }
}

object SitePermissionPolicyEngine {
    fun defaultStateFor(
        category: SitePermissionCategory,
        settings: BrowserSettings
    ): PermissionState {
        if (category.capabilitySupport == WebViewCapabilitySupport.UNSUPPORTED) {
            return PermissionState.NOT_SUPPORTED
        }
        val configured = when (category) {
            SitePermissionCategory.CAMERA -> settings.defaultPermCamera
            SitePermissionCategory.MICROPHONE -> settings.defaultPermMicrophone
            SitePermissionCategory.LOCATION -> settings.defaultPermLocation
            SitePermissionCategory.NOTIFICATIONS -> settings.defaultPermNotifications
            SitePermissionCategory.CLIPBOARD -> settings.defaultPermClipboard
            SitePermissionCategory.POPUPS -> if (settings.blockPopups) PermissionState.BLOCK else PermissionState.ALLOW
            SitePermissionCategory.AUTO_DOWNLOAD -> settings.defaultPermAutoDownload
            SitePermissionCategory.AUTOPLAY -> settings.defaultPermAutoplay
            SitePermissionCategory.JAVASCRIPT -> if (settings.javascriptEnabled) PermissionState.ALLOW else PermissionState.BLOCK
            SitePermissionCategory.COOKIES -> settings.defaultPermCookies
            SitePermissionCategory.SITE_STORAGE -> settings.defaultPermSiteStorage
            SitePermissionCategory.FILE_ACCESS -> settings.defaultPermFileAccess
        }
        return category.coerceSupportedState(configured)
    }

    fun effectiveStateFor(
        originInfo: CanonicalOriginInfo?,
        category: SitePermissionCategory,
        snapshot: SitePermissionSnapshot?,
        settings: BrowserSettings,
        legacySiteSetting: SiteSettingEntity? = null,
        isPrivate: Boolean = false
    ): PermissionState {
        if (category.capabilitySupport == WebViewCapabilitySupport.UNSUPPORTED) {
            return PermissionState.NOT_SUPPORTED
        }
        val explicit = snapshot?.stateFor(category)
            ?: if (category == SitePermissionCategory.JAVASCRIPT && legacySiteSetting != null) {
                if (legacySiteSetting.javascriptAllowed) PermissionState.ALLOW else PermissionState.BLOCK
            } else {
                null
            }
        val resolved = explicit ?: defaultStateFor(category, settings)
        val coerced = category.coerceSupportedState(resolved)
        if (isPrivate &&
            explicit == null &&
            coerced == PermissionState.ALLOW &&
            (category == SitePermissionCategory.CAMERA ||
                category == SitePermissionCategory.MICROPHONE ||
                category == SitePermissionCategory.LOCATION ||
                category == SitePermissionCategory.NOTIFICATIONS)
        ) {
            return PermissionState.ASK
        }
        if (originInfo != null &&
            (category == SitePermissionCategory.CAMERA ||
                category == SitePermissionCategory.MICROPHONE ||
                category == SitePermissionCategory.LOCATION ||
                category == SitePermissionCategory.NOTIFICATIONS ||
                category == SitePermissionCategory.CLIPBOARD) &&
            (!originInfo.isSecureContext || originInfo.isSuspiciousPunycode)
        ) {
            return PermissionState.BLOCK
        }
        return coerced
    }

    fun evaluate(
        originUrl: String,
        permissionCode: String,
        siteState: PermissionState?,
        defaultState: PermissionState,
        isPrivate: Boolean,
        androidRuntimeGranted: Boolean
    ): SitePermissionPolicyOutcome {
        NativeBridge.evaluateSitePermissionPolicy(
            originUrl = originUrl,
            permissionCode = permissionCode,
            siteStateCode = siteState?.code.orEmpty(),
            defaultStateCode = defaultState.code,
            isPrivate = isPrivate,
            androidRuntimeGranted = androidRuntimeGranted
        )?.let { native ->
            return SitePermissionPolicyOutcome(
                action = PolicyAction.fromCode(native.actionCode),
                canonicalOrigin = native.canonicalOrigin,
                reason = native.reason
            )
        }

        val perm = permissionCode.trim().uppercase()
        val known = SitePermissionCategory.fromCode(perm) != null || perm == "PROTECTED_MEDIA"
        if (!known) {
            return SitePermissionPolicyOutcome(PolicyAction.DENY, "", "unsupported_resource")
        }
        val origin = SitePermissionOriginValidator.canonicalize(originUrl)
            ?: return SitePermissionPolicyOutcome(PolicyAction.DENY, "", "invalid_origin")
        val isDevicePromptable = perm == "CAMERA" || perm == "MICROPHONE" || perm == "GEOLOCATION" || perm == "NOTIFICATIONS"
        val isSensitiveContext = isDevicePromptable || perm == "CLIPBOARD"
        if (isSensitiveContext && origin.isSuspiciousPunycode) {
            return SitePermissionPolicyOutcome(PolicyAction.DENY, origin.origin, "untrusted_punycode_origin")
        }
        if (isSensitiveContext && !origin.isSecureContext) {
            return SitePermissionPolicyOutcome(PolicyAction.DENY, origin.origin, "insecure_http_origin")
        }
        if (isPrivate && perm == "PROTECTED_MEDIA") {
            return SitePermissionPolicyOutcome(PolicyAction.DENY, origin.origin, "disabled_in_private_mode")
        }
        var effective = siteState ?: defaultState
        if (isPrivate && isDevicePromptable && siteState == null && effective == PermissionState.ALLOW) {
            effective = PermissionState.ASK
        }
        return when (effective) {
            PermissionState.NOT_SUPPORTED ->
                SitePermissionPolicyOutcome(PolicyAction.UNSUPPORTED, origin.origin, "not_supported")
            PermissionState.BLOCK ->
                SitePermissionPolicyOutcome(PolicyAction.DENY, origin.origin, "blocked_by_policy")
            PermissionState.ASK -> when (perm) {
                "CAMERA", "MICROPHONE", "GEOLOCATION", "NOTIFICATIONS", "CLIPBOARD", "AUTO_DOWNLOAD", "FILE_ACCESS" ->
                    SitePermissionPolicyOutcome(PolicyAction.PROMPT_SITE, origin.origin, "ask_every_time")
                "POPUPS", "AUTOPLAY", "PROTECTED_MEDIA" ->
                    SitePermissionPolicyOutcome(PolicyAction.DENY, origin.origin, "default_deny")
                else ->
                    SitePermissionPolicyOutcome(PolicyAction.ALLOW, origin.origin, "default_allow")
            }
            PermissionState.ALLOW -> {
                if (isDevicePromptable && !androidRuntimeGranted) {
                    SitePermissionPolicyOutcome(
                        PolicyAction.PROMPT_ANDROID,
                        origin.origin,
                        "android_runtime_permission_required"
                    )
                } else {
                    SitePermissionPolicyOutcome(PolicyAction.ALLOW, origin.origin, "allowed")
                }
            }
        }
    }

    fun diagnoseMicrophone(
        originUrl: String,
        siteState: PermissionState?,
        defaultState: PermissionState,
        isPrivate: Boolean,
        hasMicHardware: Boolean,
        androidPermGranted: Boolean,
        androidPermPermanentlyDenied: Boolean,
        androidPrivacyBlocked: Boolean,
        micInUseByOtherApp: Boolean
    ): MicrophoneDiagnosticOutcome {
        NativeBridge.diagnoseMicrophoneAccess(
            originUrl = originUrl,
            siteStateCode = siteState?.code.orEmpty(),
            defaultStateCode = defaultState.code,
            isPrivate = isPrivate,
            hasMicHardware = hasMicHardware,
            androidPermGranted = androidPermGranted,
            androidPermPermanentlyDenied = androidPermPermanentlyDenied,
            androidPrivacyBlocked = androidPrivacyBlocked,
            micInUseByOtherApp = micInUseByOtherApp
        )?.let { native ->
            return MicrophoneDiagnosticOutcome(
                status = MicrophoneDiagnosticStatus.fromCode(native.statusCode),
                canGrantWebView = native.canGrantWebView,
                shouldOpenAppSettings = native.shouldOpenAppSettings,
                canonicalOrigin = native.canonicalOrigin
            )
        }

        val origin = SitePermissionOriginValidator.canonicalize(originUrl)
            ?: return MicrophoneDiagnosticOutcome(
                status = MicrophoneDiagnosticStatus.INVALID_ORIGIN,
                canGrantWebView = false,
                shouldOpenAppSettings = false,
                canonicalOrigin = ""
            )
        if (origin.isSuspiciousPunycode) {
            return MicrophoneDiagnosticOutcome(
                status = MicrophoneDiagnosticStatus.UNTRUSTED_ORIGIN,
                canGrantWebView = false,
                shouldOpenAppSettings = false,
                canonicalOrigin = origin.origin
            )
        }
        if (!origin.isSecureContext) {
            return MicrophoneDiagnosticOutcome(
                status = MicrophoneDiagnosticStatus.INSECURE_HTTP,
                canGrantWebView = false,
                shouldOpenAppSettings = false,
                canonicalOrigin = origin.origin
            )
        }
        var effective = siteState ?: defaultState
        if (isPrivate && siteState == null && effective == PermissionState.ALLOW) {
            effective = PermissionState.ASK
        }
        if (effective == PermissionState.BLOCK || effective == PermissionState.NOT_SUPPORTED) {
            return MicrophoneDiagnosticOutcome(
                status = MicrophoneDiagnosticStatus.SITE_BLOCKED,
                canGrantWebView = false,
                shouldOpenAppSettings = false,
                canonicalOrigin = origin.origin
            )
        }
        if (!hasMicHardware) {
            return MicrophoneDiagnosticOutcome(
                status = MicrophoneDiagnosticStatus.NO_HARDWARE,
                canGrantWebView = false,
                shouldOpenAppSettings = false,
                canonicalOrigin = origin.origin
            )
        }
        if (androidPrivacyBlocked) {
            return MicrophoneDiagnosticOutcome(
                status = MicrophoneDiagnosticStatus.PRIVACY_CONTROLS_DISABLED,
                canGrantWebView = false,
                shouldOpenAppSettings = false,
                canonicalOrigin = origin.origin
            )
        }
        if (effective == PermissionState.ASK) {
            return MicrophoneDiagnosticOutcome(
                status = MicrophoneDiagnosticStatus.PROMPT_SITE,
                canGrantWebView = false,
                shouldOpenAppSettings = false,
                canonicalOrigin = origin.origin
            )
        }
        if (!androidPermGranted) {
            if (androidPermPermanentlyDenied) {
                return MicrophoneDiagnosticOutcome(
                    status = MicrophoneDiagnosticStatus.ANDROID_PERM_PERMANENTLY_DENIED,
                    canGrantWebView = false,
                    shouldOpenAppSettings = true,
                    canonicalOrigin = origin.origin
                )
            }
            return MicrophoneDiagnosticOutcome(
                status = MicrophoneDiagnosticStatus.PROMPT_ANDROID,
                canGrantWebView = false,
                shouldOpenAppSettings = false,
                canonicalOrigin = origin.origin
            )
        }
        if (micInUseByOtherApp) {
            return MicrophoneDiagnosticOutcome(
                status = MicrophoneDiagnosticStatus.MIC_IN_USE,
                canGrantWebView = false,
                shouldOpenAppSettings = false,
                canonicalOrigin = origin.origin
            )
        }
        return MicrophoneDiagnosticOutcome(
            status = MicrophoneDiagnosticStatus.READY,
            canGrantWebView = true,
            shouldOpenAppSettings = false,
            canonicalOrigin = origin.origin
        )
    }
}

object MicrophoneEnvironmentInspector {
    private const val PREFS_NAME = "raswave_runtime_perm_prefs"

    private fun prefsKeyRequested(permission: String): String = "requested_${permission.lowercase()}"

    fun markRuntimePermissionRequested(context: Context, permission: String) {
        runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(prefsKeyRequested(permission), true)
                .apply()
        }
    }

    fun wasRuntimePermissionRequested(context: Context, permission: String): Boolean =
        runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(prefsKeyRequested(permission), false)
        }.getOrDefault(false)

    fun isRuntimePermissionPermanentlyDenied(
        activity: Activity?,
        context: Context,
        permission: String
    ): Boolean {
        if (ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED) {
            return false
        }
        if (!wasRuntimePermissionRequested(context, permission)) {
            return false
        }
        if (activity != null && ActivityCompat.shouldShowRequestPermissionRationale(activity, permission)) {
            return false
        }
        return true
    }

    fun hasMicrophoneHardware(context: Context): Boolean {
        val hasFeature = runCatching {
            context.packageManager?.hasSystemFeature(PackageManager.FEATURE_MICROPHONE) ?: true
        }.getOrDefault(true)
        if (hasFeature) return true
        val am = runCatching {
            context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        }.getOrNull() ?: return false
        val inputs = runCatching {
            am.getDevices(AudioManager.GET_DEVICES_INPUTS)
        }.getOrNull()
        return !inputs.isNullOrEmpty()
    }

    fun supportsPrivacyToggle(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        return runCatching {
            val spm = context.getSystemService(SensorPrivacyManager::class.java)
            spm?.supportsSensorToggle(SensorPrivacyManager.Sensors.MICROPHONE) == true
        }.getOrDefault(false)
    }

    fun isMicrophonePrivacySilenced(context: Context): Boolean {
        // Android's SensorPrivacyManager.isSensorPrivacyEnabled() requires the privileged
        // OBSERVE_SENSOR_PRIVACY permission unavailable to normal apps, and
        // AudioRecordingConfiguration.isClientSilenced is true whenever any background or
        // hotword session is silenced (not when the global mic privacy toggle is off).
        // Never emit a false-positive privacy block from silenced recording configs.
        return false
    }

    fun isMicrophoneBusyByOtherApp(
        context: Context,
        ownBrowserHasActiveMic: Boolean
    ): Boolean {
        val am = runCatching {
            context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        }.getOrNull() ?: return false
        val mode = runCatching { am.mode }.getOrDefault(AudioManager.MODE_NORMAL)
        if (mode == AudioManager.MODE_IN_CALL) return true
        // Do not block on activeRecordingConfigurations: on Android 10+ it includes
        // hotword/assistant services, silenced background recordings, and this browser's
        // own lingering Chromium audio capture when switching tabs.
        return false
    }

    fun createAppSettingsIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        ).apply {
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
}

object SiteNotificationDispatcher {
    const val CHANNEL_ID = "raswave_site_notifications"
    private const val NOTIFICATION_ID_BASE = 42_000
    private const val MAX_NOTIFS_PER_WINDOW = 3
    private const val RATE_WINDOW_MS = 10_000L
    private const val MAX_TRACKED_ORIGINS = 128
    private val recentNotificationsByOrigin = java.util.concurrent.ConcurrentHashMap<String, ArrayDeque<Long>>()

    internal fun checkAndRecordRateLimit(
        origin: String,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (recentNotificationsByOrigin.size > MAX_TRACKED_ORIGINS) {
            recentNotificationsByOrigin.entries.removeIf { (_, deque) ->
                synchronized(deque) {
                    while (deque.isNotEmpty() && nowMs - deque.first() > RATE_WINDOW_MS) {
                        deque.removeFirst()
                    }
                    deque.isEmpty()
                }
            }
        }
        val queue = recentNotificationsByOrigin.computeIfAbsent(origin) { ArrayDeque() }
        synchronized(queue) {
            while (queue.isNotEmpty() && nowMs - queue.first() > RATE_WINDOW_MS) {
                queue.removeFirst()
            }
            if (queue.size >= MAX_NOTIFS_PER_WINDOW) return false
            queue.addLast(nowMs)
            return true
        }
    }

    internal fun resetRateLimitsForTest() {
        recentNotificationsByOrigin.clear()
    }

    fun hasRuntimeNotificationPermission(context: Context): Boolean {
        val postGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        return postGranted && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Site Notifications",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Notifications from websites allowed in Raswave Site Settings"
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    fun notificationIdFor(origin: String, tag: String): Int {
        val key = if (tag.isNotBlank()) "$origin::$tag" else "$origin::${System.nanoTime()}"
        val positiveHash = (key.hashCode() and 0x000F_FFFF)
        return NOTIFICATION_ID_BASE + positiveHash
    }

    fun showNotification(
        context: Context,
        originUrl: String,
        title: String,
        body: String,
        tag: String = ""
    ): Boolean {
        val originInfo = SitePermissionOriginValidator.canonicalize(originUrl) ?: return false
        if (!originInfo.isSecureContext || originInfo.isSuspiciousPunycode) return false
        if (!hasRuntimeNotificationPermission(context)) return false
        if (!checkAndRecordRateLimit(originInfo.origin)) return false
        val safeTitle = title.trim().take(120).ifEmpty { originInfo.host }
        val safeBody = body.trim().take(300)
        val safeTag = tag.trim().take(80)

        return runCatching {
            ensureChannel(context)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val notifId = notificationIdFor(originInfo.origin, safeTag)
            val launchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                notifId,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_raswave_monochrome)
                .setContentTitle(safeTitle)
                .setSubText(originInfo.host)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            if (safeBody.isNotEmpty()) {
                builder.setContentText(safeBody)
                if (safeBody.length > 48) {
                    builder.setStyle(NotificationCompat.BigTextStyle().bigText(safeBody))
                }
            } else {
                builder.setContentText(originInfo.host)
            }
            nm.notify(notifId, builder.build())
            true
        }.getOrDefault(false)
    }

    fun closeNotification(context: Context, originUrl: String, tag: String) {
        val originInfo = SitePermissionOriginValidator.canonicalize(originUrl) ?: return
        val safeTag = tag.trim().take(80)
        if (safeTag.isEmpty()) return
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.cancel(notificationIdFor(originInfo.origin, safeTag))
        }
    }
}
