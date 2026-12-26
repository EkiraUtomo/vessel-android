package com.vessel.app

import androidx.compose.runtime.Composable
import com.vessel.app.data.SavedValuesStore
import com.vessel.app.engine.EngineController
import com.vessel.app.navigation.VesselNavHost

@Composable
fun VesselApp(
    savedValuesStore: SavedValuesStore,
    engineController: EngineController
) {
    VesselNavHost(
        savedValuesStore = savedValuesStore,
        engineController = engineController
    )
}
