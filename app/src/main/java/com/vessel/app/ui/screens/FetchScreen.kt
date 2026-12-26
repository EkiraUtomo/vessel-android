package com.vessel.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vessel.app.model.FetchPhase
import com.vessel.app.model.FetchState
import com.vessel.app.ui.components.ValueResultCard

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FetchScreen(
    fetchState: FetchState,
    onStartFetch: () -> Unit,
    onSaveValue: (name: String, value: String) -> Unit,
    onContinue: (value: String) -> Unit,
    onBack: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    var saveEnabled by remember { mutableStateOf(false) }
    var saveName by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        if (fetchState.phase == FetchPhase.IDLE) {
            onStartFetch()
        }
    }

    LaunchedEffect(fetchState.phase) {
        if (fetchState.phase == FetchPhase.FAILED) {
            snackbarHostState.showSnackbar("Failed to get value")
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Auto value") },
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
            when (fetchState.phase) {
                FetchPhase.IDLE,
                FetchPhase.FETCHING -> {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        text = "Getting value…",
                        style = MaterialTheme.typography.bodyLarge
                    )
                }

                FetchPhase.FETCHED,
                FetchPhase.SAVING -> {
                    val trimmedName = saveName.trim()
                    val canContinue = !saveEnabled || (trimmedName.length in 1..40)
                    ValueResultCard(
                        value = fetchState.value,
                        saveEnabled = saveEnabled,
                        onSaveEnabledChange = { saveEnabled = it },
                        saveName = saveName,
                        onSaveNameChange = { saveName = it },
                        continueEnabled = canContinue,
                        onContinue = {
                            if (saveEnabled && trimmedName.isNotEmpty()) {
                                onSaveValue(trimmedName, fetchState.value)
                            }
                            onContinue(fetchState.value)
                        }
                    )
                }

                FetchPhase.FAILED -> {
                    Text(
                        text = "Failed to get value",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(onClick = onStartFetch) {
                            Text("Retry")
                        }
                        TextButton(onClick = onBack) {
                            Text("Back")
                        }
                    }
                }
            }
        }
    }
}
