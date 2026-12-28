package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.BrowserExtension
import com.example.core.BrowserUiState
import com.example.ui.components.GroupedSeparator
import com.example.ui.components.InsetGroupedSection
import com.example.ui.components.StatusPill
import com.example.ui.components.TopScreenHeader
import com.example.ui.components.raswaveSwitchColors
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.ShieldGreenDark
import com.example.ui.theme.ThreatRedDark

@Composable
fun ExtensionsScreen(
    state: BrowserUiState,
    onBack: () -> Unit,
    onToggleExtension: (String) -> Unit,
    onInstallFromScript: (String, String) -> Unit,
    onInstallFromUrl: (String) -> Unit,
    onDeleteExtension: (String) -> Unit
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    val activeCount = state.extensions.count { it.enabled }
    val builtIns = remember(state.extensions) { state.extensions.filter { it.isBuiltIn } }
    val customs = remember(state.extensions) { state.extensions.filter { !it.isBuiltIn } }

    var showInstallOptions by remember { mutableStateOf(false) }
    var showUrlDialog by remember { mutableStateOf(false) }
    var showScriptDialog by remember { mutableStateOf(false) }
    var inspectingExtension by remember { mutableStateOf<BrowserExtension?>(null) }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull()?.let { content ->
                val rawName = uri.lastPathSegment?.substringAfterLast('/') ?: "Custom Script"
                val cleanName = rawName.removeSuffix(".user.js").removeSuffix(".js").ifBlank { "Userscript" }
                onInstallFromScript(cleanName, content)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 700.dp)
        ) {
            TopScreenHeader(
                title = strings.extensions,
                subtitle = "$activeCount ${strings.extensionsActiveCount} · ${strings.extensionsSubtitle}",
                onBack = onBack,
                trailing = {
                    if (state.isInstallingExtension) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp).padding(end = 4.dp),
                            strokeWidth = 2.dp
                        )
                    }
                    FilledTonalButton(
                        onClick = { showInstallOptions = true },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.padding(end = 8.dp).testTag("install_extension_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(strings.extensionsInstallButton, style = MaterialTheme.typography.labelLarge)
                    }
                }
            )

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                item {
                    InsetGroupedSection(header = strings.extensionsBuiltInHeader) {
                        builtIns.forEachIndexed { idx, ext ->
                            ExtensionRow(
                                ext = ext,
                                description = ext.localizedDescription(state.settings.language),
                                allSitesLabel = strings.extensionsAllSites,
                                onToggle = { onToggleExtension(ext.id) },
                                onInspect = { inspectingExtension = ext },
                                onDelete = null
                            )
                            if (idx < builtIns.lastIndex) GroupedSeparator(startPadding = 60.dp)
                        }
                    }
                }

                item {
                    InsetGroupedSection(header = strings.extensionsCustomHeader) {
                        if (customs.isEmpty()) {
                            Text(
                                text = strings.extensionsEmptyCustom,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp)
                            )
                        } else {
                            customs.forEachIndexed { idx, ext ->
                                ExtensionRow(
                                    ext = ext,
                                    description = ext.localizedDescription(state.settings.language),
                                    allSitesLabel = strings.extensionsAllSites,
                                    onToggle = { onToggleExtension(ext.id) },
                                    onInspect = { inspectingExtension = ext },
                                    onDelete = { onDeleteExtension(ext.id) }
                                )
                                if (idx < customs.lastIndex) GroupedSeparator(startPadding = 60.dp)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showInstallOptions) {
        AlertDialog(
            onDismissRequest = { showInstallOptions = false },
            title = { Text(strings.extensionsInstallButton) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = {
                            showInstallOptions = false
                            filePicker.launch(arrayOf("application/javascript", "text/javascript", "text/plain", "*/*"))
                        },
                        modifier = Modifier.fillMaxWidth().testTag("ext_import_file_button")
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(strings.extensionsImportFile)
                    }
                    OutlinedButton(
                        onClick = {
                            showInstallOptions = false
                            showUrlDialog = true
                        },
                        modifier = Modifier.fillMaxWidth().testTag("ext_install_url_button")
                    ) {
                        Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(strings.extensionsInstallFromUrl)
                    }
                    Button(
                        onClick = {
                            showInstallOptions = false
                            showScriptDialog = true
                        },
                        modifier = Modifier.fillMaxWidth().testTag("ext_write_script_button")
                    ) {
                        Icon(Icons.Default.Code, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(strings.extensionsWriteScript)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showInstallOptions = false }) { Text(strings.cancel) }
            }
        )
    }

    if (showUrlDialog) {
        var scriptUrl by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showUrlDialog = false },
            title = { Text(strings.extensionsInstallFromUrl) },
            text = {
                OutlinedTextField(
                    value = scriptUrl,
                    onValueChange = { scriptUrl = it },
                    placeholder = { Text(strings.extensionsUrlHint) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("ext_url_input")
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onInstallFromUrl(scriptUrl)
                        showUrlDialog = false
                    },
                    enabled = scriptUrl.trim().startsWith("http")
                ) {
                    Text(strings.extensionsInstallButton)
                }
            },
            dismissButton = {
                TextButton(onClick = { showUrlDialog = false }) { Text(strings.cancel) }
            }
        )
    }

    if (showScriptDialog) {
        var extName by remember { mutableStateOf("") }
        var extCode by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showScriptDialog = false },
            title = { Text(strings.extensionsWriteScript) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = extName,
                        onValueChange = { extName = it },
                        label = { Text(strings.extensionsNameHint) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("ext_name_input")
                    )
                    OutlinedTextField(
                        value = extCode,
                        onValueChange = { extCode = it },
                        placeholder = { Text(strings.extensionsCodeHint, style = MaterialTheme.typography.bodySmall) },
                        minLines = 5,
                        maxLines = 9,
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.fillMaxWidth().testTag("ext_code_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onInstallFromScript(extName, extCode)
                        showScriptDialog = false
                    },
                    enabled = extCode.isNotBlank(),
                    modifier = Modifier.testTag("ext_save_script_button")
                ) {
                    Text(strings.save)
                }
            },
            dismissButton = {
                TextButton(onClick = { showScriptDialog = false }) { Text(strings.cancel) }
            }
        )
    }

    inspectingExtension?.let { ext ->
        val fullDescription = ext.localizedDescription(state.settings.language)
        AlertDialog(
            onDismissRequest = { inspectingExtension = null },
            title = { Text("${ext.name} v${ext.version}") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (fullDescription.isNotBlank()) {
                        Text(
                            text = fullDescription,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Text(
                        text = "@match: ${ext.matchPatterns.joinToString(", ")}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = ext.script,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { inspectingExtension = null }) { Text(strings.cancel) }
            }
        )
    }
}

@Composable
private fun ExtensionRow(
    ext: BrowserExtension,
    description: String,
    allSitesLabel: String,
    onToggle: () -> Unit,
    onInspect: () -> Unit,
    onDelete: (() -> Unit)?
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onInspect() }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .padding(top = 2.dp)
                .size(34.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(
                    if (ext.enabled) ShieldGreenDark.copy(alpha = 0.16f)
                    else MaterialTheme.colorScheme.surfaceVariant
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Extension,
                contentDescription = null,
                tint = if (ext.enabled) ShieldGreenDark else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(19.dp)
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = ext.name,
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                StatusPill(
                    text = if (ext.matchPatterns == listOf("*://*/*")) allSitesLabel else ext.matchPatterns.first().removePrefix("*://*."),
                    color = MaterialTheme.colorScheme.primary
                )
            }
            if (description.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Row(
            modifier = Modifier.align(Alignment.CenterVertically),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (onDelete != null) {
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Delete extension",
                        tint = ThreatRedDark
                    )
                }
            }
            Switch(
                checked = ext.enabled,
                onCheckedChange = { onToggle() },
                colors = raswaveSwitchColors(),
                modifier = Modifier.testTag("ext_toggle_${ext.id}")
            )
        }
    }
}
