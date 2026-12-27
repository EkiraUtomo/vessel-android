package com.vessel.app.navigation

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.vessel.app.data.CoreManager
import com.vessel.app.data.NetworkInfoProvider
import com.vessel.app.data.SavedValuesStore
import com.vessel.app.data.StorageConfig
import com.vessel.app.engine.BootstrapManager
import com.vessel.app.engine.EngineController
import com.vessel.app.engine.EngineService
import com.vessel.app.model.SessionMode
import com.vessel.app.ui.screens.AutoSetupScreen
import com.vessel.app.ui.screens.BootstrapScreen
import com.vessel.app.ui.screens.CustomScreen
import com.vessel.app.ui.screens.FetchScreen
import com.vessel.app.ui.screens.HomeScreen
import com.vessel.app.ui.screens.ManageSavedScreen
import com.vessel.app.ui.screens.MonitorScreen
import com.vessel.app.ui.screens.ResultScreen
import com.vessel.app.ui.screens.SavedPickerScreen
import com.vessel.app.ui.screens.SessionConfigScreen
import com.vessel.app.ui.screens.SplashScreen
import com.vessel.app.ui.screens.WatcherScreen

object Routes {
    const val SPLASH = "splash"
    const val BOOTSTRAP = "bootstrap"
    const val HOME = "home"
    const val FETCH = "fetch"
    const val SAVED_PICKER = "saved_picker"
    const val CUSTOM = "custom"
    const val MANAGE_SAVED = "manage_saved"
    const val WATCHER = "watcher"
    const val AUTO_SETUP = "auto_setup"
    const val SESSION_CONFIG = "session_config"
    const val MONITOR = "monitor"
    const val RESULT = "result"

    fun sessionConfig(mode: SessionMode, target: String = ""): String {
        val encoded = Uri.encode(target)
        return "$SESSION_CONFIG?mode=${mode.name}&target=$encoded"
    }
}

