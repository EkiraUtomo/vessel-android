package com.vessel.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.vessel.app.model.ResolvePhase
import com.vessel.app.model.ResolveState
import com.vessel.app.ui.components.ValueResultCard

private val DirectValueRegex = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomScreen(
    resolveState: ResolveState,
    onDirectValue: (String) -> Unit,
    onResolve: (String) -> Unit,
    onSaveValue: (name: String, value: String) -> Unit,
    onContinue: (value: String) -> Unit,
    onBack: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    var input by remember { mutableStateOf("") }
    var saveEnabled by remember { mutableStateOf(false) }
    var saveName by remember { mutableStateOf("") }

    fun submit() {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return
        if (DirectValueRegex.matches(trimmed)) {
            onDirectValue(trimmed)
        } else {
            onResolve(trimmed)
        }
    }

    LaunchedEffect(resolveState.phase) {
        if (resolveState.phase == ResolvePhase.FAILED) {
            snackbarHostState.showSnackbar("Failed to resolve text")
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Custom value") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                singleLine = true,
                label = { Text("Value or text") },
                isError = resolveState.phase == ResolvePhase.FAILED,
                supportingText = if (resolveState.phase == ResolvePhase.FAILED) {
                    {
                        Text(
                            text = "Failed to resolve text",
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                } else {
                    null
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Go
                ),
                keyboardActions = KeyboardActions(
                    onGo = { submit() }
                ),
                modifier = Modifier.fillMaxWidth()
            )

            if (resolveState.phase != ResolvePhase.RESOLVING) {
                Button(
                    onClick = { submit() },
                    enabled = input.trim().isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Resolve")
                }
            }

            if (resolveState.phase == ResolvePhase.RESOLVING) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = "Resolving: ${resolveState.inputText}",
                    style = MaterialTheme.typography.bodyMedium
                )
            }

            if (resolveState.phase == ResolvePhase.RESOLVED && resolveState.value.isNotEmpty()) {
                val trimmedName = saveName.trim()
                val canContinue = !saveEnabled || (trimmedName.length in 1..40)
                ValueResultCard(
                    value = resolveState.value,
                    saveEnabled = saveEnabled,
                    onSaveEnabledChange = { saveEnabled = it },
                    saveName = saveName,
                    onSaveNameChange = { saveName = it },
                    continueEnabled = canContinue,
                    onContinue = {
                        if (saveEnabled && trimmedName.isNotEmpty()) {
                            onSaveValue(trimmedName, resolveState.value)
                        }
                        onContinue(resolveState.value)
                    }
                )
            }
        }
    }
}
