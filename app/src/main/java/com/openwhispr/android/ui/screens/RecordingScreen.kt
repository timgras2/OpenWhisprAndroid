package com.openwhispr.android.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.openwhispr.android.api.GroqApiClient
import com.openwhispr.android.audio.AudioRecorder
import com.openwhispr.android.data.SettingsRepository
import com.openwhispr.android.ui.theme.AccentPink
import com.openwhispr.android.ui.theme.AccentPurple
import com.openwhispr.android.ui.theme.RecordingRed
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class RecState { IDLE, RECORDING, TRANSCRIBING }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordingScreen(onNavigateToSettings: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboardManager = LocalClipboardManager.current

    val settingsRepo = remember { SettingsRepository(context) }
    val apiKey by settingsRepo.groqApiKey.collectAsState(initial = "")
    val whisperModel by settingsRepo.whisperModel.collectAsState(initial = SettingsRepository.DEFAULT_MODEL)

    var state by remember { mutableStateOf(RecState.IDLE) }
    var transcription by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var recordingSeconds by remember { mutableLongStateOf(0L) }

    val snackbarHostState = remember { SnackbarHostState() }
    val recorder = remember { AudioRecorder(context) }

    DisposableEffect(Unit) {
        onDispose { recorder.release() }
    }

    LaunchedEffect(state) {
        if (state == RecState.RECORDING) {
            recordingSeconds = 0L
            while (true) {
                delay(1_000)
                recordingSeconds++
            }
        }
    }

    var pendingAction by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && pendingAction) {
            pendingAction = false
            try {
                recorder.start()
                state = RecState.RECORDING
                errorMessage = null
            } catch (e: Exception) {
                errorMessage = "Mic error: ${e.message}"
            }
        } else if (!granted) {
            errorMessage = "Microphone permission is required"
        }
    }

    fun startRecording() {
        if (apiKey.isBlank()) {
            scope.launch { snackbarHostState.showSnackbar("Set your Groq API key in Settings first") }
            return
        }

        val hasPermission = ContextCompat.checkSelfPermission(
            context, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasPermission) {
            pendingAction = true
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }

        try {
            recorder.start()
            state = RecState.RECORDING
            errorMessage = null
            transcription = ""
        } catch (e: Exception) {
            errorMessage = "Mic error: ${e.message}"
        }
    }

    fun stopRecording() {
        val audioFile = recorder.stop()
        if (audioFile == null || !audioFile.exists()) {
            state = RecState.IDLE
            errorMessage = "Recording failed"
            return
        }

        state = RecState.TRANSCRIBING
        scope.launch {
            GroqApiClient(apiKey).transcribe(audioFile, whisperModel)
                .onSuccess { text ->
                    transcription = text
                    clipboardManager.setText(AnnotatedString(text))
                    state = RecState.IDLE
                    errorMessage = null
                    audioFile.delete()
                }
                .onFailure { e ->
                    state = RecState.IDLE
                    errorMessage = e.message ?: "Transcription failed"
                    audioFile.delete()
                }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "MindFlow",
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                actions = {
                    IconButton(onClick = onNavigateToSettings) {
                        Icon(
                            Icons.Default.Settings,
                            contentDescription = "Settings",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(0.3f))

            // Recording button or loading
            when (state) {
                RecState.TRANSCRIBING -> {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(160.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(160.dp),
                            strokeWidth = 4.dp,
                            color = AccentPurple,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        )
                        Text(
                            "Processing...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                else -> {
                    RecordButton(
                        isRecording = state == RecState.RECORDING,
                        onClick = {
                            when (state) {
                                RecState.RECORDING -> stopRecording()
                                RecState.IDLE -> startRecording()
                                else -> {}
                            }
                        }
                    )
                }
            }

            Spacer(Modifier.height(32.dp))

            // Status text
            when (state) {
                RecState.RECORDING -> {
                    Text(
                        text = formatDuration(recordingSeconds),
                        fontSize = 36.sp,
                        fontWeight = FontWeight.Medium,
                        color = RecordingRed,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Tap to stop",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                RecState.IDLE -> {
                    Text(
                        text = if (transcription.isNotEmpty()) "Tap to record again" else "Tap to record",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                else -> {}
            }

            // Error message
            AnimatedVisibility(
                visible = errorMessage != null,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                Text(
                    text = errorMessage ?: "",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 16.dp),
                )
            }

            Spacer(Modifier.weight(0.15f))

            // Transcription card
            AnimatedVisibility(
                visible = transcription.isNotEmpty() && state != RecState.TRANSCRIBING,
                enter = fadeIn() + scaleIn(initialScale = 0.95f),
            ) {
                TranscriptionCard(
                    transcription = transcription,
                    onCopy = {
                        clipboardManager.setText(AnnotatedString(transcription))
                    }
                )
            }

            Spacer(Modifier.weight(0.1f))
        }
    }
}

@Composable
private fun RecordButton(isRecording: Boolean, onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.94f else 1f,
        animationSpec = tween(100),
        label = "scale",
    )

    val infiniteTransition = rememberInfiniteTransition(label = "recording")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulse",
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(160.dp)
            .scale(scale * if (isRecording) pulseScale else 1f)
            .shadow(
                elevation = if (isRecording) 16.dp else 8.dp,
                shape = CircleShape,
                ambientColor = if (isRecording) RecordingRed else AccentPurple,
                spotColor = if (isRecording) RecordingRed else AccentPurple,
            )
            .clip(CircleShape)
            .background(
                brush = if (isRecording) {
                    Brush.linearGradient(
                        colors = listOf(RecordingRed, RecordingRed.copy(alpha = 0.85f))
                    )
                } else {
                    Brush.linearGradient(
                        colors = listOf(AccentPurple, AccentPink)
                    )
                }
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
    ) {
        Icon(
            imageVector = if (isRecording) Icons.Rounded.Stop else Icons.Rounded.Mic,
            contentDescription = if (isRecording) "Stop" else "Record",
            modifier = Modifier.size(56.dp),
            tint = Color.White,
        )
    }
}

@Composable
private fun TranscriptionCard(transcription: String, onCopy: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Transcription",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                IconButton(
                    onClick = onCopy,
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        Icons.Default.ContentCopy,
                        contentDescription = "Copy",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            Text(
                text = transcription,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp)
                    .verticalScroll(rememberScrollState()),
            )
        }
    }
}

private fun formatDuration(totalSeconds: Long): String {
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d:%02d".format(minutes, seconds)
}
