package com.example.translator.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.translator.model.Speaker
import com.example.translator.model.TextDirection
import com.example.translator.model.TextMessage
import com.example.translator.model.TranslatorUiState
import com.example.translator.ui.theme.CenterBar
import com.example.translator.ui.theme.EnglishAccent
import com.example.translator.ui.theme.EnglishSurface
import com.example.translator.ui.theme.PlayingTeal
import com.example.translator.ui.theme.RecordingRed
import com.example.translator.ui.theme.TableBg
import com.example.translator.ui.theme.TextMuted
import com.example.translator.ui.theme.TextPrimary
import com.example.translator.ui.theme.VietnameseAccent
import com.example.translator.ui.theme.VietnameseSurface
import kotlinx.coroutines.delay

@Composable
fun TextChatScreen(
    state: TranslatorUiState,
    hasMicPermission: Boolean,
    onRequestMicPermission: () -> Unit,
    onSwitchToVoice: () -> Unit,
    onSelectDirection: (TextDirection) -> Unit,
    onSendText: (String) -> Unit,
    onStartVoiceInput: () -> Boolean,
    onStopVoiceInput: () -> Unit,
    onCancelVoiceInput: () -> Unit,
    onDeleteMessage: (Long) -> Unit,
    onClearMessages: () -> Unit,
    onOpenContext: () -> Unit,
    onClearContext: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    var draft by remember { mutableStateOf("") }
    var copiedKey by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()

    LaunchedEffect(state.textMessages.size) {
        if (state.textMessages.isNotEmpty()) {
            listState.animateScrollToItem(state.textMessages.size - 1)
        }
    }

    LaunchedEffect(copiedKey) {
        if (copiedKey != null) {
            delay(1500)
            copiedKey = null
        }
    }

    fun copyToClipboard(key: String, text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("Translation", text))
        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        copiedKey = key
    }

    fun readClipboard(): String? {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return null
        val clip = clipboard.primaryClip ?: return null
        if (clip.itemCount <= 0) return null
        return clip.getItemAt(0).coerceToText(context)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(TableBg)
            .imePadding(),
    ) {
        // Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CenterBar)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(PlayingTeal.copy(alpha = 0.16f))
                    .border(1.dp, PlayingTeal.copy(alpha = 0.55f), RoundedCornerShape(999.dp))
                    .clickable(onClick = onSwitchToVoice)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    Icons.Filled.Mic,
                    contentDescription = "Switch to Voice Mode",
                    tint = PlayingTeal,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = "Voice",
                    color = PlayingTeal,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Text(
                text = "Text Chat",
                color = TextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            // Context pill (reuses PR #1 Vietnamese ContextSheet)
            val hasCtx = state.settings.hasConversationContext
            val badge = state.settings.contextBadgeLabel
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(
                        if (hasCtx) EnglishAccent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.08f),
                    )
                    .border(
                        1.dp,
                        if (hasCtx) EnglishAccent.copy(alpha = 0.7f) else EnglishAccent.copy(alpha = 0.35f),
                        RoundedCornerShape(999.dp),
                    )
                    .clickable(onClick = onOpenContext)
                    .padding(
                        start = 9.dp,
                        end = if (hasCtx) 5.dp else 9.dp,
                        top = 5.dp,
                        bottom = 5.dp,
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = if (hasCtx && badge.isNotBlank()) badge else "Context",
                    color = if (hasCtx) EnglishAccent else TextPrimary.copy(alpha = 0.85f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                if (hasCtx) {
                    Box(
                        modifier = Modifier
                            .size(16.dp)
                            .clip(CircleShape)
                            .background(EnglishAccent.copy(alpha = 0.2f))
                            .clickable(onClick = onClearContext),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = "Clear context",
                            tint = EnglishAccent,
                            modifier = Modifier.size(11.dp),
                        )
                    }
                }
            }

            if (state.textMessages.isNotEmpty()) {
                IconButton(
                    onClick = onClearMessages,
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        Icons.Filled.DeleteSweep,
                        contentDescription = "Clear chat",
                        tint = TextMuted,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }

            IconButton(
                onClick = onOpenSettings,
                modifier = Modifier.size(34.dp),
            ) {
                Icon(
                    Icons.Filled.Tune,
                    contentDescription = "Settings",
                    tint = TextMuted,
                    modifier = Modifier.size(19.dp),
                )
            }
        }

        // Error banner
        val err = state.textError
        if (!err.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(RecordingRed.copy(alpha = 0.14f))
                    .border(1.dp, RecordingRed.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Text(
                    text = err,
                    color = RecordingRed,
                    fontSize = 13.sp,
                )
            }
        }

        // Messages thread
        if (state.textMessages.isEmpty() && !state.isTranslatingText) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 28.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Zalo & Chat Translator",
                        color = TextPrimary,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "1. Tap Paste to translate a copied Vietnamese Zalo message.\n" +
                            "2. Type or hold the Mic button to speak your English reply.\n" +
                            "3. Tap Copy VI on any single message (or split line) to paste back into Zalo.",
                        color = TextMuted,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = "Tip: Highlight text inside Zalo and choose \"Translate (EN↔VI)\" from the popup menu.",
                        color = EnglishAccent.copy(alpha = 0.85f),
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item(key = "top_pad") { Spacer(Modifier.height(4.dp)) }
                items(state.textMessages, key = { it.id }) { msg ->
                    TextMessageCard(
                        message = msg,
                        copiedKey = copiedKey,
                        onCopy = ::copyToClipboard,
                        onDelete = { onDeleteMessage(msg.id) },
                    )
                }
                if (state.isTranslatingText) {
                    item(key = "loading") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(CenterBar)
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = PlayingTeal,
                            )
                            Text(
                                text = "Translating…",
                                color = TextMuted,
                                fontSize = 14.sp,
                            )
                        }
                    }
                }
                item(key = "bottom_pad") { Spacer(Modifier.height(6.dp)) }
            }
        }

        // Bottom Composer
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(CenterBar)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextDirection.entries.forEach { dir ->
                    val selected = state.textDirection == dir
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectDirection(dir) },
                        label = { Text(dir.label, fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = EnglishAccent.copy(alpha = 0.22f),
                            selectedLabelColor = EnglishAccent,
                            labelColor = TextMuted,
                        ),
                    )
                }
            }

            // Hold-to-speak bar while recording voice in Text Chat mode
            if (state.isRecordingTextVoice) {
                val smoothLevel by animateFloatAsState(
                    targetValue = state.micLevel,
                    animationSpec = tween(durationMillis = 80),
                    label = "textVoiceLevel",
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(RecordingRed.copy(alpha = 0.16f))
                        .border(1.dp, RecordingRed.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    val heights = listOf(0.45f, 0.85f, 1.0f, 0.7f, 0.4f)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        for (factor in heights) {
                            val h = (4f + 14f * (smoothLevel * factor).coerceIn(0f, 1f)).dp
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height(h)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(RecordingRed),
                            )
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "Listening… release to translate & copy",
                        color = RecordingRed,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // 1-tap Paste & Translate button
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(VietnameseAccent.copy(alpha = 0.16f))
                        .border(1.dp, VietnameseAccent.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                        .clickable(enabled = !state.isTranslatingText && !state.isRecordingTextVoice) {
                            val clip = readClipboard()
                            if (!clip.isNullOrBlank()) {
                                if (draft.isBlank()) {
                                    // Instant 1-tap paste & translate from Zalo!
                                    onSendText(clip)
                                } else {
                                    draft = "${draft.trimEnd()}\n$clip"
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.ContentPaste,
                        contentDescription = "Paste & translate",
                        tint = VietnameseAccent,
                        modifier = Modifier.size(20.dp),
                    )
                }

                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier.weight(1f),
                    minLines = 1,
                    maxLines = 4,
                    placeholder = {
                        Text(
                            text = "Paste, type, or hold mic…",
                            color = TextMuted.copy(alpha = 0.6f),
                            fontSize = 14.sp,
                        )
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        focusedContainerColor = TableBg,
                        unfocusedContainerColor = TableBg,
                        focusedBorderColor = EnglishAccent,
                        unfocusedBorderColor = Color.White.copy(alpha = 0.14f),
                        cursorColor = EnglishAccent,
                    ),
                )

                val canSend = draft.isNotBlank() && !state.isTranslatingText && !state.isRecordingTextVoice
                if (draft.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (canSend) PlayingTeal else TableBg)
                            .clickable(enabled = canSend) {
                                val toSend = draft.trim()
                                draft = ""
                                onSendText(toSend)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (state.isTranslatingText) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = PlayingTeal,
                            )
                        } else {
                            Icon(
                                Icons.AutoMirrored.Filled.Send,
                                contentDescription = "Translate",
                                tint = if (canSend) TableBg else TextMuted.copy(alpha = 0.5f),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                } else {
                    HoldToSpeakTextButton(
                        isRecording = state.isRecordingTextVoice,
                        isTranslating = state.isTranslatingText,
                        hasMicPermission = hasMicPermission,
                        onRequestMicPermission = onRequestMicPermission,
                        onStart = onStartVoiceInput,
                        onStop = onStopVoiceInput,
                        onCancel = onCancelVoiceInput,
                    )
                }
            }
        }
    }
}

