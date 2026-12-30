package com.example.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddComment
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.DataUsage
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Summarize
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.AiConversationEntity
import com.example.core.AppLanguage
import com.example.core.BrowserSettings
import com.example.core.TabItem
import com.example.core.ai.AiChatMessage
import com.example.core.ai.AiGenerationStatus
import com.example.core.ai.AiImageAttachment
import com.example.core.ai.AiImagePrepareResult
import com.example.core.ai.AiMediaHelper
import com.example.core.ai.AiMode
import com.example.core.ai.AiModeUiState
import com.example.core.ai.AiQuotaSnapshot
import com.example.core.ai.AiServerQuotaStatus
import com.example.core.ai.AiSource
import com.example.core.ai.AiVoiceRecorderHelper
import com.example.core.ai.GeminiAiClient
import com.example.core.ai.GeminiModelOption
import com.example.core.ai.GroundingStatus
import com.example.core.ai.PendingAiPageConsent
import com.example.core.ai.ensureFirebaseInitialized
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import com.example.ui.components.formatTimeShort
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.PrivateAccentDark
import com.example.ui.theme.ShieldGreenDark
import com.example.ui.theme.ThreatRedDark
import com.example.ui.theme.WarnAmberDark

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiModeScreen(
    aiState: AiModeUiState,
    conversations: List<AiConversationEntity>,
    activeTab: TabItem,
    allTabs: List<TabItem>,
    settings: BrowserSettings,
    onBack: () -> Unit,
    onSubmitPrompt: (String) -> Unit,
    onRequestPageAssistant: (AiMode, String) -> Unit,
    onRequestCompareTabs: (List<TabItem>) -> Unit,
    onStopGeneration: () -> Unit,
    onNewChat: () -> Unit,
    onOpenHistorySheet: () -> Unit,
    onDismissHistorySheet: () -> Unit,
    onOpenComparePicker: () -> Unit,
    onDismissComparePicker: () -> Unit,
    onOpenConversation: (Long) -> Unit,
    onDeleteConversation: (Long) -> Unit,
    onClearAllHistory: () -> Unit,
    onApproveConsent: () -> Unit,
    onDismissConsent: () -> Unit,
    onDismissStatusNote: () -> Unit,
    onOpenSourceUrl: (String) -> Unit,
    onOpenQuotaSheet: () -> Unit = {},
    onDismissQuotaSheet: () -> Unit = {},
    onResetLocalUsage: () -> Unit = {},
    onRefreshQuota: () -> Unit = {},
    onOpenAttachmentSheet: () -> Unit = {},
    onDismissAttachmentSheet: () -> Unit = {},
    onImageSelected: (AiImageAttachment?) -> Unit = {},
    onClearAttachedImage: () -> Unit = {},
    onShowStatusNote: (String) -> Unit = {},
    onRetryLastError: () -> Unit = {}
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    val uiScope = rememberCoroutineScope()
    var promptInput by remember { mutableStateOf("") }
    var showClearHistoryConfirm by remember { mutableStateOf(false) }
    var isPreparingImage by remember { mutableStateOf(false) }
    var isRecordingVoice by remember { mutableStateOf(false) }
    var isTranscribingVoice by remember { mutableStateOf(false) }
    var recordingSeconds by remember { mutableIntStateOf(0) }
    var pendingCameraUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingCameraFilePath by rememberSaveable { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val voiceRecorder = remember { AiVoiceRecorderHelper() }
    val (speechController, speechUiState) = rememberAiSpeechController(
        onSpeechError = { detail -> onShowStatusNote(detail ?: strings.aiTtsNotAvailable) }
    )
    DisposableEffect(voiceRecorder) {
        onDispose { voiceRecorder.cancelAndCleanup() }
    }

    val isIndonesian = settings.language == AppLanguage.INDONESIAN
    val selectedModel = remember(settings.aiModelId) {
        GeminiModelOption.fromModelId(settings.aiModelId)
    }
    val comparableTabs = remember(allTabs) {
        allTabs.filter { !it.isHome && !it.isPrivate && it.url.isNotBlank() }
    }

    val handleImagePrepareResult: (AiImagePrepareResult) -> Unit = { result ->
        isPreparingImage = false
        when (result) {
            is AiImagePrepareResult.Success -> onImageSelected(result.attachment)
            AiImagePrepareResult.TooLarge -> onShowStatusNote(strings.aiImageTooLarge)
            AiImagePrepareResult.UnsupportedType -> onShowStatusNote(strings.aiImageUnsupported)
            is AiImagePrepareResult.Failed -> {
                val msg = if (result.detail.isNotBlank()) {
                    "${strings.aiImageLoadFailed} (${result.detail})"
                } else {
                    strings.aiImageLoadFailed
                }
                onShowStatusNote(msg)
            }
        }
    }

    val handlePickedImageUri: (Uri) -> Unit = { uri ->
        isPreparingImage = true
        uiScope.launch {
            val result = AiMediaHelper.decodeAndCompressImage(
                context = context,
                uri = uri,
                fallbackLabel = if (isIndonesian) "Foto" else "Photo"
            )
            handleImagePrepareResult(result)
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            handlePickedImageUri(uri)
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { activityResult ->
        val filePath = pendingCameraFilePath
        val uri = pendingCameraUriString?.let { runCatching { Uri.parse(it) }.getOrNull() }
        pendingCameraFilePath = null
        pendingCameraUriString = null
        AiMediaHelper.revokeCameraUriGrants(context, uri)

        val fileHasData = !filePath.isNullOrBlank() && runCatching {
            val f = java.io.File(filePath)
            f.exists() && f.length() > 0L
        }.getOrDefault(false)

        val returnedDataUri = activityResult.data?.data
            ?: activityResult.data?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri

        val extraThumb: Bitmap? = activityResult.data?.let { data ->
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    data.getParcelableExtra("data", Bitmap::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    data.getParcelableExtra<Bitmap>("data")
                }
            }.getOrNull()
        }

        if (activityResult.resultCode == Activity.RESULT_OK || fileHasData || returnedDataUri != null || extraThumb != null) {
            isPreparingImage = true
            uiScope.launch {
                val result = AiMediaHelper.decodeAndCompressCameraResult(
                    context = context,
                    filePath = filePath,
                    uri = uri,
                    fallbackThumbnail = extraThumb,
                    fallbackLabel = if (isIndonesian) "Foto Kamera" else "Camera Photo",
                    fallbackDataUri = returnedDataUri
                )
                handleImagePrepareResult(result)
            }
        }
    }

    val startCameraCapture: () -> Unit = {
        onDismissAttachmentSheet()
        runCatching {
            val target = AiMediaHelper.createCameraCaptureTarget(context)
            pendingCameraFilePath = target.file.absolutePath
            pendingCameraUriString = target.uri.toString()
            val intent = AiMediaHelper.createCameraCaptureIntent(context, target.uri)
            cameraLauncher.launch(intent)
        }.onFailure { err ->
            pendingCameraFilePath = null
            pendingCameraUriString = null
            onShowStatusNote("${strings.aiImageLoadFailed} (${err.javaClass.simpleName})")
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startCameraCapture()
        } else {
            onShowStatusNote(strings.aiCameraPermissionDenied)
        }
    }

    val launchCameraWithPermission: () -> Unit = {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            startCameraCapture()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val cancelVoiceRecording: () -> Unit = {
        voiceRecorder.cancelAndCleanup()
        isRecordingVoice = false
        recordingSeconds = 0
    }

    val finishAndTranscribeVoice: () -> Unit = {
        if (isRecordingVoice) {
            isRecordingVoice = false
            recordingSeconds = 0
            isTranscribingVoice = true
            uiScope.launch {
                try {
                    val audioBytes = withContext(Dispatchers.IO) {
                        voiceRecorder.stopAndReadBytes()
                    }
                    if (audioBytes == null || audioBytes.isEmpty()) {
                        onShowStatusNote(strings.aiVoiceNoSpeechDetected)
                    } else if (!ensureFirebaseInitialized(context)) {
                        onShowStatusNote(strings.aiVoiceNotAvailable)
                    } else {
                        val transcribed = GeminiAiClient.transcribeAudio(
                            audioBytes = audioBytes,
                            mimeType = "audio/mp4",
                            language = settings.language,
                            onAppCheckRefresh = { com.example.core.ai.forceRefreshAppCheckToken(context) }
                        ).trim()
                        if (transcribed.isNotEmpty()) {
                            promptInput = if (promptInput.isBlank()) {
                                transcribed
                            } else {
                                "${promptInput.trimEnd()} $transcribed"
                            }
                        } else {
                            onShowStatusNote(strings.aiVoiceNoSpeechDetected)
                        }
                    }
                } catch (e: Exception) {
                    val note = if (GeminiAiClient.isNetworkFailure(e)) {
                        strings.aiVoiceNotAvailable
                    } else {
                        val detail = GeminiAiClient.extractBestErrorDetail(e).take(120)
                        if (detail.isNotBlank()) "${strings.aiVoiceNotAvailable} ($detail)" else strings.aiVoiceNotAvailable
                    }
                    onShowStatusNote(note)
                } finally {
                    isTranscribingVoice = false
                }
            }
        }
    }

    val startAiVoiceRecording: () -> Unit = {
        speechController.stop()
        if (!isBusyOrVoiceActive(aiState.isBusy, isRecordingVoice, isTranscribingVoice)) {
            val started = voiceRecorder.startRecording(context)
            if (started) {
                recordingSeconds = 0
                isRecordingVoice = true
            } else {
                onShowStatusNote(strings.aiVoiceRecordFailed)
            }
        }
    }

    val voiceRecognizerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (spoken.isNotEmpty()) {
                promptInput = if (promptInput.isBlank()) spoken else "${promptInput.trimEnd()} $spoken"
            }
        }
    }

    val startVoiceInput: () -> Unit = {
        speechController.stop()
        // Prefer built-in AI Voice Recorder + Gemini Audio STT when system speech recognizer is missing
        // or if system launch fails on OEM ROMs (Xiaomi HyperOS / Huawei / custom AOSP).
        val probe = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        val hasSystemRecognizer = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.resolveActivity(
                    probe,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
                ) != null
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY) != null
            }
        }.getOrDefault(false)

        if (!hasSystemRecognizer) {
            startAiVoiceRecording()
        } else {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (isIndonesian) "id-ID" else "en-US")
                putExtra(RecognizerIntent.EXTRA_PROMPT, strings.aiPromptPlaceholder)
            }
            runCatching {
                voiceRecognizerLauncher.launch(intent)
            }.onFailure {
                startAiVoiceRecording()
            }
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startVoiceInput()
        } else {
            onShowStatusNote(strings.aiMicPermissionDenied)
        }
    }

    val launchVoiceWithPermission: () -> Unit = {
        if (isRecordingVoice) {
            finishAndTranscribeVoice()
        } else if (!isTranscribingVoice) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                startVoiceInput()
            } else {
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    LaunchedEffect(isRecordingVoice) {
        while (isRecordingVoice) {
            delay(1000L)
            if (isRecordingVoice) {
                recordingSeconds += 1
                if (recordingSeconds >= 45) {
                    finishAndTranscribeVoice()
                    break
                }
            }
        }
    }

    BackHandler {
        when {
            isRecordingVoice -> cancelVoiceRecording()
            aiState.pendingConsent != null -> onDismissConsent()
            aiState.attachmentSheetVisible -> onDismissAttachmentSheet()
            aiState.quotaSheetVisible -> onDismissQuotaSheet()
            aiState.historySheetVisible -> onDismissHistorySheet()
            aiState.comparePickerVisible -> onDismissComparePicker()
            else -> onBack()
        }
    }

    LaunchedEffect(aiState.quotaSheetVisible) {
        while (aiState.quotaSheetVisible) {
            onRefreshQuota()
            delay(1000L)
        }
    }

    LaunchedEffect(aiState.messages.size, aiState.messages.lastOrNull()?.content?.length) {
        if (aiState.messages.isNotEmpty()) {
            runCatching { listState.animateScrollToItem(aiState.messages.lastIndex) }
        }
    }

    val sendCurrentPrompt: () -> Unit = {
        val text = promptInput.trim()
        if ((text.isNotEmpty() || aiState.attachedImage != null) &&
            !aiState.isBusy &&
            !isPreparingImage &&
            !isRecordingVoice &&
            !isTranscribingVoice
        ) {
            speechController.stop()
            promptInput = ""
            onSubmitPrompt(text)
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
                .widthIn(max = 760.dp)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .imePadding()
        ) {
            // 1. Minimalist AI Search Header
            AiModeHeader(
                title = strings.aiModeTitle,
                modelLabel = if (isIndonesian) selectedModel.labelId else selectedModel.labelEn,
                isRustActive = aiState.isUsingRustCore,
                onBack = onBack,
                onOpenQuota = onOpenQuotaSheet,
                onOpenHistory = onOpenHistorySheet,
                onNewChat = onNewChat
            )

            // 2. Quick Page Assistant Actions Row (context-aware & Private-safe)
            AiPageActionsRow(
                activeTab = activeTab,
                hasComparableTabs = comparableTabs.size >= 2,
                isBusy = aiState.isBusy,
                onAskPage = { onRequestPageAssistant(AiMode.ASK_PAGE, promptInput.trim().also { if (it.isNotEmpty()) promptInput = "" }) },
                onSummarizePage = { onRequestPageAssistant(AiMode.SUMMARIZE_PAGE, "") },
                onExplainPage = { onRequestPageAssistant(AiMode.EXPLAIN_PAGE, "") },
                onExplainSelection = { onRequestPageAssistant(AiMode.EXPLAIN_SELECTION, "") },
                onCompareTabs = onOpenComparePicker
            )

            // Status / notice banner
            AnimatedVisibility(
                visible = !aiState.statusNote.isNullOrBlank(),
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                aiState.statusNote?.let { note ->
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .testTag("ai_status_note_banner")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = note,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = onDismissStatusNote,
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Text(strings.closeLabel)
                            }
                        }
                    }
                }
            }

            // 3. Conversation / Empty State Area
            if (aiState.messages.isEmpty()) {
                AiEmptyStateView(
                    modifier = Modifier.weight(1f),
                    activeTab = activeTab,
                    searchGroundingEnabled = settings.aiSearchGroundingEnabled,
                    isIndonesian = isIndonesian,
                    onPromptSelected = { suggested -> onSubmitPrompt(suggested) }
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("ai_messages_list"),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    if (!aiState.attachedPageSummary.isNullOrBlank()) {
                        item(key = "attached_page_chip") {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Description,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = aiState.attachedPageSummary,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    items(
                        items = aiState.messages,
                        key = { msg -> "${msg.id}_${msg.createdAt}_${msg.role}" }
                    ) { message ->
                        if (message.role == "user") {
                            AiUserBubble(
                                text = message.content,
                                attachmentLabel = message.attachmentLabel
                            )
                        } else {
                            val isLastMessage = message.id == aiState.messages.lastOrNull()?.id
                            AiAnswerCard(
                                message = message,
                                groundingEnabledSetting = settings.aiSearchGroundingEnabled,
                                isSpeaking = speechUiState.speakingMessageId == message.id,
                                isLoadingSpeech = speechUiState.loadingMessageId == message.id,
                                onToggleSpeak = {
                                    speechController.toggleSpeak(message.id, message.content, settings.language)
                                },
                                onOpenSourceUrl = onOpenSourceUrl,
                                onSelectFollowUp = { q -> if (!aiState.isBusy) onSubmitPrompt(q) },
                                onRetry = if (message.isError && isLastMessage && aiState.canRetryLastError && !aiState.isBusy) {
                                    onRetryLastError
                                } else {
                                    null
                                }
                            )
                        }
                    }
                }
            }

            // Active generation status indicator strip
            AnimatedVisibility(visible = aiState.isBusy) {
                val statusLabel = when (val st = aiState.generationStatus) {
                    is AiGenerationStatus.PreparingPage -> strings.aiPreparingPage
                    is AiGenerationStatus.Searching -> strings.aiSearchingWeb
                    is AiGenerationStatus.Streaming -> strings.aiGenerating
                    else -> ""
                }
                if (statusLabel.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp
                        )
                        Text(
                            text = statusLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            // 4. Bottom Prompt Input Bar (+ / Camera / Mic / Voice Recorder / Send / Stop)
            AiPromptInputBar(
                value = promptInput,
                onValueChange = { promptInput = it },
                isBusy = aiState.isBusy,
                isPreparingImage = isPreparingImage,
                isRecordingVoice = isRecordingVoice,
                isTranscribingVoice = isTranscribingVoice,
                recordingSeconds = recordingSeconds,
                attachedImage = aiState.attachedImage,
                placeholder = strings.aiPromptPlaceholder,
                onOpenAttachments = onOpenAttachmentSheet,
                onOpenCamera = launchCameraWithPermission,
                onStartVoice = launchVoiceWithPermission,
                onCancelVoice = cancelVoiceRecording,
                onFinishVoice = finishAndTranscribeVoice,
                onRemoveImage = onClearAttachedImage,
                onSend = sendCurrentPrompt,
                onStop = onStopGeneration
            )
        }
    }

    // 5. Page Context Consent Dialog
    aiState.pendingConsent?.let { consent ->
        AiPageConsentDialog(
            consent = consent,
            onApprove = onApproveConsent,
            onDismiss = onDismissConsent
        )
    }

    // 6. Conversation History Sheet
    if (aiState.historySheetVisible) {
        ModalBottomSheet(
            onDismissRequest = onDismissHistorySheet,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp)
                    .padding(bottom = 28.dp)
                    .testTag("ai_history_sheet")
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = strings.aiHistoryTitle,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (conversations.isNotEmpty()) {
                        TextButton(
                            onClick = { showClearHistoryConfirm = true },
                            modifier = Modifier.testTag("ai_history_clear_all_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteSweep,
                                contentDescription = null,
                                tint = ThreatRedDark,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(strings.aiClearHistoryAction, color = ThreatRedDark)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                if (conversations.isEmpty()) {
                    Text(
                        text = strings.aiNoHistoryMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 24.dp)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(conversations, key = { it.id }) { conv ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (conv.id == aiState.activeConversationId) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                },
                                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onOpenConversation(conv.id) }
                                    .testTag("ai_history_item_${conv.id}")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = conv.title,
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = buildString {
                                                append(conv.modeCode.replace('_', ' '))
                                                append(" · ")
                                                append(formatTimeShort(conv.updatedAt))
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(
                                        onClick = { onDeleteConversation(conv.id) },
                                        modifier = Modifier.testTag("ai_history_delete_${conv.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = strings.delete,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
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
            title = { Text(strings.aiConfirmClearTitle) },
            text = { Text(strings.aiConfirmClearMessage) },
            confirmButton = {
                Button(
                    onClick = {
                        showClearHistoryConfirm = false
                        onClearAllHistory()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ThreatRedDark,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("ai_confirm_clear_agree")
                ) {
                    Text(strings.agreeLabel)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showClearHistoryConfirm = false },
                    modifier = Modifier.testTag("ai_confirm_clear_cancel")
                ) {
                    Text(strings.cancel)
                }
            }
        )
    }

    // 7. Compare Web Pages Picker Sheet
    if (aiState.comparePickerVisible) {
        val selectedIds = remember { mutableStateListOf<Long>() }
        ModalBottomSheet(
            onDismissRequest = onDismissComparePicker,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp)
                    .padding(bottom = 28.dp)
                    .testTag("ai_compare_picker_sheet"),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = strings.aiComparePagesTitle,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = strings.aiComparePagesHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (comparableTabs.size < 2) {
                    Text(
                        text = strings.aiCompareNeedTwoTabs,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        comparableTabs.forEach { tab ->
                            val isChecked = selectedIds.contains(tab.id)
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (isChecked) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (isChecked) {
                                            selectedIds.remove(tab.id)
                                        } else if (selectedIds.size < 3) {
                                            selectedIds.add(tab.id)
                                        }
                                    }
                                    .testTag("ai_compare_tab_${tab.id}")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = isChecked,
                                        onCheckedChange = { checked ->
                                            if (checked && selectedIds.size < 3 && !selectedIds.contains(tab.id)) {
                                                selectedIds.add(tab.id)
                                            } else if (!checked) {
                                                selectedIds.remove(tab.id)
                                            }
                                        }
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = tab.title.ifBlank { tab.host },
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = tab.host.ifBlank { tab.url },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = onDismissComparePicker) {
                            Text(strings.cancel)
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            enabled = selectedIds.size in 2..3,
                            onClick = {
                                val chosen = comparableTabs.filter { selectedIds.contains(it.id) }
                                onRequestCompareTabs(chosen)
                            },
                            modifier = Modifier.testTag("ai_compare_confirm_button")
                        ) {
                            Text(strings.aiCompareAction)
                        }
                    }
                }
            }
        }
    }
    // 8. Quota & Usage Bottom Sheet
    if (aiState.quotaSheetVisible) {
        ModalBottomSheet(
            onDismissRequest = onDismissQuotaSheet,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp)
                    .padding(bottom = 28.dp)
                    .testTag("ai_quota_sheet"),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = strings.aiQuotaTitle,
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = strings.aiQuotaSubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(
                        onClick = onDismissQuotaSheet,
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Text(strings.closeLabel)
                    }
                }
                AiQuotaSummaryCard(
                    quota = aiState.quotaSnapshot,
                    onReset = onResetLocalUsage
                )
            }
        }
    }

    // 9. Attachment Picker Sheet (Images & Camera)
    if (aiState.attachmentSheetVisible) {
        AiAttachmentBottomSheet(
            onDismiss = onDismissAttachmentSheet,
            onPickImages = {
                onDismissAttachmentSheet()
                runCatching {
                    photoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                }.onFailure { err ->
                    onShowStatusNote("${strings.aiImageLoadFailed} (${err.javaClass.simpleName})")
                }
            },
            onTakePhoto = launchCameraWithPermission
        )
    }
}

