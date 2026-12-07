package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.assistant.LocalAssistantViewModel
import com.example.assistant.LocalVoiceController

@Composable
fun LocalAssistantScreen(
    assistantViewModel: LocalAssistantViewModel = viewModel()
) {
    val state by assistantViewModel.state.collectAsStateWithLifecycle()
    var input by rememberSaveable { mutableStateOf("") }
    var voiceError by rememberSaveable { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val context = LocalContext.current
    val voiceController = remember(context) { LocalVoiceController(context) }
    val microphonePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            voiceError = null
            voiceController.startListening(
                onResult = { phrase -> input = phrase },
                onFailure = { message -> voiceError = message }
            )
        } else {
            voiceError = "Microphone permission was not granted."
        }
    }

    DisposableEffect(voiceController) {
        onDispose { voiceController.shutdown() }
    }

    LaunchedEffect(state.messages.size, state.messages.lastOrNull()?.text) {
        if (state.messages.isNotEmpty()) listState.animateScrollToItem(state.messages.lastIndex)
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = "Smaranam Assistant",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = when {
                    state.ready -> "Running locally on this device · ${state.backendLabel}"
                    state.loading -> "Loading the on-device language model…"
                    state.downloading -> "Downloading the local model…"
                    state.modelInstalled -> "Local model downloaded · ready to start"
                    else -> "Private, on-device AI · no Gemini connection"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (!state.modelInstalled && !state.downloading) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Install the local AI model", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Smaranam will download Qwen3 0.6B (about 328 MiB (around 344 MB)) once. The model then runs on your phone, including offline.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Button(onClick = assistantViewModel::downloadModel, modifier = Modifier.fillMaxWidth()) {
                        Text("Download local model · 328 MiB")
                    }
                }
            }
        }

        if (state.downloading) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LinearProgressIndicator(
                    progress = { state.downloadProgress },
                    modifier = Modifier.fillMaxWidth()
                )
                Text("${(state.downloadProgress * 100).toInt()}% downloaded", style = MaterialTheme.typography.bodySmall)
            }
        }

        if (state.modelInstalled && !state.ready && !state.loading && !state.downloading) {
            Button(onClick = assistantViewModel::loadModel, modifier = Modifier.fillMaxWidth()) {
                Text("Start local assistant")
            }
        }

        if (state.loading) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator()
                Text(" Preparing local model…", style = MaterialTheme.typography.bodyMedium)
            }
        }

        state.error?.let { message ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
            ) {
                Text(
                    text = message,
                    modifier = Modifier.padding(12.dp),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        if (state.ready) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                val lastAnswer = state.messages.lastOrNull { !it.isUser }?.text.orEmpty()
                TextButton(
                    onClick = {
                        voiceError = if (voiceController.speak(lastAnswer)) null
                        else "No offline text-to-speech voice is installed. No online voice was used."
                    },
                    enabled = lastAnswer.isNotBlank() && !state.busy
                ) {
                    Text("Read aloud")
                }
                TextButton(onClick = assistantViewModel::clearConversation, enabled = !state.busy) {
                    Text("New conversation")
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxWidth().height(280.dp),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (state.messages.isEmpty()) {
                    item {
                        Text(
                            "Hare Krishna. Ask me a question. In this first version, answers are generated locally and I will tell you when I do not know.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                items(state.messages, key = { it.id }) { message ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (message.isUser) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant
                        )
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(
                                text = if (message.isUser) "You" else "Smaranam · Local AI",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = message.text.ifBlank { if (state.busy) "Thinking…" else "" },
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.width(230.dp),
                    placeholder = { Text("Ask Smaranam…") },
                    maxLines = 4,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = {
                        assistantViewModel.sendMessage(input)
                        input = ""
                    })
                )
                Button(
                    onClick = {
                        if (voiceController.isOnDeviceRecognitionAvailable) {
                            microphonePermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                        } else {
                            voiceError = "On-device speech recognition is unavailable. No online fallback will be used."
                        }
                    },
                    enabled = !state.busy
                ) {
                    Text("Mic")
                }
                Button(
                    onClick = {
                        assistantViewModel.sendMessage(input)
                        input = ""
                    },
                    enabled = input.isNotBlank() && !state.busy
                ) {
                    Text("Send")
                }
            }
            voiceError?.let { message ->
                Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        } else {
            Spacer(Modifier.height(16.dp))
            Text(
                "The assistant is separate from Smaranam's existing visual-protection models. This language model is stored in app-private storage and is not included in the APK.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
