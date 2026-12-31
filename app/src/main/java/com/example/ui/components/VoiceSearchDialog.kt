package com.example.ui.components

import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.core.AppLanguage
import com.example.ui.theme.LocalAppStrings

private enum class VoiceListenState {
    LISTENING,
    ERROR
}

@Composable
fun VoiceSearchDialog(
    language: AppLanguage,
    reduceMotion: Boolean,
    onResult: (String) -> Unit,
    onTypeInstead: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val strings = LocalAppStrings.current

    var listenState by remember { mutableStateOf(VoiceListenState.LISTENING) }
    var partialTranscript by remember { mutableStateOf("") }
    var rmsLevel by remember { mutableFloatStateOf(0f) }
    var retryCounter by remember { mutableIntStateOf(0) }
    var recognizerInstance by remember { mutableStateOf<SpeechRecognizer?>(null) }

    val localeTag = if (language == AppLanguage.INDONESIAN) "id-ID" else "en-US"

    fun buildSpeechIntent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
    }

    DisposableEffect(context, language, retryCounter) {
        listenState = VoiceListenState.LISTENING
        partialTranscript = ""
        rmsLevel = 0f

        var active = true
        val recognizer = runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull()
        recognizerInstance = recognizer
        if (recognizer == null) {
            listenState = VoiceListenState.ERROR
        } else {
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    if (active) listenState = VoiceListenState.LISTENING
                }

                override fun onBeginningOfSpeech() = Unit

                override fun onRmsChanged(rmsdB: Float) {
                    if (!active) return
                    val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                    rmsLevel = normalized
                }

                override fun onBufferReceived(buffer: ByteArray?) = Unit

                override fun onEndOfSpeech() {
                    if (active) rmsLevel = 0f
                }

                override fun onError(error: Int) {
                    if (!active) return
                    rmsLevel = 0f
                    listenState = VoiceListenState.ERROR
                }

                override fun onResults(results: Bundle?) {
                    if (!active) return
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val spoken = matches?.firstOrNull { it.isNotBlank() }?.trim()
                    if (!spoken.isNullOrBlank()) {
                        onResult(spoken)
                    } else {
                        listenState = VoiceListenState.ERROR
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (!active) return
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull { it.isNotBlank() }
                        ?.trim()
                    if (!partial.isNullOrBlank()) {
                        partialTranscript = partial
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            val started = runCatching {
                recognizer.startListening(buildSpeechIntent())
                true
            }.getOrDefault(false)
            if (!started) {
                listenState = VoiceListenState.ERROR
            }
        }

        onDispose {
            active = false
            recognizerInstance = null
            runCatching { recognizer?.cancel() }
            runCatching { recognizer?.destroy() }
        }
    }

    val pulseScale by animateFloatAsState(
        targetValue = if (reduceMotion || listenState != VoiceListenState.LISTENING) {
            1f
        } else {
            1f + (rmsLevel * 0.16f)
        },
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 120),
        label = "voice_mic_pulse"
    )

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 360.dp)
                .testTag("voice_search_dialog")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = strings.voiceSearchLabel,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )

                Spacer(Modifier.height(18.dp))

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(92.dp)
                ) {
                    if (listenState == VoiceListenState.LISTENING) {
                        Box(
                            modifier = Modifier
                                .size(84.dp)
                                .graphicsLayer {
                                    scaleX = pulseScale
                                    scaleY = pulseScale
                                }
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                        )
                    }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(
                                if (listenState == VoiceListenState.LISTENING) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHighest
                                }
                            )
                            .clickable(
                                enabled = listenState == VoiceListenState.ERROR,
                                onClickLabel = strings.voiceSearchRetry
                            ) {
                                retryCounter++
                            }
                            .testTag("voice_search_mic_badge")
                    ) {
                        Icon(
                            imageVector = if (listenState == VoiceListenState.LISTENING) {
                                Icons.Default.Mic
                            } else {
                                Icons.Default.MicOff
                            },
                            contentDescription = strings.voiceSearchLabel,
                            tint = if (listenState == VoiceListenState.LISTENING) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))

                Text(
                    text = when {
                        partialTranscript.isNotBlank() -> partialTranscript
                        listenState == VoiceListenState.LISTENING -> strings.voiceSearchListening
                        else -> strings.voiceSearchNoMatch
                    },
                    style = if (partialTranscript.isNotBlank()) {
                        MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium)
                    } else {
                        MaterialTheme.typography.bodyMedium
                    },
                    color = if (listenState == VoiceListenState.ERROR && partialTranscript.isBlank()) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("voice_search_status_text")
                )

                if (listenState == VoiceListenState.LISTENING && partialTranscript.isBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = strings.voiceSearchPrompt,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }

                Spacer(Modifier.height(20.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("voice_search_cancel_button")
                    ) {
                        Text(strings.cancel)
                    }
                    if (listenState == VoiceListenState.ERROR) {
                        TextButton(
                            onClick = {
                                recognizerInstance?.cancel()
                                onTypeInstead()
                            },
                            modifier = Modifier.testTag("voice_search_type_instead_button")
                        ) {
                            Text(strings.voiceSearchTypeInstead)
                        }
                        Button(
                            onClick = { retryCounter++ },
                            modifier = Modifier.testTag("voice_search_retry_button")
                        ) {
                            Text(strings.voiceSearchRetry)
                        }
                    }
                }
            }
        }
    }
}
