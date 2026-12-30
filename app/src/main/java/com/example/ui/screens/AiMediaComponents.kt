package com.example.ui.screens

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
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
import com.example.core.ai.GeminiAiClient
import com.example.core.ai.ensureFirebaseInitialized
import com.example.core.ai.forceRefreshAppCheckToken
import com.example.ui.theme.LocalAppStrings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private const val TAG = "AiSpeechController"

data class AiSpeechUiState(
    val speakingMessageId: Long? = null,
    val loadingMessageId: Long? = null
)

private data class ParsedPcmWav(
    val sampleRateHz: Int,
    val channelCount: Int,
    val bitsPerSample: Int,
    val pcmStartOffset: Int,
    val pcmByteLength: Int
)

/**
 * Hybrid Text-to-Speech controller:
 * 1) Uses local Android TextToSpeech (default engine or installed fallback engine such as Google TTS)
 *    for instant zero-quota playback when available.
 * 2) When the device lacks a functioning TTS engine (common on OEM ROMs), seamlessly synthesizes
 *    natural speech via Firebase AI Logic Gemini TTS (`gemini-3.8-flash-lite-tts`) and plays it
 *    through AudioTrack.
 */
class AiSpeechController(
    private val context: Context,
    private val onStateChanged: (AiSpeechUiState) -> Unit,
    private val onSpeechError: (String?) -> Unit = {}
) {
    private val appCtx = context.applicationContext ?: context
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var ready = false
    private var initFailed = false
    private var triedAltEngine = false
    private var tts: TextToSpeech? = null
    private var activeTrack: AudioTrack? = null
    private var cloudJob: Job? = null

    private var currentMessageId: Long? = null
    private var currentLanguage: AppLanguage = AppLanguage.ENGLISH
    private var currentText: String = ""
    private var pendingSpeak: Triple<Long, String, AppLanguage>? = null

    init {
        initLocalTts(enginePackage = null)
    }

    private fun initLocalTts(enginePackage: String?) {
        runCatching { tts?.shutdown() }
        ready = false
        tts = runCatching {
            val listener = TextToSpeech.OnInitListener { status ->
                mainHandler.post {
                    if (status == TextToSpeech.SUCCESS) {
                        ready = true
                        initFailed = false
                        val pending = pendingSpeak
                        pendingSpeak = null
                        val engine = tts
                        if (pending != null && engine != null) {
                            speakWithLocalOrCloud(engine, pending.first, pending.second, pending.third)
                        }
                    } else {
                        handleLocalEngineFailure()
                    }
                }
            }
            val instance = if (enginePackage.isNullOrBlank()) {
                TextToSpeech(appCtx, listener)
            } else {
                TextToSpeech(appCtx, listener, enginePackage)
            }
            instance.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}

                override fun onDone(utteranceId: String?) {
                    mainHandler.post {
                        if (cloudJob?.isActive != true) {
                            currentMessageId = null
                            onStateChanged(AiSpeechUiState())
                        }
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    mainHandler.post { fallbackActiveMessageToCloudTts() }
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    mainHandler.post { fallbackActiveMessageToCloudTts() }
                }
            })
            instance
        }.getOrNull()

        if (tts == null) {
            initFailed = true
        }
    }

    private fun handleLocalEngineFailure() {
        val currentEngine = tts
        if (!triedAltEngine && currentEngine != null) {
            triedAltEngine = true
            val altPkg = runCatching {
                currentEngine.engines
                    .firstOrNull { !it.name.isNullOrBlank() && it.name != currentEngine.defaultEngine }
                    ?.name
            }.getOrNull()
            if (!altPkg.isNullOrBlank()) {
                Log.w(TAG, "Primary local TTS failed; probing alternate engine $altPkg")
                initLocalTts(altPkg)
                return
            }
        }
        ready = false
        initFailed = true
        val pending = pendingSpeak
        pendingSpeak = null
        if (pending != null) {
            speakWithCloudTts(pending.first, pending.second, pending.third)
        }
    }

    private fun fallbackActiveMessageToCloudTts() {
        val msgId = currentMessageId
        val text = currentText
        val lang = currentLanguage
        if (msgId != null && text.isNotBlank() && cloudJob?.isActive != true) {
            Log.w(TAG, "Local TTS utterance failed; switching to Gemini AI TTS")
            initFailed = true
            speakWithCloudTts(msgId, text, lang)
        } else {
            currentMessageId = null
            onStateChanged(AiSpeechUiState())
        }
    }

    fun toggleSpeak(messageId: Long, rawText: String, language: AppLanguage) {
        if (currentMessageId == messageId) {
            stop()
            return
        }
        stop()
        val cleanText = AiMediaHelper.stripMarkdownForSpeech(rawText)
        if (cleanText.isBlank()) return

        currentMessageId = messageId
        currentText = cleanText
        currentLanguage = language

        val engine = tts
        if (engine == null || initFailed) {
            speakWithCloudTts(messageId, cleanText, language)
            return
        }
        if (!ready) {
            pendingSpeak = Triple(messageId, cleanText, language)
            onStateChanged(AiSpeechUiState(loadingMessageId = messageId))
            return
        }
        speakWithLocalOrCloud(engine, messageId, cleanText, language)
    }

    private fun speakWithLocalOrCloud(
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
        val langOk = runCatching {
            val avail = engine.isLanguageAvailable(targetLocale)
            if (avail >= TextToSpeech.LANG_AVAILABLE) {
                engine.language = targetLocale
                true
            } else {
                false
            }
        }.getOrDefault(false)

        if (!langOk) {
            Log.w(TAG, "Device TTS does not support $targetLocale; using Gemini AI TTS")
            speakWithCloudTts(messageId, cleanText, language)
            return
        }

        currentMessageId = messageId
        onStateChanged(AiSpeechUiState(speakingMessageId = messageId))
        val result = runCatching {
            engine.speak(cleanText.take(3_900), TextToSpeech.QUEUE_FLUSH, null, "ai_msg_$messageId")
        }.getOrDefault(TextToSpeech.ERROR)
        if (result == TextToSpeech.ERROR) {
            Log.w(TAG, "Local TTS speak() returned ERROR; falling back to Gemini AI TTS")
            speakWithCloudTts(messageId, cleanText, language)
        }
    }

    private fun speakWithCloudTts(
        messageId: Long,
        cleanText: String,
        language: AppLanguage
    ) {
        cloudJob?.cancel()
        stopActiveTrack()
        currentMessageId = messageId
        onStateChanged(AiSpeechUiState(loadingMessageId = messageId))

        cloudJob = scope.launch {
            try {
                if (!ensureFirebaseInitialized(appCtx)) {
                    throw IllegalStateException("Firebase not initialized")
                }
                val wavBytes = GeminiAiClient.synthesizeSpeech(
                    text = cleanText,
                    language = language,
                    onAppCheckRefresh = { forceRefreshAppCheckToken(appCtx) }
                )
                if (wavBytes.isEmpty()) {
                    throw IllegalStateException("Empty Gemini TTS audio")
                }
                if (currentMessageId != messageId) return@launch
                onStateChanged(AiSpeechUiState(speakingMessageId = messageId))
                playWavOrPcmAudio(wavBytes)
                if (currentMessageId == messageId) {
                    currentMessageId = null
                    onStateChanged(AiSpeechUiState())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Gemini AI TTS failed", e)
                if (currentMessageId == messageId) {
                    currentMessageId = null
                    onStateChanged(AiSpeechUiState())
                }
                val detail = if (GeminiAiClient.isNetworkFailure(e)) {
                    if (language == AppLanguage.INDONESIAN) {
                        "Suara AI membutuhkan koneksi internet saat mesin TTS perangkat tidak tersedia."
                    } else {
                        "AI voice requires internet access when device TTS is unavailable."
                    }
                } else {
                    null
                }
                onSpeechError(detail)
            }
        }
    }

    private suspend fun playWavOrPcmAudio(bytes: ByteArray) = withContext(Dispatchers.IO) {
        val wav = parseWavOrDefaultPcm(bytes)
        val encoding = if (wav.bitsPerSample == 8) {
            AudioFormat.ENCODING_PCM_8BIT
        } else {
            AudioFormat.ENCODING_PCM_16BIT
        }
        val channelMask = if (wav.channelCount >= 2) {
            AudioFormat.CHANNEL_OUT_STEREO
        } else {
            AudioFormat.CHANNEL_OUT_MONO
        }
        val minBuf = AudioTrack.getMinBufferSize(wav.sampleRateHz, channelMask, encoding)
            .coerceAtLeast(4096)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(encoding)
                    .setSampleRate(wav.sampleRateHz)
                    .setChannelMask(channelMask)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(minBuf)
            .build()

        synchronized(this@AiSpeechController) {
            activeTrack = track
        }

        try {
            track.play()
            var offset = wav.pcmStartOffset
            val end = (wav.pcmStartOffset + wav.pcmByteLength).coerceAtMost(bytes.size)
            val chunkSize = minBuf
            while (offset < end) {
                val len = (end - offset).coerceAtMost(chunkSize)
                val written = track.write(bytes, offset, len, AudioTrack.WRITE_BLOCKING)
                if (written <= 0) break
                offset += written
            }
            // Allow buffered tail audio to drain cleanly
            val bytesPerSecond = wav.sampleRateHz * wav.channelCount * (wav.bitsPerSample / 8).coerceAtLeast(1)
            val tailMs = ((minBuf.toLong() * 1000L) / bytesPerSecond.coerceAtLeast(1)).coerceIn(80L, 450L)
            kotlinx.coroutines.delay(tailMs)
        } finally {
            synchronized(this@AiSpeechController) {
                if (activeTrack === track) activeTrack = null
            }
            runCatching { track.pause() }
            runCatching { track.flush() }
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }

    private fun parseWavOrDefaultPcm(bytes: ByteArray): ParsedPcmWav {
        if (bytes.size >= 44 &&
            bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'A'.code.toByte() &&
            bytes[10] == 'V'.code.toByte() &&
            bytes[11] == 'E'.code.toByte()
        ) {
            var sampleRate = 24_000
            var channels = 1
            var bits = 16
            var dataOffset = 44
            var dataLen = (bytes.size - 44).coerceAtLeast(0)

            var pos = 12
            while (pos + 8 <= bytes.size) {
                val id = String(bytes, pos, 4, Charsets.US_ASCII)
                val chunkSize = leInt32(bytes, pos + 4)
                val bodyPos = pos + 8
                if (id == "fmt " && bodyPos + 16 <= bytes.size) {
                    channels = leUInt16(bytes, bodyPos + 2).coerceIn(1, 2)
                    sampleRate = leInt32(bytes, bodyPos + 4).coerceIn(8_000, 96_000)
                    bits = leUInt16(bytes, bodyPos + 14).takeIf { it == 8 || it == 16 } ?: 16
                } else if (id == "data") {
                    dataOffset = bodyPos
                    dataLen = if (chunkSize > 0) chunkSize.coerceAtMost(bytes.size - bodyPos) else (bytes.size - bodyPos)
                    break
                }
                val step = 8 + chunkSize.coerceAtLeast(0) + (chunkSize and 1)
                if (step <= 8) break
                pos += step
            }
            return ParsedPcmWav(sampleRate, channels, bits, dataOffset, dataLen)
        }
        return ParsedPcmWav(
            sampleRateHz = 24_000,
            channelCount = 1,
            bitsPerSample = 16,
            pcmStartOffset = 0,
            pcmByteLength = bytes.size
        )
    }

    private fun leUInt16(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun leInt32(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or
            ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or
            ((b[off + 3].toInt() and 0xFF) shl 24)

    private fun stopActiveTrack() {
        val track = synchronized(this) {
            activeTrack.also { activeTrack = null }
        }
        if (track != null) {
            runCatching { track.pause() }
            runCatching { track.flush() }
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }

    fun stop() {
        pendingSpeak = null
        cloudJob?.cancel()
        cloudJob = null
        stopActiveTrack()
        runCatching { tts?.stop() }
        currentMessageId = null
        currentText = ""
        onStateChanged(AiSpeechUiState())
    }

    fun release() {
        stop()
        scope.cancel()
        runCatching { tts?.shutdown() }
        tts = null
    }
}

@Composable
fun rememberAiSpeechController(
    onSpeechError: (String?) -> Unit = {}
): Pair<AiSpeechController, AiSpeechUiState> {
    val context = LocalContext.current
    var speechState by remember { mutableStateOf(AiSpeechUiState()) }
    val controller = remember(context) {
        AiSpeechController(
            context = context,
            onStateChanged = { st -> speechState = st },
            onSpeechError = onSpeechError
        )
    }
    DisposableEffect(controller) {
        onDispose { controller.release() }
    }
    return controller to speechState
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
