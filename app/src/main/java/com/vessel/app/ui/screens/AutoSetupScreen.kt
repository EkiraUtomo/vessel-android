package com.vessel.app.ui.screens

import androidx.compose.runtime.Composable
import com.vessel.app.model.SessionMode
import com.vessel.app.model.SessionProfile

@Composable
fun AutoSetupScreen(
    elevatedPermissionHint: Boolean,
    onDismissElevationHint: () -> Unit,
    onStart: (instances: Int, profile: SessionProfile) -> Unit,
    onBack: () -> Unit
) {
    SessionConfigScreen(
        target = "",
        mode = SessionMode.AUTO,
        elevatedPermissionHint = elevatedPermissionHint,
        onDismissElevationHint = onDismissElevationHint,
        onStart = onStart,
        onBack = onBack
    )
}
