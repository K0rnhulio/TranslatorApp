package com.example.translator.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.view.HapticFeedbackConstants
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.translator.backend.TranslationBackendKind
import com.example.translator.model.AppMode
import com.example.translator.model.BackendOption
import com.example.translator.model.ConnectionState
import com.example.translator.model.ConversationTurn
import com.example.translator.model.Speaker
import com.example.translator.model.Transcripts
import com.example.translator.model.TranslationSettings
import com.example.translator.model.TranslatorUiState
import com.example.translator.model.TurnPhase
import com.example.translator.model.VietnameseTone
import com.example.translator.model.VoiceGender
import com.example.translator.model.VoiceQuality
import com.example.translator.session.TranslatorViewModel
import com.example.translator.ui.theme.CenterBar
import com.example.translator.ui.theme.EnglishAccent
import com.example.translator.ui.theme.EnglishSurface
import com.example.translator.ui.theme.LockedDim
import com.example.translator.ui.theme.PlayingTeal
import com.example.translator.ui.theme.ProcessingAmber
import com.example.translator.ui.theme.RecordingRed
import com.example.translator.ui.theme.TableBg
import com.example.translator.ui.theme.TextMuted
import com.example.translator.ui.theme.TextPrimary
import com.example.translator.ui.theme.VietnameseAccent
import com.example.translator.ui.theme.VietnameseSurface

@Composable
fun TranslatorRoute(
    incomingText: String? = null,
    onConsumeIncomingText: () -> Unit = {},
    viewModel: TranslatorViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showSettings by remember { mutableStateOf(false) }
    var showContextSheet by remember { mutableStateOf(false) }
    var showApiConfig by remember { mutableStateOf(false) }
    var showVoiceCopySheet by remember { mutableStateOf(false) }
    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED,
        )
    }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasMicPermission = granted
        if (granted && state.hasApiKey) viewModel.startSession()
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(incomingText) {
        if (!incomingText.isNullOrBlank()) {
            viewModel.handleExternalText(incomingText)
            onConsumeIncomingText()
        }
    }
    LaunchedEffect(hasMicPermission, state.hasApiKey, state.appMode) {
        if (hasMicPermission && state.hasApiKey && state.appMode == AppMode.VOICE) {
            viewModel.startSession()
        }
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> viewModel.onEnterForeground()
                Lifecycle.Event.ON_STOP -> viewModel.onLeaveForeground()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(TableBg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        when {
            showApiConfig || !state.hasApiKey -> ApiConfigScreen(
                savedKeys = state.savedApiKeys,
                buildConfigKeys = state.buildConfigApiKeys,
                canDismiss = state.hasApiKey,
                errorBanner = state.errorMessage,
                onSave = { keys ->
                    viewModel.saveApiKeys(keys)
                    showApiConfig = false
                },
                onDismiss = { showApiConfig = false },
            )
            state.appMode == AppMode.TEXT -> TextChatScreen(
                state = state,
                hasMicPermission = hasMicPermission,
                onRequestMicPermission = { launcher.launch(Manifest.permission.RECORD_AUDIO) },
                onSwitchToVoice = { viewModel.setAppMode(AppMode.VOICE) },
                onSelectDirection = viewModel::setTextDirection,
                onSendText = { text -> viewModel.translateTextMessage(text) },
                onStartVoiceInput = viewModel::startTextVoiceInput,
                onStopVoiceInput = viewModel::stopTextVoiceInput,
                onCancelVoiceInput = viewModel::cancelTextVoiceInput,
                onDeleteMessage = viewModel::deleteTextMessage,
                onClearMessages = viewModel::clearTextMessages,
                onOpenContext = { showContextSheet = true },
                onClearContext = viewModel::clearConversationContext,
                onOpenSettings = { showSettings = true },
            )
            !hasMicPermission -> PermissionGate(
                onRequest = { launcher.launch(Manifest.permission.RECORD_AUDIO) },
            )
            else -> DualSurface(
                state = state,
                onPress = viewModel::onPress,
                onRelease = viewModel::onRelease,
                onReplayLast = viewModel::replayLast,
                onCancelTurn = viewModel::cancelActiveTurn,
                onClearHistory = viewModel::clearHistory,
                onOpenVoiceCopy = { showVoiceCopySheet = true },
                onOpenSettings = { showSettings = true },
                onOpenTextMode = { viewModel.setAppMode(AppMode.TEXT) },
                onOpenContext = { showContextSheet = true },
                onClearContext = viewModel::clearConversationContext,
            )
        }
    }

    if (showSettings) {
        SettingsSheet(
            state = state,
            onSelectBackend = viewModel::selectBackend,
            onUpdateSettings = viewModel::updateSettings,
            onOpenApiConfig = {
                showSettings = false
                showApiConfig = true
            },
            onDismiss = { showSettings = false },
        )
    }

    if (showContextSheet) {
        ContextSheet(
            state = state,
            onSave = viewModel::updateConversationContext,
            onStartDictation = viewModel::startContextDictation,
            onStopDictation = viewModel::stopContextDictation,
            onCancelDictation = viewModel::cancelContextDictation,
            onDismiss = { showContextSheet = false },
        )
    }

    if (showVoiceCopySheet) {
        VoiceHistoryCopySheet(
            history = state.history,
            onDismiss = { showVoiceCopySheet = false },
        )
    }
}