@Composable
private fun TextMessageCard(
    message: TextMessage,
    copiedKey: String?,
    onCopy: (key: String, text: String) -> Unit,
    onDelete: () -> Unit,
) {
    val isReplyToVi = message.sourceLang == Speaker.ENGLISH
    val surfaceColor = if (isReplyToVi) EnglishSurface else VietnameseSurface
    val accentColor = if (isReplyToVi) EnglishAccent else VietnameseAccent
    val sourceLabel = if (isReplyToVi) "ENGLISH (YOU)" else "TIẾNG VIỆT (INCOMING)"
    val targetLabel = if (isReplyToVi) "TIẾNG VIỆT (REPLY)" else "ENGLISH"
    val primaryCopyLabel = if (isReplyToVi) "Copy VI" else "Copy EN"
    val sourceCopyLabel = if (isReplyToVi) "Copy EN" else "Copy VI"
    val targetKey = "tr-${message.id}"
    val sourceKey = "src-${message.id}"

    val paragraphs = remember(message.translatedText) {
        message.translatedText
            .split(Regex("\\n+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }
    var showSplitLines by remember(message.id) { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(surfaceColor)
            .border(1.2.dp, accentColor.copy(alpha = 0.38f), RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Header row: input label + latency + delete
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = sourceLabel,
                color = accentColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${message.latencyMs} ms",
                color = TextMuted,
                fontSize = 11.sp,
            )
            Spacer(Modifier.width(6.dp))
            Icon(
                Icons.Filled.Close,
                contentDescription = "Remove message",
                tint = TextMuted.copy(alpha = 0.7f),
                modifier = Modifier
                    .size(16.dp)
                    .clickable(onClick = onDelete),
            )
        }

        // Source text (selectable)
        SelectionContainer {
            Text(
                text = message.sourceText,
                color = TextPrimary.copy(alpha = 0.78f),
                fontSize = 14.sp,
                lineHeight = 19.sp,
            )
        }

        // Divider
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(Color.White.copy(alpha = 0.08f)),
        )

        // Translated output label
        Text(
            text = targetLabel,
            color = if (isReplyToVi) VietnameseAccent else EnglishAccent,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
        )

        // Translated text (prominent & selectable for partial copy)
        SelectionContainer {
            Text(
                text = message.translatedText,
                color = TextPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.Medium,
                lineHeight = 23.sp,
            )
        }

        // Separated copy buttons for this specific card
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CopyPill(
                label = primaryCopyLabel,
                copied = copiedKey == targetKey,
                highlight = true,
                onClick = { onCopy(targetKey, message.translatedText) },
            )
            CopyPill(
                label = sourceCopyLabel,
                copied = copiedKey == sourceKey,
                highlight = false,
                onClick = { onCopy(sourceKey, message.sourceText) },
            )
            if (paragraphs.size > 1) {
                Spacer(Modifier.weight(1f))
                Text(
                    text = if (showSplitLines) "Hide lines" else "Copy by line (${paragraphs.size})",
                    color = EnglishAccent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { showSplitLines = !showSplitLines }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
        }

        // Individual per-line / per-paragraph copy rows when multi-line message is expanded
        if (showSplitLines && paragraphs.size > 1) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(TableBg.copy(alpha = 0.7f))
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                paragraphs.forEachIndexed { idx, line ->
                    val lineKey = "line-${message.id}-$idx"
                    val isCopied = copiedKey == lineKey
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.White.copy(alpha = 0.04f))
                            .clickable { onCopy(lineKey, line) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = line,
                            color = TextPrimary,
                            fontSize = 14.sp,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            imageVector = if (isCopied) Icons.Filled.Check else Icons.Filled.ContentCopy,
                            contentDescription = "Copy line",
                            tint = if (isCopied) PlayingTeal else TextMuted,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HoldToSpeakTextButton(
    isRecording: Boolean,
    isTranslating: Boolean,
    hasMicPermission: Boolean,
    onRequestMicPermission: () -> Unit,
    onStart: () -> Boolean,
    onStop: () -> Unit,
    onCancel: () -> Unit,
) {
    val view = LocalView.current
    var held by remember { mutableStateOf(false) }
    val active = isRecording || held
    val currentHasPerm by rememberUpdatedState(hasMicPermission)
    val currentRequestPerm by rememberUpdatedState(onRequestMicPermission)
    val currentOnStart by rememberUpdatedState(onStart)
    val currentOnStop by rememberUpdatedState(onStop)
    val currentOnCancel by rememberUpdatedState(onCancel)

    val bgColor by animateColorAsState(
        targetValue = if (active) RecordingRed else PlayingTeal.copy(alpha = 0.2f),
        label = "holdMicBg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (active) RecordingRed else PlayingTeal.copy(alpha = 0.65f),
        label = "holdMicBorder",
    )

    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .border(1.5.dp, borderColor, RoundedCornerShape(12.dp))
            .pointerInput(isTranslating) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (isTranslating) {
                        waitForUpOrCancellation()
                        return@awaitEachGesture
                    }
                    if (!currentHasPerm) {
                        waitForUpOrCancellation()
                        currentRequestPerm()
                        return@awaitEachGesture
                    }
                    val started = currentOnStart()
                    if (!started) {
                        waitForUpOrCancellation()
                        return@awaitEachGesture
                    }
                    down.consume()
                    held = true
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    val up = try {
                        waitForUpOrCancellation()
                    } finally {
                        held = false
                    }
                    if (up != null) {
                        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                        currentOnStop()
                    } else {
                        currentOnCancel()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (isTranslating) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = PlayingTeal,
            )
        } else {
            Icon(
                Icons.Filled.Mic,
                contentDescription = "Hold to speak & translate to copyable text",
                tint = if (active) Color.White else PlayingTeal,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun CopyPill(
    label: String,
    copied: Boolean,
    highlight: Boolean,
    onClick: () -> Unit,
) {
    val bg = when {
        copied -> PlayingTeal.copy(alpha = 0.24f)
        highlight -> PlayingTeal.copy(alpha = 0.16f)
        else -> Color.White.copy(alpha = 0.07f)
    }
    val border = when {
        copied -> PlayingTeal
        highlight -> PlayingTeal.copy(alpha = 0.55f)
        else -> Color.White.copy(alpha = 0.14f)
    }
    val fg = if (copied || highlight) PlayingTeal else TextMuted

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            imageVector = if (copied) Icons.Filled.Check else Icons.Filled.ContentCopy,
            contentDescription = label,
            tint = fg,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = if (copied) "Copied" else label,
            color = fg,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
