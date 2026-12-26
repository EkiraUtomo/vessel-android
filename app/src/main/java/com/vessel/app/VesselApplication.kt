package com.vessel.app

import android.app.Application
import com.vessel.app.data.SavedValuesStore
import com.vessel.app.engine.EngineController
import com.vessel.app.engine.EngineProcess

class VesselApplication : Application() {
    lateinit var savedValuesStore: SavedValuesStore
        private set

    lateinit var engineProcess: EngineProcess
        private set

    lateinit var engineController: EngineController
        private set

    override fun onCreate() {
        super.onCreate()
        savedValuesStore = SavedValuesStore(this)
        engineProcess = EngineProcess(this)
        engineController = EngineController(this, engineProcess)
    }
}
