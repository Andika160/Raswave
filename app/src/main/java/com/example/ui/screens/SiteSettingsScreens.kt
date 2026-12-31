package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Cookie
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.core.BrowserUiState
import com.example.core.CanonicalOriginInfo
import com.example.core.MicrophoneDiagnosticStatus
import com.example.core.PendingWebPermissionPrompt
import com.example.core.PermissionDiagnosticAlert
import com.example.core.PermissionState
import com.example.core.SitePermissionCategory
import com.example.core.SitePermissionOriginValidator
import com.example.core.SitePermissionPolicyEngine
import com.example.core.SitePermissionSnapshot
import com.example.core.UrlSanitizer
import com.example.core.WebPermissionPromptType
import com.example.core.WebViewCapabilitySupport
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.FaviconBadge
import com.example.ui.components.FrostedSheenLayer
import com.example.ui.components.GroupedSeparator
import com.example.ui.components.InsetGroupedSection
import com.example.ui.components.StatusPill
import com.example.ui.components.TopScreenHeader
import com.example.ui.components.frostedSurfacePalette
import com.example.ui.theme.AppStrings
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.LocalUiSurfaceStyle
import com.example.ui.theme.PrivateAccentDark
import com.example.ui.theme.ShieldGreenDark
import com.example.ui.theme.ThreatRedDark
import com.example.ui.theme.WarnAmberDark

fun SitePermissionCategory.localizedTitle(strings: AppStrings): String = when (this) {
    SitePermissionCategory.CAMERA -> strings.permCameraTitle
    SitePermissionCategory.MICROPHONE -> strings.permMicrophoneTitle
    SitePermissionCategory.LOCATION -> strings.permLocationTitle
    SitePermissionCategory.NOTIFICATIONS -> strings.permNotificationsTitle
    SitePermissionCategory.CLIPBOARD -> strings.permClipboardTitle
    SitePermissionCategory.POPUPS -> strings.permPopupsTitle
    SitePermissionCategory.AUTO_DOWNLOAD -> strings.permAutoDownloadTitle
    SitePermissionCategory.AUTOPLAY -> strings.permAutoplayTitle
    SitePermissionCategory.JAVASCRIPT -> strings.permJavascriptTitle
    SitePermissionCategory.COOKIES -> strings.permCookiesTitle
    SitePermissionCategory.SITE_STORAGE -> strings.permSiteStorageTitle
    SitePermissionCategory.FILE_ACCESS -> strings.permFileAccessTitle
}

fun SitePermissionCategory.localizedIcon(): ImageVector = when (this) {
    SitePermissionCategory.CAMERA -> Icons.Default.CameraAlt
    SitePermissionCategory.MICROPHONE -> Icons.Default.Mic
    SitePermissionCategory.LOCATION -> Icons.Default.LocationOn
    SitePermissionCategory.NOTIFICATIONS -> Icons.Default.Notifications
    SitePermissionCategory.CLIPBOARD -> Icons.Default.ContentPaste
    SitePermissionCategory.POPUPS -> Icons.AutoMirrored.Filled.OpenInNew
    SitePermissionCategory.AUTO_DOWNLOAD -> Icons.Default.Download
    SitePermissionCategory.AUTOPLAY -> Icons.AutoMirrored.Filled.VolumeUp
    SitePermissionCategory.JAVASCRIPT -> Icons.Default.Code
    SitePermissionCategory.COOKIES -> Icons.Default.Cookie
    SitePermissionCategory.SITE_STORAGE -> Icons.Default.Storage
    SitePermissionCategory.FILE_ACCESS -> Icons.Default.FolderOpen
}

fun SitePermissionCategory.honestCapabilityNote(strings: AppStrings): String? = when (capabilitySupport) {
    WebViewCapabilitySupport.UNSUPPORTED -> null
    WebViewCapabilitySupport.PARTIAL_JS -> if (this == SitePermissionCategory.NOTIFICATIONS) {
        strings.permNotificationsPartialNote
    } else {
        strings.permClipboardPartialNote
    }
    WebViewCapabilitySupport.GLOBAL_WEBVIEW -> strings.permCookiesGlobalNote
    WebViewCapabilitySupport.ENFORCED -> if (this == SitePermissionCategory.MICROPHONE) {
        strings.permMicrophoneBridgeNote
    } else {
        null
    }
}

