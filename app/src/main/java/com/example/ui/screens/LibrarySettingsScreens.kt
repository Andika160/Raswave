package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DataSaverOn
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.example.BuildConfig
import com.example.core.AppDownloadManager
import com.example.core.AppLanguage
import com.example.core.BookmarkEntity
import com.example.core.BrowserSettings
import com.example.core.BrowserUiState
import com.example.core.DohProvider
import com.example.core.DownloadEntity
import com.example.core.HistoryEntity
import com.example.core.MemoryMode
import com.example.core.NativeBridge
import com.example.core.SearchEngine
import com.example.core.ThemeMode
import com.example.core.UrlSanitizer
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.FaviconBadge
import com.example.ui.components.GroupedNavRow
import com.example.ui.components.GroupedSeparator
import com.example.ui.components.InsetGroupedSection
import com.example.ui.components.SettingToggleRow
import com.example.ui.components.StatusPill
import com.example.ui.components.TopScreenHeader
import com.example.ui.components.formatBytes
import com.example.ui.components.formatTimeShort
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.ShieldGreenDark
import com.example.ui.theme.ThreatRedDark
import com.example.ui.theme.WarnAmberDark
import java.io.File

@Composable
fun BookmarksScreen(
    bookmarks: List<BookmarkEntity>,
    onBack: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onAddBookmark: (String, String, String) -> Unit,
    onDeleteBookmark: (Long) -> Unit
) {
    var showAdd by remember { mutableStateOf(false) }
    var selectedFolder by remember { mutableStateOf("All") }
    val folders = remember(bookmarks) { listOf("All") + bookmarks.map { it.folder }.distinct().sorted() }
    val visible = remember(bookmarks, selectedFolder) {
        if (selectedFolder == "All") bookmarks else bookmarks.filter { it.folder == selectedFolder }
    }

    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(modifier = Modifier.fillMaxSize()) {
            TopScreenHeader(title = "Bookmarks", subtitle = "${bookmarks.size} saved locally", onBack = onBack)

            if (folders.size > 1) {
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(folders) { folder ->
                        FilterChip(
                            selected = selectedFolder == folder,
                            onClick = { selectedFolder = folder },
                            label = { Text(folder) }
                        )
                    }
                }
            }

            if (visible.isEmpty()) {
                EmptyStatePanel(
                    icon = Icons.Default.Bookmark,
                    title = "No bookmarks yet",
                    message = "Save websites from the page menu or tap + below."
                )
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(18.dp)
                ) {
                    item {
                        InsetGroupedSection {
                            visible.forEachIndexed { idx, bm ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onOpenUrl(bm.url) }
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    FaviconBadge(host = UrlSanitizer.extractHost(bm.url), label = bm.title, size = 32.dp, cornerRadius = 8.dp)
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(bm.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${UrlSanitizer.extractHost(bm.url)} · ${bm.folder}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                    }
                                    IconButton(onClick = { onDeleteBookmark(bm.id) }) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete bookmark", modifier = Modifier.size(18.dp))
                                    }
                                }
                                if (idx < visible.lastIndex) GroupedSeparator(startPadding = 60.dp)
                            }
                        }
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = { showAdd = true },
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(20.dp)
        ) {
            Icon(Icons.Default.Add, contentDescription = "Add bookmark")
        }
    }

    if (showAdd) {
        var title by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("https://") }
        var folder by remember { mutableStateOf("Favorites") }
        var urlError by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("Add Bookmark") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, singleLine = true)
                    OutlinedTextField(
                        value = url,
                        onValueChange = {
                            url = it
                            urlError = null
                        },
                        label = { Text("URL") },
                        isError = urlError != null,
                        supportingText = urlError?.let { msg -> { Text(msg) } },
                        singleLine = true
                    )
                    OutlinedTextField(value = folder, onValueChange = { folder = it }, label = { Text("Folder (e.g. Favorites, Reading List)") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(onClick = {
                    val trimmed = url.trim()
                    val host = UrlSanitizer.extractHost(trimmed)
                    if ((trimmed.startsWith("https://", true) || trimmed.startsWith("http://", true)) && host.contains('.')) {
                        onAddBookmark(title.trim(), trimmed, folder.trim().ifBlank { "Favorites" })
                        showAdd = false
                    } else {
                        urlError = "Enter a valid http:// or https:// website URL"
                    }
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showAdd = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
fun HistoryScreen(
    history: List<HistoryEntity>,
    onBack: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onDeleteItem: (Long) -> Unit,
    onClearAll: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(history, query) {
        if (query.isBlank()) history else history.filter {
            it.title.contains(query, true) || it.url.contains(query, true)
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TopScreenHeader(
            title = "History",
            subtitle = "Private sessions are never recorded",
            onBack = onBack,
            trailing = {
                if (history.isNotEmpty()) {
                    IconButton(onClick = onClearAll, modifier = Modifier.testTag("clear_history_button")) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = "Clear history", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        )

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Search History") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp)
        )

        if (filtered.isEmpty()) {
            EmptyStatePanel(
                icon = Icons.Default.History,
                title = "No history",
                message = "Websites you visit outside Private mode appear here."
            )
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(18.dp)
            ) {
                item {
                    InsetGroupedSection {
                        filtered.forEachIndexed { idx, item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onOpenUrl(item.url) }
                                    .padding(horizontal = 16.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                FaviconBadge(host = UrlSanitizer.extractHost(item.url), label = item.title, size = 30.dp, cornerRadius = 8.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(item.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${UrlSanitizer.extractHost(item.url)} · ${formatTimeShort(item.visitedAt)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                }
                                IconButton(onClick = { onDeleteItem(item.id) }) {
                                    Icon(Icons.Default.Close, contentDescription = "Remove entry", modifier = Modifier.size(18.dp))
                                }
                            }
                            if (idx < filtered.lastIndex) GroupedSeparator(startPadding = 58.dp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DownloadsScreen(
    downloads: List<DownloadEntity>,
    onBack: () -> Unit,
    onPause: (DownloadEntity) -> Unit,
    onResume: (DownloadEntity) -> Unit,
    onCancel: (DownloadEntity) -> Unit,
    onDelete: (DownloadEntity) -> Unit,
    onClearFinished: () -> Unit,
    onInstallApk: (DownloadEntity) -> Unit,
    onOpenFile: (DownloadEntity) -> Unit
) {
    val strings = LocalAppStrings.current

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TopScreenHeader(
            title = strings.downloads,
            subtitle = "Pause/resume & SHA-256 verification",
            onBack = onBack,
            trailing = {
                if (downloads.isNotEmpty()) {
                    IconButton(onClick = onClearFinished) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = "Clear finished", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        )

        if (downloads.isEmpty()) {
            EmptyStatePanel(
                icon = Icons.Default.Download,
                title = "No downloads",
                message = "Files downloaded while browsing appear here."
            )
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(downloads, key = { it.id }) { dl ->
                    val isApk = dl.fileName.endsWith(".apk", ignoreCase = true)
                    InsetGroupedSection {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))
                                .clickable(enabled = dl.status == "COMPLETED") {
                                    if (isApk) onInstallApk(dl) else onOpenFile(dl)
                                }
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(dl.fileName, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${formatBytes(dl.downloadedBytes)} / ${if (dl.totalBytes > 0) formatBytes(dl.totalBytes) else "Unknown"}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                StatusPill(
                                    text = dl.status,
                                    color = when (dl.status) {
                                        "COMPLETED" -> ShieldGreenDark
                                        "FAILED", "CANCELLED" -> ThreatRedDark
                                        "PAUSED" -> WarnAmberDark
                                        else -> MaterialTheme.colorScheme.primary
                                    }
                                )
                            }
                            if (dl.status == "DOWNLOADING" || dl.status == "PAUSED") {
                                if (dl.totalBytes > 0) {
                                    val prog = (dl.downloadedBytes.toFloat() / dl.totalBytes).coerceIn(0f, 1f)
                                    LinearProgressIndicator(progress = { prog }, modifier = Modifier.fillMaxWidth())
                                } else if (dl.status == "DOWNLOADING") {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                }
                            }
                            if (dl.sha256.isNotBlank()) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = ShieldGreenDark, modifier = Modifier.size(14.dp))
                                    Text(
                                        "SHA-256: ${dl.sha256}...",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                        color = ShieldGreenDark
                                    )
                                }
                            }
                            if (dl.errorMessage.isNotBlank()) {
                                Text(dl.errorMessage, style = MaterialTheme.typography.bodySmall, color = ThreatRedDark)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (dl.status == "DOWNLOADING") {
                                    IconButton(onClick = { onPause(dl) }) { Icon(Icons.Default.Pause, contentDescription = "Pause") }
                                    IconButton(onClick = { onCancel(dl) }) { Icon(Icons.Default.Close, contentDescription = "Cancel") }
                                } else if (dl.status == "PAUSED") {
                                    IconButton(onClick = { onResume(dl) }) { Icon(Icons.Default.PlayArrow, contentDescription = "Resume") }
                                    IconButton(onClick = { onCancel(dl) }) { Icon(Icons.Default.Close, contentDescription = "Cancel") }
                                } else if (dl.status == "COMPLETED") {
                                    FilledTonalButton(
                                        onClick = { if (isApk) onInstallApk(dl) else onOpenFile(dl) },
                                        shape = RoundedCornerShape(999.dp),
                                        modifier = Modifier.testTag("download_open_button_${dl.id}")
                                    ) {
                                        if (isApk) {
                                            Icon(
                                                imageVector = Icons.Default.SystemUpdate,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                        }
                                        Text(if (isApk) strings.installApkLabel else strings.openFileLabel)
                                    }
                                }
                                Spacer(Modifier.weight(1f))
                                IconButton(onClick = { onDelete(dl) }) { Icon(Icons.Default.Delete, contentDescription = "Delete download") }
                            }
                        }
                    }
                }
            }
        }
    }
}

private enum class SettingsCategory {
    ROOT,
    GENERAL,
    LANGUAGE,
    SEARCH,
    APPEARANCE,
    PRIVACY,
    SECURITY,
    ADBLOCK,
    DNS,
    DATA_SAVER,
    ADVANCED
}

@Composable
fun SettingsScreen(
    state: BrowserUiState,
    onBack: () -> Unit,
    onUpdateSettings: ((BrowserSettings) -> BrowserSettings) -> Unit,
    onOpenMemory: () -> Unit,
    onOpenExtensions: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenPrivacyReport: () -> Unit,
    onOpenAbout: () -> Unit,
    onClearAppCache: () -> Unit,
    onClearAllData: () -> Unit
) {
    val strings = LocalAppStrings.current
    var category by remember { mutableStateOf(SettingsCategory.ROOT) }
    val s = state.settings
    var customDoh by remember(s.customDohEndpoint) { mutableStateOf(s.customDohEndpoint) }
    var customHome by remember(s.customHomepage) { mutableStateOf(s.customHomepage) }
    val activeExtensionCount = state.extensions.count { it.enabled }

    BackHandler(enabled = category != SettingsCategory.ROOT) {
        category = SettingsCategory.ROOT
    }

    val headerTitle = when (category) {
        SettingsCategory.ROOT -> strings.settings
        SettingsCategory.GENERAL -> strings.settingsGeneral
        SettingsCategory.LANGUAGE -> strings.settingsLanguage
        SettingsCategory.SEARCH -> strings.settingsSearch
        SettingsCategory.APPEARANCE -> strings.settingsAppearance
        SettingsCategory.PRIVACY -> strings.settingsPrivacy
        SettingsCategory.SECURITY -> strings.settingsSecurity
        SettingsCategory.ADBLOCK -> strings.settingsAdBlock
        SettingsCategory.DNS -> strings.settingsDns
        SettingsCategory.DATA_SAVER -> strings.dataSaver
        SettingsCategory.ADVANCED -> strings.settingsAdvanced
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(modifier = Modifier.fillMaxSize().widthIn(max = 700.dp)) {
            TopScreenHeader(
                title = headerTitle,
                onBack = {
                    if (category == SettingsCategory.ROOT) onBack() else category = SettingsCategory.ROOT
                }
            )

            AnimatedContent(
                targetState = category,
                modifier = Modifier.weight(1f),
                transitionSpec = {
                    if (s.reduceMotion) {
                        fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                    } else {
                        val enteringSub = targetState != SettingsCategory.ROOT
                        val slideIn = slideInHorizontally(
                            animationSpec = tween(240, easing = FastOutSlowInEasing)
                        ) { width -> if (enteringSub) width / 5 else -width / 5 }
                        val slideOut = slideOutHorizontally(
                            animationSpec = tween(200, easing = FastOutSlowInEasing)
                        ) { width -> if (enteringSub) -width / 6 else width / 6 }
                        (slideIn + fadeIn(tween(220))) togetherWith (slideOut + fadeOut(tween(150)))
                    }
                },
                label = "settings_category_transition"
            ) { currentCategory ->
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp)
            ) {
                when (currentCategory) {
                    SettingsCategory.ROOT -> {
                        item {
                            InsetGroupedSection {
                                GroupedNavRow(strings.settingsGeneral, icon = Icons.Default.Tune, onClick = { category = SettingsCategory.GENERAL })
                                GroupedSeparator(startPadding = 58.dp)
                                GroupedNavRow(
                                    title = strings.settingsLanguage,
                                    icon = Icons.Default.Language,
                                    valueText = s.language.label,
                                    onClick = { category = SettingsCategory.LANGUAGE }
                                )
                                GroupedSeparator(startPadding = 58.dp)
                                GroupedNavRow(strings.settingsSearch, icon = Icons.Default.Search, valueText = s.searchEngine.label.split(' ').first(), onClick = { category = SettingsCategory.SEARCH })
                                GroupedSeparator(startPadding = 58.dp)
                                GroupedNavRow(strings.settingsAppearance, icon = Icons.Default.Palette, valueText = s.themeMode.label, onClick = { category = SettingsCategory.APPEARANCE })
                            }
                        }
                        item {
                            InsetGroupedSection(header = strings.settingsPrivacyProtectionHeader) {
                                GroupedNavRow(strings.settingsPrivacy, icon = Icons.Default.VisibilityOff, iconTint = ShieldGreenDark, onClick = { category = SettingsCategory.PRIVACY })
                                GroupedSeparator(startPadding = 58.dp)
                                GroupedNavRow(strings.settingsSecurity, icon = Icons.Default.Lock, iconTint = ShieldGreenDark, onClick = { category = SettingsCategory.SECURITY })
                                GroupedSeparator(startPadding = 58.dp)
                                GroupedNavRow(strings.settingsAdBlock, icon = Icons.Default.Shield, valueText = if (s.adBlockEnabled) strings.onLabel else strings.offLabel, onClick = { category = SettingsCategory.ADBLOCK })
                                GroupedSeparator(startPadding = 58.dp)
                                GroupedNavRow(strings.settingsDns, icon = Icons.Default.Dns, valueText = if (s.dohEnabled) s.dohProvider.label.split(' ').first() else strings.offLabel, onClick = { category = SettingsCategory.DNS })
                            }
                        }
                        item {
                            InsetGroupedSection(header = strings.settingsPerfSystemHeader) {
                                GroupedNavRow(
                                    title = strings.dataSaver,
                                    icon = Icons.Default.DataSaverOn,
                                    iconTint = ShieldGreenDark,
                                    valueText = if (s.dataSaverEnabled) strings.onLabel else strings.offLabel,
                                    onClick = { category = SettingsCategory.DATA_SAVER }
                                )
                                GroupedSeparator(startPadding = 58.dp)
                                GroupedNavRow(strings.settingsAdvanced, icon = Icons.Default.Tune, iconTint = MaterialTheme.colorScheme.onSurfaceVariant, onClick = { category = SettingsCategory.ADVANCED })
                                GroupedSeparator(startPadding = 58.dp)
                                GroupedNavRow(strings.aboutRaswave, icon = Icons.Default.Info, iconTint = MaterialTheme.colorScheme.onSurfaceVariant, onClick = onOpenAbout)
                            }
                        }
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedButton(
                                    onClick = onClearAppCache,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth().testTag("settings_clear_cache_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteSweep,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "${strings.clearAppCache} (${String.format(java.util.Locale.US, "%.1f MB", state.deviceMemory.webViewCacheMb)})",
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Text(
                                    text = strings.clearAppCacheSubtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 6.dp)
                                )
                                OutlinedButton(
                                    onClick = onClearAllData,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth().testTag("clear_all_data_button")
                                ) {
                                    Text(strings.clearHistoryData, color = ThreatRedDark)
                                }
                            }
                        }
                    }

                    SettingsCategory.LANGUAGE -> item {
                        InsetGroupedSection(
                            header = strings.settingsLanguage,
                            footer = strings.settingsLanguageSubtitle
                        ) {
                            AppLanguage.entries.forEachIndexed { idx, lang ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onUpdateSettings { it.copy(language = lang) } }
                                        .padding(horizontal = 16.dp, vertical = 14.dp)
                                        .testTag("lang_${lang.code}"),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(lang.label, style = MaterialTheme.typography.bodyLarge)
                                    if (s.language == lang) {
                                        StatusPill(strings.selected, MaterialTheme.colorScheme.primary)
                                    }
                                }
                                if (idx < AppLanguage.entries.lastIndex) GroupedSeparator()
                            }
                        }
                    }

                    SettingsCategory.GENERAL -> {
                        item {
                            InsetGroupedSection {
                                SettingToggleRow(strings.restoreTabsTitle, strings.restoreTabsSubtitle, s.restoreTabsOnStartup, { v -> onUpdateSettings { it.copy(restoreTabsOnStartup = v) } }, "set_restore")
                                GroupedSeparator()
                                SettingToggleRow(strings.askDownloadTitle, strings.askDownloadSubtitle, s.askWhereToDownload, { v -> onUpdateSettings { it.copy(askWhereToDownload = v) } }, "set_ask_download")
                                GroupedSeparator()
                                SettingToggleRow(strings.crossSiteNewTabTitle, strings.crossSiteNewTabSubtitle, s.openCrossSiteLinksInNewTab, { v -> onUpdateSettings { it.copy(openCrossSiteLinksInNewTab = v) } }, "set_cross_site_new_tab")
                                GroupedSeparator()
                                Column(modifier = Modifier.padding(16.dp)) {
                                    OutlinedTextField(
                                        value = customHome,
                                        onValueChange = {
                                            customHome = it
                                            onUpdateSettings { st -> st.copy(customHomepage = it) }
                                        },
                                        label = { Text(strings.customHomepageLabel) },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                        item {
                            InsetGroupedSection(header = strings.appUpdatesTitle) {
                                SettingToggleRow(
                                    title = strings.betaUpdatesTitle,
                                    subtitle = strings.betaUpdatesSubtitle,
                                    checked = s.betaUpdatesEnabled,
                                    onCheckedChange = { v -> onUpdateSettings { it.copy(betaUpdatesEnabled = v) } },
                                    testTag = "set_beta_updates"
                                )
                            }
                        }
                    }

                    SettingsCategory.SEARCH -> {
                        item {
                            InsetGroupedSection(header = strings.searchEngineHeader) {
                                SearchEngine.entries.forEachIndexed { idx, eng ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { onUpdateSettings { it.copy(searchEngine = eng) } }
                                            .padding(horizontal = 16.dp, vertical = 14.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(eng.label, style = MaterialTheme.typography.bodyLarge)
                                        if (s.searchEngine == eng) {
                                            StatusPill(strings.selected, MaterialTheme.colorScheme.primary)
                                        }
                                    }
                                    if (idx < SearchEngine.entries.lastIndex) GroupedSeparator()
                                }
                            }
                        }
                        item {
                            InsetGroupedSection(header = strings.autocompleteHeader) {
                                SettingToggleRow(
                                    title = strings.searchSuggestionsTitle,
                                    subtitle = strings.searchSuggestionsSubtitle,
                                    checked = s.searchSuggestionsEnabled,
                                    onCheckedChange = { v -> onUpdateSettings { it.copy(searchSuggestionsEnabled = v) } },
                                    testTag = "set_search_suggestions"
                                )
                            }
                        }
                    }

                    SettingsCategory.APPEARANCE -> item {
                        InsetGroupedSection(header = strings.themeHeader) {
                            Row(
                                modifier = Modifier.padding(16.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                ThemeMode.entries.forEach { mode ->
                                    FilterChip(
                                        selected = s.themeMode == mode,
                                        onClick = { onUpdateSettings { it.copy(themeMode = mode) } },
                                        label = { Text(mode.label) }
                                    )
                                }
                            }
                            GroupedSeparator()
                            SettingToggleRow(strings.dynamicColorTitle, strings.dynamicColorSubtitle, s.dynamicColor, { v -> onUpdateSettings { it.copy(dynamicColor = v) } }, "set_dynamic_color")
                            GroupedSeparator()
                            val webDarkSupported = remember { com.example.core.WebViewPool.isWebDarkModeSupported() }
                            val webDarkSubtitle = when {
                                !webDarkSupported -> strings.webDarkModeUnsupported
                                s.themeMode == ThemeMode.LIGHT -> strings.webDarkModeLightHint
                                else -> strings.webDarkModeSubtitle
                            }
                            SettingToggleRow(
                                title = strings.webDarkModeTitle,
                                subtitle = webDarkSubtitle,
                                checked = webDarkSupported && s.webDarkModeEnabled,
                                onCheckedChange = { v -> onUpdateSettings { it.copy(webDarkModeEnabled = v) } },
                                testTag = "set_web_dark_mode",
                                enabled = webDarkSupported
                            )
                            GroupedSeparator()
                            SettingToggleRow(strings.reduceMotionTitle, strings.reduceMotionSubtitle, s.reduceMotion, { v -> onUpdateSettings { it.copy(reduceMotion = v) } }, "set_reduce_motion")
                            GroupedSeparator()
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text("${strings.pageTextScaling}: ${s.textZoomPercent}%", style = MaterialTheme.typography.bodyMedium)
                                Slider(
                                    value = s.textZoomPercent.toFloat(),
                                    onValueChange = { v -> onUpdateSettings { it.copy(textZoomPercent = v.toInt()) } },
                                    valueRange = 75f..175f,
                                    steps = 9
                                )
                            }
                        }
                    }

                    SettingsCategory.PRIVACY -> item {
                        InsetGroupedSection(header = "Anti-Tracking") {
                            SettingToggleRow("Anti-Tracking Protection", "Blocks EasyPrivacy trackers, analytics & social pixels", s.antiTrackingEnabled, { v -> onUpdateSettings { it.copy(antiTrackingEnabled = v) } }, "set_antitrack")
                            GroupedSeparator()
                            SettingToggleRow("Block Third-Party Cookies", "Enforced via WebView CookieManager", s.blockThirdPartyCookies, { v -> onUpdateSettings { it.copy(blockThirdPartyCookies = v) } }, "set_3p_cookies")
                            GroupedSeparator()
                            SettingToggleRow("Strip URL Tracking Params", "Removes utm_*, fbclid, gclid before navigation", s.stripTrackingParams, { v -> onUpdateSettings { it.copy(stripTrackingParams = v) } }, "set_strip_params")
                            GroupedSeparator()
                            SettingToggleRow("Send DNT & Sec-GPC Headers", "Signals privacy preference to websites", s.sendDoNotTrack, { v -> onUpdateSettings { it.copy(sendDoNotTrack = v) } }, "set_dnt")
                            GroupedSeparator()
                            SettingToggleRow("Fingerprinting Mitigation", "JS normalization for Canvas, WebGL & Audio", s.fingerprintProtectionEnabled, { v -> onUpdateSettings { it.copy(fingerprintProtectionEnabled = v) } }, "set_fp")
                        }
                    }

                    SettingsCategory.SECURITY -> item {
                        InsetGroupedSection(header = "Web Security") {
                            SettingToggleRow("HTTPS-First Navigation", "Upgrades http:// links to https:// automatically", s.httpsFirst, { v -> onUpdateSettings { it.copy(httpsFirst = v) } }, "set_https_first")
                            GroupedSeparator()
                            SettingToggleRow("Block Popups", "Stops auto-opened windows", s.blockPopups, { v -> onUpdateSettings { it.copy(blockPopups = v) } }, "set_popups")
                            GroupedSeparator()
                            SettingToggleRow("Safe Browsing", "Uses Android WebView Safe Browsing API", s.safeBrowsingEnabled, { v -> onUpdateSettings { it.copy(safeBrowsingEnabled = v) } }, "set_safe_browsing")
                        }
                    }

                    SettingsCategory.ADBLOCK -> item {
                        InsetGroupedSection(header = "Content Blockers") {
                            SettingToggleRow("AdBlock Engine", "Blocks EasyList ads, miners & malvertising", s.adBlockEnabled, { v -> onUpdateSettings { it.copy(adBlockEnabled = v) } }, "set_adblock")
                            GroupedSeparator()
                            SettingToggleRow("Block Third-Party Scripts", "Strict mode script & beacon blocking", s.blockThirdPartyScripts, { v -> onUpdateSettings { it.copy(blockThirdPartyScripts = v) } }, "set_3p_scripts")
                            GroupedSeparator()
                            GroupedNavRow("Manage Rules & Subscriptions", icon = Icons.Default.Shield, onClick = onOpenPrivacyReport)
                        }
                    }

                    SettingsCategory.DNS -> item {
                        InsetGroupedSection(
                            header = "DNS-over-HTTPS",
                            footer = "Does not alter Android system Private DNS settings."
                        ) {
                            SettingToggleRow("Enable In-App DoH", "Encrypts navigation preflight host checks", s.dohEnabled, { v -> onUpdateSettings { it.copy(dohEnabled = v) } }, "set_doh")
                            GroupedSeparator()
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                DohProvider.entries.forEach { p ->
                                    FilterChip(
                                        selected = s.dohProvider == p,
                                        onClick = { onUpdateSettings { it.copy(dohProvider = p) } },
                                        label = { Text(p.label) }
                                    )
                                }
                                if (s.dohProvider == DohProvider.CUSTOM) {
                                    Spacer(Modifier.height(6.dp))
                                    OutlinedTextField(
                                        value = customDoh,
                                        onValueChange = {
                                            customDoh = it
                                            onUpdateSettings { st -> st.copy(customDohEndpoint = it) }
                                        },
                                        label = { Text("Custom HTTPS DoH URL") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }

                    SettingsCategory.DATA_SAVER -> {
                        item {
                            InsetGroupedSection(
                                header = "Data Compression & Filtering",
                                footer = "Sends the Save-Data HTTP header and skips optional heavy assets to reduce mobile data usage."
                            ) {
                                SettingToggleRow(
                                    title = strings.enableDataSaverTitle,
                                    subtitle = strings.enableDataSaverSubtitle,
                                    checked = s.dataSaverEnabled,
                                    onCheckedChange = { v -> onUpdateSettings { it.copy(dataSaverEnabled = v) } },
                                    testTag = "set_data_saver"
                                )
                                GroupedSeparator()
                                SettingToggleRow(
                                    title = strings.blockFontsMediaTitle,
                                    subtitle = strings.blockFontsMediaSubtitle,
                                    checked = s.dataSaverBlockFontsAndMedia,
                                    onCheckedChange = { v -> onUpdateSettings { it.copy(dataSaverBlockFontsAndMedia = v) } },
                                    testTag = "set_ds_fonts_media"
                                )
                                GroupedSeparator()
                                SettingToggleRow(
                                    title = strings.preferCacheTitle,
                                    subtitle = strings.preferCacheSubtitle,
                                    checked = s.dataSaverPreferCache,
                                    onCheckedChange = { v -> onUpdateSettings { it.copy(dataSaverPreferCache = v) } },
                                    testTag = "set_ds_cache"
                                )
                                GroupedSeparator()
                                SettingToggleRow(
                                    title = strings.blockImagesTitle,
                                    subtitle = strings.blockImagesSubtitle,
                                    checked = s.dataSaverBlockImages,
                                    onCheckedChange = { v -> onUpdateSettings { it.copy(dataSaverBlockImages = v) } },
                                    testTag = "set_ds_images"
                                )
                            }
                        }
                        item {
                            InsetGroupedSection(
                                header = "Estimated Savings*",
                                footer = "*Estimates are based on average skipped asset sizes for web fonts, audio, and video requests."
                            ) {
                                AboutRow("Requests Saved", "${state.stats.dataSaverRequestsSaved}")
                                GroupedSeparator()
                                AboutRow("Estimated Data Saved*", formatBytes(state.stats.dataSaverEstimatedBytesSaved))
                            }
                        }
                    }

                    SettingsCategory.ADVANCED -> item {
                        InsetGroupedSection(header = "Web Engine") {
                            SettingToggleRow("Allow JavaScript", "Global switch (override per site in Website Settings)", s.javascriptEnabled, { v -> onUpdateSettings { it.copy(javascriptEnabled = v) } }, "set_js")
                        }
                    }
                }
            }
            }
        }
    }
}

private data class ThirdPartyLicenseItem(
    val id: String,
    val name: String,
    val license: String,
    val author: String,
    val details: String
)

private val RaswaveThirdPartyLicenses = listOf(
    ThirdPartyLicenseItem(
        id = "compose_m3",
        name = "Jetpack Compose, Material 3 & Icons",
        license = "Apache-2.0",
        author = "Google LLC / The Android Open Source Project",
        details = "Used for UI rendering, Material Design 3 theming, animation, and Material Symbols vector icons (androidx.compose.*).\n\nLicensed under the Apache License, Version 2.0."
    ),
    ThirdPartyLicenseItem(
        id = "androidx_room",
        name = "AndroidX Core, Activity, Lifecycle & Room",
        license = "Apache-2.0",
        author = "The Android Open Source Project",
        details = "Used for edge-to-edge WindowInsets, ViewModel lifecycle state, and local SQLite persistence via Room (androidx.core, activity-compose, lifecycle, room-runtime, room-ktx).\n\nLicensed under the Apache License, Version 2.0."
    ),
    ThirdPartyLicenseItem(
        id = "kotlin_coroutines",
        name = "Kotlin Stdlib & Kotlinx Coroutines",
        license = "Apache-2.0",
        author = "JetBrains s.r.o. and Kotlin contributors",
        details = "Used for structured concurrency, StateFlow reactivity, and background I/O (org.jetbrains.kotlinx:kotlinx-coroutines-android).\n\nLicensed under the Apache License, Version 2.0."
    ),
    ThirdPartyLicenseItem(
        id = "okhttp",
        name = "OkHttp",
        license = "Apache-2.0",
        author = "Square, Inc.",
        details = "Used via SharedHttpPool for DNS-over-HTTPS resolution, encrypted web tunneling, downloads, GitHub release checks, search hints, and webpage translation requests.\n\nCopyright Square, Inc. Licensed under the Apache License, Version 2.0."
    ),
    ThirdPartyLicenseItem(
        id = "rust_crates",
        name = "Rust Core Crates (jni, url, idna, once_cell)",
        license = "MIT OR Apache-2.0",
        author = "Rust Ecosystem Contributors",
        details = "Compiled inside rust_core/ (rustlight_core):\n• jni (v0.21) — Rust/JNI bindings\n• url (v2.5) & idna — WHATWG URL & Punycode parsing\n• once_cell (v1.19) — Thread-safe lazy singletons\n\nDual-licensed under MIT OR Apache-2.0."
    ),
    ThirdPartyLicenseItem(
        id = "easylist",
        name = "EasyList & EasyPrivacy Filter Format",
        license = "GPLv3 / CC BY-SA 3.0",
        author = "The EasyList Authors",
        details = "AdBlock & anti-tracker filter syntax compatibility and optional filter subscriptions.\n\nEasyList/EasyPrivacy lists are dual-licensed under GNU GPLv3 and Creative Commons Attribution-ShareAlike 3.0 Unported."
    ),
    ThirdPartyLicenseItem(
        id = "external_endpoints",
        name = "External DNS & Translation Endpoints",
        license = "Service Terms",
        author = "Cloudflare, Quad9, AdGuard, Google",
        details = "Network services contacted only when enabled or triggered by the user:\n• DoH Providers: Cloudflare, Quad9, AdGuard DNS, Google Public DNS\n• Webpage Translation: Google Translate web API (translate.googleapis.com) when user taps Translate"
    ),
    ThirdPartyLicenseItem(
        id = "test_libs",
        name = "Dev/Test Tools (JUnit 4 & Robolectric)",
        license = "EPL-1.0 / MIT",
        author = "JUnit Team & Robolectric Contributors",
        details = "Used exclusively in local JVM unit tests (not packaged into release APKs):\n• JUnit 4 (Eclipse Public License 1.0)\n• Robolectric (MIT License)"
    )
)

@Composable
fun AboutScreen(
    state: BrowserUiState,
    onBack: () -> Unit,
    onOpenUpdates: () -> Unit
) {
    val strings = LocalAppStrings.current
    var selectedLicense by remember { mutableStateOf<ThirdPartyLicenseItem?>(null) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(modifier = Modifier.fillMaxSize().widthIn(max = 700.dp)) {
            val displayVersion = com.example.core.AppUpdater.formatVersionWithChannel(
                BuildConfig.VERSION_NAME,
                state.installedReleaseChannel
            )
            TopScreenHeader(
                title = strings.aboutRaswave,
                subtitle = "Version $displayVersion (Build ${BuildConfig.VERSION_CODE})",
                onBack = onBack
            )

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp)
            ) {
                item {
                    InsetGroupedSection(header = strings.appUpdatesTitle) {
                        AboutRow(strings.currentVersionLabel, "v$displayVersion (code ${BuildConfig.VERSION_CODE})")
                        GroupedSeparator()
                        AboutRow("Package ID", BuildConfig.APPLICATION_ID)
                        GroupedSeparator()
                        GroupedNavRow(
                            title = strings.checkForUpdates,
                            icon = Icons.Default.SystemUpdate,
                            iconTint = MaterialTheme.colorScheme.primary,
                            onClick = onOpenUpdates
                        )
                    }
                }

                item {
                    InsetGroupedSection(header = "Architecture Transparency") {
                        AboutRow("Rendering Engine", "Android System WebView")
                        GroupedSeparator()
                        AboutRow("Core Logic Engine", NativeBridge.engineStatusLabel)
                        GroupedSeparator()
                        AboutRow("Native Rust .so Loaded", if (NativeBridge.isRustNativeLoaded) "Yes (ARM64 JNI)" else "Kotlin fallback (build rust_core with cargo-ndk)")
                        GroupedSeparator()
                        AboutRow("Cold Start", "${state.coldStartMs} ms")
                        state.nativeHealthSummary?.let { h ->
                            GroupedSeparator()
                            AboutRow("Engine Health", "${h.status} (${h.rendererCrashes} crashes, ${h.oomWarnings} OOM)")
                        }
                        state.securityAuditSummary?.let { s ->
                            GroupedSeparator()
                            AboutRow("Security Posture", "${s.posture} (${s.totalEvents} events)")
                        }
                        GroupedSeparator()
                        AboutRow("Local Database", "Room SQLite (device-only)")
                        GroupedSeparator()
                        AboutRow("Active Filter Rules", "${state.stats.loadedRuleCount} rules")
                    }
                }

                item {
                    InsetGroupedSection(header = "Rust Core Crate") {
                        Text(
                            text = "Includes the size-optimized rust_core/ crate (adblock, tracker, dns, translator, memory, jni_bridge) configured with opt-level=\"z\", LTO, and panic=\"abort\". Compile locally with cargo-ndk per RUST_BUILD.md.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }

                item {
                    InsetGroupedSection(
                        header = strings.openSourceLicensesTitle,
                        footer = strings.tapLicenseHint
                    ) {
                        AboutRow("Raswave Core", "MIT OR Apache-2.0")
                        RaswaveThirdPartyLicenses.forEach { item ->
                            GroupedSeparator()
                            AboutLicenseRow(
                                name = item.name,
                                license = item.license,
                                testTag = "license_row_${item.id}",
                                onClick = { selectedLicense = item }
                            )
                        }
                    }
                }
            }
        }
    }

    selectedLicense?.let { lic ->
        AlertDialog(
            onDismissRequest = { selectedLicense = null },
            title = { Text(lic.name) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "${lic.license} · ${lic.author}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = lic.details,
                        style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedLicense = null }) {
                    Text("OK")
                }
            }
        )
    }
}

@Composable
private fun AboutLicenseRow(
    name: String,
    license: String,
    testTag: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag(testTag),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = license,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End
        )
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun AboutRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(0.85f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1.15f)
        )
    }
}
