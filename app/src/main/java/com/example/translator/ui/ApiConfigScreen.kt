package com.example.translator.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.translator.model.ApiKeysConfig
import com.example.translator.ui.theme.CenterBar
import com.example.translator.ui.theme.EnglishAccent
import com.example.translator.ui.theme.PlayingTeal
import com.example.translator.ui.theme.RecordingRed
import com.example.translator.ui.theme.TableBg
import com.example.translator.ui.theme.TextMuted
import com.example.translator.ui.theme.TextPrimary
import com.example.translator.ui.theme.VietnameseAccent

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ApiConfigScreen(
    savedKeys: ApiKeysConfig,
    buildConfigKeys: ApiKeysConfig,
    canDismiss: Boolean,
    errorBanner: String?,
    onSave: (ApiKeysConfig) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(enabled = canDismiss, onBack = onDismiss)

    val context = LocalContext.current
    var geminiApiKey by remember(savedKeys) { mutableStateOf(savedKeys.geminiApiKey) }
    var googleCloudTtsKey by remember(savedKeys) { mutableStateOf(savedKeys.googleCloudTtsKey) }
    var googleCloudProject by remember(savedKeys) { mutableStateOf(savedKeys.googleCloudProject) }
    var groqApiKey by remember(savedKeys) { mutableStateOf(savedKeys.groqApiKey) }
    var cartesiaApiKey by remember(savedKeys) { mutableStateOf(savedKeys.cartesiaApiKey) }
    var showOptionalGroq by remember(savedKeys) {
        mutableStateOf(savedKeys.groqApiKey.isNotBlank() || savedKeys.cartesiaApiKey.isNotBlank())
    }

    val draftSaved = ApiKeysConfig(
        geminiApiKey = geminiApiKey,
        googleCloudTtsKey = googleCloudTtsKey,
        googleCloudProject = googleCloudProject,
        groqApiKey = groqApiKey,
        cartesiaApiKey = cartesiaApiKey,
    ).trimmed()
    val validationError = draftSaved.validationError()
    val draftEffective = ApiKeysConfig.resolve(draftSaved, buildConfigKeys)
    val canSave = validationError == null && (canDismiss || draftEffective.hasAnyBackend)

    fun readClipboard(): String? {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = clipboard?.primaryClip ?: return null
        if (clip.itemCount <= 0) return null
        return clip.getItemAt(0).coerceToText(context)?.toString()
            ?.let(ApiKeysConfig::sanitizeCredential)
            ?.takeIf { it.isNotEmpty() }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(TableBg)
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (canDismiss) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = TextPrimary,
                    )
                }
                Spacer(Modifier.width(8.dp))
            } else {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(EnglishAccent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.Key,
                        contentDescription = null,
                        tint = EnglishAccent,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (canDismiss) "API Configuration" else "Setup API Keys",
                    color = TextPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        Icons.Filled.Lock,
                        contentDescription = null,
                        tint = TextMuted,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        text = "Stored privately on this device only",
                        color = TextMuted,
                        fontSize = 12.sp,
                    )
                }
            }
        }

        val activeBanner = validationError ?: errorBanner
        if (!activeBanner.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(RecordingRed.copy(alpha = 0.14f))
                    .border(1.dp, RecordingRed.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                    .padding(12.dp),
            ) {
                Text(
                    text = activeBanner,
                    color = RecordingRed,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        // Engine readiness pills
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            EngineReadyPill("Google Cascade", draftEffective.hasGoogleCascade)
            EngineReadyPill("Gemini Live", draftEffective.hasGeminiLive)
            EngineReadyPill("Groq + Cartesia", draftEffective.hasGroqCascade)
        }

        // Google Cloud Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(CenterBar)
                .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = "GOOGLE CLOUD (VERTEX AI)",
                color = EnglishAccent,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp,
            )

            KeyInputField(
                label = "Vertex AI API Key (Required)",
                helper = "Service-account-bound key starting with AQ.",
                value = geminiApiKey,
                onValueChange = { geminiApiKey = it },
                placeholder = if (buildConfigKeys.geminiApiKey.isNotBlank()) {
                    "Using build-time key (paste to override)"
                } else {
                    "AQ.…"
                },
                sensitive = true,
                onPaste = { readClipboard()?.let { geminiApiKey = it } },
            )

            KeyInputField(
                label = "Cloud TTS API Key (Optional)",
                helper = if (buildConfigKeys.googleCloudTtsKey.isNotBlank()) {
                    "Build-time Cloud TTS key is active; paste a key here to override it."
                } else {
                    "Standard AIza… key for faster Neural2 / Chirp 3 voices. Leave blank to use Gemini TTS."
                },
                value = googleCloudTtsKey,
                onValueChange = { googleCloudTtsKey = it },
                placeholder = if (buildConfigKeys.googleCloudTtsKey.isNotBlank()) {
                    "Using build-time key (paste to override)"
                } else {
                    "AIza…"
                },
                sensitive = true,
                onPaste = { readClipboard()?.let { googleCloudTtsKey = it } },
            )

            KeyInputField(
                label = "Google Cloud Project Number (Optional)",
                helper = "Numeric project number — only required for Gemini Live mode.",
                value = googleCloudProject,
                onValueChange = { googleCloudProject = it },
                placeholder = if (buildConfigKeys.googleCloudProject.isNotBlank()) {
                    "Using build-time project (enter to override)"
                } else {
                    "123456789012"
                },
                sensitive = false,
                keyboardType = KeyboardType.Number,
                onPaste = { readClipboard()?.let { googleCloudProject = it } },
            )
        }

        // Collapsible Groq + Cartesia Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(CenterBar)
                .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showOptionalGroq = !showOptionalGroq },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "GROQ + CARTESIA (OPTIONAL)",
                        color = VietnameseAccent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                    )
                    Text(
                        text = "Alternative engine (Whisper → Qwen → Sonic 3.5)",
                        color = TextMuted,
                        fontSize = 12.sp,
                    )
                }
                Icon(
                    imageVector = if (showOptionalGroq) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = if (showOptionalGroq) "Collapse" else "Expand",
                    tint = TextMuted,
                )
            }

            AnimatedVisibility(visible = showOptionalGroq) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    KeyInputField(
                        label = "Groq API Key",
                        helper = "Used for Whisper STT and Qwen translation.",
                        value = groqApiKey,
                        onValueChange = { groqApiKey = it },
                        placeholder = if (buildConfigKeys.groqApiKey.isNotBlank()) {
                            "Using build-time key (paste to override)"
                        } else {
                            "gsk_…"
                        },
                        sensitive = true,
                        onPaste = { readClipboard()?.let { groqApiKey = it } },
                    )

                    KeyInputField(
                        label = "Cartesia API Key",
                        helper = "Used for Sonic 3.5 speech synthesis.",
                        value = cartesiaApiKey,
                        onValueChange = { cartesiaApiKey = it },
                        placeholder = if (buildConfigKeys.cartesiaApiKey.isNotBlank()) {
                            "Using build-time key (paste to override)"
                        } else {
                            "sk_car_…"
                        },
                        sensitive = true,
                        onPaste = { readClipboard()?.let { cartesiaApiKey = it } },
                    )
                }
            }
        }

        // Save button
        Button(
            onClick = { onSave(draftSaved) },
            enabled = canSave,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = PlayingTeal,
                contentColor = TableBg,
                disabledContainerColor = CenterBar,
                disabledContentColor = TextMuted,
            ),
        ) {
            Text(
                text = if (canDismiss) "Save & Reconnect" else "Save & Start",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
        }

        if (!draftEffective.hasAnyBackend) {
            Text(
                text = "Paste your Vertex AI API key (AQ.…) above to enable Google Cascade.",
                color = TextMuted,
                fontSize = 12.sp,
            )
        }

        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun EngineReadyPill(label: String, ready: Boolean) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (ready) PlayingTeal.copy(alpha = 0.16f) else CenterBar)
            .border(
                1.dp,
                if (ready) PlayingTeal.copy(alpha = 0.6f) else Color.White.copy(alpha = 0.08f),
                RoundedCornerShape(999.dp),
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            Icons.Filled.CheckCircle,
            contentDescription = null,
            tint = if (ready) PlayingTeal else TextMuted.copy(alpha = 0.45f),
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = label,
            color = if (ready) PlayingTeal else TextMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun KeyInputField(
    label: String,
    helper: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    sensitive: Boolean,
    onPaste: () -> Unit,
    keyboardType: KeyboardType = KeyboardType.Ascii,
) {
    var revealed by remember { mutableStateOf(!sensitive) }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                color = TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(EnglishAccent.copy(alpha = 0.14f))
                    .clickable(onClick = onPaste)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    Icons.Filled.ContentPaste,
                    contentDescription = "Paste",
                    tint = EnglishAccent,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = "Paste",
                    color = EnglishAccent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        OutlinedTextField(
            value = value,
            onValueChange = { onValueChange(it.replace("\n", "").replace("\r", "")) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = {
                Text(
                    text = placeholder,
                    color = TextMuted.copy(alpha = 0.55f),
                    fontSize = 13.sp,
                )
            },
            visualTransformation = if (sensitive && !revealed) {
                PasswordVisualTransformation()
            } else {
                VisualTransformation.None
            },
            keyboardOptions = KeyboardOptions(
                keyboardType = keyboardType,
                autoCorrectEnabled = false,
            ),
            trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (sensitive && value.isNotEmpty()) {
                        IconButton(
                            onClick = { revealed = !revealed },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(
                                imageVector = if (revealed) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = if (revealed) "Hide" else "Show",
                                tint = TextMuted,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    if (value.isNotEmpty()) {
                        IconButton(
                            onClick = { onValueChange("") },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Clear,
                                contentDescription = "Clear",
                                tint = TextMuted,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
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

        Text(
            text = helper,
            color = TextMuted,
            fontSize = 11.sp,
            lineHeight = 15.sp,
        )
    }
}
