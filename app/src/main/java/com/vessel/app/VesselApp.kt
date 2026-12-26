package com.vessel.app

import androidx.compose.runtime.Composable
import com.vessel.app.data.CoreManager
import com.vessel.app.data.NetworkInfoProvider
import com.vessel.app.data.SavedValuesStore
import com.vessel.app.engine.BootstrapManager
import com.vessel.app.engine.EngineController
import com.vessel.app.navigation.VesselNavHost

@Composable
fun VesselApp(
    savedValuesStore: SavedValuesStore,
    networkInfoProvider: NetworkInfoProvider,
    coreManager: CoreManager,
    bootstrapManager: BootstrapManager,
    engineController: EngineController
) {
    VesselNavHost(
        savedValuesStore = savedValuesStore,
        networkInfoProvider = networkInfoProvider,
        coreManager = coreManager,
        bootstrapManager = bootstrapManager,
        engineController = engineController
    )
}
