package com.example.translator.ui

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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.translator.model.Interlocutor
import com.example.translator.model.SituationPreset
import com.example.translator.model.TranslatorUiState
import com.example.translator.ui.theme.CenterBar
import com.example.translator.ui.theme.EnglishAccent
import com.example.translator.ui.theme.PlayingTeal
import com.example.translator.ui.theme.ProcessingAmber
import com.example.translator.ui.theme.RecordingRed
import com.example.translator.ui.theme.TableBg
import com.example.translator.ui.theme.TextMuted
import com.example.translator.ui.theme.TextPrimary
import com.example.translator.ui.theme.VietnameseAccent

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ContextSheet(
    state: TranslatorUiState,
    onSave: (aboutMe: String, interlocutor: Interlocutor, situation: SituationPreset, conversationContext: String) -> Unit,
    onStartDictation: () -> Boolean,
    onStopDictation: (onResult: (String) -> Unit) -> Unit,
    onCancelDictation: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var interlocutor by remember(state.settings) { mutableStateOf(state.settings.interlocutor) }
    var situation by remember(state.settings) { mutableStateOf(state.settings.situation) }
    var conversationContext by remember(state.settings) { mutableStateOf(state.settings.conversationContext) }
    var aboutMe by remember(state.settings) { mutableStateOf(state.settings.aboutMe) }

    val hasDraftConversationContext =
        interlocutor != Interlocutor.AUTO ||
            situation != SituationPreset.NONE ||
            conversationContext.isNotBlank()

    DisposableEffect(Unit) {
        onDispose { onCancelDictation() }
    }

    ModalBottomSheet(
        onDismissRequest = {
            onCancelDictation()
            onDismiss()
        },
        sheetState = sheetState,
        containerColor = CenterBar,
        contentColor = TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 6.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Conversation Context",
                        color = TextPrimary,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Guides Vietnamese pronouns, politeness, and topic",
                        color = TextMuted,
                        fontSize = 12.sp,
                    )
                }
                if (hasDraftConversationContext) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(RecordingRed.copy(alpha = 0.14f))
                            .border(1.dp, RecordingRed.copy(alpha = 0.4f), RoundedCornerShape(999.dp))
                            .clickable {
                                onCancelDictation()
                                interlocutor = Interlocutor.AUTO
                                situation = SituationPreset.NONE
                                conversationContext = ""
                            }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            Icons.Filled.DeleteOutline,
                            contentDescription = "Clear conversation context",
                            tint = RecordingRed,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = "Clear",
                            color = RecordingRed,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            // 1. Who you are talking to
            ContextSectionLabel("WHO YOU'RE TALKING TO (PRONOUNS)")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Interlocutor.entries.forEach { option ->
                    val selected = interlocutor == option
                    FilterChip(
                        selected = selected,
                        onClick = {
                            interlocutor = if (selected && option != Interlocutor.AUTO) {
                                Interlocutor.AUTO
                            } else {
                                option
                            }
                        },
                        label = { Text(option.label, fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = VietnameseAccent.copy(alpha = 0.22f),
                            selectedLabelColor = VietnameseAccent,
                            labelColor = TextMuted,
                        ),
                    )
                }
            }

            // 2. Quick Situation (with NONE first)
            ContextSectionLabel("SITUATION (OPTIONAL — PICK NONE FOR CUSTOM)")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SituationPreset.entries.forEach { preset ->
                    val selected = situation == preset
                    FilterChip(
                        selected = selected,
                        onClick = {
                            situation = if (selected && preset != SituationPreset.NONE) {
                                SituationPreset.NONE
                            } else {
                                preset
                            }
                        },
                        label = { Text(preset.label, fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = EnglishAccent.copy(alpha = 0.22f),
                            selectedLabelColor = EnglishAccent,
                            labelColor = TextMuted,
                        ),
                    )
                }
            }

            // 3. Dictate or type context for this conversation
            ContextSectionLabel("EXPLAIN THIS CONVERSATION")

            HoldToDictateContextBar(
                isRecording = state.isDictatingContext,
                isTranscribing = state.isTranscribingContext,
                micLevel = state.micLevel,
                onStart = onStartDictation,
                onStop = {
                    onStopDictation { dictated ->
                        val clean = dictated.trim()
                        if (clean.isNotEmpty()) {
                            conversationContext = if (conversationContext.isBlank()) {
                                clean
                            } else {
                                "${conversationContext.trim()} $clean"
                            }
                        }
                    }
                },
                onCancel = onCancelDictation,
            )

            if (!state.contextDictationError.isNullOrBlank()) {
                Text(
                    text = state.contextDictationError,
                    color = RecordingRed,
                    fontSize = 12.sp,
                )
            }

            OutlinedTextField(
                value = conversationContext,
                onValueChange = { conversationContext = it },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
                maxLines = 4,
                placeholder = {
                    Text(
                        text = "e.g. Talking to an older mechanic (~55) about squeaking front brakes and repair price",
                        color = TextMuted.copy(alpha = 0.55f),
                        fontSize = 13.sp,
                    )
                },
                trailingIcon = if (conversationContext.isNotEmpty()) {
                    {
                        IconButton(
                            onClick = {
                                onCancelDictation()
                                conversationContext = ""
                            },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(
                                Icons.Filled.Clear,
                                contentDescription = "Clear text",
                                tint = TextMuted,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                } else {
                    null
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

            if (conversationContext.isBlank()) {
                ExamplesCard(
                    title = "Ideas for smoother Vietnamese:",
                    examples = listOf(
                        "Who & age: \"Girlfriend's mom (~55), warm & respectful\"",
                        "Motorbike: \"Front brake squeaks, ask cost and how long\"",
                        "Pharmacy: \"Dry cough for 3 days, no fever, non-drowsy\"",
                        "Tone: \"Bargaining casually at a local market\"",
                    ),
                )
            }

            // 4. Persistent About Me
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    Icons.Filled.Person,
                    contentDescription = null,
                    tint = PlayingTeal,
                    modifier = Modifier.size(14.dp),
                )
                ContextSectionLabel("ABOUT ME (SAVED ACROSS CONVERSATIONS)")
            }

            OutlinedTextField(
                value = aboutMe,
                onValueChange = { aboutMe = it.replace("\n", " ") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = false,
                maxLines = 2,
                placeholder = {
                    Text(
                        text = "e.g. 35yo male, visiting Vietnam",
                        color = TextMuted.copy(alpha = 0.55f),
                        fontSize = 13.sp,
                    )
                },
                trailingIcon = if (aboutMe.isNotEmpty()) {
                    {
                        IconButton(
                            onClick = { aboutMe = "" },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(
                                Icons.Filled.Clear,
                                contentDescription = "Clear about me",
                                tint = TextMuted,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                } else {
                    null
                },
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary,
                    focusedContainerColor = TableBg,
                    unfocusedContainerColor = TableBg,
                    focusedBorderColor = PlayingTeal,
                    unfocusedBorderColor = Color.White.copy(alpha = 0.14f),
                    cursorColor = PlayingTeal,
                ),
            )

            if (aboutMe.isBlank()) {
                ExamplesCard(
                    title = "Helps pick your Vietnamese self-pronoun (anh / chị / em / cháu / con):",
                    examples = listOf(
                        "\"35yo male tourist\"",
                        "\"28yo female, visiting my partner's family\"",
                        "\"40yo male, living in Vietnam\"",
                    ),
                )
            }

            // Save action
            Button(
                onClick = {
                    onCancelDictation()
                    onSave(aboutMe, interlocutor, situation, conversationContext)
                    onDismiss()
                },
                enabled = !state.isDictatingContext && !state.isTranscribingContext,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = PlayingTeal,
                    contentColor = TableBg,
                    disabledContainerColor = TableBg,
                    disabledContentColor = TextMuted,
                ),
            ) {
                Text(
                    text = "Save Context",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
            }

            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun HoldToDictateContextBar(
    isRecording: Boolean,
    isTranscribing: Boolean,
    micLevel: Float,
    onStart: () -> Boolean,
    onStop: () -> Unit,
    onCancel: () -> Unit,
) {
    val view = LocalView.current
    val currentOnStart by rememberUpdatedState(onStart)
    val currentOnStop by rememberUpdatedState(onStop)
    val currentOnCancel by rememberUpdatedState(onCancel)
    var held by remember { mutableStateOf(false) }
    val active = isRecording || held
    val smoothLevel by animateFloatAsState(
        targetValue = if (active) micLevel else 0f,
        animationSpec = tween(durationMillis = 80),
        label = "dictateMicLevel",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            active -> RecordingRed
            isTranscribing -> ProcessingAmber
            else -> EnglishAccent.copy(alpha = 0.55f)
        },
        label = "dictateBorder",
    )
    val bgColor by animateColorAsState(
        targetValue = when {
            active -> RecordingRed.copy(alpha = 0.16f)
            isTranscribing -> ProcessingAmber.copy(alpha = 0.12f)
            else -> EnglishAccent.copy(alpha = 0.12f)
        },
        label = "dictateBg",
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .border(1.5.dp, borderColor, RoundedCornerShape(12.dp))
            .pointerInput(isTranscribing) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (isTranscribing) {
                        waitForUpOrCancellation()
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
                    var completed = false
                    try {
                        val up = waitForUpOrCancellation()
                        completed = up != null
                    } finally {
                        held = false
                        if (completed) {
                            view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                            currentOnStop()
                        } else {
                            currentOnCancel()
                        }
                    }
                }
            }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        when {
            isTranscribing -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = ProcessingAmber,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "Transcribing context…",
                    color = ProcessingAmber,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            active -> {
                DictationLevelBars(level = smoothLevel)
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "Listening… release to finish",
                    color = RecordingRed,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            else -> {
                Icon(
                    Icons.Filled.Mic,
                    contentDescription = null,
                    tint = EnglishAccent,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Hold to speak context",
                    color = EnglishAccent,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun DictationLevelBars(level: Float) {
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
private fun ContextSectionLabel(text: String) {
    Text(
        text = text,
        color = TextMuted,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.sp,
    )
}

@Composable
private fun ExamplesCard(
    title: String,
    examples: List<String>,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(TableBg.copy(alpha = 0.75f))
            .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            text = title,
            color = TextMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
        )
        examples.forEach { example ->
            Text(
                text = "• $example",
                color = TextMuted.copy(alpha = 0.85f),
                fontSize = 11.sp,
                lineHeight = 15.sp,
            )
        }
    }
}
