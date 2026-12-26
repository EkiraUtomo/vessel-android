package com.vessel.app.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.vessel.app.model.SessionMode
import com.vessel.app.model.SessionProfile
import com.vessel.app.ui.components.ExtremeProfileConfirmDialog
import com.vessel.app.ui.components.StatTile
import com.vessel.app.ui.components.profileColor
import com.vessel.app.ui.components.rememberPulseAlpha
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SessionConfigScreen(
    target: String,
    mode: SessionMode,
    elevatedPermissionHint: Boolean,
    onDismissElevationHint: () -> Unit,
    onStart: (instances: Int, profile: SessionProfile) -> Unit,
    onBack: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    var instances by remember { mutableIntStateOf(1) }
    var instancesText by remember { mutableStateOf("1") }
    var selectedProfile by remember { mutableStateOf(SessionProfile.STANDARD) }
    var showExtremeDialog by remember { mutableStateOf(false) }
    var extremeConfirmText by remember { mutableStateOf("") }

    var countingDown by remember { mutableStateOf(false) }
    var countdownRemaining by remember { mutableIntStateOf(3) }
    var countdownProgress by remember { mutableFloatStateOf(0f) }

    val pulseAlpha = rememberPulseAlpha()

    LaunchedEffect(countingDown) {
        if (countingDown) {
            val totalMs = 3000L
            val stepMs = 50L
            var elapsed = 0L
            while (elapsed < totalMs) {
                countdownProgress = elapsed.toFloat() / totalMs.toFloat()
                countdownRemaining = ((totalMs - elapsed + 999L) / 1000L).toInt().coerceIn(1, 3)
                delay(stepMs)
                elapsed += stepMs
            }
            countdownProgress = 1f
            onStart(instances, selectedProfile)
        }
    }

    if (showExtremeDialog) {
        ExtremeProfileConfirmDialog(
            input = extremeConfirmText,
            onInputChange = { extremeConfirmText = it },
            onConfirm = {
                selectedProfile = SessionProfile.EXTREME
                extremeConfirmText = ""
                showExtremeDialog = false
            },
            onCancel = {
                selectedProfile = SessionProfile.MAXIMUM
                extremeConfirmText = ""
                showExtremeDialog = false
            }
        )
    }

    fun updateInstances(newValue: Int) {
        val clamped = newValue.coerceIn(1, 64)
        instances = clamped
        instancesText = clamped.toString()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (mode == SessionMode.AUTO) "Auto-Session" else "Session Config") },
                navigationIcon = {
                    IconButton(onClick = onBack, enabled = !countingDown) {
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
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (elevatedPermissionHint) {
                AssistChip(
                    onClick = onDismissElevationHint,
                    label = { Text("elevated permission required for this profile") }
                )
            }

            Text(
                text = "Instances",
                style = MaterialTheme.typography.titleMedium
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                IconButton(
                    onClick = { updateInstances(instances - 1) },
                    enabled = !countingDown && instances > 1
                ) {
                    Icon(Icons.Default.Remove, contentDescription = "Decrease")
                }
                OutlinedTextField(
                    value = instancesText,
                    onValueChange = { raw ->
                        val digits = raw.filter { it.isDigit() }
                        instancesText = digits
                        digits.toIntOrNull()?.let {
                            instances = it.coerceIn(1, 64)
                        }
                    },
                    singleLine = true,
                    enabled = !countingDown,
                    label = { Text("Instances") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = { updateInstances(instances + 1) },
                    enabled = !countingDown && instances < 64
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Increase")
                }
            }
            Slider(
                value = instances.toFloat(),
                onValueChange = { updateInstances(it.toInt()) },
                enabled = !countingDown,
                valueRange = 1f..64f
            )

            Text(
                text = "Profile",
                style = MaterialTheme.typography.titleMedium
            )
            Card(shape = MaterialTheme.shapes.large) {
                SessionProfile.entries.forEachIndexed { index, profile ->
                    val barColor = profileColor(profile)
                    val isExtreme = profile == SessionProfile.EXTREME
                    val isMaximum = profile == SessionProfile.MAXIMUM

                    val onPickProfile = {
                        if (!countingDown) {
                            if (profile == SessionProfile.EXTREME) {
                                extremeConfirmText = ""
                                showExtremeDialog = true
                            } else {
                                selectedProfile = profile
                            }
                        }
                    }

                    ListItem(
                        leadingContent = {
                            Box(
                                modifier = Modifier
                                    .width(4.dp)
                                    .height(36.dp)
                                    .alpha(if (isExtreme) pulseAlpha else 1f)
                                    .background(barColor)
                            )
                        },
                        headlineContent = {
                            Text(
                                text = profile.label,
                                fontWeight = if (isMaximum || isExtreme) FontWeight.Bold else FontWeight.Normal,
                                color = if (profile.id >= 3) barColor else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.alpha(if (isExtreme) pulseAlpha else 1f)
                            )
                        },
                        supportingContent = { Text(profile.subtitle) },
                        trailingContent = {
                            RadioButton(
                                selected = selectedProfile == profile,
                                onClick = onPickProfile,
                                enabled = !countingDown
                            )
                        },
                        modifier = Modifier.clickable(onClick = onPickProfile)
                    )
                    if (index < SessionProfile.entries.lastIndex) {
                        HorizontalDivider()
                    }
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        StatTile(label = "Profile", value = selectedProfile.label)
                        StatTile(label = "Instances", value = instances.toString(), monospace = true)
                        StatTile(
                            label = "Target",
                            value = target.ifBlank { if (mode == SessionMode.AUTO) "Auto" else "—" },
                            monospace = true
                        )
                    }
                    if (mode == SessionMode.AUTO) {
                        Spacer(modifier = Modifier.height(8.dp))
                        AssistChip(
                            onClick = {},
                            label = { Text("AUTO-SESSION") }
                        )
                    }
                }
            }

            if (countingDown) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(
                            progress = { countdownProgress },
                            modifier = Modifier.size(64.dp)
                        )
                        Text(
                            text = countdownRemaining.toString(),
                            style = MaterialTheme.typography.headlineSmall,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    LinearProgressIndicator(
                        progress = { countdownProgress },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            } else {
                val startEnabled = mode == SessionMode.AUTO || target.isNotBlank()
                Button(
                    onClick = { countingDown = true },
                    enabled = startEnabled,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Start session")
                }
            }
        }
    }
}
