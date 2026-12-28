package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.BuildConfig
import com.example.core.AppUpdateUiState
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.ShieldGreenDark

@Composable
fun GithubReleaseUpdateDialog(
    updateState: AppUpdateUiState,
    onUpdate: () -> Unit,
    onInstallReady: () -> Unit,
    onOpenInBrowser: () -> Unit,
    onRetryCheck: () -> Unit,
    onLater: () -> Unit
) {
    val strings = LocalAppStrings.current
    val release = updateState.release
    val hasReadyApk = !updateState.readyApkPath.isNullOrBlank()
    val hasDownloadUrl = release?.apkDownloadUrl?.isNotBlank() == true

    Dialog(onDismissRequest = onLater) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))
                .testTag("github_release_update_dialog"),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.SystemUpdate,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        val cleanTag = release?.tagName?.trim()?.removePrefix("v")?.removePrefix("V").orEmpty()
                        Text(
                            text = when {
                                release != null && cleanTag.isNotBlank() ->
                                    String.format(strings.versionAvailableFormat, cleanTag)
                                release != null -> release.name.ifBlank { strings.updateAvailableTitle }
                                else -> strings.appUpdatesTitle
                            },
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (release != null) {
                                "v${BuildConfig.VERSION_NAME} → ${release.tagName}"
                            } else {
                                "${strings.currentVersionLabel}: v${BuildConfig.VERSION_NAME}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (release != null) ShieldGreenDark else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                val formattedChangelog = remember(release?.body) {
                    release?.body.orEmpty()
                        .replace("\r\n", "\n")
                        .replace('\r', '\n')
                        .trim()
                }
                AnimatedVisibility(
                    visible = release != null && formattedChangelog.isNotBlank(),
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 180.dp)
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = formattedChangelog,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                if (release != null && formattedChangelog.isBlank()) {
                    Text(
                        text = strings.updatePopupSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                AnimatedVisibility(
                    visible = updateState.checking || updateState.downloading,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (updateState.downloading && updateState.downloadProgress > 0) {
                            LinearProgressIndicator(
                                progress = { updateState.downloadProgress / 100f },
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp))
                            )
                            Text(
                                text = "${strings.downloadingUpdatesLabel} ${updateState.downloadProgress}%",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp))
                            )
                            if (updateState.checking) {
                                Text(
                                    text = strings.checkingUpdatesLabel,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else if (updateState.downloading) {
                                Text(
                                    text = "${strings.downloadingUpdatesLabel} 0%",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                updateState.statusMessage?.let { msg ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = ShieldGreenDark.copy(alpha = 0.12f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = ShieldGreenDark,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                        )
                    }
                }

                updateState.errorMessage?.let { err ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                        )
                    }
                }

                if (updateState.errorMessage != null && hasDownloadUrl && !updateState.downloading) {
                    OutlinedButton(
                        onClick = onOpenInBrowser,
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("github_update_browser_button")
                    ) {
                        Text(strings.openInBrowserLabel)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onLater,
                        modifier = Modifier.testTag("github_update_later_button")
                    ) {
                        Text(strings.laterButton)
                    }
                    Spacer(Modifier.width(8.dp))
                    when {
                        hasReadyApk -> Button(
                            onClick = onInstallReady,
                            enabled = !updateState.downloading,
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.testTag("update_install_ready_button")
                        ) {
                            Text(strings.updateInstallReadyButton)
                        }
                        release != null -> Button(
                            onClick = onUpdate,
                            enabled = hasDownloadUrl && !updateState.downloading && !updateState.checking,
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.testTag("github_update_now_button")
                        ) {
                            Text(strings.updateNowButton)
                        }
                        !updateState.checking -> Button(
                            onClick = onRetryCheck,
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.testTag("github_update_retry_button")
                        ) {
                            Text(strings.retryLabel)
                        }
                    }
                }
            }
        }
    }
}