@Composable
private fun DualSurface(
    state: TranslatorUiState,
    onPress: (Speaker) -> Boolean,
    onRelease: (Speaker) -> Unit,
    onReplayLast: () -> Unit,
    onCancelTurn: () -> Unit,
    onClearHistory: () -> Unit,
    onOpenVoiceCopy: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenTextMode: () -> Unit,
    onOpenContext: () -> Unit,
    onClearContext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    DisposableEffect(Unit) {
        val previous = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = previous }
    }
    Column(modifier.fillMaxSize()) {
        ConversationPane(
            speaker = Speaker.ENGLISH,
            state = state,
            rotated = true,
            onPress = onPress,
            onRelease = onRelease,
            onOpenContext = onOpenContext,
            onClearContext = onClearContext,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        )
        CenterStatusBar(
            state = state,
            onReplayLast = onReplayLast,
            onCancelTurn = onCancelTurn,
            onClearHistory = onClearHistory,
            onOpenVoiceCopy = onOpenVoiceCopy,
            onOpenTextMode = onOpenTextMode,
            onOpenSettings = onOpenSettings,
            modifier = Modifier.fillMaxWidth(),
        )
        ConversationPane(
            speaker = Speaker.VIETNAMESE,
            state = state,
            rotated = false,
            onPress = onPress,
            onRelease = onRelease,
            onOpenContext = null,
            onClearContext = null,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        )
    }
}