@Composable
fun VesselNavHost(
    savedValuesStore: SavedValuesStore,
    networkInfoProvider: NetworkInfoProvider,
    storageConfig: StorageConfig,
    coreManager: CoreManager,
    bootstrapManager: BootstrapManager,
    engineController: EngineController
) {
    val navController = rememberNavController()
    val context = LocalContext.current
    val cliState by engineController.state.collectAsState()
    val savedItems by savedValuesStore.items.collectAsState()
    val bootstrapState by bootstrapManager.state.collectAsState()
    val storageSettings by storageConfig.settings.collectAsState()
    val coreInfo by coreManager.info.collectAsState()

    NavHost(
        navController = navController,
        startDestination = Routes.SPLASH
    ) {
        composable(Routes.SPLASH) {
            SplashScreen(
                onReady = {
                    val next = if (bootstrapManager.isReady) Routes.HOME else Routes.BOOTSTRAP
                    navController.navigate(next) {
                        popUpTo(Routes.SPLASH) { inclusive = true }
                    }
                }
            )
        }

        composable(Routes.BOOTSTRAP) {
            BootstrapScreen(
                state = bootstrapState,
                storageSettings = storageSettings,
                onSelectAppStorage = { storageConfig.setAppInternal() },
                onSelectExternalFolder = { uri -> storageConfig.setExternalFromTreeUri(uri) },
                onStartSetup = { EngineService.startBootstrap(context) },
                onContinue = {
                    navController.navigate(Routes.HOME) {
                        popUpTo(Routes.BOOTSTRAP) { inclusive = true }
                    }
                }
            )
        }

        composable(Routes.HOME) {
            HomeScreen(
                bootstrapState = bootstrapState,
                storageSettings = storageSettings,
                coreInfo = coreInfo,
                lastExitCode = cliState.lastExitCode,
                lastError = cliState.lastError,
                networkInfoProvider = networkInfoProvider,
                onCollectDiagnostics = {
                    bootstrapManager.collectDiagnostics(
                        lastExitCode = cliState.lastExitCode,
                        lastError = cliState.lastError
                    )
                },
                onSaveIp = { name, ip -> savedValuesStore.save(name, ip) },
                onSelectAppStorage = { storageConfig.setAppInternal() },
                onSelectExternalFolder = { uri -> storageConfig.setExternalFromTreeUri(uri) },
                onInstallCore = {
                    val result = bootstrapManager.installCore()
                    result.onFailure { err ->
                        engineController.recordError(err.message ?: "Install core failed")
                    }.onSuccess {
                        engineController.recordError(null)
                        coreManager.refresh()
                    }
                    result
                },
                onUploadCore = { uri ->
                    if (!bootstrapManager.isArchEnvironmentAvailable()) {
                        val err = IllegalStateException("Arch rootfs is not ready")
                        engineController.recordError(err.message)
                        Result.failure(err)
                    } else {
                        coreManager.readBytesFromUri(uri).fold(
                            onSuccess = { (name, bytes) ->
                                coreManager.saveUploadedCore(name, bytes)
                                val installResult = bootstrapManager.installCore(overrideBytes = bytes)
                                installResult.onFailure { err ->
                                    engineController.recordError(err.message ?: "Upload install failed")
                                }.onSuccess {
                                    engineController.recordError(null)
                                }
                                installResult
                            },
                            onFailure = { err ->
                                engineController.recordError(err.message ?: "Unable to read uploaded file")
                                Result.failure(err)
                            }
                        )
                    }
                },
                onOpenSetup = { navController.navigate(Routes.BOOTSTRAP) },
                onAutoValue = {
                    engineController.resetFetch()
                    navController.navigate(Routes.FETCH)
                },
                onUseSaved = { navController.navigate(Routes.SAVED_PICKER) },
                onCustomValue = {
                    engineController.resetResolve()
                    navController.navigate(Routes.CUSTOM)
                },
                onManageSaved = { navController.navigate(Routes.MANAGE_SAVED) },
                onWatcher = { navController.navigate(Routes.WATCHER) },
                onAutoSession = { navController.navigate(Routes.AUTO_SETUP) }
            )
        }

        composable(Routes.FETCH) {
            FetchScreen(
                fetchState = cliState.fetch,
                onStartFetch = { engineController.startFetch() },
                onSaveValue = { name, value ->
                    engineController.setFetchSaving()
                    savedValuesStore.save(name, value)
                },
                onContinue = { value ->
                    navController.navigate(Routes.sessionConfig(SessionMode.MANUAL, value))
                },
                onBack = { navController.popBackStack(Routes.HOME, inclusive = false) }
            )
        }

        composable(Routes.SAVED_PICKER) {
            SavedPickerScreen(
                items = savedItems,
                onSelect = { item ->
                    navController.navigate(Routes.sessionConfig(SessionMode.MANUAL, item.value))
                },
                onAutoValue = {
                    engineController.resetFetch()
                    navController.navigate(Routes.FETCH) {
                        popUpTo(Routes.HOME)
                    }
                },
                onBack = { navController.popBackStack(Routes.HOME, inclusive = false) }
            )
        }

        composable(Routes.CUSTOM) {
            CustomScreen(
                resolveState = cliState.resolve,
                onDirectValue = { value -> engineController.setDirectResolvedValue(value) },
                onResolve = { text -> engineController.startResolve(text) },
                onSaveValue = { name, value -> savedValuesStore.save(name, value) },
                onContinue = { value ->
                    navController.navigate(Routes.sessionConfig(SessionMode.MANUAL, value))
                },
                onBack = { navController.popBackStack(Routes.HOME, inclusive = false) }
            )
        }

        composable(Routes.MANAGE_SAVED) {
            ManageSavedScreen(
                items = savedItems,
                onDelete = { item -> savedValuesStore.delete(item) },
                onAutoValue = {
                    engineController.resetFetch()
                    navController.navigate(Routes.FETCH) {
                        popUpTo(Routes.HOME)
                    }
                },
                onBack = { navController.popBackStack(Routes.HOME, inclusive = false) }
            )
        }

        composable(Routes.WATCHER) {
            WatcherScreen(
                watcherState = cliState.watcher,
                onStart = { engineController.launchWatch() },
                onStop = { engineController.stopService() },
                onExitHome = { navController.popBackStack(Routes.HOME, inclusive = false) }
            )
        }

        composable(Routes.AUTO_SETUP) {
            AutoSetupScreen(
                elevatedPermissionHint = cliState.session.elevatedPermissionHint,
                onDismissElevationHint = { engineController.clearElevatedPermissionHint() },
                onStart = { instances, profile ->
                    engineController.launchAuto(instances, profile)
                    navController.navigate(Routes.MONITOR)
                },
                onBack = { navController.popBackStack(Routes.HOME, inclusive = false) }
            )
        }

        composable(
            route = "${Routes.SESSION_CONFIG}?mode={mode}&target={target}",
            arguments = listOf(
                navArgument("mode") {
                    type = NavType.StringType
                    defaultValue = SessionMode.MANUAL.name
                },
                navArgument("target") {
                    type = NavType.StringType
                    defaultValue = ""
                }
            )
        ) { backStackEntry ->
            val modeArg = backStackEntry.arguments?.getString("mode") ?: SessionMode.MANUAL.name
            val targetArg = Uri.decode(backStackEntry.arguments?.getString("target").orEmpty())
            val mode = runCatching { SessionMode.valueOf(modeArg) }.getOrDefault(SessionMode.MANUAL)

            SessionConfigScreen(
                target = targetArg,
                mode = mode,
                elevatedPermissionHint = cliState.session.elevatedPermissionHint,
                onDismissElevationHint = { engineController.clearElevatedPermissionHint() },
                onStart = { instances, profile ->
                    if (mode == SessionMode.AUTO) {
                        engineController.launchAuto(instances, profile)
                    } else {
                        engineController.launchRun(targetArg, instances, profile)
                    }
                    navController.navigate(Routes.MONITOR)
                },
                onBack = { navController.popBackStack() }
            )
        }

        composable(Routes.MONITOR) {
            MonitorScreen(
                sessionState = cliState.session,
                onAcknowledgeChange = { engineController.clearChangeDetectedValue() },
                onStopConfirmed = {
                    engineController.stopService()
                    navController.navigate(Routes.RESULT) {
                        popUpTo(Routes.MONITOR) { inclusive = true }
                    }
                }
            )
        }

        composable(Routes.RESULT) {
            ResultScreen(
                sessionState = cliState.session,
                onDone = { navController.popBackStack(Routes.HOME, inclusive = false) },
                onRunAgain = {
                    val mode = cliState.session.mode
                    val target = cliState.session.target
                    if (mode == SessionMode.AUTO) {
                        navController.navigate(Routes.AUTO_SETUP) {
                            popUpTo(Routes.HOME)
                        }
                    } else {
                        navController.navigate(Routes.sessionConfig(SessionMode.MANUAL, target)) {
                            popUpTo(Routes.HOME)
                        }
                    }
                }
            )
        }
    }
}
