package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.AppLanguage
import com.example.core.PageTranslator
import com.example.core.ReaderTheme
import com.example.core.TabItem
import com.example.core.TabTranslationState
import com.example.core.TranslateEngineSource
import com.example.core.TranslateStage
import com.example.core.TranslateStatus
import com.example.ui.theme.LocalAppStrings

@Composable
internal fun SuspendedTabRecoveryPanel(
    tab: TabItem,
    onContinue: () -> Unit,
    onReload: () -> Unit
) {
    val strings = LocalAppStrings.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.widthIn(max = 380.dp)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Memory,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(32.dp)
                )
                Text(strings.tabPaused, style = MaterialTheme.typography.headlineSmall)
                Text(
                    text = tab.host.ifBlank { tab.url },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = strings.tabPausedSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = onContinue,
                        modifier = Modifier.testTag("resume_tab_button")
                    ) {
                        Text(strings.continueLabel)
                    }
                    OutlinedButton(
                        onClick = onReload,
                        modifier = Modifier.testTag("reload_suspended_tab_button")
                    ) {
                        Text(strings.reload)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ChromeTranslateBar(
    translation: TabTranslationState,
    appLanguage: AppLanguage,
    onOpenLanguagePicker: () -> Unit,
    onUndo: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val strings = LocalAppStrings.current
    val targetLabel = PageTranslator.languageDisplayName(translation.targetLangCode, appLanguage)
    val detectedLabel = translation.detectedSourceCode
        ?.takeIf { it.isNotBlank() && it != "auto" }
        ?.let { PageTranslator.languageDisplayName(it, appLanguage) }

    val primaryText = when (translation.stage) {
        TranslateStage.PREPARING -> strings.translatePreparingLabel
        TranslateStage.DETECTING_LANGUAGE -> strings.translateDetectingLabel
        TranslateStage.TRANSLATING -> {
            if (translation.totalItems > 0) {
                "${strings.translatingTo} $targetLabel (${translation.completedItems}/${translation.totalItems})"
            } else {
                "${strings.translatingTo} $targetLabel..."
            }
        }
        TranslateStage.APPLYING -> strings.translateApplyingLabel
        TranslateStage.CANCELLED -> strings.translateCancelledLabel
        TranslateStage.ERROR -> translation.errorMessage ?: strings.translateErrorGenericLabel
        TranslateStage.TRANSLATED -> "${strings.pageTranslatedTo} $targetLabel"
        TranslateStage.IDLE -> "${strings.pageTranslatedTo} $targetLabel"
    }

    val secondaryText: String? = when {
        translation.stage == TranslateStage.TRANSLATED && translation.inaccessibleIframeCount > 0 ->
            String.format(strings.translatePartialIframesFormat, translation.inaccessibleIframeCount)
        translation.stage == TranslateStage.TRANSLATED && translation.truncated ->
            strings.translatePartialTruncatedLabel
        translation.stage == TranslateStage.TRANSLATED && detectedLabel != null -> {
            val engineTag = when (translation.engineSource) {
                TranslateEngineSource.ONLINE_GOOGLE -> strings.translateEngineGoogleBadge
                TranslateEngineSource.ONLINE_BACKUP -> strings.translateEngineBackupBadge
                TranslateEngineSource.CACHE_ONLY -> strings.translateEngineCacheBadge
                TranslateEngineSource.NONE -> null
            }
            if (engineTag != null) "$detectedLabel ${strings.translateToConnector} $targetLabel · $engineTag"
            else "$detectedLabel ${strings.translateToConnector} $targetLabel"
        }
        else -> null
    }

    val isWorking = translation.isActiveWork
    val showProgress = isWorking && translation.progressPct > 0

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 620.dp)
            .shadow(
                elevation = 8.dp,
                shape = RoundedCornerShape(20.dp),
                ambientColor = Color.Black.copy(alpha = 0.14f),
                spotColor = Color.Black.copy(alpha = 0.16f)
            )
            .testTag("chrome_translate_bar"),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (translation.status == TranslateStatus.ERROR) {
                                MaterialTheme.colorScheme.errorContainer
                            } else {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (isWorking) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Translate,
                            contentDescription = null,
                            tint = if (translation.status == TranslateStatus.ERROR) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Spacer(Modifier.width(10.dp))

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClick = onOpenLanguagePicker)
                        .padding(vertical = 4.dp)
                ) {
                    Text(
                        text = primaryText,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = if (translation.status == TranslateStatus.ERROR) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!secondaryText.isNullOrBlank()) {
                        Text(
                            text = secondaryText,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (translation.isPartial) {
                                MaterialTheme.colorScheme.tertiary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                when {
                    isWorking -> {
                        TextButton(
                            onClick = onCancel,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("translate_cancel_button")
                        ) {
                            Text(
                                text = strings.cancelLabel,
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                    translation.status == TranslateStatus.TRANSLATED -> {
                        TextButton(
                            onClick = onUndo,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("translate_undo_button")
                        ) {
                            Text(
                                text = strings.undoLabel,
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                    translation.status == TranslateStatus.ERROR || translation.stage == TranslateStage.CANCELLED -> {
                        TextButton(
                            onClick = onRetry,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("translate_retry_button")
                        ) {
                            Text(
                                text = strings.retryLabel,
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }

                IconButton(
                    onClick = onOpenLanguagePicker,
                    modifier = Modifier.testTag("translate_language_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = strings.translateLanguageTitle,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }

                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("translate_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = strings.cancelLabel,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            if (showProgress) {
                LinearProgressIndicator(
                    progress = { (translation.progressPct / 100f).coerceIn(0.05f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.5.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            } else if (isWorking) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.5.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TranslateLanguageSheet(
    translation: TabTranslationState,
    appLanguage: AppLanguage,
    rememberTargetLang: Boolean = true,
    onSelectTargetLanguage: (String) -> Unit,
    onCancel: () -> Unit = {},
    onToggleRememberTarget: (Boolean) -> Unit = {},
    onUndo: () -> Unit,
    onDismiss: () -> Unit
) {
    val strings = LocalAppStrings.current
    val detectedLabel = translation.detectedSourceCode
        ?.takeIf { it.isNotBlank() }
        ?.let { PageTranslator.languageDisplayName(it, appLanguage) }
        ?: PageTranslator.languageDisplayName(translation.sourceLangCode, appLanguage)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp)
                .testTag("translate_language_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = strings.translateLanguageTitle,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
                    )
                    Text(
                        text = "${strings.sourceLanguageLabel}: $detectedLabel",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (translation.isActiveWork) {
                    TextButton(
                        onClick = onCancel,
                        modifier = Modifier.testTag("sheet_translate_cancel_button")
                    ) {
                        Text(strings.cancelLabel, color = MaterialTheme.colorScheme.error)
                    }
                } else if (translation.status == TranslateStatus.TRANSLATED) {
                    TextButton(
                        onClick = {
                            onUndo()
                            onDismiss()
                        },
                        modifier = Modifier.testTag("sheet_show_original_button")
                    ) {
                        Text(strings.undoLabel)
                    }
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
            ) {
                items(PageTranslator.supportedTargetLanguages, key = { it.code }) { option ->
                    val isSelected = option.code.equals(translation.targetLangCode, ignoreCase = true)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onSelectTargetLanguage(option.code)
                                onDismiss()
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp)
                            .testTag("translate_lang_${option.code}"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = option.displayName(appLanguage),
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                ),
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = option.nativeName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = strings.selected,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                    .clickable { onToggleRememberTarget(!rememberTargetLang) }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.rememberTargetLanguageLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = rememberTargetLang,
                    onCheckedChange = onToggleRememberTarget,
                    modifier = Modifier.testTag("translate_remember_lang_switch")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        onSelectTargetLanguage(translation.targetLangCode)
                        onDismiss()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("sheet_translate_now_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (translation.status == TranslateStatus.TRANSLATED) strings.translateAgainLabel else strings.translateNowLabel,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
internal fun ReaderControlBar(
    currentTheme: ReaderTheme,
    fontSizeSp: Int,
    onSelectTheme: (ReaderTheme) -> Unit,
    onAdjustFontSize: (Int) -> Unit,
    onExitReaderMode: () -> Unit
) {
    val strings = LocalAppStrings.current
    val clampedFont = fontSizeSp.coerceIn(14, 28)
    val themeOptions = listOf(
        Triple(ReaderTheme.LIGHT, Color(0xFFFBFBFD), strings.readerThemeLight),
        Triple(ReaderTheme.SEPIA, Color(0xFFF4ECD8), strings.readerThemeSepia),
        Triple(ReaderTheme.DARK, Color(0xFF171B22), strings.readerThemeDark)
    )
    val currentThemeLabel = when (currentTheme) {
        ReaderTheme.LIGHT -> strings.readerThemeLight
        ReaderTheme.SEPIA -> strings.readerThemeSepia
        ReaderTheme.DARK -> strings.readerThemeDark
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 620.dp)
            .shadow(
                elevation = 8.dp,
                shape = RoundedCornerShape(24.dp),
                ambientColor = Color.Black.copy(alpha = 0.14f),
                spotColor = Color.Black.copy(alpha = 0.16f)
            )
            .testTag("reader_control_bar"),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val useTwoRows = maxWidth < 388.dp

            val swatchesRow: @Composable () -> Unit = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    themeOptions.forEach { (theme, swatchColor, label) ->
                        val selected = currentTheme == theme
                        Box(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clip(CircleShape)
                                .clickable { onSelectTheme(theme) }
                                .semantics { contentDescription = label }
                                .testTag("reader_theme_${theme.name.lowercase()}"),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(swatchColor)
                                    .border(
                                        width = if (selected) 2.5.dp else 1.dp,
                                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                        shape = CircleShape
                                    )
                            )
                        }
                    }
                }
            }

            val fontStepperRow: @Composable () -> Unit = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = { onAdjustFontSize(-2) },
                        enabled = clampedFont > 14,
                        modifier = Modifier.testTag("reader_font_dec_button")
                    ) {
                        Text(
                            text = "A-",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = if (clampedFont > 14) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                    ) {
                        Text(
                            text = "${clampedFont}sp",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                    IconButton(
                        onClick = { onAdjustFontSize(2) },
                        enabled = clampedFont < 28,
                        modifier = Modifier.testTag("reader_font_inc_button")
                    ) {
                        Text(
                            text = "A+",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = if (clampedFont < 28) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            val exitButton: @Composable () -> Unit = {
                TextButton(
                    onClick = onExitReaderMode,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("reader_exit_button")
                ) {
                    Text(
                        text = strings.readerExitShort,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            if (useTwoRows) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        swatchesRow()
                        Spacer(Modifier.weight(1f))
                        exitButton()
                    }
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                        modifier = Modifier.padding(horizontal = 6.dp)
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = currentThemeLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false
                        )
                        fontStepperRow()
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    swatchesRow()
                    fontStepperRow()
                    exitButton()
                }
            }
        }
    }
}
