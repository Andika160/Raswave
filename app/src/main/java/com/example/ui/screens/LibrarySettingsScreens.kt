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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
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
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.example.core.AppDownloadManager
import com.example.core.ai.AiQuotaSnapshot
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
import com.example.core.ai.GeminiModelOption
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
    val strings = LocalAppStrings.current
    var query by remember { mutableStateOf("") }
    var showClearHistoryConfirm by remember { mutableStateOf(false) }
    val filtered = remember(history, query) {
        if (query.isBlank()) history else history.filter {
            it.title.contains(query, true) || it.url.contains(query, true)
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TopScreenHeader(
            title = strings.history,
            subtitle = strings.historySubtitle,
            onBack = onBack,
            trailing = {
                if (history.isNotEmpty()) {
                    IconButton(
                        onClick = { showClearHistoryConfirm = true },
                        modifier = Modifier.testTag("clear_history_button")
                    ) {
                        Icon(
                            Icons.Default.DeleteSweep,
                            contentDescription = strings.clearHistoryDesc,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        )

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(strings.searchHistoryHint) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp)
        )

        if (filtered.isEmpty()) {
            EmptyStatePanel(
                icon = Icons.Default.History,
                title = strings.noHistoryTitle,
                message = strings.noHistoryMessage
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
                                    Icon(Icons.Default.Close, contentDescription = strings.removeEntryDesc, modifier = Modifier.size(18.dp))
                                }
                            }
                            if (idx < filtered.lastIndex) GroupedSeparator(startPadding = 58.dp)
                        }
                    }
                }
            }
        }
    }

    if (showClearHistoryConfirm) {
        AlertDialog(
            onDismissRequest = { showClearHistoryConfirm = false },
            icon = {
                Icon(
                    imageVector = Icons.Default.DeleteSweep,
                    contentDescription = null,
                    tint = ThreatRedDark
                )
            },
            title = { Text(strings.confirmClearHistoryTitle) },
            text = { Text(strings.confirmClearHistoryMessage) },
            confirmButton = {
                Button(
                    onClick = {
                        showClearHistoryConfirm = false
                        onClearAll()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ThreatRedDark,
                        contentColor = Color.White
                    ),
                    modifier = Modifier.testTag("confirm_clear_history_button")
                ) {
                    Text(strings.agreeLabel)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showClearHistoryConfirm = false },
                    modifier = Modifier.testTag("cancel_clear_history_button")
                ) {
                    Text(strings.cancel)
                }
            }
        )
    }
}