fun PermissionState.localizedLabel(strings: AppStrings): String = when (this) {
    PermissionState.ALLOW -> strings.permStatusAllow
    PermissionState.BLOCK -> strings.permStatusBlock
    PermissionState.ASK -> strings.permStatusAsk
    PermissionState.NOT_SUPPORTED -> strings.permStatusNotSupported
}

@Composable
fun PermissionState.statusColor(): Color = when (this) {
    PermissionState.ALLOW -> ShieldGreenDark
    PermissionState.BLOCK -> ThreatRedDark
    PermissionState.ASK -> WarnAmberDark
    PermissionState.NOT_SUPPORTED -> MaterialTheme.colorScheme.onSurfaceVariant
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SiteSettingsScreen(
    state: BrowserUiState,
    onBack: () -> Unit,
    onSelectOrigin: (String?) -> Unit,
    onSetSitePermission: (originUrl: String, category: SitePermissionCategory, state: PermissionState?, isPrivate: Boolean, tabId: Long) -> Unit,
    onUpdateDefaultPermission: (SitePermissionCategory, PermissionState) -> Unit,
    onResetOriginPermissions: (originUrl: String, isPrivate: Boolean, tabId: Long) -> Unit,
    onDeleteOriginData: (String) -> Unit,
    onClearAllPermissions: () -> Unit
) {
    val strings = LocalAppStrings.current
    val selectedOrigin = state.selectedSitePermissionOrigin
    val selectedOriginInfo = remember(selectedOrigin) {
        selectedOrigin?.let { SitePermissionOriginValidator.canonicalize(it) }
    }
    var searchQuery by remember { mutableStateOf("") }
    var activeTab by remember(selectedOrigin) { mutableStateOf(0) } // 0 = Categories, 1 = Sites
    var editingDefaultCategory by remember { mutableStateOf<SitePermissionCategory?>(null) }
    var editingOriginCategory by remember { mutableStateOf<SitePermissionCategory?>(null) }
    var showClearAllConfirm by remember { mutableStateOf(false) }

    val activeTabObj = state.tabs.firstOrNull { it.id == state.activeTabId } ?: state.activeTab
    val activeOriginInfo = remember(activeTabObj.url) {
        SitePermissionOriginValidator.canonicalize(activeTabObj.url)
    }

    val knownSites = remember(
        state.sitePermissionsMap,
        state.privateSessionPermissions,
        activeTabObj.id,
        activeTabObj.isPrivate,
        activeOriginInfo
    ) {
        val merged = linkedMapOf<String, SitePermissionSnapshot>()
        if (activeTabObj.isPrivate) {
            state.privateSessionPermissions[activeTabObj.id]?.forEach { (origin, snap) ->
                merged[origin] = snap
            }
        }
        state.sitePermissionsMap.forEach { (origin, snap) ->
            if (!merged.containsKey(origin)) {
                merged[origin] = snap
            }
        }
        if (activeOriginInfo != null && !merged.containsKey(activeOriginInfo.origin)) {
            merged[activeOriginInfo.origin] = SitePermissionSnapshot(
                origin = activeOriginInfo.origin,
                host = activeOriginInfo.host,
                updatedAt = 0L
            )
        }
        merged.values.sortedWith(
            compareByDescending<SitePermissionSnapshot> { it.origin == activeOriginInfo?.origin }
                .thenByDescending { it.updatedAt }
                .thenBy { it.host }
        )
    }

    val filteredSites = remember(knownSites, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) knownSites
        else knownSites.filter {
            it.host.contains(q, ignoreCase = true) || it.origin.contains(q, ignoreCase = true)
        }
    }

    BackHandler(enabled = selectedOriginInfo != null) {
        onSelectOrigin(null)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("site_settings_screen"),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(modifier = Modifier.fillMaxSize().widthIn(max = 720.dp)) {
            TopScreenHeader(
                title = selectedOriginInfo?.host ?: strings.siteSettingsTitle,
                subtitle = selectedOriginInfo?.origin ?: strings.siteSettingsSubtitle,
                onBack = {
                    if (selectedOriginInfo != null) {
                        onSelectOrigin(null)
                    } else {
                        onBack()
                    }
                },
                trailing = {
                    if (selectedOriginInfo == null && state.sitePermissionsMap.isNotEmpty()) {
                        IconButton(
                            onClick = { showClearAllConfirm = true },
                            modifier = Modifier.testTag("site_settings_clear_all_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteSweep,
                                contentDescription = strings.siteSettingsClearAll,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            )

            if (selectedOriginInfo != null) {
                val isPrivateSessionOrigin = activeTabObj.isPrivate &&
                    activeOriginInfo?.origin == selectedOriginInfo.origin
                val snapshot = if (isPrivateSessionOrigin) {
                    state.privateSessionPermissions[activeTabObj.id]?.get(selectedOriginInfo.origin)
                        ?: state.sitePermissionsMap[selectedOriginInfo.origin]
                } else {
                    state.sitePermissionsMap[selectedOriginInfo.origin]
                }
                val legacySetting = state.siteSettingsMap[UrlSanitizer.normalizeHost(selectedOriginInfo.host)]

                SiteOriginDetailList(
                    originInfo = selectedOriginInfo,
                    snapshot = snapshot,
                    legacySetting = legacySetting,
                    isPrivateOrigin = isPrivateSessionOrigin,
                    state = state,
                    strings = strings,
                    onCategoryClick = { cat -> editingOriginCategory = cat },
                    onResetOrigin = {
                        onResetOriginPermissions(
                            selectedOriginInfo.origin,
                            isPrivateSessionOrigin,
                            activeTabObj.id
                        )
                    },
                    onDeleteOriginData = {
                        onDeleteOriginData(selectedOriginInfo.origin)
                    }
                )
            } else {
                // Segment selector: Categories (Global Defaults) | Sites List
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val uiStyle = LocalUiSurfaceStyle.current
                    val pillPalette = frostedSurfacePalette(uiStyle, MaterialTheme.colorScheme)
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (pillPalette.isFrosted) pillPalette.containerColor else MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(0.75.dp, pillPalette.borderColor),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf(
                                0 to strings.siteSettingsDefaultsHeader,
                                1 to "${strings.siteSettingsAllSitesHeader} (${knownSites.size})"
                            ).forEach { (idx, label) ->
                                val selected = activeTab == idx
                                Surface(
                                    onClick = { activeTab = idx },
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
                                    shadowElevation = if (selected) 1.dp else 0.dp,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag(if (idx == 0) "site_settings_tab_defaults" else "site_settings_tab_sites")
                                ) {
                                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelLarge.copy(
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                            ),
                                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (activeTab == 1) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text(strings.siteSettingsSearchHint) },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            trailingIcon = {
                                if (searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { searchQuery = "" }) {
                                        Icon(Icons.Default.Close, contentDescription = strings.clearTextDesc)
                                    }
                                }
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("site_settings_search_input")
                        )
                    }
                }

                if (activeTab == 0) {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .testTag("site_settings_categories_list"),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp)
                    ) {
                        item {
                            InsetGroupedSection(header = strings.siteSettingsDevicePermsHeader) {
                                SitePermissionCategory.deviceCategories.forEachIndexed { idx, cat ->
                                    val defState = SitePermissionPolicyEngine.defaultStateFor(cat, state.settings)
                                    CategoryPermissionRow(
                                        category = cat,
                                        effectiveState = defState,
                                        isCustomOverride = false,
                                        strings = strings,
                                        testTag = "site_default_cat_${cat.code.lowercase()}",
                                        onClick = {
                                            if (cat.capabilitySupport != WebViewCapabilitySupport.UNSUPPORTED) {
                                                editingDefaultCategory = cat
                                            }
                                        }
                                    )
                                    if (idx < SitePermissionCategory.deviceCategories.lastIndex) {
                                        GroupedSeparator(startPadding = 58.dp)
                                    }
                                }
                            }
                        }

                        item {
                            InsetGroupedSection(header = strings.siteSettingsBehaviorPermsHeader) {
                                SitePermissionCategory.behaviorCategories.forEachIndexed { idx, cat ->
                                    val defState = SitePermissionPolicyEngine.defaultStateFor(cat, state.settings)
                                    CategoryPermissionRow(
                                        category = cat,
                                        effectiveState = defState,
                                        isCustomOverride = false,
                                        strings = strings,
                                        testTag = "site_default_cat_${cat.code.lowercase()}",
                                        onClick = { editingDefaultCategory = cat }
                                    )
                                    if (idx < SitePermissionCategory.behaviorCategories.lastIndex) {
                                        GroupedSeparator(startPadding = 58.dp)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    if (filteredSites.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            EmptyStatePanel(
                                icon = Icons.Default.Shield,
                                title = strings.siteSettingsEmptySitesTitle,
                                message = strings.siteSettingsEmptySitesMessage
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .testTag("site_settings_sites_list"),
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            item {
                                InsetGroupedSection {
                                    filteredSites.forEachIndexed { idx, site ->
                                        val isCurrent = site.origin == activeOriginInfo?.origin
                                        val customCount = site.customRuleCount()
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(min = 56.dp)
                                                .clickable { onSelectOrigin(site.origin) }
                                                .padding(horizontal = 14.dp, vertical = 10.dp)
                                                .testTag("site_origin_row_${site.host}"),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            FaviconBadge(
                                                host = site.host,
                                                label = site.host,
                                                size = 34.dp,
                                                cornerRadius = 9.dp
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    Text(
                                                        text = site.host,
                                                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    if (isCurrent) {
                                                        StatusPill(
                                                            text = if (activeTabObj.isPrivate) strings.privateSegmentLabel else strings.wallpaperActiveLabel,
                                                            color = if (activeTabObj.isPrivate) PrivateAccentDark else MaterialTheme.colorScheme.primary
                                                        )
                                                    }
                                                }
                                                Text(
                                                    text = buildString {
                                                        append(site.origin)
                                                        if (customCount > 0) {
                                                            append(" · ")
                                                            append(String.format(strings.siteSettingsCustomCountFormat, customCount))
                                                        }
                                                    },
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            if (site.hasAnyExplicitRule() || state.sitePermissionsMap.containsKey(site.origin)) {
                                                IconButton(
                                                    onClick = { onDeleteOriginData(site.origin) },
                                                    modifier = Modifier.testTag("delete_site_origin_${site.host}")
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.Delete,
                                                        contentDescription = strings.siteSettingsDeleteData,
                                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                        }
                                        if (idx < filteredSites.lastIndex) {
                                            GroupedSeparator(startPadding = 60.dp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    editingDefaultCategory?.let { cat ->
        val currentDefault = SitePermissionPolicyEngine.defaultStateFor(cat, state.settings)
        PermissionPickerBottomSheet(
            title = cat.localizedTitle(strings),
            subtitle = strings.siteSettingsDefaultsHeader,
            capabilityNote = cat.honestCapabilityNote(strings),
            allowedStates = cat.allowedStates,
            currentState = currentDefault,
            explicitState = currentDefault,
            allowUseDefault = false,
            strings = strings,
            onSelectState = { chosen ->
                if (chosen != null) {
                    onUpdateDefaultPermission(cat, chosen)
                }
                editingDefaultCategory = null
            },
            onDismiss = { editingDefaultCategory = null }
        )
    }

    editingOriginCategory?.let { cat ->
        selectedOriginInfo?.let { originInfo ->
            val isPrivateSessionOrigin = activeTabObj.isPrivate &&
                activeOriginInfo?.origin == originInfo.origin
            val snapshot = if (isPrivateSessionOrigin) {
                state.privateSessionPermissions[activeTabObj.id]?.get(originInfo.origin)
                    ?: state.sitePermissionsMap[originInfo.origin]
            } else {
                state.sitePermissionsMap[originInfo.origin]
            }
            val legacySetting = state.siteSettingsMap[UrlSanitizer.normalizeHost(originInfo.host)]
            val effective = SitePermissionPolicyEngine.effectiveStateFor(
                originInfo = originInfo,
                category = cat,
                snapshot = snapshot,
                settings = state.settings,
                legacySiteSetting = legacySetting,
                isPrivate = isPrivateSessionOrigin
            )
            PermissionPickerBottomSheet(
                title = cat.localizedTitle(strings),
                subtitle = originInfo.origin,
                capabilityNote = cat.honestCapabilityNote(strings),
                allowedStates = cat.allowedStates,
                currentState = effective,
                explicitState = snapshot?.stateFor(cat),
                allowUseDefault = true,
                strings = strings,
                onSelectState = { chosen ->
                    onSetSitePermission(
                        originInfo.origin,
                        cat,
                        chosen,
                        isPrivateSessionOrigin,
                        activeTabObj.id
                    )
                    editingOriginCategory = null
                },
                onDismiss = { editingOriginCategory = null }
            )
        }
    }

    if (showClearAllConfirm) {
        AlertDialog(
            onDismissRequest = { showClearAllConfirm = false },
            title = { Text(strings.siteSettingsClearAllConfirmTitle) },
            text = { Text(strings.siteSettingsClearAllConfirmMessage) },
            confirmButton = {
                Button(
                    onClick = {
                        showClearAllConfirm = false
                        onClearAllPermissions()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ThreatRedDark,
                        contentColor = Color.White
                    )
                ) {
                    Text(strings.agreeLabel)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearAllConfirm = false }) {
                    Text(strings.cancel)
                }
            }
        )
    }
}

@Composable
private fun SiteOriginDetailList(
    originInfo: CanonicalOriginInfo,
    snapshot: SitePermissionSnapshot?,
    legacySetting: com.example.core.SiteSettingEntity?,
    isPrivateOrigin: Boolean,
    state: BrowserUiState,
    strings: AppStrings,
    onCategoryClick: (SitePermissionCategory) -> Unit,
    onResetOrigin: () -> Unit,
    onDeleteOriginData: () -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("site_origin_detail_list"),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            InsetGroupedSection {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    FaviconBadge(host = originInfo.host, label = originInfo.host, size = 40.dp, cornerRadius = 11.dp)
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = originInfo.host,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = originInfo.origin,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = if (originInfo.isHttps) Icons.Default.Lock else Icons.Default.Warning,
                                contentDescription = null,
                                tint = if (originInfo.isHttps) ShieldGreenDark else WarnAmberDark,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = if (originInfo.isHttps) strings.permQuickSecureHttps else strings.permQuickInsecureHttp,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (originInfo.isHttps) ShieldGreenDark else WarnAmberDark
                            )
                        }
                    }
                }
                if (isPrivateOrigin || !originInfo.isSecureContext) {
                    GroupedSeparator()
                    Text(
                        text = if (isPrivateOrigin) strings.siteSettingsPrivateSessionNote else strings.siteSettingsInsecureHttpNote,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isPrivateOrigin) PrivateAccentDark else WarnAmberDark,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                    )
                }
            }
        }

        item {
            InsetGroupedSection(header = strings.siteSettingsDevicePermsHeader) {
                SitePermissionCategory.deviceCategories.forEachIndexed { idx, cat ->
                    val effective = SitePermissionPolicyEngine.effectiveStateFor(
                        originInfo = originInfo,
                        category = cat,
                        snapshot = snapshot,
                        settings = state.settings,
                        legacySiteSetting = legacySetting,
                        isPrivate = isPrivateOrigin
                    )
                    val isExplicit = snapshot?.stateFor(cat) != null
                    val blockedForHttp = !originInfo.isSecureContext &&
                        cat.capabilitySupport != WebViewCapabilitySupport.UNSUPPORTED
                    CategoryPermissionRow(
                        category = cat,
                        effectiveState = effective,
                        isCustomOverride = isExplicit,
                        strings = strings,
                        enabled = cat.capabilitySupport != WebViewCapabilitySupport.UNSUPPORTED && !blockedForHttp,
                        testTag = "site_origin_cat_${cat.code.lowercase()}",
                        onClick = { onCategoryClick(cat) }
                    )
                    if (idx < SitePermissionCategory.deviceCategories.lastIndex) {
                        GroupedSeparator(startPadding = 58.dp)
                    }
                }
            }
        }

        item {
            InsetGroupedSection(header = strings.siteSettingsBehaviorPermsHeader) {
                SitePermissionCategory.behaviorCategories.forEachIndexed { idx, cat ->
                    val effective = SitePermissionPolicyEngine.effectiveStateFor(
                        originInfo = originInfo,
                        category = cat,
                        snapshot = snapshot,
                        settings = state.settings,
                        legacySiteSetting = legacySetting,
                        isPrivate = isPrivateOrigin
                    )
                    val isExplicit = snapshot?.stateFor(cat) != null
                    CategoryPermissionRow(
                        category = cat,
                        effectiveState = effective,
                        isCustomOverride = isExplicit,
                        strings = strings,
                        testTag = "site_origin_cat_${cat.code.lowercase()}",
                        onClick = { onCategoryClick(cat) }
                    )
                    if (idx < SitePermissionCategory.behaviorCategories.lastIndex) {
                        GroupedSeparator(startPadding = 58.dp)
                    }
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onResetOrigin,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("site_origin_reset_button")
                ) {
                    Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(strings.siteSettingsResetOrigin)
                }
                if (!isPrivateOrigin) {
                    OutlinedButton(
                        onClick = onDeleteOriginData,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("site_origin_delete_data_button")
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null, tint = ThreatRedDark, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(strings.siteSettingsDeleteData, color = ThreatRedDark)
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryPermissionRow(
    category: SitePermissionCategory,
    effectiveState: PermissionState,
    isCustomOverride: Boolean,
    strings: AppStrings,
    enabled: Boolean = category.capabilitySupport != WebViewCapabilitySupport.UNSUPPORTED,
    testTag: String,
    onClick: () -> Unit
) {
    val note = category.honestCapabilityNote(strings)
    val statusColor = effectiveState.statusColor()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(statusColor.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = category.localizedIcon(),
                contentDescription = null,
                tint = statusColor,
                modifier = Modifier.size(18.dp)
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = category.localizedTitle(strings),
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (isCustomOverride) {
                    StatusPill(text = strings.siteSettingsFilterCustom, color = MaterialTheme.colorScheme.primary)
                }
            }
            Text(
                text = effectiveState.localizedLabel(strings),
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                color = statusColor
            )
            if (!note.isNullOrBlank()) {
                Text(
                    text = note,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PermissionPickerBottomSheet(
    title: String,
    subtitle: String,
    capabilityNote: String?,
    allowedStates: List<PermissionState>,
    currentState: PermissionState,
    explicitState: PermissionState?,
    allowUseDefault: Boolean,
    strings: AppStrings,
    onSelectState: (PermissionState?) -> Unit,
    onDismiss: () -> Unit
) {
    val uiStyle = LocalUiSurfaceStyle.current
    val palette = frostedSurfacePalette(uiStyle, MaterialTheme.colorScheme)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = if (palette.isFrosted) palette.containerColor else MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!capabilityNote.isNullOrBlank()) {
                    Text(
                        text = capabilityNote,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }

            InsetGroupedSection {
                if (allowUseDefault) {
                    val isDefaultSelected = explicitState == null
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .clickable { onSelectState(null) }
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                            .testTag("perm_pick_default"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = strings.siteSettingsUseDefaultLabel,
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (isDefaultSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                        if (isDefaultSelected) {
                            Icon(Icons.Default.Check, contentDescription = strings.selected, tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    GroupedSeparator()
                }

                allowedStates.forEachIndexed { idx, option ->
                    val isSelected = if (allowUseDefault) explicitState == option else currentState == option
                    val color = option.statusColor()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .clickable { onSelectState(option) }
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                            .testTag("perm_pick_${option.code.lowercase()}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = option.localizedLabel(strings),
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                            ),
                            color = if (isSelected) color else MaterialTheme.colorScheme.onSurface
                        )
                        if (isSelected) {
                            Icon(Icons.Default.Check, contentDescription = strings.selected, tint = color)
                        }
                    }
                    if (idx < allowedStates.lastIndex) GroupedSeparator()
                }
            }
        }
    }
}

@Composable
fun WebPermissionPromptOverlay(
    prompt: PendingWebPermissionPrompt,
    onRespond: (allow: Boolean, persistChoice: Boolean) -> Unit
) {
    val strings = LocalAppStrings.current
    val uiStyle = LocalUiSurfaceStyle.current
    val frosted = frostedSurfacePalette(uiStyle, MaterialTheme.colorScheme)
    var rememberDecision by remember(prompt.requestId) { mutableStateOf(!prompt.isPrivate) }

    val promptTitle = when (prompt.promptType) {
        WebPermissionPromptType.GEOLOCATION -> strings.permWebPromptTitleLocation
        WebPermissionPromptType.NOTIFICATIONS -> strings.permWebPromptTitleNotifications
        WebPermissionPromptType.FILE_ACCESS -> strings.permWebPromptTitleFileAccess
        WebPermissionPromptType.CLIPBOARD -> strings.permClipboardTitle
        WebPermissionPromptType.MEDIA_CAPTURE -> {
            val hasCam = SitePermissionCategory.CAMERA in prompt.categories
            val hasMic = SitePermissionCategory.MICROPHONE in prompt.categories
            when {
                hasCam && hasMic -> strings.permWebPromptTitleCameraMic
                hasCam -> strings.permWebPromptTitleCamera
                hasMic -> strings.permWebPromptTitleMic
                else -> strings.websiteSettings
            }
        }
    }

    val promptIcon = when (prompt.promptType) {
        WebPermissionPromptType.GEOLOCATION -> Icons.Default.LocationOn
        WebPermissionPromptType.NOTIFICATIONS -> Icons.Default.Notifications
        WebPermissionPromptType.FILE_ACCESS -> Icons.Default.FolderOpen
        WebPermissionPromptType.CLIPBOARD -> Icons.Default.ContentPaste
        WebPermissionPromptType.MEDIA_CAPTURE -> {
            if (SitePermissionCategory.CAMERA in prompt.categories) Icons.Default.CameraAlt else Icons.Default.Mic
        }
    }

    val purposeExplanation = when (prompt.promptType) {
        WebPermissionPromptType.GEOLOCATION -> strings.permWebPromptPurposeLocation
        WebPermissionPromptType.NOTIFICATIONS -> strings.permWebPromptPurposeNotifications
        WebPermissionPromptType.FILE_ACCESS -> strings.permWebPromptPurposeFileAccess
        WebPermissionPromptType.CLIPBOARD -> strings.permWebPromptPurposeClipboard
        WebPermissionPromptType.MEDIA_CAPTURE -> {
            val hasCam = SitePermissionCategory.CAMERA in prompt.categories
            val hasMic = SitePermissionCategory.MICROPHONE in prompt.categories
            when {
                hasCam && hasMic -> strings.permWebPromptPurposeCameraMic
                hasCam -> strings.permWebPromptPurposeCamera
                else -> strings.permWebPromptPurposeMic
            }
        }
    }

    Dialog(onDismissRequest = { onRespond(false, false) }) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("web_permission_prompt_dialog"),
            shape = RoundedCornerShape(24.dp),
            color = if (frosted.isFrosted) Color.Transparent else MaterialTheme.colorScheme.surface,
            border = BorderStroke(frosted.borderWidth, frosted.borderColor),
            tonalElevation = if (frosted.isFrosted) 0.dp else 6.dp
        ) {
            Box(modifier = Modifier.fillMaxWidth()) {
                FrostedSheenLayer(frosted, RoundedCornerShape(24.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = promptIcon,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = promptTitle,
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = prompt.origin,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (prompt.isHttps) ShieldGreenDark else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StatusPill(
                            text = prompt.currentSiteState.localizedLabel(strings),
                            color = prompt.currentSiteState.statusColor()
                        )
                        StatusPill(
                            text = if (prompt.missingAndroidPermissions.isNotEmpty()) {
                                strings.permWebPromptOsRequiredHint
                            } else {
                                strings.permWebPromptOsReadyHint
                            },
                            color = if (prompt.missingAndroidPermissions.isNotEmpty()) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                ShieldGreenDark
                            }
                        )
                    }

                    Text(
                        text = String.format(strings.permWebPromptSubtitleFormat, prompt.host),
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    Text(
                        text = purposeExplanation,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (!prompt.isPrivate) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { rememberDecision = !rememberDecision }
                                .padding(vertical = 4.dp)
                                .testTag("perm_prompt_remember_checkbox"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = rememberDecision,
                                onCheckedChange = { rememberDecision = it }
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = strings.permWebPromptRememberChoice,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        Text(
                            text = strings.siteSettingsPrivateSessionNote,
                            style = MaterialTheme.typography.labelSmall,
                            color = PrivateAccentDark
                        )
                    }

                    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onRespond(true, rememberDecision) },
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("perm_prompt_allow_button")
                        ) {
                            Text(strings.permWebPromptAllowAlways)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { onRespond(true, false) },
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("perm_prompt_allow_once_button")
                            ) {
                                Text(strings.permWebPromptAllowOnce, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            OutlinedButton(
                                onClick = { onRespond(false, rememberDecision) },
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("perm_prompt_block_button")
                            ) {
                                Icon(Icons.Default.Block, contentDescription = null, tint = ThreatRedDark, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(strings.permWebPromptBlock, color = ThreatRedDark, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PermissionDiagnosticDialog(
    alert: PermissionDiagnosticAlert,
    onOpenAppSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    val strings = LocalAppStrings.current
    val status = remember(alert.statusCode) { MicrophoneDiagnosticStatus.fromCode(alert.statusCode) }
    val (title, message) = when (status) {
        MicrophoneDiagnosticStatus.ANDROID_PERM_PERMANENTLY_DENIED ->
            strings.permDiagPermanentDeniedTitle to strings.permDiagPermanentDeniedMessage
        MicrophoneDiagnosticStatus.NO_HARDWARE ->
            strings.permDiagNoHardwareTitle to strings.permDiagNoHardwareMessage
        MicrophoneDiagnosticStatus.PRIVACY_CONTROLS_DISABLED ->
            strings.permDiagPrivacyOffTitle to strings.permDiagPrivacyOffMessage
        MicrophoneDiagnosticStatus.MIC_IN_USE ->
            strings.permDiagMicBusyTitle to strings.permDiagMicBusyMessage
        else ->
            strings.permWebPromptTitleMic to strings.permissionBlockedNotice
    }
    AlertDialog(
        modifier = Modifier.testTag("permission_diagnostic_dialog"),
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Default.Mic,
                contentDescription = null,
                tint = WarnAmberDark
            )
        },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(message)
                if (alert.originUrl.isNotBlank()) {
                    Text(
                        text = alert.originUrl,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        },
        confirmButton = {
            if (alert.shouldOpenAppSettings) {
                Button(
                    onClick = onOpenAppSettings,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("permission_open_app_settings_button")
                ) {
                    Text(strings.permOpenAppSettingsButton)
                }
            } else {
                Button(
                    onClick = onDismiss,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("permission_diagnostic_close_button")
                ) {
                    Text(strings.permDiagCloseButton)
                }
            }
        },
        dismissButton = if (alert.shouldOpenAppSettings) {
            {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("permission_diagnostic_close_button")
                ) {
                    Text(strings.permDiagCloseButton)
                }
            }
        } else {
            null
        }
    )
}
