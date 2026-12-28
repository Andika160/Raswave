package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.core.AppLanguage
import com.example.core.AppUpdater
import com.example.core.BrowserUiState
import com.example.core.NativeBridge
import com.example.ui.components.GroupedNavRow
import com.example.ui.components.GroupedSeparator
import com.example.ui.components.InsetGroupedSection
import com.example.ui.components.StatusPill
import com.example.ui.components.TopScreenHeader
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.ShieldGreenDark

internal data class ThirdPartyLicenseItem(
    val id: String,
    val name: String,
    val license: String,
    val version: String,
    val coordinateSummary: String,
    val author: String,
    val detailsEn: String,
    val detailsId: String,
    val codeSnippet: String,
    val usedInFiles: String
)

internal val RaswaveThirdPartyLicenses = listOf(
    ThirdPartyLicenseItem(
        id = "compose_m3",
        name = "Jetpack Compose, Material 3 & Icons",
        license = "Apache-2.0",
        version = "BOM 2026.06.01",
        coordinateSummary = "androidx.compose.material3 · ui · icons",
        author = "Google LLC / The Android Open Source Project",
        detailsEn = "Used for declarative UI rendering, Material Design 3 theming, transitions, and Material Symbols vector icons across Raswave. Licensed under Apache-2.0.",
        detailsId = "Digunakan untuk antarmuka deklaratif, tema Material Design 3, animasi transisi, dan ikon vektor Material Symbols di seluruh layar Raswave. Dilisensikan di bawah Apache-2.0.",
        codeSnippet = """
            implementation(platform("androidx.compose:compose-bom:2026.06.01"))
            implementation("androidx.compose.material3:material3")
            implementation("androidx.compose.material:material-icons-core")
            implementation("androidx.compose.material:material-icons-extended")
            implementation("androidx.compose.ui:ui")
            implementation("androidx.compose.ui:ui-graphics")
        """.trimIndent(),
        usedInFiles = "MainActivity.kt, ui/screens/*.kt, ui/components/BrowserComponents.kt, ui/theme/*.kt"
    ),
    ThirdPartyLicenseItem(
        id = "androidx_core_room_webkit",
        name = "AndroidX Core, Lifecycle, Room & WebKit",
        license = "Apache-2.0",
        version = "Room 2.7.0 · WebKit 1.13.0",
        coordinateSummary = "androidx.core:core-ktx · room · webkit",
        author = "The Android Open Source Project",
        detailsEn = "Used for edge-to-edge WindowInsets, ViewModel & StateFlow lifecycle, local SQLite storage via Room + KSP, and WebView features such as Safe Browsing and algorithmic darkening.",
        detailsId = "Digunakan untuk edge-to-edge WindowInsets, manajemen ViewModel & StateFlow lifecycle, database SQLite lokal (Room + KSP), serta fitur Android WebView modern seperti Safe Browsing dan algorithmic darkening.",
        codeSnippet = """
            implementation("androidx.core:core-ktx:1.18.0")
            implementation("androidx.activity:activity-compose:1.10.1")
            implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
            implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
            implementation("androidx.webkit:webkit:1.13.0")
            implementation("androidx.room:room-runtime:2.7.0")
            implementation("androidx.room:room-ktx:2.7.0")
            ksp("androidx.room:room-compiler:2.7.0")
        """.trimIndent(),
        usedInFiles = "BrowserDatabase.kt, BrowserRepository.kt, WebViewPool.kt, BrowserViewModel.kt"
    ),
    ThirdPartyLicenseItem(
        id = "kotlin_coroutines",
        name = "Kotlin Stdlib & Kotlinx Coroutines",
        license = "Apache-2.0",
        version = "Kotlin 2.4.21 · Coroutines 1.10.2",
        coordinateSummary = "org.jetbrains.kotlinx:kotlinx-coroutines-*",
        author = "JetBrains s.r.o. and Kotlin Contributors",
        detailsEn = "Provides structured concurrency, reactive StateFlow pipelines, non-blocking download queues, and background I/O without blocking the UI thread.",
        detailsId = "Menangani konkurensi terstruktur, StateFlow reaktif, antrean unduhan non-blocking, serta operasi I/O asinkron tanpa membebani thread utama UI.",
        codeSnippet = """
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
        """.trimIndent(),
        usedInFiles = "BrowserViewModel.kt, AppDownloadManager.kt, DohResolver.kt, AppUpdater.kt"
    ),
    ThirdPartyLicenseItem(
        id = "okhttp",
        name = "OkHttp",
        license = "Apache-2.0",
        version = "v4.10.0",
        coordinateSummary = "com.squareup.okhttp3:okhttp",
        author = "Square, Inc.",
        detailsEn = "Centralized HTTP/TLS client (SharedHttpPool) for DNS-over-HTTPS (DoH), encrypted web tunneling, concurrent downloads with HTTP Range resume, GitHub release checks, and page translation.",
        detailsId = "Klien HTTP/TLS terpusat (SharedHttpPool) untuk DNS-over-HTTPS (DoH), terowongan jaringan terenkripsi, pengunduhan paralel dengan dukungan HTTP Range, cek rilis GitHub, dan terjemahan halaman.",
        codeSnippet = """
            implementation("com.squareup.okhttp3:okhttp:4.10.0")
            // Shared pool: SharedHttpPool.kt -> OkHttpClient.Builder()
        """.trimIndent(),
        usedInFiles = "SharedHttpPool.kt, DohResolver.kt, DohWebTunnel.kt, AppDownloadManager.kt, AppUpdater.kt, PageTranslator.kt"
    ),
    ThirdPartyLicenseItem(
        id = "rust_crates",
        name = "Rust Core Crates (rustlight_core)",
        license = "MIT OR Apache-2.0",
        version = "jni 0.21 · url 2.5 · once_cell 1.19",
        coordinateSummary = "rust_core/Cargo.toml (cdylib + rlib)",
        author = "Rust Ecosystem Contributors",
        detailsEn = "Compiled into ARM64 native libraries via cargo-ndk with size-optimized release settings (opt-level=\"z\", LTO, panic=\"abort\") and invoked from Kotlin via JNI (NativeBridge).",
        detailsId = "Dikompilasi menjadi library native ARM64 via cargo-ndk dengan profil ukuran minimal (opt-level=\"z\", LTO, panic=\"abort\") dan dipanggil dari Kotlin melalui JNI (NativeBridge).",
        codeSnippet = """
            [package]
            name = "rustlight_core"
            license = "MIT OR Apache-2.0"

            [dependencies]
            jni = { version = "0.21", default-features = false }
            url = "2.5"
            once_cell = "1.19"
        """.trimIndent(),
        usedInFiles = "rust_core/src/{lib,jni_bridge,adblock,tracker,dns,download,security,memory,translator}.rs, NativeBridge.kt"
    ),
    ThirdPartyLicenseItem(
        id = "bundled_fonts",
        name = "Inter, JetBrains Mono & Space Grotesk Fonts",
        license = "SIL OFL-1.1",
        version = "Bundled TTF",
        coordinateSummary = "res/font/{inter,jetbrains_mono,space_grotesk}.ttf",
        author = "Rasmus Andersson / JetBrains / Florian Karsten",
        detailsEn = "Open-source typography bundled directly inside the APK (no network font downloads) for crisp UI legibility and monospace technical/SHA-256 readouts.",
        detailsId = "Font tipografi open-source yang dibundel langsung di dalam APK (tanpa unduhan font jaringan) untuk keterbacaan antarmuka dan tampilan kode/SHA-256 monospace.",
        codeSnippet = """
            val InterFontFamily = FontFamily(Font(R.font.inter, FontWeight.Normal))
            val JetBrainsMonoFontFamily = FontFamily(Font(R.font.jetbrains_mono, FontWeight.Normal))
            // Assets: app/src/main/res/font/{inter,jetbrains_mono,space_grotesk}.ttf
        """.trimIndent(),
        usedInFiles = "ui/theme/Type.kt, app/src/main/res/font/"
    ),
    ThirdPartyLicenseItem(
        id = "easylist",
        name = "EasyList & EasyPrivacy Filter Format",
        license = "GPLv3 / CC BY-SA 3.0",
        version = "Bundled Core Rules",
        coordinateSummary = "assets/filters/core_filters.txt",
        author = "The EasyList Authors",
        detailsEn = "Filter syntax compatibility and bundled rules for blocking ads, trackers, crypto miners, and malvertising, plus optional user filter subscriptions.",
        detailsId = "Format aturan pemblokiran iklan, tracker, penambang kripto, dan malvertising bawaan serta dukungan langganan daftar filter opsional.",
        codeSnippet = """
            ! Format aturan AdBlock/EasyPrivacy di assets/filters/core_filters.txt
            ||doubleclick.net^
            ||googlesyndication.com^
            ||coinhive.com^
        """.trimIndent(),
        usedInFiles = "AdBlockEngine.kt, rust_core/src/adblock.rs, rust_core/src/tracker.rs"
    ),
    ThirdPartyLicenseItem(
        id = "external_endpoints",
        name = "External DNS & Translation Endpoints",
        license = "Service Terms",
        version = "HTTPS API",
        coordinateSummary = "DoH Providers · Google Translate Web",
        author = "Cloudflare, Quad9, AdGuard, Google",
        detailsEn = "External HTTPS services contacted strictly when enabled or explicitly triggered by the user (DoH protection or in-page Translate).",
        detailsId = "Layanan eksternal yang hanya dihubungi saat diaktifkan atau diminta langsung oleh pengguna (proteksi DoH atau fitur Terjemahkan halaman).",
        codeSnippet = """
            https://cloudflare-dns.com/dns-query
            https://dns.quad9.net/dns-query
            https://dns.adguard-dns.com/dns-query
            https://dns.google/dns-query
            https://translate.googleapis.com/translate_a/single
        """.trimIndent(),
        usedInFiles = "DohResolver.kt, BrowserModels.kt, PageTranslator.kt"
    ),
    ThirdPartyLicenseItem(
        id = "test_libs",
        name = "Dev/Test Tools (JUnit 4 & Robolectric)",
        license = "EPL-1.0 / MIT",
        version = "JUnit 4.13.2 · Robolectric 4.16.1",
        coordinateSummary = "testImplementation (JVM test only)",
        author = "JUnit Team & Robolectric Contributors",
        detailsEn = "Used exclusively in local JVM unit and Android Robolectric tests during development (never packaged into release APKs).",
        detailsId = "Digunakan khusus untuk pengujian unit JVM lokal dan simulasi Android Room/Asset saat build (tidak ikut dipaketkan ke APK rilis).",
        codeSnippet = """
            testImplementation("junit:junit:4.13.2")
            testImplementation("org.robolectric:robolectric:4.16.1")
            testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
        """.trimIndent(),
        usedInFiles = "app/src/test/java/com/example/RustLightCoreTest.kt, ExampleRobolectricTest.kt"
    )
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AboutScreen(
    state: BrowserUiState,
    onBack: () -> Unit,
    onOpenUpdates: () -> Unit
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    val isIndonesian = state.settings.language == AppLanguage.INDONESIAN
    var selectedLicense by remember { mutableStateOf<ThirdPartyLicenseItem?>(null) }
    var copiedLicenseId by remember { mutableStateOf<String?>(null) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(modifier = Modifier.fillMaxSize().widthIn(max = 700.dp)) {
            val displayVersion = AppUpdater.formatVersionWithChannel(
                BuildConfig.VERSION_NAME,
                state.installedReleaseChannel
            )
            TopScreenHeader(
                title = strings.aboutRaswave,
                subtitle = "Version $displayVersion (Build ${BuildConfig.VERSION_CODE})",
                onBack = onBack
            )

            LazyColumn(
                modifier = Modifier.weight(1f).testTag("about_list"),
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
                    InsetGroupedSection(header = strings.architectureTransparencyTitle) {
                        AboutRow(
                            if (isIndonesian) "Mesin Rendering" else "Rendering Engine",
                            "Android System WebView"
                        )
                        GroupedSeparator()
                        AboutRow(
                            if (isIndonesian) "Mesin Logika Inti" else "Core Logic Engine",
                            NativeBridge.engineStatusLabel
                        )
                        GroupedSeparator()
                        AboutRow(
                            if (isIndonesian) "Rust Native (.so)" else "Native Rust .so Loaded",
                            if (NativeBridge.isRustNativeLoaded) "Yes (ARM64 JNI)" else "Kotlin fallback"
                        )
                        GroupedSeparator()
                        AboutRow("Cold Start", "${state.coldStartMs} ms")
                        state.nativeHealthSummary?.let { h ->
                            GroupedSeparator()
                            AboutRow(
                                if (isIndonesian) "Kesehatan Mesin" else "Engine Health",
                                "${h.status} (${h.rendererCrashes} crashes, ${h.oomWarnings} OOM)"
                            )
                        }
                        state.securityAuditSummary?.let { s ->
                            GroupedSeparator()
                            AboutRow(
                                if (isIndonesian) "Postur Keamanan" else "Security Posture",
                                "${s.posture} (${s.totalEvents} events)"
                            )
                        }
                        GroupedSeparator()
                        AboutRow(
                            if (isIndonesian) "Database Lokal" else "Local Database",
                            "Room SQLite (device-only)"
                        )
                        GroupedSeparator()
                        AboutRow(
                            if (isIndonesian) "Aturan Filter Aktif" else "Active Filter Rules",
                            "${state.stats.loadedRuleCount} rules"
                        )
                    }
                }

                item {
                    InsetGroupedSection(header = "Rust Core Crate (rust_core)") {
                        Text(
                            text = if (isIndonesian) {
                                "Mencakup crate rust_core/ (adblock, tracker, dns, download, security, memory, translator, jni_bridge) dengan konfigurasi opt-level=\"z\", LTO, dan panic=\"abort\" untuk ukuran biner ARM64 yang ringkas."
                            } else {
                                "Includes the size-optimized rust_core/ crate (adblock, tracker, dns, download, security, memory, translator, jni_bridge) configured with opt-level=\"z\", LTO, and panic=\"abort\"."
                            },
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
                                item = item,
                                testTag = "license_row_${item.id}",
                                onClick = {
                                    copiedLicenseId = null
                                    selectedLicense = item
                                }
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
            title = {
                Text(
                    text = lic.name,
                    style = MaterialTheme.typography.titleMedium
                )
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StatusPill(text = lic.license, color = MaterialTheme.colorScheme.primary)
                        StatusPill(text = lic.version, color = ShieldGreenDark)
                    }
                    Text(
                        text = lic.author,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (isIndonesian) lic.detailsId else lic.detailsEn,
                        style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Code,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = strings.licenseCodeUsedTitle,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        TextButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText(lic.name, lic.codeSnippet))
                                copiedLicenseId = lic.id
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("copy_license_code_${lic.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (copiedLicenseId == lic.id) strings.codeCopiedLabel else strings.copyCodeLabel,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("license_code_block_${lic.id}")
                    ) {
                        SelectionContainer {
                            Text(
                                text = lic.codeSnippet,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.5.sp,
                                    lineHeight = 17.sp
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .horizontalScroll(rememberScrollState())
                                    .padding(12.dp)
                            )
                        }
                    }

                    Text(
                        text = strings.licenseFilesUsedTitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = lic.usedInFiles,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp,
                            lineHeight = 16.sp
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { selectedLicense = null },
                    modifier = Modifier.testTag("close_license_dialog")
                ) {
                    Text(
                        text = strings.closeLabel,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        )
    }
}

@Composable
private fun AboutLicenseRow(
    item: ThirdPartyLicenseItem,
    testTag: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 11.dp)
            .testTag(testTag),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = item.coordinateSummary,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 11.sp
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        StatusPill(
            text = item.license,
            color = MaterialTheme.colorScheme.primary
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
internal fun AboutRow(label: String, value: String) {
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
