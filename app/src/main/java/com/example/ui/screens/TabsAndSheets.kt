package com.example.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items as lazyRowItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddToHomeScreen
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.BookmarkAdded
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DataSaverOn
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FindInPage
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.BuildConfig
import com.example.core.AppDownloadManager
import com.example.core.AppUpdateUiState
import com.example.core.TranslateStatus
import com.example.core.BrowserUiState
import com.example.core.DownloadStorageOption
import com.example.core.GithubReleaseInfo
import com.example.core.PendingDownloadPrompt
import com.example.core.PermissionState
import com.example.core.ProtectionLevel
import com.example.core.ScreenRoute
import com.example.core.SitePermissionCategory
import com.example.core.SitePermissionOriginValidator
import com.example.core.SitePermissionPolicyEngine
import com.example.core.TabItem
import com.example.core.UiSurfaceStyle
import com.example.core.UrlSanitizer
import com.example.core.VisualCache
import com.example.core.WebViewCapabilitySupport
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.FaviconBadge
import com.example.ui.components.FrostedSheenLayer
import com.example.ui.components.GroupedNavRow
import com.example.ui.components.GroupedSeparator
import com.example.ui.components.InsetGroupedSection
import com.example.ui.components.StatusPill
import com.example.ui.components.formatBytes
import com.example.ui.components.frostedSurfacePalette
import com.example.ui.components.raswaveSwitchColors
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.LocalUiSurfaceStyle
import com.example.ui.theme.PrivateAccentDark
import com.example.ui.theme.ShieldGreenDark
import com.example.ui.theme.ThreatRedDark
import com.example.ui.theme.WarnAmberDark

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TabManagerScreen(
    state: BrowserUiState,
    onBack: () -> Unit,
    onSelectTab: (Long) -> Unit,
    onCloseTab: (Long) -> Unit,
    onNewTab: (Boolean) -> Unit,
    onDuplicateTab: (Long) -> Unit,
    onPinTab: (Long) -> Unit,
    onSuspendTab: (Long) -> Unit,
    onRestoreClosed: () -> Unit,
    onCloseAll: (Boolean) -> Unit,
    onRestoreClosedById: (Long) -> Unit = { onRestoreClosed() },
    onMoveTabToGroup: (Long, String) -> Unit = { _, _ -> },
    onRenameTabGroup: (String, String) -> Unit = { _, _ -> },
    onNewTabInGroup: (String) -> Unit = { _ -> },
    onDeepFreezeAll: () -> Unit = {}
) {
    val strings = LocalAppStrings.current
    var selectedMode by remember { mutableStateOf(if (state.activeTab.isPrivate) "PRIVATE" else "TABS") }
    var selectedGroup by remember { mutableStateOf("All") }
    var searchQuery by remember { mutableStateOf("") }
    var showClosedSheet by remember { mutableStateOf(false) }
    var pendingActionTab by remember { mutableStateOf<TabItem?>(null) }
    var createGroupTargetTabId by remember { mutableStateOf<Long?>(null) }
    var pendingRenameGroup by remember { mutableStateOf<String?>(null) }
    var groupNameInput by remember { mutableStateOf("") }

    val customGroups = remember(state.tabs) {
        state.tabs.filter { !it.isPrivate }.map { it.groupName.ifBlank { "General" } }.distinct().sorted()
    }
    val groups = remember(customGroups) {
        listOf("All") + customGroups
    }

    LaunchedEffect(groups) {
        if (selectedGroup !in groups) {
            selectedGroup = "All"
        }
    }

    val filteredTabs = remember(state.tabs, selectedMode, selectedGroup, searchQuery) {
        state.tabs
            .filter {
                when (selectedMode) {
                    "PRIVATE" -> it.isPrivate
                    "GROUPS" -> !it.isPrivate && (selectedGroup == "All" || it.groupName.ifBlank { "General" } == selectedGroup)
                    else -> !it.isPrivate
                }
            }
            .filter {
                searchQuery.isBlank() ||
                    it.title.contains(searchQuery, true) ||
                    it.url.contains(searchQuery, true) ||
                    it.groupName.contains(searchQuery, true)
            }
            .sortedWith(compareByDescending<TabItem> { it.isPinned }.thenByDescending { it.lastActiveAt })
    }

    val isPrivateView = selectedMode == "PRIVATE"

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        // Minimal Safari Tab Overview Header with compact search capsule
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .padding(start = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(modifier = Modifier.weight(1f)) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = strings.searchTabs,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Close, contentDescription = strings.clearTextDesc, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            val hasLiveWebTabs = state.tabs.any { !it.isHome && !it.isSuspended }
            if (hasLiveWebTabs) {
                IconButton(
                    onClick = onDeepFreezeAll,
                    modifier = Modifier.testTag("tabs_deep_freeze_button")
                ) {
                    Icon(
                        Icons.Default.AcUnit,
                        contentDescription = strings.freezeAllTabsNowDesc,
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }

            IconButton(onClick = { onCloseAll(isPrivateView) }) {
                Icon(
                    Icons.Default.DeleteSweep,
                    contentDescription = strings.closeAllTabsDesc,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Section Label
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = when (selectedMode) {
                    "PRIVATE" -> strings.privateBrowsingTitle
                    "GROUPS" -> strings.tabGroupsTitle
                    else -> String.format(strings.tabsCountFormat, state.tabs.count { !it.isPrivate })
                },
                style = MaterialTheme.typography.titleMedium,
                color = if (isPrivateView) PrivateAccentDark else MaterialTheme.colorScheme.onBackground
            )
            if (selectedMode == "GROUPS" && selectedGroup != "All") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (state.closedTabStack.isNotEmpty()) {
                        Text(
                            text = String.format(strings.recentlyClosedFormat, state.closedTabStack.size),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clickable {
                                    if (state.closedTabStack.size == 1) onRestoreClosed() else showClosedSheet = true
                                }
                                .padding(horizontal = 4.dp, vertical = 8.dp)
                                .testTag("tabs_recently_closed_button")
                        )
                    }
                    IconButton(
                        onClick = {
                            groupNameInput = selectedGroup
                            pendingRenameGroup = selectedGroup
                        },
                        modifier = Modifier.testTag("tabs_rename_group_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = strings.renameGroupTitle,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            } else if (isPrivateView && state.tabs.any { it.isPrivate }) {
                TextButton(
                    onClick = { onCloseAll(true) },
                    modifier = Modifier.testTag("tabs_exit_private_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Visibility,
                        contentDescription = null,
                        tint = PrivateAccentDark,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = strings.turnOffLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = PrivateAccentDark
                    )
                }
            } else if (state.closedTabStack.isNotEmpty() && !isPrivateView) {
                Text(
                    text = String.format(strings.recentlyClosedFormat, state.closedTabStack.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clickable {
                            if (state.closedTabStack.size == 1) onRestoreClosed() else showClosedSheet = true
                        }
                        .padding(horizontal = 4.dp, vertical = 8.dp)
                        .testTag("tabs_recently_closed_button")
                )
            }
        }

        if (selectedMode == "GROUPS") {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                lazyRowItems(groups) { group ->
                    val displayLabel = when (group) {
                        "All" -> strings.tabGroupAll
                        "General" -> strings.tabGroupGeneral
                        else -> group
                    }
                    FilterChip(
                        selected = selectedGroup == group,
                        onClick = { selectedGroup = group },
                        label = { Text(displayLabel) },
                        modifier = Modifier.testTag("tab_group_chip_${group.lowercase().replace(' ', '_')}")
                    )
                }
                item {
                    FilterChip(
                        selected = false,
                        onClick = {
                            groupNameInput = ""
                            createGroupTargetTabId = -1L
                        },
                        label = { Text("+ ${strings.newGroupLabel}") },
                        modifier = Modifier.testTag("tabs_new_group_chip")
                    )
                }
            }
        }

        // 2-Column Safari Card Grid with Real WebView Preview Thumbnails
        if (filteredTabs.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                EmptyStatePanel(
                    icon = if (isPrivateView) Icons.Default.VisibilityOff else Icons.Default.Add,
                    title = if (isPrivateView) strings.privateBrowsingTitle else strings.noOpenTabsTitle,
                    message = if (isPrivateView) strings.privateModeEmptyMessage else strings.noOpenTabsMessage
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                items(filteredTabs, key = { it.id }) { tab ->
                    SafariTabPreviewCard(
                        tab = tab,
                        isActive = tab.id == state.activeTabId,
                        showGroupBadge = selectedMode == "GROUPS" || tab.groupName != "General",
                        onSelect = { onSelectTab(tab.id) },
                        onClose = { onCloseTab(tab.id) },
                        onPin = { onPinTab(tab.id) },
                        onSuspend = { onSuspendTab(tab.id) },
                        onOpenActions = { pendingActionTab = tab }
                    )
                }
            }
        }

        // Safari-Inspired Bottom Tab Overview Bar: + | [Tabs | Private | Groups] | Done
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.98f)
        ) {
            Column(modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars)) {
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    IconButton(
                        onClick = {
                            if (selectedMode == "GROUPS" && selectedGroup != "All") {
                                onNewTabInGroup(selectedGroup)
                            } else {
                                onNewTab(isPrivateView)
                            }
                        },
                        modifier = Modifier.testTag("fab_new_tab")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = if (isPrivateView) strings.newPrivateTabLabel else strings.newTabLabel,
                            tint = if (isPrivateView) PrivateAccentDark else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(26.dp)
                        )
                    }

                    // Segmented capsule switcher
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Row(modifier = Modifier.padding(3.dp)) {
                            listOf(
                                "TABS" to strings.tabsSegmentLabel,
                                "PRIVATE" to strings.privateSegmentLabel,
                                "GROUPS" to strings.tabGroupsTitle.substringBefore(' ')
                            ).forEach { (key, label) ->
                                val active = selectedMode == key
                                Surface(
                                    onClick = { selectedMode = key },
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (active) MaterialTheme.colorScheme.surface else Color.Transparent
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                                        ),
                                        color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                                    )
                                }
                            }
                        }
                    }

                    TextButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("tabs_done_button")
                    ) {
                        Text(
                            text = strings.doneLabel,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }

    if (showClosedSheet && state.closedTabStack.isNotEmpty()) {
        ModalBottomSheet(
            onDismissRequest = { showClosedSheet = false },
            containerColor = MaterialTheme.colorScheme.background
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = strings.recentlyClosedTitle,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
                InsetGroupedSection {
                    state.closedTabStack.forEachIndexed { idx, closed ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showClosedSheet = false
                                    onRestoreClosedById(closed.id)
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            FaviconBadge(
                                host = closed.host,
                                label = closed.title,
                                size = 30.dp,
                                cornerRadius = 8.dp
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = closed.title.ifBlank { closed.host.ifBlank { closed.url } },
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = closed.host.ifBlank { closed.url },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = Icons.Default.Restore,
                                contentDescription = strings.recentlyClosedTitle,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        if (idx < state.closedTabStack.lastIndex) GroupedSeparator(startPadding = 56.dp)
                    }
                }
            }
        }
    }

    pendingActionTab?.let { targetTab ->
        ModalBottomSheet(
            onDismissRequest = { pendingActionTab = null },
            containerColor = MaterialTheme.colorScheme.background
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(modifier = Modifier.padding(horizontal = 4.dp)) {
                    Text(
                        text = targetTab.title.ifBlank { strings.tabActionsTitle },
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (targetTab.host.isNotBlank()) {
                        Text(
                            text = targetTab.host,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                InsetGroupedSection {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                pendingActionTab = null
                                onDuplicateTab(targetTab.id)
                            }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        Text(strings.duplicateTabLabel, style = MaterialTheme.typography.bodyLarge)
                    }
                    GroupedSeparator(startPadding = 48.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                pendingActionTab = null
                                onPinTab(targetTab.id)
                            }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(Icons.Default.PushPin, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        Text(if (targetTab.isPinned) strings.unpinTabDesc else strings.pinTabDesc, style = MaterialTheme.typography.bodyLarge)
                    }
                    if (!targetTab.isHome && !targetTab.isPinned && !targetTab.isSuspended) {
                        GroupedSeparator(startPadding = 48.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    pendingActionTab = null
                                    onSuspendTab(targetTab.id)
                                }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(Icons.Default.AcUnit, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                            Text(strings.suspendTabDesc, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                    GroupedSeparator(startPadding = 48.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                pendingActionTab = null
                                onCloseTab(targetTab.id)
                            }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
                        Text(strings.closeTabDesc, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
                    }
                }

                if (!targetTab.isPrivate) {
                    Text(
                        text = strings.moveToGroupTitle,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        customGroups.forEach { grp ->
                            val grpLabel = if (grp == "General") strings.tabGroupGeneral else grp
                            FilterChip(
                                selected = targetTab.groupName.ifBlank { "General" } == grp,
                                onClick = {
                                    onMoveTabToGroup(targetTab.id, grp)
                                    pendingActionTab = null
                                },
                                label = { Text(grpLabel) }
                            )
                        }
                        FilterChip(
                            selected = false,
                            onClick = {
                                val idForGroup = targetTab.id
                                pendingActionTab = null
                                groupNameInput = ""
                                createGroupTargetTabId = idForGroup
                            },
                            label = { Text("+ ${strings.newGroupLabel}") }
                        )
                    }
                }
            }
        }
    }

    createGroupTargetTabId?.let { targetTabId ->
        AlertDialog(
            onDismissRequest = { createGroupTargetTabId = null },
            title = { Text(strings.createGroupTitle) },
            text = {
                OutlinedTextField(
                    value = groupNameInput,
                    onValueChange = { groupNameInput = it.take(28) },
                    label = { Text(strings.groupNameHint) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("group_name_input")
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val cleaned = com.example.core.BrowserViewModel.normalizeGroupName(groupNameInput)
                        if (targetTabId > 0L) {
                            onMoveTabToGroup(targetTabId, cleaned)
                        } else {
                            onNewTabInGroup(cleaned)
                        }
                        selectedMode = "GROUPS"
                        selectedGroup = cleaned
                        createGroupTargetTabId = null
                    },
                    enabled = groupNameInput.trim().isNotEmpty()
                ) {
                    Text(strings.save)
                }
            },
            dismissButton = {
                TextButton(onClick = { createGroupTargetTabId = null }) {
                    Text(strings.cancel)
                }
            }
        )
    }

    pendingRenameGroup?.let { oldGroup ->
        AlertDialog(
            onDismissRequest = { pendingRenameGroup = null },
            title = { Text(strings.renameGroupTitle) },
            text = {
                OutlinedTextField(
                    value = groupNameInput,
                    onValueChange = { groupNameInput = it.take(28) },
                    label = { Text(strings.groupNameHint) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rename_group_input")
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val cleaned = com.example.core.BrowserViewModel.normalizeGroupName(groupNameInput)
                        onRenameTabGroup(oldGroup, cleaned)
                        selectedGroup = cleaned
                        pendingRenameGroup = null
                    },
                    enabled = groupNameInput.trim().isNotEmpty()
                ) {
                    Text(strings.save)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRenameGroup = null }) {
                    Text(strings.cancel)
                }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SafariTabPreviewCard(
    tab: TabItem,
    isActive: Boolean,
    showGroupBadge: Boolean,
    onSelect: () -> Unit,
    onClose: () -> Unit,
    onPin: () -> Unit,
    onSuspend: () -> Unit,
    onOpenActions: () -> Unit
) {
    val strings = LocalAppStrings.current
    val thumbVersion by VisualCache.thumbnailVersion.collectAsStateWithLifecycle()
    val thumb = remember(tab.id, tab.isSuspended, tab.url, thumbVersion) { VisualCache.getThumbnail(tab.id) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.78f)
                .combinedClickable(
                    onClick = onSelect,
                    onLongClick = onOpenActions
                ),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(
                width = if (isActive) 2.5.dp else 0.5.dp,
                color = when {
                    isActive && tab.isPrivate -> PrivateAccentDark
                    isActive -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.outlineVariant
                }
            ),
            shadowElevation = if (isActive) 3.dp else 1.dp
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (thumb != null) {
                    Image(
                        bitmap = thumb.asImageBitmap(),
                        contentDescription = tab.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    // Clean minimal placeholder when page hasn't been painted yet or is Start Page
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                            .padding(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        FaviconBadge(
                            host = tab.host,
                            label = tab.title,
                            size = 42.dp,
                            cornerRadius = 12.dp
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = if (tab.isHome) strings.newTabLabel else tab.host.ifBlank { tab.title },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Subtle top bar inside thumbnail with Pin / Suspend / Close
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (tab.isPinned) {
                            Box(
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.9f))
                                    .clickable { onPin() },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.PushPin, contentDescription = strings.unpinTabDesc, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(13.dp))
                            }
                        }
                        if (tab.isSuspended) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
                                    .padding(horizontal = 6.dp, vertical = 3.dp)
                            ) {
                                Text(strings.tabPausedBadge, style = MaterialTheme.typography.labelSmall, color = ShieldGreenDark)
                            }
                        } else if (!tab.isHome && !tab.isPinned) {
                            Box(
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f))
                                    .clickable { onSuspend() },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.AcUnit, contentDescription = strings.suspendTabDesc, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(13.dp))
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.55f))
                            .clickable { onClose() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = strings.closeTabDesc,
                            tint = Color.White,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
        }

        // Clean title & optional group label below preview card (exact Safari rhythm)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier.padding(horizontal = 4.dp)
        ) {
            Text(
                text = tab.title.ifBlank { "Start Page" },
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (showGroupBadge) {
                val grpLabel = if (tab.groupName == "General") strings.tabGroupGeneral else tab.groupName
                Text(
                    text = "· $grpLabel",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clickable { onOpenActions() }
                        .padding(horizontal = 4.dp, vertical = 4.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShieldsBottomSheet(
    state: BrowserUiState,
    onDismiss: () -> Unit,
    onToggleSiteShields: (String) -> Unit,
    onToggleSiteJs: (String) -> Unit,
    onSelectLevel: (ProtectionLevel) -> Unit,
    onOpenPrivacyDashboard: () -> Unit,
    onSetSitePermission: (originUrl: String, category: SitePermissionCategory, state: PermissionState?, isPrivate: Boolean, tabId: Long) -> Unit = { _, _, _, _, _ -> },
    onOpenAllSiteSettings: (originUrl: String?) -> Unit = {}
) {
    val strings = LocalAppStrings.current
    val uiStyle = LocalUiSurfaceStyle.current
    val frosted = frostedSurfacePalette(uiStyle, MaterialTheme.colorScheme)
    val tab = state.activeTab
    val host = tab.host
    val originInfo = remember(tab.url) { SitePermissionOriginValidator.canonicalize(tab.url) }
    val siteSetting = state.siteSettingsMap[host]
    val siteShieldsOn = siteSetting?.shieldsEnabled ?: true
    val snapshot = if (originInfo != null) {
        if (tab.isPrivate) {
            state.privateSessionPermissions[tab.id]?.get(originInfo.origin)
                ?: state.sitePermissionsMap[originInfo.origin]
        } else {
            state.sitePermissionsMap[originInfo.origin]
        }
    } else {
        null
    }
    val siteJsOn = SitePermissionPolicyEngine.effectiveStateFor(
        originInfo = originInfo,
        category = SitePermissionCategory.JAVASCRIPT,
        snapshot = snapshot,
        settings = state.settings,
        legacySiteSetting = siteSetting,
        isPrivate = tab.isPrivate
    ) != PermissionState.BLOCK

    var expandedQuickCategory by remember { mutableStateOf<SitePermissionCategory?>(null) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = if (frosted.isFrosted) {
            MaterialTheme.colorScheme.background.copy(alpha = 0.90f)
        } else {
            MaterialTheme.colorScheme.background
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
                .testTag("quick_site_settings_sheet"),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header with site favicon, validated origin, and HTTPS status
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = if (frosted.isFrosted) Color.Transparent else frosted.containerColor,
                border = BorderStroke(frosted.borderWidth, frosted.borderColor)
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    FrostedSheenLayer(frosted, RoundedCornerShape(18.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        FaviconBadge(host = host, label = host.ifBlank { "R" }, size = 42.dp, cornerRadius = 11.dp)
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = if (host.isBlank()) strings.websiteSettings else host,
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (tab.isPrivate) {
                                    StatusPill(text = strings.privateSegmentLabel, color = PrivateAccentDark)
                                }
                            }
                            if (originInfo != null) {
                                Text(
                                    text = originInfo.origin,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = if (tab.isHttps || tab.isHome) Icons.Default.Lock else Icons.Default.Warning,
                                    contentDescription = null,
                                    tint = when {
                                        tab.isHttps -> ShieldGreenDark
                                        tab.isHome -> MaterialTheme.colorScheme.primary
                                        else -> WarnAmberDark
                                    },
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = when {
                                        tab.isHttps -> strings.permQuickSecureHttps
                                        tab.isHome -> strings.permQuickLocalPage
                                        else -> strings.permQuickInsecureHttp
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = when {
                                        tab.isHttps -> ShieldGreenDark
                                        tab.isHome -> MaterialTheme.colorScheme.onSurfaceVariant
                                        else -> WarnAmberDark
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // Quick Device Permissions (Camera, Mic, Location, Notifications)
            if (originInfo != null && !tab.isHome) {
                InsetGroupedSection(header = strings.siteSettingsDevicePermsHeader) {
                    SitePermissionCategory.quickSettingsCategories.forEachIndexed { idx, cat ->
                        val effective = SitePermissionPolicyEngine.effectiveStateFor(
                            originInfo = originInfo,
                            category = cat,
                            snapshot = snapshot,
                            settings = state.settings,
                            legacySiteSetting = siteSetting,
                            isPrivate = tab.isPrivate
                        )
                        val isSupported = cat.capabilitySupport != WebViewCapabilitySupport.UNSUPPORTED
                        val isBlockedByHttp = !originInfo.isSecureContext && isSupported
                        val rowEnabled = isSupported && !isBlockedByHttp
                        val statusColor = effective.statusColor()

                        Box(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 52.dp)
                                    .clickable(enabled = rowEnabled) { expandedQuickCategory = cat }
                                    .padding(horizontal = 16.dp, vertical = 10.dp)
                                    .testTag("quick_perm_${cat.code.lowercase()}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = cat.localizedIcon(),
                                    contentDescription = null,
                                    tint = statusColor,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = cat.localizedTitle(strings),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = if (rowEnabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (!isSupported) {
                                        Text(
                                            text = strings.permStatusNotSupported,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                StatusPill(text = effective.localizedLabel(strings), color = statusColor)
                                if (rowEnabled) {
                                    Icon(
                                        imageVector = Icons.Default.ArrowDropDown,
                                        contentDescription = cat.localizedTitle(strings),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            DropdownMenu(
                                expanded = expandedQuickCategory == cat,
                                onDismissRequest = { expandedQuickCategory = null }
                            ) {
                                DropdownMenuItem(
                                    text = { Text(strings.siteSettingsUseDefaultLabel) },
                                    onClick = {
                                        expandedQuickCategory = null
                                        onSetSitePermission(originInfo.origin, cat, null, tab.isPrivate, tab.id)
                                    }
                                )
                                cat.allowedStates.forEach { option ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = option.localizedLabel(strings),
                                                color = option.statusColor()
                                            )
                                        },
                                        onClick = {
                                            expandedQuickCategory = null
                                            onSetSitePermission(originInfo.origin, cat, option, tab.isPrivate, tab.id)
                                        }
                                    )
                                }
                            }
                        }

                        if (idx < SitePermissionCategory.quickSettingsCategories.lastIndex) {
                            GroupedSeparator(startPadding = 48.dp)
                        }
                    }
                }
            }

            // Content Blockers, JS & Stats
            InsetGroupedSection {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceAround
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("${tab.blockedAds}", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                        Text("Ads", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("${tab.blockedTrackers}", style = MaterialTheme.typography.headlineSmall, color = ShieldGreenDark)
                        Text("Trackers", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(formatBytes(tab.estimatedBytesSaved), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                        Text("Saved*", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (host.isNotBlank()) {
                    GroupedSeparator()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Content Blockers", style = MaterialTheme.typography.bodyLarge)
                            Text("AdBlock & Anti-Tracking for this site", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = siteShieldsOn,
                            onCheckedChange = { onToggleSiteShields(host) },
                            colors = raswaveSwitchColors(),
                            modifier = Modifier.testTag("site_shields_switch")
                        )
                    }
                    GroupedSeparator()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("JavaScript", style = MaterialTheme.typography.bodyLarge)
                            Text("Disable for maximum speed & safety", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = siteJsOn,
                            onCheckedChange = { onToggleSiteJs(host) },
                            colors = raswaveSwitchColors(),
                            modifier = Modifier.testTag("quick_site_js_switch")
                        )
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ProtectionLevel.entries.forEach { level ->
                    FilterChip(
                        selected = state.settings.protectionLevel == level,
                        onClick = { onSelectLevel(level) },
                        label = { Text(level.label) }
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        onDismiss()
                        onOpenAllSiteSettings(originInfo?.origin)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("quick_all_site_settings_button"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(strings.siteSettingsAllSitesButton)
                }
                OutlinedButton(
                    onClick = onOpenPrivacyDashboard,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(strings.privacyReport)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserMenuSheet(
    state: BrowserUiState,
    isCurrentBookmarked: Boolean,
    isCurrentInReadingList: Boolean,
    onDismiss: () -> Unit,
    onNavigate: (ScreenRoute) -> Unit,
    onNewTab: (Boolean) -> Unit,
    onTogglePrivate: () -> Unit,
    onToggleDataSaver: () -> Unit,
    onBookmarkPage: () -> Unit,
    onAddToReadingList: () -> Unit,
    onReaderMode: () -> Unit,
    onToggleDesktop: () -> Unit,
    onFindInPage: () -> Unit,
    onTranslatePage: () -> Unit,
    onDownloadPage: () -> Unit,
    onOpenWebsiteSettings: () -> Unit,
    onAddToHomeScreen: () -> Unit,
    onSharePage: () -> Unit
) {
    val tab = state.activeTab
    val strings = LocalAppStrings.current
    val uiStyle = com.example.ui.theme.LocalUiSurfaceStyle.current
    val activeExtensionCount = state.extensions.count { it.enabled }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = if (uiStyle == com.example.core.UiSurfaceStyle.FROSTED) {
            MaterialTheme.colorScheme.background.copy(alpha = 0.92f)
        } else {
            MaterialTheme.colorScheme.background
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Top Safari-style quick action row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                QuickMenuPill(strings.newTab, Icons.Default.Add, Modifier.weight(1f)) { onNewTab(false) }
                QuickMenuPill(
                    label = if (tab.isPrivate) strings.exitPrivate else strings.privateMode,
                    icon = if (tab.isPrivate) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                    modifier = Modifier.weight(1f).testTag("menu_private_toggle"),
                    isActive = tab.isPrivate,
                    activeColor = PrivateAccentDark
                ) { onTogglePrivate() }
                QuickMenuPill(strings.bookmarks, Icons.Outlined.BookmarkBorder, Modifier.weight(1f)) { onNavigate(ScreenRoute.BOOKMARKS) }
                QuickMenuPill(strings.history, Icons.Default.History, Modifier.weight(1f)) { onNavigate(ScreenRoute.HISTORY) }
            }

            // Page-specific quick actions (4 clean pills + concise secondary rows)
            if (!tab.isHome) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    QuickMenuPill(
                        label = strings.share,
                        icon = Icons.Outlined.IosShare,
                        modifier = Modifier.weight(1f).testTag("menu_share_button")
                    ) { onSharePage(); onDismiss() }
                    QuickMenuPill(
                        label = if (isCurrentBookmarked) strings.selected else strings.save,
                        icon = if (isCurrentBookmarked) Icons.Default.BookmarkAdded else Icons.Default.BookmarkAdd,
                        modifier = Modifier.weight(1f).testTag("menu_bookmark_toggle"),
                        isActive = isCurrentBookmarked
                    ) { onBookmarkPage(); onDismiss() }
                    QuickMenuPill(
                        label = if (tab.desktopMode) "Mobile" else "Desktop",
                        icon = if (tab.desktopMode) Icons.Default.PhoneAndroid else Icons.Default.DesktopWindows,
                        modifier = Modifier.weight(1f).testTag("menu_desktop_toggle"),
                        isActive = tab.desktopMode
                    ) { onToggleDesktop(); onDismiss() }
                    QuickMenuPill(
                        label = if (tab.isReaderMode) strings.onLabel else "Reader",
                        icon = Icons.Default.MenuBook,
                        modifier = Modifier.weight(1f).testTag("menu_reader_toggle"),
                        isActive = tab.isReaderMode
                    ) { onReaderMode() }
                }

                InsetGroupedSection {
                    MenuToggleRow(
                        title = if (isCurrentInReadingList) strings.removeReadingList else strings.addReadingList,
                        icon = Icons.Default.MenuBook,
                        isActive = isCurrentInReadingList,
                        activeBadge = strings.selected,
                        testTag = "menu_reading_list_toggle"
                    ) { onAddToReadingList(); onDismiss() }
                    GroupedSeparator(startPadding = 52.dp)
                    MenuToggleRow(
                        title = if (state.findInPageVisible) strings.closeFindOnPage else strings.findOnPage,
                        icon = if (state.findInPageVisible) Icons.Default.Close else Icons.Default.FindInPage,
                        isActive = state.findInPageVisible,
                        activeBadge = strings.onLabel,
                        testTag = "menu_find_toggle"
                    ) { onFindInPage() }
                    GroupedSeparator(startPadding = 52.dp)
                    MenuToggleRow(
                        title = strings.translatePage,
                        icon = Icons.Default.Translate,
                        isActive = state.activeTranslation.status == TranslateStatus.TRANSLATED ||
                            state.activeTranslation.status == TranslateStatus.TRANSLATING,
                        activeBadge = if (state.activeTranslation.status == TranslateStatus.TRANSLATING) "..." else strings.selected,
                        testTag = "menu_translate_page"
                    ) { onTranslatePage() }
                    GroupedSeparator(startPadding = 52.dp)
                    MenuListRow(strings.download, Icons.Default.Download) { onDownloadPage() }
                    GroupedSeparator(startPadding = 52.dp)
                    MenuListRow(
                        title = strings.addToHomeScreen,
                        icon = Icons.Default.AddToHomeScreen,
                        testTag = "menu_add_to_home_screen"
                    ) { onDismiss(); onAddToHomeScreen() }
                    GroupedSeparator(startPadding = 52.dp)
                    MenuListRow(strings.websiteSettings, Icons.Default.Tune) { onDismiss(); onOpenWebsiteSettings() }
                }
            }

            // Browser tools (canonical home for quick access; no duplicates with Settings)
            InsetGroupedSection {
                GroupedNavRow(
                    title = strings.extensions,
                    icon = Icons.Default.Extension,
                    iconTint = MaterialTheme.colorScheme.primary,
                    valueText = "$activeExtensionCount ${strings.extensionsActiveCount}",
                    onClick = { onNavigate(ScreenRoute.EXTENSIONS) }
                )
                GroupedSeparator(startPadding = 58.dp)
                GroupedNavRow(
                    title = strings.downloads,
                    icon = Icons.Default.Download,
                    iconTint = MaterialTheme.colorScheme.onSurfaceVariant,
                    onClick = { onNavigate(ScreenRoute.DOWNLOADS) }
                )
                GroupedSeparator(startPadding = 58.dp)
                GroupedNavRow(
                    title = strings.privacyReport,
                    icon = Icons.Default.Shield,
                    iconTint = MaterialTheme.colorScheme.primary,
                    valueText = "${state.stats.totalAdsBlocked + state.stats.totalTrackersBlocked}",
                    onClick = { onNavigate(ScreenRoute.PRIVACY) }
                )
                GroupedSeparator(startPadding = 58.dp)
                GroupedNavRow(
                    title = strings.memorySaver,
                    icon = Icons.Default.Memory,
                    iconTint = ShieldGreenDark,
                    valueText = state.settings.memoryMode.label.split(' ').first(),
                    onClick = { onNavigate(ScreenRoute.MEMORY) }
                )
                GroupedSeparator(startPadding = 58.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onToggleDataSaver() }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (state.settings.dataSaverEnabled) ShieldGreenDark.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.DataSaverOn,
                            contentDescription = null,
                            tint = if (state.settings.dataSaverEnabled) ShieldGreenDark else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = strings.dataSaver,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontWeight = if (state.settings.dataSaverEnabled) FontWeight.SemiBold else FontWeight.Normal
                            ),
                            color = if (state.settings.dataSaverEnabled) ShieldGreenDark else MaterialTheme.colorScheme.onSurface
                        )
                        val dsNote = when {
                            state.stats.dataSaverEstimatedBytesSaved > 0L -> "${formatBytes(state.stats.dataSaverEstimatedBytesSaved)}*"
                            state.settings.dataSaverEnabled -> strings.tapToTurnOff
                            else -> ""
                        }
                        if (dsNote.isNotBlank()) {
                            Text(
                                text = dsNote,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (state.settings.dataSaverEnabled) ShieldGreenDark else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Switch(
                        checked = state.settings.dataSaverEnabled,
                        onCheckedChange = { onToggleDataSaver() },
                        colors = raswaveSwitchColors(),
                        modifier = Modifier.testTag("menu_data_saver_toggle")
                    )
                }
            }

            // Single canonical entry for Settings (contains Updates & About)
            InsetGroupedSection {
                GroupedNavRow(
                    title = strings.settings,
                    icon = Icons.Default.Settings,
                    iconTint = MaterialTheme.colorScheme.onSurfaceVariant,
                    onClick = { onNavigate(ScreenRoute.SETTINGS) }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WebContextMenuBottomSheet(
    request: com.example.core.WebContextMenuRequest,
    onDismiss: () -> Unit,
    onOpenInNewTab: (url: String, isPrivate: Boolean) -> Unit,
    onCopyLink: (url: String) -> Unit,
    onShareUrl: (url: String) -> Unit,
    onSaveImage: (url: String) -> Unit
) {
    val strings = LocalAppStrings.current
    val uiStyle = com.example.ui.theme.LocalUiSurfaceStyle.current
    val previewUrl = request.linkUrl ?: request.imageUrl.orEmpty()
    val previewHost = UrlSanitizer.extractHost(previewUrl).ifBlank { previewUrl }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = if (uiStyle == com.example.core.UiSurfaceStyle.FROSTED) {
            MaterialTheme.colorScheme.background.copy(alpha = 0.92f)
        } else {
            MaterialTheme.colorScheme.background
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = if (request.linkUrl != null) Icons.Default.Link else Icons.Default.Image,
                    contentDescription = null,
                    tint = if (request.isPrivateTab) PrivateAccentDark else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = previewHost,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = previewUrl,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (request.linkUrl != null) {
                InsetGroupedSection {
                    MenuListRow(
                        title = strings.openInNewTab,
                        icon = Icons.Default.OpenInNew,
                        testTag = "ctx_open_link_new_tab"
                    ) { onOpenInNewTab(request.linkUrl, request.isPrivateTab) }
                    GroupedSeparator(startPadding = 52.dp)
                    MenuListRow(
                        title = strings.copyLink,
                        icon = Icons.Default.ContentCopy,
                        testTag = "ctx_copy_link"
                    ) { onCopyLink(request.linkUrl); onDismiss() }
                    GroupedSeparator(startPadding = 52.dp)
                    MenuListRow(
                        title = strings.share,
                        icon = Icons.Outlined.IosShare,
                        testTag = "ctx_share_link"
                    ) { onShareUrl(request.linkUrl); onDismiss() }
                }
            }

            if (request.imageUrl != null) {
                InsetGroupedSection {
                    MenuListRow(
                        title = strings.openImageInNewTab,
                        icon = Icons.Default.Image,
                        testTag = "ctx_open_image_new_tab"
                    ) { onOpenInNewTab(request.imageUrl, request.isPrivateTab) }
                    GroupedSeparator(startPadding = 52.dp)
                    MenuListRow(
                        title = strings.saveImage,
                        icon = Icons.Default.Download,
                        testTag = "ctx_save_image"
                    ) { onSaveImage(request.imageUrl) }
                    GroupedSeparator(startPadding = 52.dp)
                    MenuListRow(
                        title = strings.shareImageLink,
                        icon = Icons.Outlined.IosShare,
                        testTag = "ctx_share_image_link"
                    ) { onShareUrl(request.imageUrl); onDismiss() }
                }
            }
        }
    }
}

@Composable
private fun QuickMenuPill(
    label: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    isActive: Boolean = false,
    activeColor: Color = MaterialTheme.colorScheme.primary,
    onClick: () -> Unit
) {
    val uiStyle = LocalUiSurfaceStyle.current
    val frosted = frostedSurfacePalette(
        style = uiStyle,
        colorScheme = MaterialTheme.colorScheme
    )
    val contentTint = if (isActive) activeColor else MaterialTheme.colorScheme.onSurface
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = when {
            isActive -> activeColor.copy(alpha = 0.14f)
            frosted.isFrosted -> Color.Transparent
            else -> frosted.containerColor
        },
        contentColor = contentTint,
        border = BorderStroke(
            width = if (isActive) 1.dp else frosted.borderWidth,
            color = if (isActive) activeColor.copy(alpha = 0.6f) else frosted.borderColor
        )
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            if (!isActive) {
                FrostedSheenLayer(frosted, RoundedCornerShape(14.dp))
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp, horizontal = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = contentTint,
                modifier = Modifier.size(20.dp)
            )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium
                    ),
                    color = contentTint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun MenuToggleRow(
    title: String,
    icon: ImageVector,
    isActive: Boolean,
    activeBadge: String,
    testTag: String,
    onClick: () -> Unit
) {
    val activeColor = MaterialTheme.colorScheme.primary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isActive) activeColor.copy(alpha = 0.08f) else Color.Transparent)
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 13.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (isActive) activeColor else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(16.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge.copy(
                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal
            ),
            color = if (isActive) activeColor else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (isActive) {
            Spacer(Modifier.width(8.dp))
            StatusPill(text = activeBadge, color = activeColor)
        }
    }
}

@Composable
private fun MenuListRow(
    title: String,
    icon: ImageVector,
    testTag: String = "",
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .let { if (testTag.isNotBlank()) it.testTag(testTag) else it }
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(16.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
fun DownloadLocationDialog(
    prompt: PendingDownloadPrompt,
    storageOptions: List<DownloadStorageOption>,
    preferredStoragePath: String,
    onCustomFolderPicked: (uri: String, label: String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (fileName: String, storagePath: String, dontShowAgain: Boolean) -> Unit
) {
    val context = LocalContext.current
    val strings = LocalAppStrings.current
    var fileName by remember(prompt.url, prompt.suggestedFileName) {
        mutableStateOf(prompt.suggestedFileName)
    }
    var pendingPickedUri by remember { mutableStateOf<String?>(null) }
    var selectedOption by remember(storageOptions, preferredStoragePath) {
        mutableStateOf(
            storageOptions.firstOrNull { it.path == (pendingPickedUri ?: preferredStoragePath) }
                ?: storageOptions.first()
        )
    }
    LaunchedEffect(storageOptions, pendingPickedUri) {
        val target = pendingPickedUri
        if (!target.isNullOrBlank()) {
            val matched = storageOptions.firstOrNull { it.path == target }
            if (matched != null) {
                selectedOption = matched
                pendingPickedUri = null
            }
        }
    }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            val uriStr = uri.toString()
            val label = AppDownloadManager.extractFolderDisplayName(uriStr)
            pendingPickedUri = uriStr
            onCustomFolderPicked(uriStr, label)
        }
    }

    var dropdownExpanded by remember { mutableStateOf(false) }
    var dontShowAgain by remember { mutableStateOf(false) }
    var nameError by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("download_location_dialog"),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 22.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = strings.chooseWhereToDownload,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (prompt.contentLengthBytes > 0L) {
                            formatBytes(prompt.contentLengthBytes)
                        } else {
                            strings.sizeUnknown
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Editable filename row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.InsertDriveFile,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        BasicTextField(
                            value = fileName,
                            onValueChange = {
                                fileName = it
                                nameError = false
                            },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp)
                                .testTag("download_filename_input")
                        )
                        HorizontalDivider(
                            thickness = 1.dp,
                            color = if (nameError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                        )
                        if (nameError) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = strings.enterFileNameError,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }

                // Storage folder selector row + quick custom folder picker icon
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { dropdownExpanded = true }
                                .padding(vertical = 4.dp)
                                .testTag("download_folder_picker"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Folder,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(22.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = selectedOption.label,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Icon(
                                        imageVector = Icons.Default.ArrowDropDown,
                                        contentDescription = strings.chooseCustomFolder,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                HorizontalDivider(
                                    thickness = 1.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant
                                )
                                if (selectedOption.freeSpaceLabel.isNotBlank()) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = selectedOption.freeSpaceLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        DropdownMenu(
                            expanded = dropdownExpanded,
                            onDismissRequest = { dropdownExpanded = false }
                        ) {
                            storageOptions.forEach { option ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(option.label, style = MaterialTheme.typography.bodyLarge)
                                            if (option.freeSpaceLabel.isNotBlank()) {
                                                Text(
                                                    option.freeSpaceLabel,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    },
                                    onClick = {
                                        selectedOption = option
                                        dropdownExpanded = false
                                    }
                                )
                            }
                            HorizontalDivider()
                            DropdownMenuItem(
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.CreateNewFolder,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                },
                                text = {
                                    Text(
                                        text = strings.chooseCustomFolder,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                },
                                onClick = {
                                    dropdownExpanded = false
                                    runCatching { folderPicker.launch(null) }
                                }
                            )
                        }
                    }

                    IconButton(
                        onClick = { runCatching { folderPicker.launch(null) } },
                        modifier = Modifier.testTag("download_custom_folder_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.CreateNewFolder,
                            contentDescription = strings.chooseCustomFolder,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                // "Don't show again" checkbox row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { dontShowAgain = !dontShowAgain }
                        .padding(vertical = 2.dp)
                        .testTag("download_dont_show_again"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = dontShowAgain,
                        onCheckedChange = { dontShowAgain = it }
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = strings.dontShowAgainLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Actions: Cancel & Download pill button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("download_cancel_button")
                    ) {
                        Text(strings.cancel)
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            val trimmed = fileName.trim()
                            if (trimmed.isBlank()) {
                                nameError = true
                            } else {
                                onConfirm(trimmed, selectedOption.path, dontShowAgain)
                            }
                        },
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.testTag("download_confirm_button")
                    ) {
                        Text(strings.download)
                    }
                }
            }
        }
    }
}


