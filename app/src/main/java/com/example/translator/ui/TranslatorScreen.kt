package com.example.translator.ui

import android.Manifest
import android.content.pm.PackageManager
import android.view.HapticFeedbackConstants
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.translator.model.ConnectionState
import com.example.translator.model.ConversationTurn
import com.example.translator.model.Speaker
import com.example.translator.model.TranslatorUiState
import com.example.translator.model.Transcripts
import com.example.translator.model.TurnPhase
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
    viewModel: TranslatorViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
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
    LaunchedEffect(hasMicPermission, state.hasApiKey) {
        if (hasMicPermission && state.hasApiKey) {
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
            !state.hasApiKey -> ApiKeyMissing(state.connectionDetail)
            !hasMicPermission -> PermissionGate(
                onRequest = { launcher.launch(Manifest.permission.RECORD_AUDIO) },
            )
            else -> DualSurface(
                state = state,
                onPress = viewModel::onPress,
                onRelease = viewModel::onRelease,
                onClearHistory = viewModel::clearHistory,
            )
        }
    }
}

@Composable
private fun DualSurface(
    state: TranslatorUiState,
    onPress: (Speaker) -> Boolean,
    onRelease: (Speaker) -> Unit,
    onClearHistory: () -> Unit,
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
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        )
        CenterStatusBar(
            state = state,
            onClearHistory = onClearHistory,
            modifier = Modifier.fillMaxWidth(),
        )
        ConversationPane(
            speaker = Speaker.VIETNAMESE,
            state = state,
            rotated = false,
            onPress = onPress,
            onRelease = onRelease,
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
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val locked = state.isLocked(speaker)
    val isRecording = state.phase == TurnPhase.RECORDING && state.activeSpeaker == speaker
    val isProcessing = state.phase == TurnPhase.PROCESSING && state.activeSpeaker == speaker
    val isPlayingHere = state.phase == TurnPhase.PLAYING && state.activeSpeaker != speaker && state.activeSpeaker != null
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
        ?: if (speaker == Speaker.ENGLISH) "Can't reach Gemini" else "Không kết nối được Gemini"
    val lockedHint = if (speaker == Speaker.ENGLISH) "Wait…" else "Chờ…"
    val showRecording = isRecording || held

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
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(650, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulseAlpha",
    )

    Box(
        modifier = modifier
            .background(surface)
            .then(if (rotated) Modifier.rotate(180f) else Modifier)
            .padding(10.dp)
            .clip(RoundedCornerShape(18.dp))
            .border(3.dp, borderColor.copy(alpha = if (showRecording) pulse else 1f), RoundedCornerShape(18.dp)),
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
                StatusChip(
                    isRecording = showRecording,
                    isProcessing = isProcessing,
                    isPlaying = isPlayingHere,
                    accent = accent,
                )
            }
            Spacer(Modifier.height(8.dp))
            TranscriptList(
                speaker = speaker,
                state = state,
                accent = accent,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            val hint = when {
                showRecording -> recordingHint
                !state.errorMessage.isNullOrBlank() -> state.errorMessage ?: connectingHint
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
            )
        }
        if (locked && !showRecording && !isProcessing && !isPlayingHere) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(LockedDim),
            )
        }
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
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val livePrimary = paneText(speaker, state.activeSpeaker, state.liveSourceText, state.liveTranslatedText)
    val liveSecondary = paneOtherText(speaker, state.activeSpeaker, state.liveSourceText, state.liveTranslatedText)
    val showLive = livePrimary.isNotBlank() || liveSecondary.isNotBlank()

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
            TurnCard(speaker = speaker, turn = turn, accent = accent)
        }
        if (showLive) {
            item(key = "live") {
                Column {
                    if (livePrimary.isNotBlank()) {
                        ScaledTranscript(text = livePrimary, primary = true)
                    }
                    if (liveSecondary.isNotBlank()) {
                        ScaledTranscript(
                            text = liveSecondary,
                            primary = false,
                            color = TextMuted,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TurnCard(
    speaker: Speaker,
    turn: ConversationTurn,
    accent: Color,
) {
    val primary = if (speaker == turn.speaker) turn.sourceText else turn.translatedText
    val secondary = if (speaker == turn.speaker) turn.translatedText else turn.sourceText
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.05f))
            .padding(12.dp),
    ) {
        if (primary.isNotBlank()) {
            ScaledTranscript(text = primary, primary = true)
        }
        if (secondary.isNotBlank()) {
            ScaledTranscript(
                text = secondary,
                primary = false,
                color = accent.copy(alpha = 0.85f),
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun CenterStatusBar(
    state: TranslatorUiState,
    onClearHistory: () -> Unit,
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
    Row(
        modifier = modifier
            .height(52.dp)
            .background(CenterBar)
            .combinedClickable(
                onClick = {},
                onLongClick = {
                    if (state.history.isNotEmpty()) onClearHistory()
                },
            )
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = enStatus, color = EnglishAccent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Spacer(Modifier.width(8.dp))
            val latency = state.errorMessage?.take(40)
                ?: state.lastLatencyMs?.let { "${it} ms" }
                ?: when (state.connection) {
                    ConnectionState.READY -> "Ready"
                    ConnectionState.CONNECTING, ConnectionState.RECONNECTING -> "Connecting"
                    ConnectionState.ERROR -> "Error"
                    ConnectionState.DISCONNECTED -> "Offline"
                }
            Text(text = latency, color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            if (state.history.isNotEmpty()) {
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
        }
        Text(text = viStatus, color = VietnameseAccent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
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

@Composable
private fun ApiKeyMissing(detail: String) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "API keys required",
            color = TextPrimary,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            detail.ifBlank {
                "Put GROQ_API_KEY and CARTESIA_API_KEY in local.properties, then rebuild."
            },
            color = TextMuted,
            fontSize = 16.sp,
            textAlign = TextAlign.Center,
        )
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

private fun paneOtherText(
    pane: Speaker,
    active: Speaker?,
    source: String,
    translated: String,
): String {
    val speaker = active ?: return ""
    return if (pane == speaker) translated else source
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