@Composable
fun DownloadsScreen(
    downloads: List<DownloadEntity>,
    downloadMetrics: Map<Long, com.example.core.DownloadTransferMetrics> = emptyMap(),
    appLanguage: com.example.core.AppLanguage = com.example.core.AppLanguage.ENGLISH,
    onBack: () -> Unit,
    onPause: (DownloadEntity) -> Unit,
    onResume: (DownloadEntity) -> Unit,
    onCancel: (DownloadEntity) -> Unit,
    onDelete: (DownloadEntity) -> Unit,
    onClearFinished: () -> Unit,
    onInstallApk: (DownloadEntity) -> Unit,
    onOpenFile: (DownloadEntity) -> Unit,
    onRetry: (DownloadEntity) -> Unit = onResume,
    onPauseAll: () -> Unit = {},
    onResumeAll: () -> Unit = {},
    onRetryFailed: () -> Unit = {}
) {
    val strings = LocalAppStrings.current
    val isIndonesian = appLanguage == com.example.core.AppLanguage.INDONESIAN
    var selectedCategory by remember { mutableStateOf(AppDownloadManager.Companion.DownloadCategory.ALL) }
    val filteredDownloads = remember(downloads, selectedCategory) {
        if (selectedCategory == AppDownloadManager.Companion.DownloadCategory.ALL) {
            downloads
        } else {
            downloads.filter { AppDownloadManager.categorizeFile(it.fileName, it.mimeType) == selectedCategory }
        }
    }
    val hasActive = remember(downloads) { downloads.any { it.status == "DOWNLOADING" || it.status == "QUEUED" } }
    val hasPaused = remember(downloads) { downloads.any { it.status == "PAUSED" } }
    val hasFailed = remember(downloads) { downloads.any { it.status == "FAILED" || it.status == "CANCELLED" } }

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TopScreenHeader(
            title = strings.downloads,
            subtitle = strings.downloadsSubtitle,
            onBack = onBack,
            trailing = {
                if (downloads.isNotEmpty()) {
                    IconButton(onClick = onClearFinished) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = strings.clearFinishedDesc, tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        )

        if (downloads.isNotEmpty()) {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(AppDownloadManager.Companion.DownloadCategory.entries) { cat ->
                    val label = when (cat) {
                        AppDownloadManager.Companion.DownloadCategory.ALL -> strings.downloadCatAll
                        AppDownloadManager.Companion.DownloadCategory.APPS -> strings.downloadCatApps
                        AppDownloadManager.Companion.DownloadCategory.DOCUMENTS -> strings.downloadCatDocuments
                        AppDownloadManager.Companion.DownloadCategory.MEDIA -> strings.downloadCatMedia
                        AppDownloadManager.Companion.DownloadCategory.ARCHIVES -> strings.downloadCatArchives
                        AppDownloadManager.Companion.DownloadCategory.OTHER -> strings.downloadCatOther
                    }
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { selectedCategory = cat },
                        label = { Text(label) },
                        modifier = Modifier.testTag("download_filter_${cat.name.lowercase()}")
                    )
                }
            }

            if (hasActive || hasPaused || hasFailed) {
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (hasActive) {
                        item(key = "pause_all") {
                            OutlinedButton(
                                onClick = onPauseAll,
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier.testTag("downloads_pause_all_button")
                            ) {
                                Icon(Icons.Default.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(strings.pauseAllLabel)
                            }
                        }
                    }
                    if (hasPaused) {
                        item(key = "resume_all") {
                            FilledTonalButton(
                                onClick = onResumeAll,
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier.testTag("downloads_resume_all_button")
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(strings.resumeAllLabel)
                            }
                        }
                    }
                    if (hasFailed) {
                        item(key = "retry_failed") {
                            OutlinedButton(
                                onClick = onRetryFailed,
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier.testTag("downloads_retry_failed_button")
                            ) {
                                Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(strings.retryFailedLabel)
                            }
                        }
                    }
                }
            }
        }

        if (downloads.isEmpty()) {
            EmptyStatePanel(
                icon = Icons.Default.Download,
                title = strings.noDownloadsTitle,
                message = strings.noDownloadsMessage
            )
        } else if (filteredDownloads.isEmpty()) {
            EmptyStatePanel(
                icon = Icons.Default.Download,
                title = strings.noDownloadsInCategory,
                message = strings.downloadCatAll
            )
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(filteredDownloads, key = { it.id }) { dl ->
                    val isApk = dl.fileName.endsWith(".apk", ignoreCase = true)
                    val liveMetric = if (dl.status == "DOWNLOADING") downloadMetrics[dl.id] else null
                    val percent = if (dl.totalBytes > 0L) {
                        ((dl.downloadedBytes * 100L) / dl.totalBytes).toInt().coerceIn(0, 100)
                    } else {
                        -1
                    }
                    val sizeLine = buildString {
                        append(formatBytes(dl.downloadedBytes))
                        append(" / ")
                        append(if (dl.totalBytes > 0L) formatBytes(dl.totalBytes) else strings.unknownSizeLabel)
                        if (percent >= 0 && dl.status != "COMPLETED") {
                            append(" · $percent%")
                        }
                    }
                    val speedEtaLabel = liveMetric?.let { m ->
                        val base = AppDownloadManager.formatSpeedAndEta(m, isIndonesian)
                        if (m.avgSpeedBytesPerSec > 0L && base.isNotBlank()) {
                            val avgText = "${AppDownloadManager.formatBytesShort(m.avgSpeedBytesPerSec)}/s"
                            "$base · ${strings.avgSpeedPrefix} $avgText"
                        } else {
                            base
                        }
                    }.orEmpty()
                    val connStatusLabel = liveMetric?.let { m ->
                        buildString {
                            val label = m.connectionLabel.ifBlank { strings.connStatusSingle }
                            append(label)
                            if (m.isRetrying) {
                                append(" · ")
                                append(strings.retryingLabel)
                                if (m.retryCount > 0) append(" (${m.retryCount})")
                            } else if (m.retryCount > 0) {
                                append(" · ${m.retryCount}x retry")
                            }
                        }
                    }.orEmpty()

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
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        dl.fileName,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = sizeLine,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.testTag("download_size_${dl.id}")
                                    )
                                    if (speedEtaLabel.isNotBlank()) {
                                        Text(
                                            text = speedEtaLabel,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.testTag("download_speed_eta_${dl.id}")
                                        )
                                    }
                                    if (connStatusLabel.isNotBlank()) {
                                        Text(
                                            text = connStatusLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (liveMetric?.isRetrying == true) WarnAmberDark else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.testTag("download_conn_${dl.id}")
                                        )
                                    }
                                }
                                Spacer(Modifier.width(8.dp))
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
                            if (dl.status == "DOWNLOADING" || dl.status == "PAUSED" || (dl.status == "QUEUED" && dl.downloadedBytes > 0L)) {
                                if (dl.totalBytes > 0L) {
                                    val prog = (dl.downloadedBytes.toFloat() / dl.totalBytes).coerceIn(0f, 1f)
                                    LinearProgressIndicator(progress = { prog }, modifier = Modifier.fillMaxWidth())
                                } else if (dl.status == "DOWNLOADING") {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                }
                            }
                            if (dl.sha256.isNotBlank()) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = ShieldGreenDark, modifier = Modifier.size(14.dp))
                                    val shaPreview = if (dl.sha256.length > 16) "${dl.sha256.take(16)}..." else dl.sha256
                                    Text(
                                        "SHA-256: $shaPreview",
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
                                when (dl.status) {
                                    "DOWNLOADING", "QUEUED" -> {
                                        IconButton(onClick = { onPause(dl) }) {
                                            Icon(Icons.Default.Pause, contentDescription = strings.pauseDesc)
                                        }
                                        IconButton(onClick = { onCancel(dl) }) {
                                            Icon(Icons.Default.Close, contentDescription = strings.cancelDesc)
                                        }
                                    }
                                    "PAUSED" -> {
                                        IconButton(onClick = { onResume(dl) }) {
                                            Icon(Icons.Default.PlayArrow, contentDescription = strings.resumeDesc)
                                        }
                                        IconButton(onClick = { onCancel(dl) }) {
                                            Icon(Icons.Default.Close, contentDescription = strings.cancelDesc)
                                        }
                                    }
                                    "FAILED", "CANCELLED" -> {
                                        FilledTonalButton(
                                            onClick = { onRetry(dl) },
                                            shape = RoundedCornerShape(999.dp),
                                            modifier = Modifier.testTag("download_retry_button_${dl.id}")
                                        ) {
                                            Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text(strings.retryDesc)
                                        }
                                    }
                                    "COMPLETED" -> {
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
                                }
                                Spacer(Modifier.weight(1f))
                                IconButton(onClick = { onDelete(dl) }) {
                                    Icon(Icons.Default.Delete, contentDescription = strings.deleteDownloadDesc)
                                }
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
    AI_MODE,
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
    onClearAllData: () -> Unit,
    onClearAiHistory: () -> Unit = {},
    aiQuotaSnapshot: AiQuotaSnapshot = AiQuotaSnapshot(),
    onResetAiUsage: () -> Unit = {},
    onRestartOnboarding: () -> Unit = {}
) {
    val strings = LocalAppStrings.current
    var category by remember { mutableStateOf(SettingsCategory.ROOT) }
    var showClearAllConfirm by remember { mutableStateOf(false) }
    var showClearAiConfirm by remember { mutableStateOf(false) }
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
        SettingsCategory.AI_MODE -> strings.aiSettingsTitle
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
                modifier = Modifier.fillMaxSize().testTag("settings_list"),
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
                                GroupedNavRow(
                                    title = strings.aiSettingsTitle,
                                    icon = Icons.Default.AutoAwesome,
                                    valueText = GeminiModelOption.fromModelId(s.aiModelId).let { if (s.language == AppLanguage.INDONESIAN) it.labelId.substringBefore(" (") else it.labelEn.substringBefore(" (") },
                                    onClick = { category = SettingsCategory.AI_MODE },
                                    testTag = "settings_ai_mode_row"
                                )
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
                                GroupedNavRow(
                                    title = strings.restartOnboardingTitle,
                                    subtitle = strings.restartOnboardingSubtitle,
                                    icon = Icons.Default.RestartAlt,
                                    iconTint = MaterialTheme.colorScheme.primary,
                                    onClick = onRestartOnboarding,
                                    testTag = "settings_restart_onboarding_row"
                                )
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
                                    onClick = { showClearAllConfirm = true },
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
                                            .padding(horizontal = 16.dp, vertical = 14.dp)
                                            .testTag("search_engine_${eng.name.lowercase()}"),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = eng.label,
                                            style = MaterialTheme.typography.bodyLarge,
                                            maxLines = 1,
                                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                                        )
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

                    SettingsCategory.AI_MODE -> {
                        val isIndo = s.language == AppLanguage.INDONESIAN
                        item {
                            InsetGroupedSection(header = strings.aiSettingsModelHeader) {
                                GeminiModelOption.entries.forEachIndexed { idx, option ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { onUpdateSettings { it.copy(aiModelId = option.modelId) } }
                                            .padding(horizontal = 16.dp, vertical = 14.dp)
                                            .testTag("ai_model_${option.name.lowercase()}"),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                                            Text(
                                                text = if (isIndo) option.labelId else option.labelEn,
                                                style = MaterialTheme.typography.bodyLarge
                                            )
                                            Text(
                                                text = if (isIndo) option.summaryId else option.summaryEn,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (s.aiModelId == option.modelId) {
                                            StatusPill(strings.selected, MaterialTheme.colorScheme.primary)
                                        }
                                    }
                                    if (idx < GeminiModelOption.entries.lastIndex) GroupedSeparator()
                                }
                            }
                        }
                        item {
                            InsetGroupedSection(footer = strings.aiSettingsFooter) {
                                SettingToggleRow(
                                    title = strings.aiSettingsGroundingTitle,
                                    subtitle = strings.aiSettingsGroundingSubtitle,
                                    checked = s.aiSearchGroundingEnabled,
                                    onCheckedChange = { v -> onUpdateSettings { it.copy(aiSearchGroundingEnabled = v) } },
                                    testTag = "set_ai_grounding"
                                )
                                GroupedSeparator()
                                SettingToggleRow(
                                    title = strings.aiSettingsSaveHistoryTitle,
                                    subtitle = strings.aiSettingsSaveHistorySubtitle,
                                    checked = s.aiSaveHistoryEnabled,
                                    onCheckedChange = { v -> onUpdateSettings { it.copy(aiSaveHistoryEnabled = v) } },
                                    testTag = "set_ai_save_history"
                                )
                            }
                        }
                        item {
                            InsetGroupedSection(header = strings.aiQuotaTitle) {
                                AiQuotaSummaryCard(
                                    quota = aiQuotaSnapshot,
                                    onReset = onResetAiUsage,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        }
                        item {
                            OutlinedButton(
                                onClick = { showClearAiConfirm = true },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth().testTag("settings_clear_ai_history_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DeleteSweep,
                                    contentDescription = null,
                                    tint = ThreatRedDark,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(strings.aiConfirmClearTitle.removeSuffix("?"), color = ThreatRedDark)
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

    if (showClearAllConfirm) {
        AlertDialog(
            onDismissRequest = { showClearAllConfirm = false },
            icon = {
                Icon(
                    imageVector = Icons.Default.DeleteSweep,
                    contentDescription = null,
                    tint = ThreatRedDark
                )
            },
            title = { Text(strings.confirmClearAllDataTitle) },
            text = { Text(strings.confirmClearAllDataMessage) },
            confirmButton = {
                Button(
                    onClick = {
                        showClearAllConfirm = false
                        onClearAllData()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ThreatRedDark,
                        contentColor = Color.White
                    ),
                    modifier = Modifier.testTag("confirm_clear_all_data_button")
                ) {
                    Text(strings.agreeLabel)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showClearAllConfirm = false },
                    modifier = Modifier.testTag("cancel_clear_all_data_button")
                ) {
                    Text(strings.cancel)
                }
            }
        )
    }

    if (showClearAiConfirm) {
        AlertDialog(
            onDismissRequest = { showClearAiConfirm = false },
            icon = {
                Icon(
                    imageVector = Icons.Default.DeleteSweep,
                    contentDescription = null,
                    tint = ThreatRedDark
                )
            },
            title = { Text(strings.aiConfirmClearTitle) },
            text = { Text(strings.aiConfirmClearMessage) },
            confirmButton = {
                Button(
                    onClick = {
                        showClearAiConfirm = false
                        onClearAiHistory()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ThreatRedDark,
                        contentColor = Color.White
                    ),
                    modifier = Modifier.testTag("confirm_clear_ai_history_button")
                ) {
                    Text(strings.agreeLabel)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showClearAiConfirm = false },
                    modifier = Modifier.testTag("cancel_clear_ai_history_button")
                ) {
                    Text(strings.cancel)
                }
            }
        )
    }
}
