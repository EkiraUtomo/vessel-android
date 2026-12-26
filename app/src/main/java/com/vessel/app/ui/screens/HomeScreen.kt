package com.vessel.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Badge
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import com.vessel.app.ui.components.rememberPulseAlpha

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onAutoValue: () -> Unit,
    onUseSaved: () -> Unit,
    onCustomValue: () -> Unit,
    onManageSaved: () -> Unit,
    onWatcher: () -> Unit,
    onAutoSession: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val pulseAlpha = rememberPulseAlpha()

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
                .padding(16.dp)
        ) {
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
        }
    }
}
