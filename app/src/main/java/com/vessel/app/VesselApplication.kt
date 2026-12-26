package com.vessel.app

import android.app.Application
import com.vessel.app.data.CoreManager
import com.vessel.app.data.NetworkInfoProvider
import com.vessel.app.data.SavedValuesStore
import com.vessel.app.data.StorageConfig
import com.vessel.app.engine.BootstrapManager
import com.vessel.app.engine.EngineController
import com.vessel.app.engine.EngineProcess

class VesselApplication : Application() {
    lateinit var savedValuesStore: SavedValuesStore
        private set

    lateinit var networkInfoProvider: NetworkInfoProvider
        private set

    lateinit var storageConfig: StorageConfig
        private set

    lateinit var coreManager: CoreManager
        private set

    lateinit var bootstrapManager: BootstrapManager
        private set

    lateinit var engineProcess: EngineProcess
        private set

    lateinit var engineController: EngineController
        private set

    override fun onCreate() {
        super.onCreate()
        savedValuesStore = SavedValuesStore(this)
        networkInfoProvider = NetworkInfoProvider(this)
        storageConfig = StorageConfig(this)
        coreManager = CoreManager(this)
        bootstrapManager = BootstrapManager(this, networkInfoProvider, storageConfig)
        engineProcess = EngineProcess(this, coreManager, bootstrapManager)
        engineController = EngineController(this, engineProcess)
    }
}
