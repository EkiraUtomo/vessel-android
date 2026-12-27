package com.vessel.app.model

enum class SessionMode {
    MANUAL,
    AUTO
}

enum class SessionProfile(
    val id: Int,
    val label: String,
    val subtitle: String
) {
    LIGHT(1, "Light", "Low"),
    STANDARD(2, "Standard", "Moderate"),
    HIGH(3, "High", "Intense"),
    MAXIMUM(4, "Maximum", "Max"),
    EXTREME(5, "Extreme", "Highest impact");

    companion object {
        fun fromId(id: Int): SessionProfile = entries.firstOrNull { it.id == id } ?: STANDARD
    }
}

data class SavedValue(
    val name: String,
    val value: String,
    val timestamp: String
)

data class WatcherRecord(
    val timestamp: String,
    val value: String,
    val a: String,
    val b: String,
    val c: String,
    val saved: Boolean,
    val name: String
)

enum class FetchPhase {
    IDLE,
    FETCHING,
    FETCHED,
    SAVING,
    FAILED
}

data class FetchState(
    val phase: FetchPhase = FetchPhase.IDLE,
    val value: String = "",
    val errorReason: String = ""
)

enum class ResolvePhase {
    EDITING,
    RESOLVING,
    RESOLVED,
    FAILED
}

data class ResolveState(
    val phase: ResolvePhase = ResolvePhase.EDITING,
    val inputText: String = "",
    val value: String = ""
)

data class WatcherState(
    val active: Boolean = false,
    val currentValue: String = "",
    val tickActive: Boolean = false,
    val lastTickTime: String = "00:00:00",
    val records: List<WatcherRecord> = emptyList(),
    val stoppedRecordCount: Int? = null
)

data class InstanceMetric(
    val instanceIndex: Int,
    val count: Long,
    val streams: Int
)

data class SessionState(
    val running: Boolean = false,
    val mode: SessionMode = SessionMode.MANUAL,
    val waitingForChange: Boolean = false,
    val target: String = "",
    val instances: Int = 1,
    val streams: Int = 1,
    val profile: SessionProfile = SessionProfile.STANDARD,
    val total: Long = 0L,
    val rate: Double = 0.0,
    val elapsedSeconds: Long = 0L,
    val instanceMetrics: List<InstanceMetric> = emptyList(),
    val summaryTotal: Long? = null,
    val lastChangeDetectedValue: String? = null,
    val elevatedPermissionHint: Boolean = false
)

sealed interface CliEvent {
    data class Ready(val version: String) : CliEvent
    data class Value(val value: String) : CliEvent
    data class ValueFail(val reason: String) : CliEvent
    data class Resolved(val text: String, val value: String) : CliEvent
    data class ResolveFail(val text: String) : CliEvent
    data object WatchStart : CliEvent
    data class WatchTick(val value: String, val active: Boolean) : CliEvent
    data class Item(
        val value: String,
        val a: String,
        val b: String,
        val c: String,
        val saved: Boolean,
        val name: String
    ) : CliEvent
    data class ItemLost(val value: String) : CliEvent
    data class SessionStart(val target: String, val instances: Int, val streams: Int) : CliEvent
    data class Metric(val total: Long, val rate: Double, val elapsed: Long) : CliEvent
    data object SessionStop : CliEvent
    data class Summary(val total: Long) : CliEvent
}

data class CliState(
    val readyVersion: String? = null,
    val fetch: FetchState = FetchState(),
    val resolve: ResolveState = ResolveState(),
    val watcher: WatcherState = WatcherState(),
    val session: SessionState = SessionState(),
    val lastExitCode: Int? = null,
    val lastError: String? = null,
    val activeCommand: String? = null
)