@Composable
private fun ConversationPane(
    speaker: Speaker,
    state: TranslatorUiState,
    rotated: Boolean,
    onPress: (Speaker) -> Boolean,
    onRelease: (Speaker) -> Unit,
    onOpenContext: (() -> Unit)?,
    onClearContext: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val locked = state.isLocked(speaker)
    val isRecording = state.phase == TurnPhase.RECORDING && state.activeSpeaker == speaker
    val isProcessing = state.phase == TurnPhase.PROCESSING && state.activeSpeaker == speaker
    val isPlayingHere = state.phase == TurnPhase.PLAYING &&
        state.activeSpeaker != speaker &&
        state.activeSpeaker != null
    val accent = if (speaker == Speaker.ENGLISH) EnglishAccent else VietnameseAccent
    val surface = if (speaker == Speaker.ENGLISH) EnglishSurface else VietnameseSurface
    val language = if (speaker == Speaker.ENGLISH) "ENGLISH" else "TIẾNG VIỆT"
    var held by remember { mutableStateOf(false) }
    val holdHint = if (speaker == Speaker.ENGLISH) "Hold to speak" else "Giữ để nói"
    val recordingHint = if (speaker == Speaker.ENGLISH) "Recording…" else "Đang nói…"
    val processingHint = if (speaker == Speaker.ENGLISH) "Translating…" else "Đang dịch…"
    val playingHint = if (speaker == Speaker.ENGLISH) "Playing translation" else "Đang phát bản dịch"
    val connectingHint = if (speaker == Speaker.ENGLISH) "Connecting…" else "Đang kết nối…"
    val errorHint = state.errorMessage
        ?: if (speaker == Speaker.ENGLISH) "Can't reach translator" else "Không kết nối được dịch vụ"
    val lockedHint = if (speaker == Speaker.ENGLISH) "Wait…" else "Chờ…"
    val showRecording = isRecording || held

    val smoothLevel by animateFloatAsState(
        targetValue = if (showRecording) state.micLevel else 0f,
        animationSpec = tween(durationMillis = 80),
        label = "micLevel",
    )
    val borderWidth by animateDpAsState(
        targetValue = if (showRecording) (3.dp + (smoothLevel * 2.5f).dp) else 3.dp,
        animationSpec = tween(durationMillis = 80),
        label = "borderWidth",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            showRecording -> RecordingRed
            isProcessing -> ProcessingAmber
            isPlayingHere -> PlayingTeal
            else -> accent.copy(alpha = 0.35f)
        },
        label = "border",
    )
    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(
        initialValue = 0.55f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(650, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulseAlpha",
    )

    val showContextButton = speaker == Speaker.ENGLISH &&
        onOpenContext != null &&
        state.phase == TurnPhase.IDLE &&
        !showRecording &&
        !state.isDictatingContext &&
        !state.isTranscribingContext

    Box(
        modifier = modifier
            .background(surface)
            .then(if (rotated) Modifier.rotate(180f) else Modifier)
            .padding(10.dp)
            .clip(RoundedCornerShape(18.dp))
            .border(
                borderWidth,
                borderColor.copy(alpha = if (showRecording) (pulse.coerceAtLeast(0.65f + smoothLevel * 0.35f)) else 1f),
                RoundedCornerShape(18.dp),
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = language,
                    color = accent,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.4.sp,
                    fontSize = 13.sp,
                )
                Spacer(Modifier.weight(1f))
                if (showRecording) {
                    MicLevelBars(level = smoothLevel)
                    Spacer(Modifier.width(8.dp))
                }
                if (!showContextButton) {
                    StatusChip(
                        isRecording = showRecording,
                        isProcessing = isProcessing,
                        isPlaying = isPlayingHere,
                        accent = accent,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            TranscriptList(
                speaker = speaker,
                state = state,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            val activeError = state.errorMessage
            val hint = when {
                showRecording -> recordingHint
                !activeError.isNullOrBlank() -> activeError
                isProcessing -> processingHint
                isPlayingHere -> playingHint
                state.connection == ConnectionState.ERROR -> errorHint
                state.connection != ConnectionState.READY -> connectingHint
                locked -> lockedHint
                else -> holdHint
            }
            Text(
                text = hint,
                color = if (showRecording) RecordingRed else TextMuted,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (locked && !showRecording && !isProcessing && !isPlayingHere) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(LockedDim),
            )
        }
        // Full-pane PTT overlay MUST stay above LazyColumn so scrolling never steals touches.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(speaker) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        val won = onPress(speaker)
                        if (!won) {
                            waitForUpOrCancellation()
                            return@awaitEachGesture
                        }
                        held = true
                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        try {
                            waitForUpOrCancellation()
                        } finally {
                            held = false
                            view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                            onRelease(speaker)
                        }
                    }
                },
        )
        // Small top-right Context button ONLY on English pane while idle.
        if (showContextButton) {
            ContextCornerPill(
                hasConversationContext = state.settings.hasConversationContext,
                badge = state.settings.contextBadgeLabel,
                onClick = onOpenContext,
                onClear = onClearContext,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 10.dp, end = 12.dp),
            )
        }
    }
}

