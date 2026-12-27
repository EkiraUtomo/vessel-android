package com.vessel.app.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vessel.app.data.NetworkInfoProvider
import com.vessel.app.data.StorageMode
import com.vessel.app.data.StorageSettings
import com.vessel.app.model.BootstrapState
import com.vessel.app.model.CoreFileInfo
import com.vessel.app.model.CoreInstallResult
import com.vessel.app.model.VesselDiagnostics
import com.vessel.app.ui.components.StatusDot
import com.vessel.app.ui.components.rememberPulseAlpha
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    bootstrapState: BootstrapState,
    storageSettings: StorageSettings,
    coreInfo: CoreFileInfo,
    lastExitCode: Int?,
    lastError: String?,
    networkInfoProvider: NetworkInfoProvider,
    onCollectDiagnostics: () -> VesselDiagnostics,
    onSaveIp: (name: String, ip: String) -> Boolean,
    onSelectAppStorage: () -> Unit,
    onSelectExternalFolder: (Uri) -> Result<StorageSettings>,
    onInstallCore: () -> Result<CoreInstallResult>,
    onUploadCore: (Uri) -> Result<CoreInstallResult>,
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
    var diagnostics by remember { mutableStateOf(onCollectDiagnostics()) }
    var showSaveIpDialog by remember { mutableStateOf(false) }
    var saveIpName by remember { mutableStateOf("Wi-Fi") }

    LaunchedEffect(lastExitCode, lastError, bootstrapState.isComplete) {
        diagnostics = onCollectDiagnostics()
    }

    val corePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val result = onUploadCore(uri)
            diagnostics = onCollectDiagnostics()
            scope.launch {
                result.onSuccess { res ->
                    snackbarHostState.showSnackbar(
                        "Core uploaded: ${res.hashPrefix} (${res.lineCount} lines)"
                    )
                }.onFailure { err ->
                    snackbarHostState.showSnackbar(err.message ?: "Upload failed")
                }
            }
        }
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            val result = onSelectExternalFolder(uri)
            diagnostics = onCollectDiagnostics()
            scope.launch {
                result.onSuccess { s ->
                    snackbarHostState.showSnackbar("Storage: ${s.externalPath}")
                }.onFailure { err ->
                    snackbarHostState.showSnackbar(err.message ?: "Could not use folder")
                }
            }
        }
    }

    if (showSaveIpDialog && netSnapshot.wifiIp.isNotBlank()) {
        AlertDialog(
            onDismissRequest = { showSaveIpDialog = false },
            title = { Text("Save IP value") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = netSnapshot.wifiIp,
                        style = MaterialTheme.typography.titleMedium,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.primary
                    )
                    OutlinedTextField(
                        value = saveIpName,
                        onValueChange = { if (it.length <= 40) saveIpName = it },
                        singleLine = true,
                        label = { Text("Name") },
                        supportingText = { Text("${saveIpName.trim().length}/40") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = saveIpName.trim().isNotEmpty(),
                    onClick = {
                        val saved = onSaveIp(saveIpName.trim(), netSnapshot.wifiIp)
                        showSaveIpDialog = false
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                if (saved) "IP saved" else "Already saved"
                            )
                        }
                    }
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSaveIpDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Vessel",
                        fontWeight = FontWeight.SemiBold
                    )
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
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Environment + Network + Core Hero Card
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Status pill header
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = if (bootstrapState.isComplete) {
                                Color(0xFF2E7D32).copy(alpha = 0.14f)
                            } else {
                                MaterialTheme.colorScheme.errorContainer
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                StatusDot(
                                    color = if (bootstrapState.isComplete) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error,
                                    size = 8.dp,
                                    pulsing = !bootstrapState.isComplete
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (bootstrapState.isComplete) "Arch Linux ready" else "Setup required",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }

                        TextButton(onClick = onOpenSetup) {
                            Text(if (bootstrapState.isComplete) "Status" else "Setup")
                        }
                    }

                    HorizontalDivider()

                    // Live Network & Save IP row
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
                                style = MaterialTheme.typography.titleMedium,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        if (netSnapshot.wifiIp.isNotBlank()) {
                            IconButton(
                                onClick = {
                                    saveIpName = netSnapshot.networkType
                                    showSaveIpDialog = true
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.BookmarkAdd,
                                    contentDescription = "Save IP",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        IconButton(onClick = { netSnapshot = networkInfoProvider.getSnapshot() }) {
                            Icon(Icons.Default.Refresh, contentDescription = "Refresh network")
                        }
                    }

                    HorizontalDivider()

                    // Storage location row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (storageSettings.mode == StorageMode.EXTERNAL_FOLDER) "External folder" else "App storage",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = if (storageSettings.mode == StorageMode.EXTERNAL_FOLDER) {
                                    storageSettings.externalPath.ifBlank { "Not selected" }
                                } else {
                                    "Erased on uninstall"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontFamily = if (storageSettings.mode == StorageMode.EXTERNAL_FOLDER) FontFamily.Monospace else FontFamily.Default
                            )
                        }
                        IconButton(onClick = { folderPickerLauncher.launch(null) }) {
                            Icon(Icons.Default.FolderOpen, contentDescription = "Choose storage folder")
                        }
                    }

                    HorizontalDivider()

                    // Core install & upload controls
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column {
                            Text(
                                text = "Core",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = if (coreInfo.installed) {
                                    "${coreInfo.fileName} (${coreInfo.sha256Prefix.ifBlank { "—" }})"
                                } else {
                                    "No core copied yet"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = if (coreInfo.installed) FontFamily.Monospace else FontFamily.Default,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilledTonalButton(
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    val result = onInstallCore()
                                    diagnostics = onCollectDiagnostics()
                                    scope.launch {
                                        result.onSuccess { res ->
                                            snackbarHostState.showSnackbar(
                                                "Core installed: ${res.hashPrefix} (${res.lineCount} lines)"
                                            )
                                        }.onFailure { err ->
                                            snackbarHostState.showSnackbar(
                                                err.message ?: "Install core failed"
                                            )
                                        }
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.InstallMobile,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Install Core")
                            }
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                onClick = { corePickerLauncher.launch(arrayOf("*/*")) }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.UploadFile,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Upload Core")
                            }
                        }
                    }
                }
            }

            // Compact Diagnostics card
            DiagnosticsCard(
                diagnostics = diagnostics,
                onRefresh = { diagnostics = onCollectDiagnostics() }
            )

            // 6-action menu
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer
                )
            ) {
                MenuRow(
                    icon = Icons.Default.MyLocation,
                    iconBg = MaterialTheme.colorScheme.primaryContainer,
                    iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                    headline = "Auto value",
                    supporting = "Fetch a value",
                    onClick = onAutoValue
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                MenuRow(
                    icon = Icons.Default.Bookmark,
                    iconBg = MaterialTheme.colorScheme.secondaryContainer,
                    iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                    headline = "Use saved value",
                    supporting = "Pick from saved_values.conf",
                    onClick = onUseSaved
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                MenuRow(
                    icon = Icons.Default.Edit,
                    iconBg = MaterialTheme.colorScheme.tertiaryContainer,
                    iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                    headline = "Custom value",
                    supporting = "Resolve text to a value",
                    onClick = onCustomValue
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                MenuRow(
                    icon = Icons.Default.Settings,
                    iconBg = MaterialTheme.colorScheme.surfaceContainerHighest,
                    iconTint = MaterialTheme.colorScheme.onSurfaceVariant,
                    headline = "Manage saved values",
                    supporting = "View / delete",
                    onClick = onManageSaved
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                MenuRow(
                    icon = Icons.Default.Wifi,
                    iconBg = MaterialTheme.colorScheme.secondaryContainer,
                    iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                    headline = "Watcher",
                    supporting = "Record changes",
                    onClick = onWatcher
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                ListItem(
                    leadingContent = {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .alpha(pulseAlpha)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.errorContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Bolt,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    },
                    headlineContent = {
                        Text(
                            text = "AUTO-SESSION",
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.alpha(pulseAlpha)
                        )
                    },
                    supportingContent = { Text("Auto-start on change") },
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Badge(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            ) {
                                Text("AUTO")
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    modifier = Modifier.clickable(onClick = onAutoSession)
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

@Composable
private fun DiagnosticsCard(
    diagnostics: VesselDiagnostics,
    onRefresh: () -> Unit
) {
    val matchLabel = when {
        diagnostics.assetHashPrefix == null -> "ASSET MISSING"
        diagnostics.installedHashPrefix == null -> "NOT INSTALLED"
        diagnostics.hashesMatch -> "MATCH"
        else -> "MISMATCH"
    }
    val matchBg = when {
        diagnostics.hashesMatch -> Color(0xFF2E7D32).copy(alpha = 0.14f)
        else -> MaterialTheme.colorScheme.errorContainer
    }
    val matchFg = when {
        diagnostics.hashesMatch -> Color(0xFF2E7D32)
        else -> MaterialTheme.colorScheme.onErrorContainer
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Diagnostics",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = matchBg
                    ) {
                        Text(
                            text = matchLabel,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = matchFg
                        )
                    }
                }
                TextButton(onClick = onRefresh) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Refresh")
                }
            }

            DiagRow("Version", "${diagnostics.versionName} (${diagnostics.versionCode})")
            DiagRow(
                "Asset core",
                if (diagnostics.assetHashPrefix != null) {
                    "${diagnostics.assetHashPrefix} · ${diagnostics.assetLineCount ?: 0} lines"
                } else {
                    "assets/core/core.sh not found"
                }
            )
            DiagRow(
                "Rootfs core",
                if (diagnostics.installedHashPrefix != null) {
                    "${diagnostics.installedHashPrefix} · ${diagnostics.installedLineCount ?: 0} lines"
                } else {
                    "not installed"
                }
            )
            DiagRow(
                "Flags",
                "bootstrap=${boolLabel(diagnostics.bootstrapReady)}  proot=${boolLabel(diagnostics.prootReady)}  arch=${boolLabel(diagnostics.archRootfsReady)}"
            )
            DiagRow(
                "Last exit",
                diagnostics.lastExitCode?.toString() ?: "—"
            )
            if (!diagnostics.lastError.isNullOrBlank()) {
                Text(
                    text = diagnostics.lastError,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun DiagRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun boolLabel(flag: Boolean): String = if (flag) "yes" else "no"

@Composable
private fun MenuRow(
    icon: ImageVector,
    iconBg: Color,
    iconTint: Color,
    headline: String,
    supporting: String,
    onClick: () -> Unit
) {
    ListItem(
        leadingContent = {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(iconBg),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(20.dp)
                )
            }
        },
        headlineContent = {
            Text(
                text = headline,
                fontWeight = FontWeight.Medium
            )
        },
        supportingContent = { Text(supporting) },
        trailingContent = {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        modifier = Modifier.clickable(onClick = onClick)
    )
}
