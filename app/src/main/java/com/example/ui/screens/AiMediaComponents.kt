package com.example.ui.screens

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.AppLanguage
import com.example.core.ai.AiImageAttachment
import com.example.core.ai.AiMediaHelper
import com.example.ui.theme.LocalAppStrings
import java.util.Locale

class AiSpeechController(
    private val context: Context,
    private val onSpeakingChanged: (Long?) -> Unit,
    private val onSpeechError: () -> Unit = {}
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var ready = false
    private var initFailed = false
    private var tts: TextToSpeech? = null
    private var currentMessageId: Long? = null
    private var pendingSpeak: Triple<Long, String, AppLanguage>? = null

    init {
        tts = runCatching {
            TextToSpeech(context.applicationContext) { status ->
                mainHandler.post {
                    if (status == TextToSpeech.SUCCESS) {
                        ready = true
                        initFailed = false
                        val pending = pendingSpeak
                        pendingSpeak = null
                        val engine = tts
                        if (pending != null && engine != null) {
                            speakInternal(engine, pending.first, pending.second, pending.third)
                        }
                    } else {
                        ready = false
                        initFailed = true
                        val hadPending = pendingSpeak != null
                        pendingSpeak = null
                        currentMessageId = null
                        onSpeakingChanged(null)
                        if (hadPending) onSpeechError()
                    }
                }
            }.apply {
                setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        mainHandler.post {
                            currentMessageId = null
                            onSpeakingChanged(null)
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        mainHandler.post {
                            currentMessageId = null
                            onSpeakingChanged(null)
                            onSpeechError()
                        }
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        mainHandler.post {
                            currentMessageId = null
                            onSpeakingChanged(null)
                            onSpeechError()
                        }
                    }
                })
            }
        }.getOrNull()
        if (tts == null) {
            initFailed = true
        }
    }

    fun toggleSpeak(messageId: Long, rawText: String, language: AppLanguage) {
        if (currentMessageId == messageId) {
            stop()
            return
        }
        val cleanText = AiMediaHelper.stripMarkdownForSpeech(rawText)
        if (cleanText.isBlank()) return
        val engine = tts
        if (engine == null || initFailed) {
            onSpeechError()
            return
        }
        if (!ready) {
            pendingSpeak = Triple(messageId, cleanText, language)
            return
        }
        speakInternal(engine, messageId, cleanText, language)
    }

    private fun speakInternal(
        engine: TextToSpeech,
        messageId: Long,
        cleanText: String,
        language: AppLanguage
    ) {
        val targetLocale = if (language == AppLanguage.INDONESIAN) {
            Locale("id", "ID")
        } else {
            Locale.US
        }
        runCatching {
            val langResult = engine.isLanguageAvailable(targetLocale)
            if (langResult >= TextToSpeech.LANG_AVAILABLE) {
                engine.language = targetLocale
            }
        }
        currentMessageId = messageId
        onSpeakingChanged(messageId)
        val result = runCatching {
            engine.speak(cleanText.take(3_900), TextToSpeech.QUEUE_FLUSH, null, "ai_msg_$messageId")
        }.getOrDefault(TextToSpeech.ERROR)
        if (result == TextToSpeech.ERROR) {
            currentMessageId = null
            onSpeakingChanged(null)
            onSpeechError()
        }
    }

    fun stop() {
        pendingSpeak = null
        runCatching { tts?.stop() }
        currentMessageId = null
        onSpeakingChanged(null)
    }

    fun release() {
        stop()
        runCatching { tts?.shutdown() }
        tts = null
    }
}

@Composable
fun rememberAiSpeechController(
    onSpeechError: () -> Unit = {}
): Pair<AiSpeechController, Long?> {
    val context = LocalContext.current
    var speakingMessageId by remember { mutableStateOf<Long?>(null) }
    val controller = remember(context) {
        AiSpeechController(
            context = context,
            onSpeakingChanged = { id -> speakingMessageId = id },
            onSpeechError = onSpeechError
        )
    }
    DisposableEffect(controller) {
        onDispose { controller.release() }
    }
    return controller to speakingMessageId
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiAttachmentBottomSheet(
    onDismiss: () -> Unit,
    onPickImages: () -> Unit,
    onTakePhoto: () -> Unit
) {
    val strings = LocalAppStrings.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp)
                .padding(top = 8.dp, bottom = 36.dp)
                .testTag("ai_attachment_sheet"),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            AiAttachmentTile(
                label = strings.aiAttachImages,
                icon = Icons.Default.Image,
                testTag = "ai_attach_images_button",
                onClick = onPickImages
            )
            AiAttachmentTile(
                label = strings.aiAttachCamera,
                icon = Icons.Default.PhotoCamera,
                testTag = "ai_attach_camera_button",
                onClick = onTakePhoto
            )
        }
    }
}

@Composable
private fun AiAttachmentTile(
    label: String,
    icon: ImageVector,
    testTag: String,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag(testTag)
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
            modifier = Modifier.size(60.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(26.dp)
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
fun AiAttachedImagePreview(
    attachment: AiImageAttachment,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val sizeKb = (attachment.sizeBytes / 1024L).coerceAtLeast(1L)
    val sizeLabel = if (sizeKb >= 1024L) {
        String.format(Locale.US, "%.1f MB", sizeKb / 1024.0)
    } else {
        "$sizeKb KB"
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
            .padding(bottom = 8.dp)
            .testTag("ai_attached_image_preview")
    ) {
        Row(
            modifier = Modifier
                .padding(start = 8.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Image(
                bitmap = attachment.bitmap.asImageBitmap(),
                contentDescription = attachment.label,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(10.dp))
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.width(150.dp)) {
                Text(
                    text = attachment.label,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = sizeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            IconButton(
                onClick = onRemove,
                modifier = Modifier.testTag("ai_remove_image_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = strings.aiRemoveImageDesc,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