@Composable
fun AiQuotaSummaryCard(
    quota: AiQuotaSnapshot,
    onReset: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val maxRpm = quota.maxRpm.coerceAtLeast(1)
    val usedFraction = (quota.usedRpm.toFloat() / maxRpm.toFloat()).coerceIn(0f, 1f)
    val remainingColor = when {
        quota.remainingRpm <= 3 -> ThreatRedDark
        quota.remainingRpm <= 8 -> WarnAmberDark
        else -> ShieldGreenDark
    }
    val statusColor = when (quota.lastServerStatus) {
        AiServerQuotaStatus.NORMAL -> ShieldGreenDark
        AiServerQuotaStatus.GROUNDING_QUOTA_FALLBACK -> WarnAmberDark
        AiServerQuotaStatus.RATE_LIMITED_429 -> ThreatRedDark
        AiServerQuotaStatus.ERROR -> ThreatRedDark
    }
    val statusLabel = when (quota.lastServerStatus) {
        AiServerQuotaStatus.NORMAL -> strings.aiQuotaStatusNormal
        AiServerQuotaStatus.GROUNDING_QUOTA_FALLBACK -> strings.aiQuotaStatusFallback
        AiServerQuotaStatus.RATE_LIMITED_429 -> strings.aiQuotaStatusRateLimited
        AiServerQuotaStatus.ERROR -> strings.aiQuotaStatusError
    }
    val cooldownSeconds = ceil(quota.cooldownRemainingMs / 1000.0).toInt().coerceAtLeast(0)
    val windowResetSeconds = ceil(quota.windowResetMs / 1000.0).toInt().coerceAtLeast(0)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Local in-app RPM meter
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = strings.aiQuotaLocalHeader,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (quota.isFromRustCore) strings.aiQuotaSourceRust else strings.aiQuotaSourceKotlin,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = strings.aiQuotaRpmFormat.format(quota.usedRpm, maxRpm),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = strings.aiQuotaRemainingFormat.format(quota.remainingRpm),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                        color = remainingColor
                    )
                }
                LinearProgressIndicator(
                    progress = { usedFraction },
                    color = remainingColor,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (cooldownSeconds > 0) {
                            strings.aiQuotaCooldownWaitFormat.format(cooldownSeconds)
                        } else {
                            strings.aiQuotaCooldownReady
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (cooldownSeconds > 0) WarnAmberDark else ShieldGreenDark
                    )
                    if (windowResetSeconds > 0) {
                        Text(
                            text = strings.aiQuotaWindowResetFormat.format(windowResetSeconds),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Daily & All-Time persisted counters
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = strings.aiQuotaUsageHeader,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AiQuotaStatTile(
                        label = strings.aiQuotaTodayLabel,
                        value = quota.requestsToday.toString(),
                        modifier = Modifier.weight(1f)
                    )
                    AiQuotaStatTile(
                        label = strings.aiQuotaGroundedTodayLabel,
                        value = quota.groundedRequestsToday.toString(),
                        modifier = Modifier.weight(1f)
                    )
                    AiQuotaStatTile(
                        label = strings.aiQuotaAllTimeLabel,
                        value = quota.totalRequestsAllTime.toString(),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Latest real server status
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = strings.aiQuotaServerHeader,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = statusColor.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = statusLabel,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                            color = statusColor,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                    if (quota.lastServerEventMs > 0L) {
                        Text(
                            text = formatTimeShort(quota.lastServerEventMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (quota.lastServerDetail.isNotBlank()) {
                    Text(
                        text = quota.lastServerDetail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Honest SDK disclaimer
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(16.dp).padding(top = 2.dp)
                )
                Text(
                    text = strings.aiQuotaDisclaimer,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        }

        // Reset local counter button
        OutlinedButton(
            onClick = onReset,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("ai_quota_reset_button")
        ) {
            Icon(
                imageVector = Icons.Default.RestartAlt,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(strings.aiQuotaResetButton, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun AiQuotaStatTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun AiModeHeader(
    title: String,
    modelLabel: String,
    isRustActive: Boolean,
    onBack: () -> Unit,
    onOpenQuota: () -> Unit,
    onOpenHistory: () -> Unit,
    onNewChat: () -> Unit
) {
    val strings = LocalAppStrings.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(60.dp)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier.testTag("ai_back_button")
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = strings.closeLabel,
                tint = MaterialTheme.colorScheme.primary
            )
        }
        Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = "$modelLabel · ${if (isRustActive) "Rust Core" else "Kotlin Core"}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(
            onClick = onOpenQuota,
            modifier = Modifier.testTag("ai_quota_button")
        ) {
            Icon(
                imageVector = Icons.Default.DataUsage,
                contentDescription = strings.aiQuotaTitle,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        IconButton(
            onClick = onOpenHistory,
            modifier = Modifier.testTag("ai_history_button")
        ) {
            Icon(
                imageVector = Icons.Default.History,
                contentDescription = strings.aiHistoryTitle,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        IconButton(
            onClick = onNewChat,
            modifier = Modifier.testTag("ai_new_chat_button")
        ) {
            Icon(
                imageVector = Icons.Default.AddComment,
                contentDescription = strings.aiNewChat,
                tint = MaterialTheme.colorScheme.primary
            )
        }
    }
    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun AiPageActionsRow(
    activeTab: TabItem,
    hasComparableTabs: Boolean,
    isBusy: Boolean,
    onAskPage: () -> Unit,
    onSummarizePage: () -> Unit,
    onExplainPage: () -> Unit,
    onExplainSelection: () -> Unit,
    onCompareTabs: () -> Unit
) {
    val strings = LocalAppStrings.current
    val hasWebPage = !activeTab.isHome && activeTab.url.isNotBlank()

    if (activeTab.isPrivate) {
        Surface(
            color = PrivateAccentDark.copy(alpha = 0.14f),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag("ai_private_warning_banner")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.VisibilityOff,
                    contentDescription = null,
                    tint = PrivateAccentDark,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = strings.aiPrivateBlockedNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }
        }
        return
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (hasWebPage) {
            AiQuickChip(
                label = strings.aiAskThisPage,
                icon = Icons.Default.AutoAwesome,
                enabled = !isBusy,
                testTag = "ai_action_ask_page",
                onClick = onAskPage
            )
            AiQuickChip(
                label = strings.aiSummarizePage,
                icon = Icons.Default.Summarize,
                enabled = !isBusy,
                testTag = "ai_action_summarize_page",
                onClick = onSummarizePage
            )
            AiQuickChip(
                label = strings.aiExplainPage,
                icon = Icons.Default.Description,
                enabled = !isBusy,
                testTag = "ai_action_explain_page",
                onClick = onExplainPage
            )
            AiQuickChip(
                label = strings.aiExplainSelection,
                icon = Icons.Default.TextFields,
                enabled = !isBusy,
                testTag = "ai_action_explain_selection",
                onClick = onExplainSelection
            )
        }
        if (hasComparableTabs) {
            AiQuickChip(
                label = strings.aiComparePagesTitle,
                icon = Icons.Default.CompareArrows,
                enabled = !isBusy,
                testTag = "ai_action_compare_tabs",
                onClick = onCompareTabs
            )
        }
    }
}

@Composable
private fun AiQuickChip(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    FilterChip(
        selected = false,
        onClick = onClick,
        enabled = enabled,
        leadingIcon = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
        },
        label = {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                softWrap = false
            )
        },
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag(testTag)
    )
}

@Composable
private fun AiEmptyStateView(
    modifier: Modifier = Modifier,
    activeTab: TabItem,
    searchGroundingEnabled: Boolean,
    isIndonesian: Boolean,
    onPromptSelected: (String) -> Unit
) {
    val strings = LocalAppStrings.current
    val suggestions = remember(isIndonesian) {
        if (isIndonesian) {
            listOf(
                "Apa berita teknologi paling penting hari ini?",
                "Bandingkan Rust vs Kotlin untuk performa native Android",
                "Jelaskan cara kerja DNS-over-HTTPS dengan bahasa sederhana",
                "Tips menjaga privasi browser di Android tanpa memutus situs"
            )
        } else {
            listOf(
                "What are the most notable tech headlines today?",
                "Compare Rust vs Kotlin for Android native performance",
                "Explain how DNS-over-HTTPS protects my browsing",
                "Best practices to harden mobile browser privacy"
            )
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Spacer(Modifier.height(12.dp))
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(56.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp)
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = strings.aiEmptyHeroTitle,
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = strings.aiEmptyHeroSubtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        // Grounding status indicator chip
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (searchGroundingEnabled) Icons.Default.Public else Icons.Default.Info,
                    contentDescription = null,
                    tint = if (searchGroundingEnabled) ShieldGreenDark else WarnAmberDark,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = if (searchGroundingEnabled) strings.aiGroundingReadyHint else strings.aiGroundingOffHint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (!activeTab.isHome && !activeTab.isPrivate && activeTab.url.isNotBlank()) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = strings.aiActiveTabContextLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = activeTab.title.ifBlank { activeTab.host },
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = activeTab.host,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Text(
            text = strings.aiSuggestedPromptsLabel,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp)
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            suggestions.forEachIndexed { idx, prompt ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onPromptSelected(prompt) }
                        .testTag("ai_suggested_prompt_$idx")
                ) {
                    Text(
                        text = prompt,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun AiUserBubble(
    text: String,
    attachmentLabel: String = ""
) {
    val strings = LocalAppStrings.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End
    ) {
        Surface(
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 6.dp, bottomStart = 18.dp, bottomEnd = 18.dp),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.widthIn(max = 310.dp)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (attachmentLabel.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.16f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Image,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = attachmentLabel.ifBlank { strings.aiPhotoAttachedLabel },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimary
                )
            }
        }
    }
}

@Composable
private fun AiAnswerCard(
    message: AiChatMessage,
    groundingEnabledSetting: Boolean,
    isSpeaking: Boolean,
    isLoadingSpeech: Boolean,
    onToggleSpeak: () -> Unit,
    onOpenSourceUrl: (String) -> Unit,
    onSelectFollowUp: (String) -> Unit,
    onRetry: (() -> Unit)? = null
) {
    val strings = LocalAppStrings.current
    val pulseTransition = rememberInfiniteTransition(label = "ai_streaming_pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
        label = "ai_cursor_alpha"
    )

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (message.isError) {
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        border = BorderStroke(
            0.5.dp,
            if (message.isError) ThreatRedDark.copy(alpha = 0.4f) else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(if (message.isError) "ai_error_card" else "ai_answer_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Card header: Grounding Status badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = when {
                        message.isError -> Icons.Default.ErrorOutline
                        message.groundingStatus == GroundingStatus.GROUNDED_VERIFIED -> Icons.Default.VerifiedUser
                        else -> Icons.Default.AutoAwesome
                    },
                    contentDescription = null,
                    tint = when {
                        message.isError -> ThreatRedDark
                        message.groundingStatus == GroundingStatus.GROUNDED_VERIFIED -> ShieldGreenDark
                        message.groundingStatus == GroundingStatus.UNVERIFIED_MODEL_ONLY -> WarnAmberDark
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = when {
                        message.isError -> strings.aiErrorHeader
                        message.groundingStatus == GroundingStatus.GROUNDED_VERIFIED -> strings.aiStatusGrounded
                        !groundingEnabledSetting -> strings.aiStatusGroundingOff
                        message.groundingStatus == GroundingStatus.UNVERIFIED_MODEL_ONLY -> strings.aiStatusUnverified
                        else -> strings.aiStatusGroundingOff
                    },
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = when {
                        message.isError -> ThreatRedDark
                        message.groundingStatus == GroundingStatus.GROUNDED_VERIFIED -> ShieldGreenDark
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.weight(1f)
                )
                if (message.isStreaming) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .alpha(pulseAlpha)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                } else if (!message.isError && message.content.isNotBlank()) {
                    IconButton(
                        onClick = onToggleSpeak,
                        modifier = Modifier.testTag("ai_tts_button")
                    ) {
                        if (isLoadingSpeech) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                        } else {
                            Icon(
                                imageVector = if (isSpeaking) Icons.Default.StopCircle else Icons.AutoMirrored.Filled.VolumeUp,
                                contentDescription = if (isSpeaking) strings.aiStopSpeakingDesc else strings.aiReadAloudDesc,
                                tint = if (isSpeaking) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }

            // Answer text body
            if (message.content.isNotBlank()) {
                val formatted = remember(message.content) { formatSimpleMarkdown(message.content) }
                Text(
                    text = formatted,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (message.isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface
                )
            } else if (message.isStreaming) {
                Text(
                    text = strings.aiGenerating,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.alpha(pulseAlpha)
                )
            }

            if (message.isError && !message.isStreaming && onRetry != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        onClick = onRetry,
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = ThreatRedDark
                        ),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("ai_retry_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = strings.retryLabel,
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }

            // Verified Source Cards (strictly from real API grounding metadata)
            if (message.sources.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = strings.aiSourcesTitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        message.sources.forEachIndexed { idx, source ->
                            AiSourceCard(
                                index = idx + 1,
                                source = source,
                                onClick = { onOpenSourceUrl(source.url) }
                            )
                        }
                    }
                }
            }

            // Follow-up Suggestions
            if (!message.isStreaming && !message.isError && message.followUps.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = strings.aiFollowUpsTitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    message.followUps.forEachIndexed { idx, followUp ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectFollowUp(followUp) }
                                .testTag("ai_followup_chip_$idx")
                        ) {
                            Text(
                                text = followUp,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AiSourceCard(
    index: Int,
    source: AiSource,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .width(210.dp)
            .clickable(onClick = onClick)
            .testTag("ai_source_card_$index")
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = index.toString(),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Text(
                    text = source.host,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = Icons.Default.OpenInNew,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(13.dp)
                )
            }
            Text(
                text = source.title.ifBlank { source.host },
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (source.snippet.isNotBlank()) {
                Text(
                    text = source.snippet,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private fun isBusyOrVoiceActive(isBusy: Boolean, isRecording: Boolean, isTranscribing: Boolean): Boolean =
    isBusy || isRecording || isTranscribing

@Composable
private fun AiPromptInputBar(
    value: String,
    onValueChange: (String) -> Unit,
    isBusy: Boolean,
    isPreparingImage: Boolean,
    isRecordingVoice: Boolean,
    isTranscribingVoice: Boolean,
    recordingSeconds: Int,
    attachedImage: AiImageAttachment?,
    placeholder: String,
    onOpenAttachments: () -> Unit,
    onOpenCamera: () -> Unit,
    onStartVoice: () -> Unit,
    onCancelVoice: () -> Unit,
    onFinishVoice: () -> Unit,
    onRemoveImage: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit
) {
    val strings = LocalAppStrings.current
    val hasContentOrImage = value.trim().isNotEmpty() || attachedImage != null

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        if (isPreparingImage) {
            Row(
                modifier = Modifier.padding(start = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                Text(
                    text = strings.aiPreparingImage,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (isTranscribingVoice) {
            Row(
                modifier = Modifier.padding(start = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                Text(
                    text = strings.aiTranscribingVoiceLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        if (attachedImage != null) {
            AiAttachedImagePreview(
                attachment = attachedImage,
                onRemove = onRemoveImage
            )
        }

        Surface(
            shape = RoundedCornerShape(28.dp),
            color = if (isRecordingVoice) {
                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.42f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
            border = BorderStroke(
                0.5.dp,
                if (isRecordingVoice) ThreatRedDark.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            if (isRecordingVoice) {
                val mins = recordingSeconds / 60
                val secs = recordingSeconds % 60
                val timerText = String.format(java.util.Locale.US, "%02d:%02d", mins, secs)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                        .testTag("ai_voice_recording_bar"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onCancelVoice,
                        modifier = Modifier.testTag("ai_voice_cancel_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = strings.aiVoiceCancelDesc,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(ThreatRedDark)
                        )
                        Text(
                            text = "${strings.aiRecordingVoiceLabel}  $timerText",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    IconButton(
                        onClick = onFinishVoice,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                            .testTag("ai_voice_finish_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = strings.aiVoiceStopDesc,
                            tint = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onOpenAttachments,
                        enabled = !isBusy && !isTranscribingVoice,
                        modifier = Modifier.testTag("ai_attach_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = strings.aiAttachTitle,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Box(modifier = Modifier.weight(1f).padding(vertical = 8.dp)) {
                        if (value.isEmpty()) {
                            Text(
                                text = placeholder,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = value,
                            onValueChange = onValueChange,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            maxLines = 4,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(
                                onSend = {
                                    if (!isBusy && !isPreparingImage && !isTranscribingVoice && hasContentOrImage) {
                                        onSend()
                                    }
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("ai_prompt_input")
                        )
                    }

                    if (isBusy) {
                        IconButton(
                            onClick = onStop,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(ThreatRedDark.copy(alpha = 0.14f))
                                .testTag("ai_stop_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Stop,
                                contentDescription = strings.aiStopGeneration,
                                tint = ThreatRedDark
                            )
                        }
                    } else if (hasContentOrImage) {
                        IconButton(
                            onClick = onStartVoice,
                            enabled = !isTranscribingVoice,
                            modifier = Modifier.testTag("ai_voice_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Mic,
                                contentDescription = strings.aiVoiceInputDesc,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = onSend,
                            enabled = !isTranscribingVoice && !isPreparingImage,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                                .testTag("ai_send_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = strings.aiSendPrompt,
                                tint = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    } else {
                        IconButton(
                            onClick = onOpenCamera,
                            enabled = !isTranscribingVoice,
                            modifier = Modifier.testTag("ai_camera_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.PhotoCamera,
                                contentDescription = strings.aiAttachCamera,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = onStartVoice,
                            enabled = !isTranscribingVoice,
                            modifier = Modifier.testTag("ai_voice_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Mic,
                                contentDescription = strings.aiVoiceInputDesc,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AiPageConsentDialog(
    consent: PendingAiPageConsent,
    onApprove: () -> Unit,
    onDismiss: () -> Unit
) {
    val strings = LocalAppStrings.current
    val totalRedactions = consent.pageContexts.sumOf { it.redactionsApplied }
    val anyTruncated = consent.pageContexts.any { it.truncated }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Default.Security,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = { Text(strings.aiConsentTitle) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = strings.aiConsentMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                consent.pageContexts.forEach { ctx ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = ctx.title.ifBlank { ctx.url },
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = ctx.url,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                if (totalRedactions > 0) {
                    Text(
                        text = strings.aiConsentRedactedFormat.format(totalRedactions),
                        style = MaterialTheme.typography.labelSmall,
                        color = ShieldGreenDark
                    )
                }
                if (anyTruncated) {
                    Text(
                        text = strings.aiConsentTruncatedNote,
                        style = MaterialTheme.typography.labelSmall,
                        color = WarnAmberDark
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onApprove,
                modifier = Modifier.testTag("ai_consent_approve_button")
            ) {
                Text(strings.aiConsentApprove)
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("ai_consent_cancel_button")
            ) {
                Text(strings.cancel)
            }
        }
    )
}

/**
 * Minimal, injection-safe formatter supporting **bold** spans and clean bullet normalization
 * without invoking any HTML or WebView renderer.
 */
private fun formatSimpleMarkdown(raw: String): AnnotatedString = buildAnnotatedString {
    val lines = raw.lines()
    lines.forEachIndexed { lineIdx, origLine ->
        val line = when {
            origLine.trimStart().startsWith("- ") -> origLine.replaceFirst("- ", "• ")
            origLine.trimStart().startsWith("* ") -> origLine.replaceFirst("* ", "• ")
            origLine.startsWith("### ") -> origLine.removePrefix("### ")
            origLine.startsWith("## ") -> origLine.removePrefix("## ")
            origLine.startsWith("# ") -> origLine.removePrefix("# ")
            else -> origLine
        }
        val isHeading = origLine.startsWith("#")
        var cursor = 0
        while (cursor < line.length) {
            val start = line.indexOf("**", cursor)
            if (start == -1) {
                val tail = line.substring(cursor)
                val segStart = length
                append(tail)
                if (isHeading) {
                    addStyle(SpanStyle(fontWeight = FontWeight.SemiBold), segStart, length)
                }
                break
            }
            val end = line.indexOf("**", start + 2)
            if (end == -1) {
                val tail = line.substring(cursor)
                append(tail)
                break
            }
            if (start > cursor) {
                append(line.substring(cursor, start))
            }
            val boldStart = length
            append(line.substring(start + 2, end))
            addStyle(SpanStyle(fontWeight = FontWeight.SemiBold), boldStart, length)
            cursor = end + 2
        }
        if (lineIdx < lines.lastIndex) append('\n')
    }
}
