package com.vessel.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vessel.app.model.SessionMode
import com.vessel.app.model.SessionProfile
import com.vessel.app.model.SessionState
import com.vessel.app.ui.components.ConfirmDialog
import com.vessel.app.ui.components.StatTile
import com.vessel.app.ui.components.StatusDot
import com.vessel.app.ui.components.formatDataVolume
import com.vessel.app.ui.components.formatDuration
import com.vessel.app.ui.components.rememberPulseAlpha
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MonitorScreen(
    sessionState: SessionState,
    onAcknowledgeChange: () -> Unit,
    onStopConfirmed: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    var showStopDialog by remember { mutableStateOf(false) }
    val pulseAlpha = rememberPulseAlpha()

    LaunchedEffect(sessionState.lastChangeDetectedValue) {
        val detected = sessionState.lastChangeDetectedValue
        if (!detected.isNullOrBlank()) {
            snackbarHostState.showSnackbar("Change detected — $detected")
            onAcknowledgeChange()
        }
    }

    BackHandler {
        showStopDialog = true
    }

    if (showStopDialog) {
        ConfirmDialog(
            title = "Stop session?",
            confirmText = "Stop",
            onConfirm = {
                showStopDialog = false
                onStopConfirmed()
            },
            onDismiss = { showStopDialog = false }
        )
    }

    val isExtreme = sessionState.profile == SessionProfile.EXTREME
    val isWaiting = sessionState.mode == SessionMode.AUTO && sessionState.waitingForChange

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Vessel — Live Session") },
                actions = {
                    IconButton(onClick = { showStopDialog = true }) {
                        Icon(
                            imageVector = Icons.Default.Stop,
                            contentDescription = "Stop",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (isWaiting) {
                item {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        shape = MaterialTheme.shapes.large
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StatusDot(
                                color = MaterialTheme.colorScheme.tertiary,
                                pulsing = true
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = "Waiting for change…",
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                    }
                }
            } else {
                item {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        shape = MaterialTheme.shapes.large
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                AssistChip(
                                    onClick = {},
                                    label = { Text(sessionState.profile.label) }
                                )
                                StatTile(
                                    label = "Target",
                                    value = sessionState.target.ifBlank { "—" },
                                    monospace = true,
                                    valueColor = MaterialTheme.colorScheme.error
                                )
                                StatTile(
                                    label = "Instances",
                                    value = sessionState.instances.toString(),
                                    monospace = true
                                )
                                StatTile(
                                    label = "Streams",
                                    value = sessionState.streams.toString(),
                                    monospace = true
                                )
                                StatTile(
                                    label = "Uptime",
                                    value = formatDuration(sessionState.elapsedSeconds),
                                    monospace = true
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(24.dp)
                            ) {
                                Column {
                                    Text(
                                        text = "Total",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = sessionState.total.toString(),
                                        style = MaterialTheme.typography.titleLarge,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Column {
                                    Text(
                                        text = "Rate/s",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = String.format(Locale.US, "%.1f", sessionState.rate),
                                        style = MaterialTheme.typography.titleLarge,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.tertiary
                                    )
                                }
                            }
                        }
                    }
                }

                if (isExtreme) {
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.large,
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer
                            )
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "Total cycles: ${sessionState.total}",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                                Text(
                                    text = formatDataVolume(sessionState.total),
                                    style = MaterialTheme.typography.displaySmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                                Text(
                                    text = "Highest-impact profile",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                                AssistChip(
                                    onClick = {},
                                    label = { Text("CLI configuration active") }
                                )
                            }
                        }
                    }
                }

                items(
                    items = sessionState.instanceMetrics,
                    key = { it.instanceIndex }
                ) { row ->
                    val progress = ((row.count % 100L).toFloat() / 100f).coerceIn(0f, 1f)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "#${row.instanceIndex}",
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.width(36.dp)
                        )
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = row.count.toString(),
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodyMedium
                        )
                        if (row.streams > 1) {
                            Text(
                                text = "${row.streams} streams",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            item {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = if (isExtreme) "EXTREME PROFILE ACTIVE" else "RUNNING — tap Stop to end",
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = if (isExtreme) FontWeight.Bold else FontWeight.Medium,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier
                        .padding(vertical = 12.dp)
                        .alpha(if (isExtreme) pulseAlpha else 1f)
                )
            }
        }
    }
}
