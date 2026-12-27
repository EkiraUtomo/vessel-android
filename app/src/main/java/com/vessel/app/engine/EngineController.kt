package com.vessel.app.engine

import android.content.Context
import com.vessel.app.model.CliEvent
import com.vessel.app.model.CliState
import com.vessel.app.model.FetchPhase
import com.vessel.app.model.FetchState
import com.vessel.app.model.InstanceMetric
import com.vessel.app.model.ResolvePhase
import com.vessel.app.model.ResolveState
import com.vessel.app.model.SessionMode
import com.vessel.app.model.SessionProfile
import com.vessel.app.model.SessionState
import com.vessel.app.model.WatcherRecord
import com.vessel.app.model.WatcherState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class EngineController(
    private val context: Context,
    private val engineProcess: EngineProcess
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(CliState())
    val state: StateFlow<CliState> = _state.asStateFlow()

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    init {
        engineProcess.onErrorChanged = { err ->
            _state.update { it.copy(lastError = err) }
        }
        engineProcess.ensureCoreScriptCopied()
    }

    fun startFetch() {
        _state.update {
            it.copy(
                fetch = FetchState(phase = FetchPhase.FETCHING),
                activeCommand = "fetch"
            )
        }
        scope.launch {
            var gotEvent = false
            val exitCode = engineProcess.runOneShot(
                listOf("auto", "--metric-dir", engineProcess.metricDir.absolutePath)
            ) { event ->
                if (event is CliEvent.Value || event is CliEvent.ValueFail) {
                    gotEvent = true
                }
                dispatchEvent(event, timeFormat.format(Date()))
            }
            if (!gotEvent && exitCode != 0) {
                _state.update {
                    it.copy(
                        fetch = FetchState(phase = FetchPhase.FAILED, errorReason = "exit $exitCode"),
                        lastExitCode = exitCode,
                        lastError = engineProcess.lastError ?: "exit $exitCode"
                    )
                }
            } else {
                _state.update { it.copy(lastExitCode = exitCode) }
            }
        }
    }

    fun resetFetch() {
        _state.update { it.copy(fetch = FetchState()) }
    }

    fun setFetchSaving() {
        _state.update { it.copy(fetch = it.fetch.copy(phase = FetchPhase.SAVING)) }
    }

    fun startResolve(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return

        _state.update {
            it.copy(
                resolve = ResolveState(phase = ResolvePhase.RESOLVING, inputText = trimmed),
                activeCommand = "resolve"
            )
        }
        scope.launch {
            var gotEvent = false
            val exitCode = engineProcess.runOneShot(
                listOf("resolve", "--text", trimmed)
            ) { event ->
                if (event is CliEvent.Resolved || event is CliEvent.ResolveFail) {
                    gotEvent = true
                }
                dispatchEvent(event, timeFormat.format(Date()))
            }
            if (!gotEvent && exitCode != 0) {
                _state.update {
                    it.copy(
                        resolve = it.resolve.copy(phase = ResolvePhase.FAILED),
                        lastExitCode = exitCode,
                        lastError = engineProcess.lastError ?: "exit $exitCode"
                    )
                }
            } else {
                _state.update { it.copy(lastExitCode = exitCode) }
            }
        }
    }

    fun setDirectResolvedValue(value: String) {
        _state.update {
            it.copy(
                resolve = ResolveState(
                    phase = ResolvePhase.RESOLVED,
                    inputText = value,
                    value = value
                )
            )
        }
    }

    fun resetResolve() {
        _state.update { it.copy(resolve = ResolveState()) }
    }

    fun recordError(message: String?) {
        _state.update { it.copy(lastError = message) }
    }

    fun launchRun(target: String, instances: Int, profile: SessionProfile) {
        EngineService.startRun(context, target, instances, profile)
    }

    fun launchAuto(instances: Int, profile: SessionProfile) {
        EngineService.startAuto(context, instances, profile)
    }

    fun launchWatch() {
        EngineService.startWatch(context)
    }

    fun stopService() {
        val current = _state.value
        if (current.watcher.active) {
            _state.update {
                it.copy(
                    watcher = it.watcher.copy(
                        active = false,
                        stoppedRecordCount = it.watcher.records.size
                    )
                )
            }
        }
        if (current.session.running) {
            _state.update {
                it.copy(
                    session = it.session.copy(
                        running = false,
                        summaryTotal = it.session.summaryTotal ?: it.session.total
                    )
                )
            }
        }
        scope.launch {
            engineProcess.stopActiveProcess()
        }
        EngineService.stop(context)
    }

    fun clearElevatedPermissionHint() {
        _state.update {
            it.copy(session = it.session.copy(elevatedPermissionHint = false))
        }
    }

    fun clearChangeDetectedValue() {
        _state.update {
            it.copy(session = it.session.copy(lastChangeDetectedValue = null))
        }
    }

    fun onSessionLaunched(
        mode: SessionMode,
        target: String,
        instances: Int,
        profile: SessionProfile
    ) {
        _state.update {
            it.copy(
                session = SessionState(
                    running = true,
                    mode = mode,
                    waitingForChange = mode == SessionMode.AUTO,
                    target = target,
                    instances = instances,
                    streams = 1,
                    profile = profile,
                    total = 0L,
                    rate = 0.0,
                    elapsedSeconds = 0L,
                    instanceMetrics = (1..instances).map { idx -> InstanceMetric(idx, 0L, 1) },
                    summaryTotal = null,
                    lastChangeDetectedValue = null,
                    elevatedPermissionHint = false
                ),
                activeCommand = if (mode == SessionMode.AUTO) "auto" else "run"
            )
        }
    }

    fun onWatcherLaunched() {
        _state.update {
            it.copy(
                watcher = WatcherState(
                    active = true,
                    currentValue = "",
                    tickActive = false,
                    lastTickTime = timeFormat.format(Date()),
                    records = emptyList(),
                    stoppedRecordCount = null
                ),
                activeCommand = "watch"
            )
        }
    }

    fun onProcessExited(
        exitCode: Int,
        profile: SessionProfile?,
        isWatch: Boolean,
        errorText: String? = null
    ) {
        _state.update { state ->
            val needsElevationHint = exitCode != 0 && profile != null && profile.id >= 3
            val updatedWatcher = if (isWatch) {
                state.watcher.copy(
                    active = false,
                    stoppedRecordCount = state.watcher.records.size
                )
            } else {
                state.watcher
            }
            val updatedSession = if (!isWatch && profile != null) {
                state.session.copy(
                    running = false,
                    summaryTotal = state.session.summaryTotal ?: state.session.total,
                    elevatedPermissionHint = needsElevationHint || state.session.elevatedPermissionHint
                )
            } else {
                state.session
            }
            state.copy(
                lastExitCode = exitCode,
                lastError = errorText ?: state.lastError,
                watcher = updatedWatcher,
                session = updatedSession,
                activeCommand = null
            )
        }
    }

    fun updatePolledMetrics(polled: PolledMetrics) {
        _state.update { state ->
            if (!state.session.running || state.session.waitingForChange) {
                state
            } else {
                state.copy(
                    session = state.session.copy(
                        total = polled.total,
                        rate = polled.rate,
                        elapsedSeconds = polled.elapsedSeconds,
                        instanceMetrics = polled.instanceMetrics
                    )
                )
            }
        }
    }

    fun dispatchEvent(event: CliEvent, nowTime: String) {
        _state.update { state ->
            when (event) {
                is CliEvent.Ready -> state.copy(readyVersion = event.version)
                is CliEvent.Value -> state.copy(
                    fetch = FetchState(phase = FetchPhase.FETCHED, value = event.value)
                )
                is CliEvent.ValueFail -> state.copy(
                    fetch = FetchState(phase = FetchPhase.FAILED, errorReason = event.reason)
                )
                is CliEvent.Resolved -> state.copy(
                    resolve = ResolveState(
                        phase = ResolvePhase.RESOLVED,
                        inputText = event.text,
                        value = event.value
                    )
                )
                is CliEvent.ResolveFail -> state.copy(
                    resolve = ResolveState(
                        phase = ResolvePhase.FAILED,
                        inputText = event.text,
                        value = ""
                    )
                )
                CliEvent.WatchStart -> state.copy(
                    watcher = state.watcher.copy(active = true, lastTickTime = nowTime)
                )
                is CliEvent.WatchTick -> state.copy(
                    watcher = state.watcher.copy(
                        currentValue = event.value,
                        tickActive = event.active,
                        lastTickTime = nowTime
                    )
                )
                is CliEvent.Item -> {
                    val record = WatcherRecord(
                        timestamp = nowTime,
                        value = event.value,
                        a = event.a,
                        b = event.b,
                        c = event.c,
                        saved = event.saved,
                        name = event.name
                    )
                    state.copy(
                        watcher = state.watcher.copy(
                            currentValue = event.value,
                            tickActive = true,
                            lastTickTime = nowTime,
                            records = listOf(record) + state.watcher.records
                        )
                    )
                }
                is CliEvent.ItemLost -> {
                    if (state.session.mode == SessionMode.AUTO && state.session.running) {
                        state.copy(
                            session = state.session.copy(
                                waitingForChange = true,
                                target = "",
                                total = 0L,
                                rate = 0.0,
                                elapsedSeconds = 0L,
                                instanceMetrics = emptyList(),
                                lastChangeDetectedValue = null
                            )
                        )
                    } else {
                        state.copy(
                            watcher = state.watcher.copy(
                                tickActive = false,
                                lastTickTime = nowTime
                            )
                        )
                    }
                }
                is CliEvent.SessionStart -> {
                    val rows = (1..event.instances.coerceAtLeast(1)).map { idx ->
                        InstanceMetric(idx, 0L, event.streams.coerceAtLeast(1))
                    }
                    state.copy(
                        session = state.session.copy(
                            running = true,
                            waitingForChange = false,
                            target = event.target,
                            instances = event.instances,
                            streams = event.streams,
                            instanceMetrics = rows,
                            lastChangeDetectedValue = if (state.session.mode == SessionMode.AUTO) event.target else null
                        )
                    )
                }
                is CliEvent.Metric -> state.copy(
                    session = state.session.copy(
                        waitingForChange = false,
                        total = event.total,
                        rate = event.rate,
                        elapsedSeconds = event.elapsed
                    )
                )
                CliEvent.SessionStop -> state.copy(
                    session = state.session.copy(
                        running = false,
                        summaryTotal = state.session.summaryTotal ?: state.session.total
                    )
                )
                is CliEvent.Summary -> state.copy(
                    session = state.session.copy(
                        running = false,
                        total = event.total,
                        summaryTotal = event.total
                    )
                )
            }
        }
    }
}