@Composable
private fun ContextCornerPill(
    hasConversationContext: Boolean,
    badge: String,
    onClick: () -> Unit,
    onClear: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val bgColor = if (hasConversationContext) {
        EnglishAccent.copy(alpha = 0.22f)
    } else {
        Color.White.copy(alpha = 0.08f)
    }
    val borderColor = if (hasConversationContext) {
        EnglishAccent.copy(alpha = 0.7f)
    } else {
        EnglishAccent.copy(alpha = 0.35f)
    }
    val label = if (hasConversationContext && badge.isNotBlank()) {
        "Context · $badge"
    } else {
        "Context"
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(
                start = 10.dp,
                end = if (hasConversationContext && onClear != null) 6.dp else 10.dp,
                top = 5.dp,
                bottom = 5.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(
            text = label,
            color = if (hasConversationContext) EnglishAccent else TextPrimary.copy(alpha = 0.85f),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 145.dp),
        )
        if (hasConversationContext && onClear != null) {
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(EnglishAccent.copy(alpha = 0.2f))
                    .clickable(onClick = onClear),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = "Clear context",
                    tint = EnglishAccent,
                    modifier = Modifier.size(12.dp),
                )
            }
        }
    }
}

@Composable
private fun MicLevelBars(level: Float) {
    val heights = listOf(0.45f, 0.85f, 1.0f, 0.7f, 0.4f)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for (factor in heights) {
            val h = (4f + 14f * (level * factor).coerceIn(0f, 1f)).dp
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(h)
                    .clip(RoundedCornerShape(2.dp))
                    .background(RecordingRed),
            )
        }
    }
}

@Composable
private fun StatusChip(
    isRecording: Boolean,
    isProcessing: Boolean,
    isPlaying: Boolean,
    accent: Color,
) {
    when {
        isRecording -> Icon(Icons.Filled.Mic, contentDescription = null, tint = RecordingRed)
        isProcessing -> CircularProgressIndicator(
            modifier = Modifier.size(18.dp),
            strokeWidth = 2.dp,
            color = ProcessingAmber,
        )
        isPlaying -> Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null, tint = PlayingTeal)
        else -> Icon(Icons.Filled.GraphicEq, contentDescription = null, tint = accent.copy(alpha = 0.7f))
    }
}

@Composable
private fun TranscriptList(
    speaker: Speaker,
    state: TranslatorUiState,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val livePrimary = paneText(speaker, state.activeSpeaker, state.liveSourceText, state.liveTranslatedText)
    val showLive = livePrimary.isNotBlank()

    LaunchedEffect(state.history.size, showLive, livePrimary) {
        val count = state.history.size + if (showLive) 1 else 0
        if (count > 0) listState.animateScrollToItem(count - 1)
    }

    LazyColumn(
        state = listState,
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(state.history, key = { it.id }) { turn ->
            TurnCard(speaker = speaker, turn = turn)
        }
        if (showLive) {
            item(key = "live") {
                ScaledTranscript(text = livePrimary, primary = true)
            }
        }
    }
}

@Composable
private fun TurnCard(
    speaker: Speaker,
    turn: ConversationTurn,
) {
    val primary = if (speaker == turn.speaker) turn.sourceText else turn.translatedText
    if (primary.isBlank()) return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.05f))
            .padding(12.dp),
    ) {
        ScaledTranscript(text = primary, primary = true)
    }
}

