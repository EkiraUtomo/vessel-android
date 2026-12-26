package com.vessel.app.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Badge
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.vessel.app.data.NetworkInfoProvider
import com.vessel.app.model.BootstrapState
import com.vessel.app.model.CoreFileInfo
import com.vessel.app.ui.components.StatusDot
import com.vessel.app.ui.components.rememberPulseAlpha
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    bootstrapState: BootstrapState,
    coreInfo: CoreFileInfo,
    networkInfoProvider: NetworkInfoProvider,
    onUploadCore: (Uri) -> Result<CoreFileInfo>,
    onOpenSetup: () -> Unit,
    onAutoValue: () -> Unit,
    onUseSaved: () -> Unit,
    onCustomValue: () -> Unit,
    onManageSaved: () -> Unit,
    onWatcher: () -> Unit,
    onAutoSession: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val pulseAlpha = rememberPulseAlpha()
    var netSnapshot by remember { mutableStateOf(networkInfoProvider.getSnapshot()) }

    val corePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val result = onUploadCore(uri)
            scope.launch {
                result.onSuccess { info ->
                    snackbarHostState.showSnackbar("Core uploaded: ${info.fileName}")
                }.onFailure { err ->
                    snackbarHostState.showSnackbar(err.message ?: "Upload failed")
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Vessel") }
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
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val envColor = if (bootstrapState.isComplete) {
                                Color(0xFF2E7D32)
                            } else {
                                MaterialTheme.colorScheme.error
                            }
                            StatusDot(
                                color = envColor,
                                pulsing = !bootstrapState.isComplete
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = if (bootstrapState.isComplete) "Arch Linux ready" else "Setup required",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        TextButton(onClick = onOpenSetup) {
                            Text(if (bootstrapState.isComplete) "Status" else "Setup")
                        }
                    }

                    HorizontalDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = netSnapshot.networkType,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = netSnapshot.wifiIp.ifBlank { "—" },
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        IconButton(onClick = { netSnapshot = networkInfoProvider.getSnapshot() }) {
                            Icon(Icons.Default.Refresh, contentDescription = "Refresh network")
                        }
                    }

                    HorizontalDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (coreInfo.installed) coreInfo.fileName else "No core uploaded",
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = if (coreInfo.installed) FontFamily.Monospace else FontFamily.Default
                            )
                            if (coreInfo.installed) {
                                Text(
                                    text = "${coreInfo.sizeBytes} B • ${coreInfo.updatedAt}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        FilledTonalButton(
                            onClick = { corePickerLauncher.launch(arrayOf("*/*")) }
                        ) {
                            Icon(
                                imageVector = Icons.Default.UploadFile,
                                contentDescription = null
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Upload core")
                        }
                    }
                }
            }

            OutlinedCard(
                modifier = Modifier.fillMaxWidth()
            ) {
                ListItem(
                    leadingContent = {
                        Icon(Icons.Default.MyLocation, contentDescription = null)
                    },
                    headlineContent = { Text("Auto value") },
                    supportingContent = { Text("Fetch a value") },
                    modifier = Modifier.clickable(onClick = onAutoValue)
                )
                HorizontalDivider()
                ListItem(
                    leadingContent = {
                        Icon(Icons.Default.Bookmark, contentDescription = null)
                    },
                    headlineContent = { Text("Use saved value") },
                    supportingContent = { Text("Pick from saved_values.conf") },
                    modifier = Modifier.clickable(onClick = onUseSaved)
                )
                HorizontalDivider()
                ListItem(
                    leadingContent = {
                        Icon(Icons.Default.Edit, contentDescription = null)
                    },
                    headlineContent = { Text("Custom value") },
                    supportingContent = { Text("Resolve text to a value") },
                    modifier = Modifier.clickable(onClick = onCustomValue)
                )
                HorizontalDivider()
                ListItem(
                    leadingContent = {
                        Icon(Icons.Default.Settings, contentDescription = null)
                    },
                    headlineContent = { Text("Manage saved values") },
                    supportingContent = { Text("View / delete") },
                    modifier = Modifier.clickable(onClick = onManageSaved)
                )
                HorizontalDivider()
                ListItem(
                    leadingContent = {
                        Icon(Icons.Default.Wifi, contentDescription = null)
                    },
                    headlineContent = { Text("Watcher") },
                    supportingContent = { Text("Record changes") },
                    modifier = Modifier.clickable(onClick = onWatcher)
                )
                HorizontalDivider()
                ListItem(
                    leadingContent = {
                        Icon(
                            imageVector = Icons.Default.Bolt,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.alpha(pulseAlpha)
                        )
                    },
                    headlineContent = {
                        Text(
                            text = "AUTO-SESSION",
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.alpha(pulseAlpha)
                        )
                    },
                    supportingContent = { Text("Auto-start on change") },
                    trailingContent = {
                        Badge(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        ) {
                            Text("AUTO")
                        }
                    },
                    modifier = Modifier.clickable(onClick = onAutoSession)
                )
            }

            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}
