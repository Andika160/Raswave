package com.example.core

import android.content.Context
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class BrowserRepository(
    private val context: Context,
    private val db: BrowserDatabase
) {
    companion object {
        const val MAX_HISTORY_ROWS = 2_000
        private const val HISTORY_PRUNE_INTERVAL = 25
    }

    private val historyInsertCounter = AtomicInteger(0)

    private val httpClient = SharedHttpPool.client(
        connectTimeoutSecs = 10L,
        readTimeoutSecs = 15L
    )

    val bookmarks: Flow<List<BookmarkEntity>> = db.bookmarkDao().observeAll()
    val bookmarkFolders: Flow<List<String>> = db.bookmarkDao().observeFolders()
    val history: Flow<List<HistoryEntity>> = db.historyDao().observeRecent()
    val downloads: Flow<List<DownloadEntity>> = db.downloadDao().observeAll()
    val customRules: Flow<List<CustomFilterRuleEntity>> = db.filterDao().observeCustomRules()
    val subscriptions: Flow<List<FilterSubscriptionEntity>> = db.filterDao().observeSubscriptions()
    val siteSettings: Flow<List<SiteSettingEntity>> = db.siteSettingDao().observeAll()
    val sitePermissions: Flow<List<SitePermissionEntity>> = db.sitePermissionDao().observeAll()

    val downloadDao: DownloadDao get() = db.downloadDao()

    suspend fun loadBundledFilterRules(enabledSubIds: Set<Long>? = null): String = withContext(Dispatchers.IO) {
        val sb = StringBuilder(64 * 1024)
        runCatching {
            context.assets.open("filters/core_filters.txt").bufferedReader().use { reader ->
                val buf = CharArray(8192)
                while (true) {
                    val read = reader.read(buf)
                    if (read == -1) break
                    sb.append(buf, 0, read)
                }
            }
        }

        val subDir = File(context.filesDir, "filter_lists")
        if (!subDir.exists()) return@withContext sb.toString()

        val allowedIds = enabledSubIds ?: db.filterDao().getSubscriptionsOnce().filter { it.enabled }.map { it.id }.toSet()
        subDir.listFiles()?.filter { it.extension == "txt" }?.forEach { f ->
            val id = f.nameWithoutExtension.removePrefix("sub_").toLongOrNull()
            if (id != null && id in allowedIds) {
                runCatching {
                    sb.append('\n')
                    f.bufferedReader().use { reader ->
                        val buf = CharArray(8192)
                        while (true) {
                            val read = reader.read(buf)
                            if (read == -1) break
                            sb.append(buf, 0, read)
                        }
                    }
                }
            }
        }
        sb.toString()
    }

    suspend fun refreshSubscription(sub: FilterSubscriptionEntity): Int = withContext(Dispatchers.IO) {
        if (!sub.url.startsWith("https://")) return@withContext 0
        val req = Request.Builder().url(sub.url).build()
        val dir = File(context.filesDir, "filter_lists").apply { mkdirs() }
        val tmpFile = File(dir, "sub_${sub.id}.txt.tmp")
        val finalFile = File(dir, "sub_${sub.id}.txt")

        var count = 0
        val ok = httpClient.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return@withContext 0
            val stream = res.body?.byteStream() ?: return@withContext 0
            stream.bufferedReader().use { reader ->
                tmpFile.bufferedWriter().use { writer ->
                    var bytesRead = 0
                    while (bytesRead < 2_000_000 && count < 15_000) {
                        val rawLine = reader.readLine() ?: break
                        bytesRead += rawLine.length + 1
                        val line = rawLine.trim()
                        if (line.isNotEmpty() && !line.startsWith('!') && (line.startsWith("||") || line.startsWith('/'))) {
                            if (count > 0) writer.newLine()
                            writer.write(line)
                            count++
                        }
                    }
                }
            }
            true
        }
        if (!ok) {
            tmpFile.delete()
            return@withContext 0
        }
        if (finalFile.exists()) finalFile.delete()
        if (!tmpFile.renameTo(finalFile)) {
            tmpFile.copyTo(finalFile, overwrite = true)
            tmpFile.delete()
        }
        db.filterDao().updateSubscriptionMeta(sub.id, System.currentTimeMillis(), count)
        count
    }

    suspend fun ensureDefaultSubscriptions() = withContext(Dispatchers.IO) {
        val existing = db.kvSettingDao().get("subs_seeded") != null
        if (!existing) {
            db.filterDao().insertSubscription(
                FilterSubscriptionEntity(
                    name = "EasyList Core (Remote)",
                    url = "https://easylist.to/easylist/easylist.txt",
                    enabled = false
                )
            )
            db.filterDao().insertSubscription(
                FilterSubscriptionEntity(
                    name = "EasyPrivacy Core (Remote)",
                    url = "https://easylist.to/easylist/easyprivacy.txt",
                    enabled = false
                )
            )
            db.kvSettingDao().put(KvSettingEntity("subs_seeded", "1"))
        }
    }

    suspend fun addBookmark(title: String, url: String, folder: String = "General") {
        if (url.isBlank()) return
        db.bookmarkDao().insert(
            BookmarkEntity(title = title.ifBlank { url }, url = url, folder = folder.ifBlank { "General" })
        )
    }

    suspend fun deleteBookmark(id: Long) = db.bookmarkDao().deleteById(id)

    suspend fun isBookmarked(url: String): Boolean = db.bookmarkDao().countByUrlExcludingReadingList(url) > 0

    suspend fun isInFolder(url: String, folder: String): Boolean = db.bookmarkDao().countByUrlInFolder(url, folder) > 0

    suspend fun recordHistory(title: String, url: String) {
        if (url.isBlank() || url.startsWith("about:")) return
        db.historyDao().insert(HistoryEntity(title = title.ifBlank { url }, url = url))
        if (historyInsertCounter.incrementAndGet() >= HISTORY_PRUNE_INTERVAL) {
            historyInsertCounter.set(0)
            db.historyDao().pruneToLatest(MAX_HISTORY_ROWS)
        }
    }

    suspend fun pruneHistory(maxRows: Int = MAX_HISTORY_ROWS) = withContext(Dispatchers.IO) {
        db.historyDao().pruneToLatest(maxRows.coerceAtLeast(100))
    }

    suspend fun searchHistory(query: String): List<HistoryEntity> =
        if (query.isBlank()) emptyList() else db.historyDao().search(query)

    suspend fun deleteHistoryItem(id: Long) = db.historyDao().deleteById(id)

    suspend fun clearHistory() = db.historyDao().clearAll()

    suspend fun addCustomRule(rule: String) {
        val cleaned = rule.trim()
        if (cleaned.isNotEmpty()) {
            db.filterDao().insertRule(CustomFilterRuleEntity(rule = cleaned))
        }
    }

    suspend fun setCustomRuleEnabled(id: Long, enabled: Boolean) =
        db.filterDao().setRuleEnabled(id, enabled)

    suspend fun deleteCustomRule(id: Long) = db.filterDao().deleteRule(id)

    suspend fun addSubscription(name: String, url: String) {
        if (name.isNotBlank() && url.startsWith("https://")) {
            db.filterDao().insertSubscription(FilterSubscriptionEntity(name = name.trim(), url = url.trim()))
        }
    }

    suspend fun setSubscriptionEnabled(id: Long, enabled: Boolean) =
        db.filterDao().setSubscriptionEnabled(id, enabled)

    suspend fun deleteSubscription(id: Long) = withContext(Dispatchers.IO) {
        File(context.filesDir, "filter_lists/sub_${id}.txt").delete()
        db.filterDao().deleteSubscription(id)
    }

    suspend fun upsertSiteSetting(setting: SiteSettingEntity) = db.siteSettingDao().upsert(setting)

    suspend fun deleteSiteSetting(host: String) = db.siteSettingDao().delete(host)

    suspend fun upsertSitePermission(permission: SitePermissionEntity) =
        db.sitePermissionDao().upsert(permission)

    suspend fun deleteSitePermissionByOrigin(origin: String) =
        db.sitePermissionDao().deleteByOrigin(origin)

    suspend fun deleteSitePermissionByHost(host: String) =
        db.sitePermissionDao().deleteByHost(host)

    suspend fun clearAllSitePermissions() =
        db.sitePermissionDao().clearAll()

    suspend fun saveTabs(tabs: List<TabItem>, activeTabId: Long) = withContext(Dispatchers.IO) {
        val normalTabs = tabs.filter { !it.isPrivate }
        val entities = normalTabs.map {
            SavedTabEntity(
                id = it.id,
                url = it.url,
                title = it.title,
                isPinned = it.isPinned,
                groupName = it.groupName,
                desktopMode = it.desktopMode,
                lastActiveAt = it.lastActiveAt,
                isActive = it.id == activeTabId
            )
        }
        db.withTransaction {
            db.savedTabDao().clearAll()
            if (entities.isNotEmpty()) {
                db.savedTabDao().insertAll(entities)
            }
        }
    }

    suspend fun loadSavedTabs(): Pair<List<TabItem>, Long?> = withContext(Dispatchers.IO) {
        val rows = db.savedTabDao().getAll()
        if (rows.isEmpty()) return@withContext emptyList<TabItem>() to null
        val tabs = rows.map {
            TabItem(
                id = it.id,
                url = it.url,
                title = it.title,
                isPrivate = false,
                isPinned = it.isPinned,
                isSuspended = it.url.isNotBlank(), // Lazy load on startup for low RAM
                desktopMode = it.desktopMode,
                groupName = it.groupName,
                lastActiveAt = it.lastActiveAt,
                isHttps = it.url.startsWith("https://")
            )
        }
        val activeId = rows.firstOrNull { it.isActive }?.id ?: tabs.firstOrNull()?.id
        tabs to activeId
    }

    suspend fun loadSettings(): BrowserSettings = withContext(Dispatchers.IO) {
        val map = db.kvSettingDao().getAll().associate { it.key to it.value }
        BrowserSettings(
            themeMode = runCatching { ThemeMode.valueOf(map["themeMode"] ?: "SYSTEM") }.getOrDefault(ThemeMode.SYSTEM),
            uiSurfaceStyle = runCatching { UiSurfaceStyle.valueOf(map["uiSurfaceStyle"] ?: "STANDARD") }.getOrDefault(UiSurfaceStyle.STANDARD),
            dynamicColor = map["dynamicColor"]?.toBooleanStrictOrNull() ?: false,
            protectionLevel = runCatching { ProtectionLevel.valueOf(map["protectionLevel"] ?: "STANDARD") }.getOrDefault(ProtectionLevel.STANDARD),
            adBlockEnabled = map["adBlockEnabled"]?.toBooleanStrictOrNull() ?: true,
            antiTrackingEnabled = map["antiTrackingEnabled"]?.toBooleanStrictOrNull() ?: true,
            blockThirdPartyScripts = map["blockThirdPartyScripts"]?.toBooleanStrictOrNull() ?: false,
            blockThirdPartyCookies = map["blockThirdPartyCookies"]?.toBooleanStrictOrNull() ?: true,
            stripTrackingParams = map["stripTrackingParams"]?.toBooleanStrictOrNull() ?: true,
            sendDoNotTrack = map["sendDoNotTrack"]?.toBooleanStrictOrNull() ?: true,
            referrerPolicyStrict = map["referrerPolicyStrict"]?.toBooleanStrictOrNull() ?: true,
            fingerprintProtectionEnabled = map["fingerprintProtectionEnabled"]?.toBooleanStrictOrNull() ?: true,
            httpsFirst = map["httpsFirst"]?.toBooleanStrictOrNull() ?: true,
            blockPopups = map["blockPopups"]?.toBooleanStrictOrNull() ?: true,
            safeBrowsingEnabled = map["safeBrowsingEnabled"]?.toBooleanStrictOrNull() ?: true,
            dohEnabled = map["dohEnabled"]?.toBooleanStrictOrNull() ?: true,
            dohProvider = runCatching { DohProvider.valueOf(map["dohProvider"] ?: "CLOUDFLARE_SECURITY") }.getOrDefault(DohProvider.CLOUDFLARE_SECURITY),
            customDohEndpoint = map["customDohEndpoint"] ?: "",
            memoryMode = runCatching { MemoryMode.valueOf(map["memoryMode"] ?: "BALANCED") }.getOrDefault(MemoryMode.BALANCED),
            lowRamMode = map["lowRamMode"]?.toBooleanStrictOrNull() ?: false,
            searchEngine = runCatching {
                SearchEngine.valueOf(map["searchEngine"] ?: "DUCKDUCKGO")
            }.getOrDefault(SearchEngine.DUCKDUCKGO),
            customHomepage = map["customHomepage"] ?: "",
            textZoomPercent = map["textZoomPercent"]?.toIntOrNull()?.coerceIn(75, 175) ?: 100,
            restoreTabsOnStartup = map["restoreTabsOnStartup"]?.toBooleanStrictOrNull() ?: true,
            javascriptEnabled = map["javascriptEnabled"]?.toBooleanStrictOrNull() ?: true,
            showFavorites = map["showFavorites"]?.toBooleanStrictOrNull() ?: true,
            showFrequentlyVisited = map["showFrequentlyVisited"]?.toBooleanStrictOrNull() ?: true,
            showRecentlyVisited = map["showRecentlyVisited"]?.toBooleanStrictOrNull() ?: true,
            showReadingList = map["showReadingList"]?.toBooleanStrictOrNull() ?: true,
            showPrivacyReport = map["showPrivacyReport"]?.toBooleanStrictOrNull() ?: true,
            hiddenDefaultFavorites = map["hiddenDefaultFavorites"]
                ?.split(',')
                ?.map { it.trim().lowercase() }
                ?.filter { it.isNotEmpty() }
                ?.toSet()
                ?: emptySet(),
            startPageBackground = runCatching { StartPageBackground.valueOf(map["startPageBackground"] ?: "CLEAN") }.getOrDefault(StartPageBackground.CLEAN),
            customWallpaperPath = map["customWallpaperPath"] ?: "",
            wallpaperSource = run {
                val raw = map["wallpaperSource"]
                val legacyCustom = map["customWallpaperPath"].orEmpty()
                when {
                    !raw.isNullOrBlank() -> runCatching { WallpaperSourceType.valueOf(raw) }.getOrDefault(WallpaperSourceType.NONE)
                    legacyCustom.isNotBlank() -> WallpaperSourceType.CUSTOM
                    else -> WallpaperSourceType.NONE
                }
            },
            builtinWallpaperId = map["builtinWallpaperId"] ?: "",
            wallpaperBlurDp = (map["wallpaperBlurDp"]?.toFloatOrNull() ?: 0f).coerceIn(WallpaperConfig.MIN_BLUR_DP, WallpaperConfig.MAX_BLUR_DP),
            wallpaperBrightness = (map["wallpaperBrightness"]?.toFloatOrNull() ?: 1.0f).coerceIn(WallpaperConfig.MIN_BRIGHTNESS, WallpaperConfig.MAX_BRIGHTNESS),
            wallpaperOverlayDarkness = (map["wallpaperOverlayDarkness"]?.toFloatOrNull() ?: 0.35f).coerceIn(WallpaperConfig.MIN_OVERLAY, WallpaperConfig.MAX_OVERLAY),
            wallpaperOpacity = (map["wallpaperOpacity"]?.toFloatOrNull() ?: 1.0f).coerceIn(WallpaperConfig.MIN_OPACITY, WallpaperConfig.MAX_OPACITY),
            wallpaperScaleMode = runCatching { WallpaperScaleMode.valueOf(map["wallpaperScaleMode"] ?: "COVER") }.getOrDefault(WallpaperScaleMode.COVER),
            wallpaperPosition = runCatching { WallpaperPosition.valueOf(map["wallpaperPosition"] ?: "CENTER") }.getOrDefault(WallpaperPosition.CENTER),
            reduceMotion = map["reduceMotion"]?.toBooleanStrictOrNull() ?: false,
            dataSaverEnabled = map["dataSaverEnabled"]?.toBooleanStrictOrNull() ?: false,
            dataSaverBlockImages = map["dataSaverBlockImages"]?.toBooleanStrictOrNull() ?: false,
            dataSaverBlockFontsAndMedia = map["dataSaverBlockFontsAndMedia"]?.toBooleanStrictOrNull() ?: true,
            dataSaverPreferCache = map["dataSaverPreferCache"]?.toBooleanStrictOrNull() ?: true,
            askWhereToDownload = map["askWhereToDownload"]?.toBooleanStrictOrNull() ?: true,
            searchSuggestionsEnabled = map["searchSuggestionsEnabled"]?.toBooleanStrictOrNull() ?: true,
            openCrossSiteLinksInNewTab = map["openCrossSiteLinksInNewTab"]?.toBooleanStrictOrNull() ?: true,
            language = runCatching { AppLanguage.valueOf(map["language"] ?: "ENGLISH") }.getOrDefault(AppLanguage.ENGLISH),
            customDownloadTreeUri = map["customDownloadTreeUri"] ?: "",
            customDownloadFolderLabel = map["customDownloadFolderLabel"] ?: "",
            preferredDownloadStoragePath = map["preferredDownloadStoragePath"] ?: "",
            webDarkModeEnabled = map["webDarkModeEnabled"]?.toBooleanStrictOrNull() ?: false,
            betaUpdatesEnabled = map["betaUpdatesEnabled"]?.toBooleanStrictOrNull() ?: false,
            readerTheme = runCatching { ReaderTheme.valueOf(map["readerTheme"] ?: "DARK") }.getOrDefault(ReaderTheme.DARK),
            readerFontSizeSp = map["readerFontSizeSp"]?.toIntOrNull()?.coerceIn(14, 28) ?: 18,
            autoDeepFreezeEnabled = map["autoDeepFreezeEnabled"]?.toBooleanStrictOrNull() ?: true,
            autoDeepFreezeDelaySecs = map["autoDeepFreezeDelaySecs"]?.toLongOrNull()?.coerceIn(30L, 60L) ?: 45L,
            defaultPermCamera = SitePermissionCategory.CAMERA.coerceSupportedState(
                PermissionState.fromCode(map["defaultPermCamera"]) ?: PermissionState.ASK
            ),
            defaultPermMicrophone = SitePermissionCategory.MICROPHONE.coerceSupportedState(
                PermissionState.fromCode(map["defaultPermMicrophone"]) ?: PermissionState.ASK
            ),
            defaultPermLocation = SitePermissionCategory.LOCATION.coerceSupportedState(
                PermissionState.fromCode(map["defaultPermLocation"]) ?: PermissionState.ASK
            ),
            defaultPermNotifications = SitePermissionCategory.NOTIFICATIONS.coerceSupportedState(
                PermissionState.fromCode(map["defaultPermNotifications"]) ?: PermissionState.ASK
            ),
            defaultPermClipboard = SitePermissionCategory.CLIPBOARD.coerceSupportedState(
                PermissionState.fromCode(map["defaultPermClipboard"]) ?: PermissionState.ASK
            ),
            defaultPermAutoDownload = SitePermissionCategory.AUTO_DOWNLOAD.coerceSupportedState(
                PermissionState.fromCode(map["defaultPermAutoDownload"]) ?: PermissionState.ASK
            ),
            defaultPermAutoplay = SitePermissionCategory.AUTOPLAY.coerceSupportedState(
                PermissionState.fromCode(map["defaultPermAutoplay"]) ?: PermissionState.BLOCK
            ),
            defaultPermCookies = SitePermissionCategory.COOKIES.coerceSupportedState(
                PermissionState.fromCode(map["defaultPermCookies"]) ?: PermissionState.ALLOW
            ),
            defaultPermSiteStorage = SitePermissionCategory.SITE_STORAGE.coerceSupportedState(
                PermissionState.fromCode(map["defaultPermSiteStorage"]) ?: PermissionState.ALLOW
            ),
            defaultPermFileAccess = SitePermissionCategory.FILE_ACCESS.coerceSupportedState(
                PermissionState.fromCode(map["defaultPermFileAccess"]) ?: PermissionState.ASK
            ),
            rememberTranslateTargetLang = map["rememberTranslateTargetLang"]?.toBooleanStrictOrNull() ?: true,
            lastTranslateTargetLang = map["lastTranslateTargetLang"] ?: ""
        )
    }

    suspend fun saveSettings(s: BrowserSettings) = withContext(Dispatchers.IO) {
        val pairs = listOf(
            "themeMode" to s.themeMode.name,
            "uiSurfaceStyle" to s.uiSurfaceStyle.name,
            "dynamicColor" to s.dynamicColor.toString(),
            "protectionLevel" to s.protectionLevel.name,
            "adBlockEnabled" to s.adBlockEnabled.toString(),
            "antiTrackingEnabled" to s.antiTrackingEnabled.toString(),
            "blockThirdPartyScripts" to s.blockThirdPartyScripts.toString(),
            "blockThirdPartyCookies" to s.blockThirdPartyCookies.toString(),
            "stripTrackingParams" to s.stripTrackingParams.toString(),
            "sendDoNotTrack" to s.sendDoNotTrack.toString(),
            "referrerPolicyStrict" to s.referrerPolicyStrict.toString(),
            "fingerprintProtectionEnabled" to s.fingerprintProtectionEnabled.toString(),
            "httpsFirst" to s.httpsFirst.toString(),
            "blockPopups" to s.blockPopups.toString(),
            "safeBrowsingEnabled" to s.safeBrowsingEnabled.toString(),
            "dohEnabled" to s.dohEnabled.toString(),
            "dohProvider" to s.dohProvider.name,
            "customDohEndpoint" to s.customDohEndpoint,
            "memoryMode" to s.memoryMode.name,
            "lowRamMode" to s.lowRamMode.toString(),
            "searchEngine" to s.searchEngine.name,
            "customHomepage" to s.customHomepage,
            "textZoomPercent" to s.textZoomPercent.toString(),
            "restoreTabsOnStartup" to s.restoreTabsOnStartup.toString(),
            "javascriptEnabled" to s.javascriptEnabled.toString(),
            "showFavorites" to s.showFavorites.toString(),
            "showFrequentlyVisited" to s.showFrequentlyVisited.toString(),
            "showRecentlyVisited" to s.showRecentlyVisited.toString(),
            "showReadingList" to s.showReadingList.toString(),
            "showPrivacyReport" to s.showPrivacyReport.toString(),
            "hiddenDefaultFavorites" to s.hiddenDefaultFavorites.sorted().joinToString(","),
            "startPageBackground" to s.startPageBackground.name,
            "customWallpaperPath" to s.customWallpaperPath,
            "wallpaperSource" to s.wallpaperSource.name,
            "builtinWallpaperId" to s.builtinWallpaperId,
            "wallpaperBlurDp" to s.wallpaperBlurDp.coerceIn(WallpaperConfig.MIN_BLUR_DP, WallpaperConfig.MAX_BLUR_DP).toString(),
            "wallpaperBrightness" to s.wallpaperBrightness.coerceIn(WallpaperConfig.MIN_BRIGHTNESS, WallpaperConfig.MAX_BRIGHTNESS).toString(),
            "wallpaperOverlayDarkness" to s.wallpaperOverlayDarkness.coerceIn(WallpaperConfig.MIN_OVERLAY, WallpaperConfig.MAX_OVERLAY).toString(),
            "wallpaperOpacity" to s.wallpaperOpacity.coerceIn(WallpaperConfig.MIN_OPACITY, WallpaperConfig.MAX_OPACITY).toString(),
            "wallpaperScaleMode" to s.wallpaperScaleMode.name,
            "wallpaperPosition" to s.wallpaperPosition.name,
            "reduceMotion" to s.reduceMotion.toString(),
            "dataSaverEnabled" to s.dataSaverEnabled.toString(),
            "dataSaverBlockImages" to s.dataSaverBlockImages.toString(),
            "dataSaverBlockFontsAndMedia" to s.dataSaverBlockFontsAndMedia.toString(),
            "dataSaverPreferCache" to s.dataSaverPreferCache.toString(),
            "askWhereToDownload" to s.askWhereToDownload.toString(),
            "searchSuggestionsEnabled" to s.searchSuggestionsEnabled.toString(),
            "openCrossSiteLinksInNewTab" to s.openCrossSiteLinksInNewTab.toString(),
            "language" to s.language.name,
            "customDownloadTreeUri" to s.customDownloadTreeUri,
            "customDownloadFolderLabel" to s.customDownloadFolderLabel,
            "preferredDownloadStoragePath" to s.preferredDownloadStoragePath,
            "webDarkModeEnabled" to s.webDarkModeEnabled.toString(),
            "betaUpdatesEnabled" to s.betaUpdatesEnabled.toString(),
            "readerTheme" to s.readerTheme.name,
            "readerFontSizeSp" to s.readerFontSizeSp.coerceIn(14, 28).toString(),
            "autoDeepFreezeEnabled" to s.autoDeepFreezeEnabled.toString(),
            "autoDeepFreezeDelaySecs" to s.autoDeepFreezeDelaySecs.coerceIn(30L, 60L).toString(),
            "defaultPermCamera" to s.defaultPermCamera.code,
            "defaultPermMicrophone" to s.defaultPermMicrophone.code,
            "defaultPermLocation" to s.defaultPermLocation.code,
            "defaultPermNotifications" to s.defaultPermNotifications.code,
            "defaultPermClipboard" to s.defaultPermClipboard.code,
            "defaultPermAutoDownload" to s.defaultPermAutoDownload.code,
            "defaultPermAutoplay" to s.defaultPermAutoplay.code,
            "defaultPermCookies" to s.defaultPermCookies.code,
            "defaultPermSiteStorage" to s.defaultPermSiteStorage.code,
            "defaultPermFileAccess" to s.defaultPermFileAccess.code,
            "rememberTranslateTargetLang" to s.rememberTranslateTargetLang.toString(),
            "lastTranslateTargetLang" to s.lastTranslateTargetLang
        ).map { KvSettingEntity(it.first, it.second) }
        db.kvSettingDao().putAll(pairs)
    }

    suspend fun loadInstalledReleaseChannel(versionName: String): ReleaseChannel? = withContext(Dispatchers.IO) {
        val cleanVersion = versionName.trim().removePrefix("v").removePrefix("V")
        if (cleanVersion.isBlank()) return@withContext null
        val key = "release_channel_v_$cleanVersion"
        val raw = db.kvSettingDao().get(key)
        ReleaseChannel.fromStorageKey(raw)
    }

    suspend fun saveInstalledReleaseChannel(versionName: String, channel: ReleaseChannel) = withContext(Dispatchers.IO) {
        val cleanVersion = versionName.trim().removePrefix("v").removePrefix("V")
        if (cleanVersion.isBlank()) return@withContext
        db.kvSettingDao().put(KvSettingEntity("release_channel_v_$cleanVersion", channel.storageKey))
    }

    suspend fun loadLastUpdateCheckEpochSecs(): Long = withContext(Dispatchers.IO) {
        db.kvSettingDao().get("last_update_check_epoch_secs")?.toLongOrNull() ?: 0L
    }

    suspend fun saveLastUpdateCheckEpochSecs(epochSecs: Long) = withContext(Dispatchers.IO) {
        db.kvSettingDao().put(KvSettingEntity("last_update_check_epoch_secs", epochSecs.toString()))
    }

    suspend fun loadStats(): PrivacyStatsSnapshot = withContext(Dispatchers.IO) {
        val map = db.kvSettingDao().getAll().associate { it.key to it.value }
        PrivacyStatsSnapshot(
            totalAdsBlocked = map["stat_ads"]?.toLongOrNull() ?: 0L,
            totalTrackersBlocked = map["stat_trackers"]?.toLongOrNull() ?: 0L,
            totalAnalyticsBlocked = map["stat_analytics"]?.toLongOrNull() ?: 0L,
            totalSocialBlocked = map["stat_social"]?.toLongOrNull() ?: 0L,
            totalMinersBlocked = map["stat_miners"]?.toLongOrNull() ?: 0L,
            totalFingerprintBlocked = map["stat_fp"]?.toLongOrNull() ?: 0L,
            totalMalvertisingBlocked = map["stat_malv"]?.toLongOrNull() ?: 0L,
            totalRequestsFiltered = map["stat_filtered"]?.toLongOrNull() ?: 0L,
            totalParamsStripped = map["stat_params"]?.toLongOrNull() ?: 0L,
            totalEstimatedBytesSaved = map["stat_bytes"]?.toLongOrNull() ?: 0L,
            httpsNavigations = map["stat_https"]?.toLongOrNull() ?: 0L,
            httpUpgrades = map["stat_upgrades"]?.toLongOrNull() ?: 0L,
            dataSaverRequestsSaved = map["stat_ds_reqs"]?.toLongOrNull() ?: 0L,
            dataSaverEstimatedBytesSaved = map["stat_ds_bytes"]?.toLongOrNull() ?: 0L
        )
    }

    suspend fun saveStats(s: PrivacyStatsSnapshot) = withContext(Dispatchers.IO) {
        val pairs = listOf(
            "stat_ads" to s.totalAdsBlocked.toString(),
            "stat_trackers" to s.totalTrackersBlocked.toString(),
            "stat_analytics" to s.totalAnalyticsBlocked.toString(),
            "stat_social" to s.totalSocialBlocked.toString(),
            "stat_miners" to s.totalMinersBlocked.toString(),
            "stat_fp" to s.totalFingerprintBlocked.toString(),
            "stat_malv" to s.totalMalvertisingBlocked.toString(),
            "stat_filtered" to s.totalRequestsFiltered.toString(),
            "stat_params" to s.totalParamsStripped.toString(),
            "stat_bytes" to s.totalEstimatedBytesSaved.toString(),
            "stat_https" to s.httpsNavigations.toString(),
            "stat_upgrades" to s.httpUpgrades.toString(),
            "stat_ds_reqs" to s.dataSaverRequestsSaved.toString(),
            "stat_ds_bytes" to s.dataSaverEstimatedBytesSaved.toString()
        ).map { KvSettingEntity(it.first, it.second) }
        db.kvSettingDao().putAll(pairs)
    }

    suspend fun clearFinishedDownloads() = db.downloadDao().clearFinished()

    suspend fun loadOnboardingCompleted(): Boolean = withContext(Dispatchers.IO) {
        db.kvSettingDao().get(OnboardingManager.PREF_KEY_COMPLETED) == "true"
    }

    suspend fun saveOnboardingCompleted(completed: Boolean) = withContext(Dispatchers.IO) {
        db.kvSettingDao().put(
            KvSettingEntity(OnboardingManager.PREF_KEY_COMPLETED, completed.toString())
        )
    }

    suspend fun hasExistingUserData(): Boolean = withContext(Dispatchers.IO) {
        db.kvSettingDao().countAll() > 0 ||
            db.savedTabDao().countAll() > 0 ||
            db.historyDao().countAll() > 0 ||
            db.bookmarkDao().countAll() > 0
    }
}