@Composable
private fun CenterStatusBar(
    state: TranslatorUiState,
    onReplayLast: () -> Unit,
    onCancelTurn: () -> Unit,
    onClearHistory: () -> Unit,
    onOpenVoiceCopy: () -> Unit,
    onOpenTextMode: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dotColor = when (state.connection) {
        ConnectionState.READY -> PlayingTeal
        ConnectionState.CONNECTING, ConnectionState.RECONNECTING -> ProcessingAmber
        ConnectionState.ERROR -> RecordingRed
        ConnectionState.DISCONNECTED -> TextMuted
    }
    val enStatus = englishStatus(state)
    val viStatus = vietnameseStatus(state)
    val canCancel = state.phase == TurnPhase.PROCESSING || state.phase == TurnPhase.PLAYING

    Row(
        modifier = modifier
            .height(54.dp)
            .background(CenterBar)
            .combinedClickable(
                onClick = {},
                onLongClick = {
                    if (state.history.isNotEmpty() && state.phase == TurnPhase.IDLE) {
                        onClearHistory()
                    }
                },
            )
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = enStatus,
            color = EnglishAccent,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Spacer(Modifier.width(4.dp))
            val centerLabel = state.errorMessage?.take(26)
                ?: state.lastLatencyMs?.let { "${it} ms" }
                ?: when (state.connection) {
                    ConnectionState.READY -> state.backendLabel.ifBlank { "Ready" }
                    ConnectionState.CONNECTING, ConnectionState.RECONNECTING -> "Connecting"
                    ConnectionState.ERROR -> "Error"
                    ConnectionState.DISCONNECTED -> "Offline"
                }
            Text(
                text = centerLabel,
                color = TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (canCancel) {
                IconButton(
                    onClick = onCancelTurn,
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        Icons.Filled.StopCircle,
                        contentDescription = "Cancel",
                        tint = RecordingRed,
                        modifier = Modifier.size(20.dp),
                    )
                }
            } else {
                if (state.canReplay && state.phase == TurnPhase.IDLE) {
                    IconButton(
                        onClick = onReplayLast,
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            Icons.Filled.Replay,
                            contentDescription = "Replay last translation",
                            tint = PlayingTeal,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                if (state.history.isNotEmpty() && state.phase == TurnPhase.IDLE) {
                    IconButton(
                        onClick = onOpenVoiceCopy,
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            Icons.Filled.ContentCopy,
                            contentDescription = "Copy voice translations",
                            tint = VietnameseAccent,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                    IconButton(
                        onClick = onClearHistory,
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            Icons.Filled.DeleteSweep,
                            contentDescription = "Clear conversation",
                            tint = TextMuted,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                if (state.phase == TurnPhase.IDLE) {
                    IconButton(
                        onClick = onOpenTextMode,
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Chat,
                            contentDescription = "Text / Zalo chat mode",
                            tint = EnglishAccent,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            Icons.Filled.Tune,
                            contentDescription = "Settings",
                            tint = TextMuted,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
        Text(
            text = viStatus,
            color = VietnameseAccent,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VoiceHistoryCopySheet(
    history: List<ConversationTurn>,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var copiedKey by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(copiedKey) {
        if (copiedKey != null) {
            kotlinx.coroutines.delay(1500)
            copiedKey = null
        }
    }

    fun copyText(key: String, text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("Translation", text))
        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        copiedKey = key
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CenterBar,
        contentColor = TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 8.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Copy Voice Translations",
                color = TextPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "Newest first — tap any button to copy just that message.",
                color = TextMuted,
                fontSize = 12.sp,
            )

            history.asReversed().forEach { turn ->
                val enText = if (turn.speaker == Speaker.ENGLISH) turn.sourceText else turn.translatedText
                val viText = if (turn.speaker == Speaker.VIETNAMESE) turn.sourceText else turn.translatedText
                val viKey = "v-vi-${turn.id}"
                val enKey = "v-en-${turn.id}"

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(TableBg)
                        .border(1.dp, Color.White.copy(alpha = 0.09f), RoundedCornerShape(14.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (enText.isNotBlank()) {
                        Text(
                            text = "ENGLISH",
                            color = EnglishAccent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp,
                        )
                        SelectionContainer {
                            Text(
                                text = enText,
                                color = TextPrimary.copy(alpha = 0.85f),
                                fontSize = 15.sp,
                                lineHeight = 20.sp,
                            )
                        }
                    }
                    if (viText.isNotBlank()) {
                        Text(
                            text = "TIẾNG VIỆT",
                            color = VietnameseAccent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp,
                        )
                        SelectionContainer {
                            Text(
                                text = viText,
                                color = TextPrimary,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Medium,
                                lineHeight = 22.sp,
                            )
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (viText.isNotBlank()) {
                            val isCopied = copiedKey == viKey
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(PlayingTeal.copy(alpha = if (isCopied) 0.25f else 0.16f))
                                    .border(1.dp, PlayingTeal.copy(alpha = 0.6f), RoundedCornerShape(999.dp))
                                    .clickable { copyText(viKey, viText) }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(
                                    imageVector = if (isCopied) Icons.Filled.Check else Icons.Filled.ContentCopy,
                                    contentDescription = "Copy Vietnamese",
                                    tint = PlayingTeal,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = if (isCopied) "Copied VI" else "Copy VI",
                                    color = PlayingTeal,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                        if (enText.isNotBlank()) {
                            val isCopied = copiedKey == enKey
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Color.White.copy(alpha = if (isCopied) 0.14f else 0.07f))
                                    .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(999.dp))
                                    .clickable { copyText(enKey, enText) }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(
                                    imageVector = if (isCopied) Icons.Filled.Check else Icons.Filled.ContentCopy,
                                    contentDescription = "Copy English",
                                    tint = if (isCopied) PlayingTeal else TextMuted,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = if (isCopied) "Copied EN" else "Copy EN",
                                    color = if (isCopied) PlayingTeal else TextMuted,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun SettingsSheet(
    state: TranslatorUiState,
    onSelectBackend: (TranslationBackendKind) -> Unit,
    onUpdateSettings: (TranslationSettings) -> Unit,
    onOpenApiConfig: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CenterBar,
        contentColor = TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Translator Settings",
                    color = TextPrimary,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                )
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(EnglishAccent.copy(alpha = 0.14f))
                        .border(1.dp, EnglishAccent.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
                        .clickable(onClick = onOpenApiConfig)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        Icons.Filled.Key,
                        contentDescription = null,
                        tint = EnglishAccent,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = "API Keys",
                        color = EnglishAccent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            SectionTitle("Translation Engine")
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                state.availableBackends.forEach { option ->
                    BackendCard(
                        option = option,
                        selected = option.kind == state.backendKind,
                        onClick = {
                            if (option.configured) {
                                onSelectBackend(option.kind)
                            } else {
                                onOpenApiConfig()
                            }
                        },
                    )
                }
            }

            SectionTitle("Vietnamese Tone & Pronouns")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                VietnameseTone.entries.forEach { tone ->
                    val selected = state.settings.tone == tone
                    FilterChip(
                        selected = selected,
                        onClick = { onUpdateSettings(state.settings.copy(tone = tone)) },
                        label = { Text(tone.label, fontSize = 13.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = VietnameseAccent.copy(alpha = 0.22f),
                            selectedLabelColor = VietnameseAccent,
                            labelColor = TextMuted,
                        ),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SectionTitle("Voice")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        VoiceGender.entries.forEach { gender ->
                            FilterChip(
                                selected = state.settings.voiceGender == gender,
                                onClick = { onUpdateSettings(state.settings.copy(voiceGender = gender)) },
                                label = { Text(gender.label, fontSize = 13.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = EnglishAccent.copy(alpha = 0.22f),
                                    selectedLabelColor = EnglishAccent,
                                    labelColor = TextMuted,
                                ),
                            )
                        }
                    }
                }
            }

            SectionTitle("Voice Quality")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                VoiceQuality.entries.forEach { quality ->
                    FilterChip(
                        selected = state.settings.voiceQuality == quality,
                        onClick = { onUpdateSettings(state.settings.copy(voiceQuality = quality)) },
                        label = { Text(quality.label, fontSize = 13.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = PlayingTeal.copy(alpha = 0.22f),
                            selectedLabelColor = PlayingTeal,
                            labelColor = TextMuted,
                        ),
                    )
                }
            }

            SectionTitle("Speech Speed")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val speeds = listOf(0.9f to "0.9x", 1.0f to "1.0x", 1.15f to "1.15x")
                speeds.forEach { (speed, label) ->
                    val selected = kotlin.math.abs(state.settings.speechSpeed - speed) < 0.03f
                    FilterChip(
                        selected = selected,
                        onClick = { onUpdateSettings(state.settings.copy(speechSpeed = speed)) },
                        label = { Text(label, fontSize = 13.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = PlayingTeal.copy(alpha = 0.22f),
                            selectedLabelColor = PlayingTeal,
                            labelColor = TextMuted,
                        ),
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text.uppercase(),
        color = TextMuted,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.sp,
    )
}

@Composable
private fun BackendCard(
    option: BackendOption,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val borderColor = when {
        selected -> PlayingTeal
        option.configured -> Color.White.copy(alpha = 0.12f)
        else -> Color.White.copy(alpha = 0.05f)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) PlayingTeal.copy(alpha = 0.10f) else TableBg)
            .border(1.5.dp, borderColor, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = option.title,
                color = if (option.configured) TextPrimary else TextMuted.copy(alpha = 0.75f),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = if (option.configured) option.subtitle else "Tap to configure API keys",
                color = if (option.configured) TextMuted.copy(alpha = 0.9f) else EnglishAccent.copy(alpha = 0.85f),
                fontSize = 12.sp,
            )
        }
        if (selected) {
            Icon(
                Icons.Filled.CheckCircle,
                contentDescription = "Selected",
                tint = PlayingTeal,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun ScaledTranscript(
    text: String,
    primary: Boolean,
    modifier: Modifier = Modifier,
    color: Color = TextPrimary,
) {
    val size = if (primary) {
        Transcripts.primaryFontSp(text.length)
    } else {
        Transcripts.secondaryFontSp(text.length)
    }
    Text(
        text = text,
        color = color,
        fontSize = size.sp,
        fontWeight = if (primary) FontWeight.Medium else FontWeight.Normal,
        lineHeight = (size * 1.28f).sp,
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
private fun PermissionGate(onRequest: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "Microphone access is required for Push-to-Talk.",
            color = TextPrimary,
            fontSize = 20.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "Cần quyền micro để giữ và nói.",
            color = TextMuted,
            fontSize = 16.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onRequest) {
            Text("Allow microphone")
        }
    }
}

private fun paneText(
    pane: Speaker,
    active: Speaker?,
    source: String,
    translated: String,
): String {
    val speaker = active ?: return ""
    return if (pane == speaker) source else translated
}

private fun englishStatus(state: TranslatorUiState): String = when {
    state.connection == ConnectionState.ERROR -> "Offline"
    state.connection == ConnectionState.DISCONNECTED -> "Offline"
    state.connection == ConnectionState.CONNECTING -> "Connecting"
    state.connection == ConnectionState.RECONNECTING -> "Reconnecting"
    state.phase == TurnPhase.RECORDING && state.activeSpeaker == Speaker.ENGLISH -> "Speaking"
    state.phase == TurnPhase.RECORDING -> "Locked"
    state.phase == TurnPhase.PROCESSING -> "Translating"
    state.phase == TurnPhase.PLAYING && state.activeSpeaker == Speaker.VIETNAMESE -> "Listening"
    state.phase == TurnPhase.PLAYING -> "Playing"
    else -> "Hold to talk"
}

private fun vietnameseStatus(state: TranslatorUiState): String = when {
    state.connection == ConnectionState.ERROR -> "Ngoại tuyến"
    state.connection == ConnectionState.DISCONNECTED -> "Ngoại tuyến"
    state.connection == ConnectionState.CONNECTING -> "Đang kết nối"
    state.connection == ConnectionState.RECONNECTING -> "Kết nối lại"
    state.phase == TurnPhase.RECORDING && state.activeSpeaker == Speaker.VIETNAMESE -> "Đang nói"
    state.phase == TurnPhase.RECORDING -> "Khoá"
    state.phase == TurnPhase.PROCESSING -> "Đang dịch"
    state.phase == TurnPhase.PLAYING && state.activeSpeaker == Speaker.ENGLISH -> "Đang nghe"
    state.phase == TurnPhase.PLAYING -> "Đang phát"
    else -> "Giữ để nói"
}
