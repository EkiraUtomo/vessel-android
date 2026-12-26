package com.vessel.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.vessel.app.model.SessionState
import com.vessel.app.ui.components.StatTile
import com.vessel.app.ui.components.formatDuration
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ResultScreen(
    sessionState: SessionState,
    onDone: () -> Unit,
    onRunAgain: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val totalValue = sessionState.summaryTotal ?: sessionState.total

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Result") }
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
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(
                        text = "Total: $totalValue",
                        style = MaterialTheme.typography.displaySmall,
                        fontFamily = FontFamily.Monospace
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        StatTile(
                            label = "Target",
                            value = sessionState.target.ifBlank { "—" },
                            monospace = true
                        )
                        StatTile(
                            label = "Profile",
                            value = sessionState.profile.label
                        )
                        StatTile(
                            label = "Instances",
                            value = sessionState.instances.toString(),
                            monospace = true
                        )
                        StatTile(
                            label = "Rate/s",
                            value = String.format(Locale.US, "%.1f", sessionState.rate),
                            monospace = true
                        )
                        StatTile(
                            label = "Uptime",
                            value = formatDuration(sessionState.elapsedSeconds),
                            monospace = true
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Button(
                onClick = onDone,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Done")
            }

            TextButton(
                onClick = onRunAgain,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Run again")
            }
        }
    }
}
