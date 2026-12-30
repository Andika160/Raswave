package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.AuditStatus
import com.example.core.BrowserUiState
import com.example.core.CustomFilterRuleEntity
import com.example.core.FilterSubscriptionEntity
import com.example.core.FingerprintShield
import com.example.core.MemoryMode
import com.example.core.NativeBridge
import com.example.core.ProtectionLevel
import com.example.ui.components.FaviconBadge
import com.example.ui.components.GroupedSeparator
import com.example.ui.components.InsetGroupedSection
import com.example.ui.components.MetricTile
import com.example.ui.components.SettingToggleRow
import com.example.ui.components.StatusPill
import com.example.ui.components.TopScreenHeader
import com.example.ui.components.formatBytes
import com.example.ui.components.formatTimeShort
import com.example.ui.components.raswaveSwitchColors
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.ShieldGreenDark
import com.example.ui.theme.ThreatRedDark
import com.example.ui.theme.WarnAmberDark
import java.util.Locale

@Composable
fun PrivacyDashboardScreen(
    state: BrowserUiState,
    customRules: List<CustomFilterRuleEntity>,
    subscriptions: List<FilterSubscriptionEntity>,
    onBack: () -> Unit,
    onSelectProtectionLevel: (ProtectionLevel) -> Unit,
    onAddCustomRule: (String) -> Unit,
    onToggleCustomRule: (Long, Boolean) -> Unit,
    onDeleteCustomRule: (Long) -> Unit,
    onToggleSubscription: (FilterSubscriptionEntity) -> Unit,
    onUpdateFilters: () -> Unit,
    onTestDoh: (String) -> Unit,
    onClearDnsCache: () -> Unit,
    dnsCacheCount: Int
) {
    val stats = state.stats
    val audit = remember { FingerprintShield.buildExposureAudit() }
    var newRuleText by remember { mutableStateOf("") }
    var dohTestHost by remember { mutableStateOf("example.com") }

    val trackersCount = stats.totalTrackersBlocked + stats.totalAnalyticsBlocked + stats.totalSocialBlocked
    val threatCount = stats.totalMinersBlocked + stats.totalFingerprintBlocked + stats.totalMalvertisingBlocked
    val totalBlocked = stats.totalAdsBlocked + trackersCount + threatCount
    val protectedSites = remember(state.protectedSiteCounts) {
        state.protectedSiteCounts.entries.sortedByDescending { it.value }.take(8)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(modifier = Modifier.fillMaxSize().widthIn(max = 700.dp)) {
            TopScreenHeader(
                title = "Privacy Report",
                subtitle = "${stats.loadedRuleCount} rules · ${NativeBridge.engineStatusLabel}",
                onBack = onBack,
                trailing = {
                    if (state.isRefreshingFilters) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    } else {
                        IconButton(onClick = onUpdateFilters, modifier = Modifier.testTag("refresh_filters_button")) {
                            Icon(Icons.Default.Refresh, contentDescription = "Update filters", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            )

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp)
            ) {
                // Apple-Inspired Editorial Summary Hero
                item {
                    InsetGroupedSection {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Shield,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(26.dp)
                                )
                                Text(
                                    text = "$totalBlocked",
                                    style = MaterialTheme.typography.displaySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Text(
                                text = "Trackers, ads, and threats prevented from profiling you",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            // Minimalist horizontal distribution bar
                            if (totalBlocked > 0L) {
                                val adF = (stats.totalAdsBlocked.toFloat() / totalBlocked.toFloat()).coerceAtLeast(0.02f)
                                val trF = (trackersCount.toFloat() / totalBlocked.toFloat()).coerceAtLeast(if (trackersCount > 0) 0.02f else 0f)
                                val thF = (threatCount.toFloat() / totalBlocked.toFloat()).coerceAtLeast(if (threatCount > 0) 0.02f else 0f)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(8.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant),
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Box(Modifier.weight(adF).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
                                    if (trF > 0f) Box(Modifier.weight(trF).fillMaxHeight().background(ShieldGreenDark))
                                    if (thF > 0f) Box(Modifier.weight(thF).fillMaxHeight().background(WarnAmberDark))
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                MetricTile("Ads", "${stats.totalAdsBlocked}", MaterialTheme.colorScheme.primary, Modifier.weight(1f))
                                MetricTile("Trackers", "$trackersCount", ShieldGreenDark, Modifier.weight(1f))
                                MetricTile("Saved*", formatBytes(stats.totalEstimatedBytesSaved), MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
                            }
                            Text(
                                text = "*Estimated from blocked request types. All counters reflect actual network filtering events.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // Protected Websites (Real Per-Site Counts)
                if (protectedSites.isNotEmpty()) {
                    item {
                        InsetGroupedSection(
                            header = "Protected Websites",
                            footer = "Websites where Raswave blocked ads, trackers, or fingerprinting scripts during this session."
                        ) {
                            protectedSites.forEachIndexed { idx, (host, count) ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    FaviconBadge(host = host, label = host, size = 30.dp, cornerRadius = 8.dp)
                                    Spacer(Modifier.width(12.dp))
                                    Text(
                                        text = host,
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "$count blocked",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (idx < protectedSites.lastIndex) GroupedSeparator(startPadding = 58.dp)
                            }
                        }
                    }
                }

                // Protection Level
                item {
                    InsetGroupedSection(
                        header = "Protection Level",
                        footer = state.settings.protectionLevel.subtitle
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ProtectionLevel.entries.forEach { level ->
                                FilterChip(
                                    selected = state.settings.protectionLevel == level,
                                    onClick = { onSelectProtectionLevel(level) },
                                    label = { Text(level.label) }
                                )
                            }
                        }
                    }
                }

                // Tracking Attempts Breakdown
                item {
                    InsetGroupedSection(header = "Tracking Attempts") {
                        ReportRow("Requests inspected", stats.totalRequestsFiltered.toString())
                        GroupedSeparator()
                        ReportRow("Analytics & social pixels", "${stats.totalAnalyticsBlocked + stats.totalSocialBlocked}")
                        GroupedSeparator()
                        ReportRow("Crypto-miners blocked", stats.totalMinersBlocked.toString())
                        GroupedSeparator()
                        ReportRow("Fingerprinting scripts", stats.totalFingerprintBlocked.toString())
                        GroupedSeparator()
                        ReportRow("Malvertising domains", stats.totalMalvertisingBlocked.toString())
                        GroupedSeparator()
                        ReportRow("URL tracking params stripped", stats.totalParamsStripped.toString())
                        GroupedSeparator()
                        ReportRow("HTTPS navigations (upgraded)", "${stats.httpsNavigations} (${stats.httpUpgrades})")
                    }
                }

                // DNS-over-HTTPS
                item {
                    InsetGroupedSection(
                        header = "DNS-over-HTTPS",
                        footer = "Android WebView resolves page subresources via the OS stack. In-app DoH verifies navigation hosts without modifying system Private DNS."
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "${state.settings.dohProvider.label} · ${stats.dnsQueries} queries, ${stats.dnsBlocked} blocked, $dnsCacheCount cached",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = dohTestHost,
                                    onValueChange = { dohTestHost = it },
                                    label = { Text("Verify host") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                Button(onClick = { onTestDoh(dohTestHost) }, shape = RoundedCornerShape(12.dp)) {
                                    Text("Check")
                                }
                            }
                            state.lastDnsResult?.let { res ->
                                StatusPill(
                                    text = "${res.host}: ${res.statusNote} (${res.latencyMs}ms)",
                                    color = if (res.blocked) ThreatRedDark else ShieldGreenDark,
                                    icon = Icons.Default.Dns
                                )
                            }
                            OutlinedButton(onClick = onClearDnsCache, shape = RoundedCornerShape(12.dp)) {
                                Text("Clear DNS Cache")
                            }
                        }
                    }
                }

                // Custom Filter Rules
                item {
                    InsetGroupedSection(
                        header = "Custom Filter Rules",
                        footer = "EasyList syntax supported (e.g. ||example-ads.com^ or @@||trusted.com^)."
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = newRuleText,
                                    onValueChange = { newRuleText = it },
                                    placeholder = { Text("||tracker.example.com^") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f).testTag("custom_rule_input")
                                )
                                IconButton(
                                    onClick = {
                                        if (newRuleText.isNotBlank()) {
                                            onAddCustomRule(newRuleText)
                                            newRuleText = ""
                                        }
                                    },
                                    modifier = Modifier.testTag("add_custom_rule_button")
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = "Add rule", tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                            if (customRules.isEmpty()) {
                                Text("No custom rules added yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                customRules.forEach { rule ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = rule.rule,
                                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                            modifier = Modifier.weight(1f)
                                        )
                                        Switch(
                                            checked = rule.enabled,
                                            onCheckedChange = { onToggleCustomRule(rule.id, it) },
                                            colors = raswaveSwitchColors()
                                        )
                                        IconButton(onClick = { onDeleteCustomRule(rule.id) }) {
                                            Icon(Icons.Default.Delete, contentDescription = "Delete rule", modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Filter Subscriptions
                item {
                    InsetGroupedSection(
                        header = "Filter Subscriptions",
                        footer = "Core EasyList/EasyPrivacy rules are bundled offline and always active."
                    ) {
                        subscriptions.forEachIndexed { idx, sub ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(sub.name, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        "${sub.ruleCount} rules · Updated ${formatTimeShort(sub.lastUpdatedAt)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = sub.enabled,
                                    onCheckedChange = { onToggleSubscription(sub) },
                                    colors = raswaveSwitchColors()
                                )
                            }
                            GroupedSeparator()
                        }
                        Box(modifier = Modifier.padding(14.dp)) {
                            Button(
                                onClick = onUpdateFilters,
                                enabled = !state.isRefreshingFilters,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(if (state.isRefreshingFilters) "Updating Lists..." else "Update Filter Lists")
                            }
                        }
                    }
                }

                // Honest Platform Audit
                item {
                    InsetGroupedSection(
                        header = "Platform Security Audit",
                        footer = "Transparent status of Android WebView privacy controls."
                    ) {
                        audit.forEachIndexed { idx, item ->
                            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(item.capability, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                    StatusPill(
                                        text = item.status.label,
                                        color = when (item.status) {
                                            AuditStatus.ENFORCED -> ShieldGreenDark
                                            AuditStatus.PARTIAL -> WarnAmberDark
                                            AuditStatus.UNSUPPORTED -> ThreatRedDark
                                        }
                                    )
                                }
                                Spacer(Modifier.height(3.dp))
                                Text(item.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (idx < audit.lastIndex) GroupedSeparator()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReportRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        Text(value, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun MemorySaverScreen(
    state: BrowserUiState,
    onBack: () -> Unit,
    onSelectMode: (MemoryMode) -> Unit,
    onToggleLowRam: (Boolean) -> Unit,
    onOptimizeNow: () -> Unit,
    onDeepFreezeNow: () -> Unit = {},
    onToggleAutoDeepFreeze: (Boolean) -> Unit = {},
    onSelectAutoDeepFreezeDelay: (Long) -> Unit = {},
    onRefresh: () -> Unit
) {
    val mem = state.deviceMemory
    val strings = com.example.ui.theme.LocalAppStrings.current
    val usedPct = if (mem.totalRamMb > 0L) {
        ((mem.totalRamMb - mem.availableRamMb).toFloat() / mem.totalRamMb.toFloat()).coerceIn(0f, 1f)
    } else 0f

    val deepFreezeBadgeLabel = when (mem.deepFreezeState) {
        com.example.core.DeepFreezeState.DEEP_FROZEN -> strings.deepFreezeActiveBadge
        com.example.core.DeepFreezeState.SOFT_SUSPENDED -> strings.deepFreezeSoftBadge
        com.example.core.DeepFreezeState.RESTORING -> strings.deepFreezeRestoringBadge
        com.example.core.DeepFreezeState.ACTIVE -> strings.deepFreezeStandbyBadge
    }
    val deepFreezeBadgeColor = when (mem.deepFreezeState) {
        com.example.core.DeepFreezeState.DEEP_FROZEN -> ShieldGreenDark
        com.example.core.DeepFreezeState.SOFT_SUSPENDED -> WarnAmberDark
        com.example.core.DeepFreezeState.RESTORING -> MaterialTheme.colorScheme.primary
        com.example.core.DeepFreezeState.ACTIVE -> MaterialTheme.colorScheme.primary
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(modifier = Modifier.fillMaxSize().widthIn(max = 700.dp)) {
            TopScreenHeader(
                title = "Memory Saver",
                subtitle = "Deep Freeze & Low-RAM telemetry",
                onBack = onBack,
                trailing = {
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh RAM stats", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            )

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .testTag("memory_saver_list"),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp)
            ) {
                item {
                    InsetGroupedSection(header = "Device Memory") {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Bottom
                            ) {
                                Text(
                                    text = "${mem.availableRamMb} MB",
                                    style = MaterialTheme.typography.displaySmall,
                                    color = if (mem.isLowMemory) ThreatRedDark else MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "free of ${mem.totalRamMb} MB",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            LinearProgressIndicator(
                                progress = { usedPct },
                                modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(999.dp)),
                                color = if (mem.isLowMemory) ThreatRedDark else MaterialTheme.colorScheme.primary,
                                trackColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                MetricTile(
                                    "App PSS",
                                    String.format(Locale.US, "%.1f MB", mem.appProcessPssMb),
                                    MaterialTheme.colorScheme.onSurface,
                                    Modifier.weight(1f)
                                )
                                MetricTile(
                                    "WebViews",
                                    "${mem.activeWebViewCount}/${mem.frozenTabCount}",
                                    if (mem.activeWebViewCount == 0) ShieldGreenDark else MaterialTheme.colorScheme.primary,
                                    Modifier.weight(1f),
                                    "live / frozen"
                                )
                                MetricTile(
                                    "Disk Cache",
                                    String.format(Locale.US, "%.1f MB", mem.diskCacheMb),
                                    WarnAmberDark,
                                    Modifier.weight(1f)
                                )
                            }

                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = deepFreezeBadgeColor.copy(alpha = 0.12f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("deep_freeze_status_card")
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.AcUnit,
                                                contentDescription = null,
                                                tint = deepFreezeBadgeColor,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Text(
                                                text = strings.deepFreezeTitle,
                                                style = MaterialTheme.typography.titleSmall,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                        Text(
                                            text = deepFreezeBadgeLabel,
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = deepFreezeBadgeColor
                                        )
                                    }
                                    Text(
                                        text = strings.deepFreezeSubtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Button(
                                onClick = onDeepFreezeNow,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("deep_freeze_button")
                            ) {
                                Icon(Icons.Default.AcUnit, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(strings.deepFreezeButtonLabel)
                            }

                            OutlinedButton(
                                onClick = onOptimizeNow,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("optimize_memory_button")
                            ) {
                                Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Optimize Memory Now")
                            }
                        }
                    }
                }

                item {
                    InsetGroupedSection(
                        header = strings.autoDeepFreezeHeader,
                        footer = strings.autoDeepFreezeFooter
                    ) {
                        SettingToggleRow(
                            title = strings.autoDeepFreezeTitle,
                            subtitle = strings.autoDeepFreezeSubtitle,
                            checked = state.settings.autoDeepFreezeEnabled,
                            onCheckedChange = onToggleAutoDeepFreeze,
                            testTag = "auto_deep_freeze_switch"
                        )
                        if (state.settings.autoDeepFreezeEnabled) {
                            GroupedSeparator()
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = strings.autoDeepFreezeDelayLabel,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    listOf(30L, 45L, 60L).forEach { secs ->
                                        val selected = state.settings.autoDeepFreezeDelaySecs.coerceIn(30L, 60L) == secs
                                        FilterChip(
                                            selected = selected,
                                            onClick = { onSelectAutoDeepFreezeDelay(secs) },
                                            label = {
                                                Text(String.format(Locale.US, strings.autoDeepFreezeDelayChipFormat, secs))
                                            },
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 48.dp)
                                                .testTag("auto_deep_freeze_delay_$secs")
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    val rendererValue = when {
                        mem.rendererMeasurementAvailable && mem.rendererProcessCount == 0 -> "0.0 MB (0 proc)"
                        mem.rendererMeasurementAvailable -> String.format(
                            Locale.US,
                            "%.1f / %.1f MB (%d)",
                            mem.rendererProcessPssMb,
                            mem.rendererProcessRssMb,
                            mem.rendererProcessCount
                        )
                        else -> strings.rendererOsRestrictedLabel
                    }
                    InsetGroupedSection(
                        header = strings.memoryBreakdownHeader,
                        footer = "PSS & RSS are distinct OS process totals; Heap, Native, and Bitmap caches are not summed on top of PSS."
                    ) {
                        TelemetryRow(strings.appPssLabel, String.format(Locale.US, "%.2f MB", mem.appProcessPssMb))
                        GroupedSeparator()
                        TelemetryRow(strings.appRssLabel, String.format(Locale.US, "%.2f MB", mem.appProcessRssMb))
                        GroupedSeparator()
                        TelemetryRow(
                            strings.javaHeapLabel,
                            String.format(Locale.US, "%.2f / %.0f MB", mem.appHeapUsedMb, mem.appHeapMaxMb)
                        )
                        GroupedSeparator()
                        TelemetryRow(strings.nativeHeapLabel, String.format(Locale.US, "%.2f MB", mem.nativeHeapAllocatedMb))
                        GroupedSeparator()
                        TelemetryRow(strings.rendererMemoryLabel, rendererValue)
                        GroupedSeparator()
                        TelemetryRow(strings.activeWebViewsLabel, "${mem.activeWebViewCount}")
                        GroupedSeparator()
                        TelemetryRow(strings.frozenTabsLabel, "${mem.frozenTabCount}")
                        GroupedSeparator()
                        TelemetryRow(strings.bitmapCacheLabel, String.format(Locale.US, "%.2f MB", mem.bitmapCacheMb))
                        GroupedSeparator()
                        TelemetryRow(strings.diskCacheLabel, String.format(Locale.US, "%.2f MB", mem.diskCacheMb))
                    }
                }

                item {
                    InsetGroupedSection(
                        header = "Optimization Mode",
                        footer = "Active and pinned tabs stay live until Deep Freeze is triggered."
                    ) {
                        MemoryMode.entries.forEach { mode ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                FilterChip(
                                    selected = state.settings.memoryMode == mode,
                                    onClick = { onSelectMode(mode) },
                                    label = { Text(mode.label) }
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Max ${mode.maxActiveTabs} live · ${mode.suspendAfterSecs}s idle", style = MaterialTheme.typography.titleSmall)
                                    Text(mode.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            GroupedSeparator()
                        }
                        SettingToggleRow(
                            title = "Force Low-RAM Mode",
                            subtitle = "Keeps only 1 WebView live for 2 GB RAM devices.",
                            checked = state.settings.lowRamMode,
                            onCheckedChange = onToggleLowRam,
                            testTag = "low_ram_mode_switch"
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TelemetryRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
