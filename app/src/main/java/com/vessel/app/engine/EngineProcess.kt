package com.vessel.app.engine

import android.content.Context
import com.vessel.app.model.CliEvent
import com.vessel.app.model.InstanceMetric
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

object CliEventParser {
    fun parse(line: String): CliEvent? {
        if (!line.startsWith("EVENT|")) return null
        val parts = line.split('|')
        if (parts.size < 2) return null

        return when (parts[1]) {
            "READY" -> CliEvent.Ready(parts.getOrElse(2) { "" })
            "VALUE" -> {
                val value = parts.getOrNull(2) ?: return null
                CliEvent.Value(value)
            }
            "VALUE_FAIL" -> CliEvent.ValueFail(parts.getOrElse(2) { "error" })
            "RESOLVED" -> {
                val text = parts.getOrNull(2) ?: return null
                val value = parts.getOrNull(3) ?: return null
                CliEvent.Resolved(text, value)
            }
            "RESOLVE_FAIL" -> CliEvent.ResolveFail(parts.getOrElse(2) { "" })
            "WATCH_START" -> CliEvent.WatchStart
            "WATCH_TICK" -> {
                val value = parts.getOrElse(2) { "" }
                val active = parts.getOrNull(3) == "1"
                CliEvent.WatchTick(value, active)
            }
            "ITEM" -> {
                val value = parts.getOrElse(2) { "" }
                val a = parts.getOrElse(3) { "" }
                val b = parts.getOrElse(4) { "" }
                val c = parts.getOrElse(5) { "" }
                val saved = parts.getOrNull(6) == "1"
                val name = parts.getOrElse(7) { "" }
                CliEvent.Item(value, a, b, c, saved, name)
            }
            "ITEM_LOST" -> CliEvent.ItemLost(parts.getOrElse(2) { "" })
            "SESSION_START" -> {
                val target = parts.getOrElse(2) { "" }
                val instances = parts.getOrNull(3)?.toIntOrNull() ?: 1
                val streams = parts.getOrNull(4)?.toIntOrNull() ?: 1
                CliEvent.SessionStart(target, instances, streams)
            }
            "METRIC" -> {
                val total = parts.getOrNull(2)?.toLongOrNull() ?: 0L
                val rate = parts.getOrNull(3)?.toDoubleOrNull() ?: 0.0
                val elapsed = parts.getOrNull(4)?.toLongOrNull() ?: 0L
                CliEvent.Metric(total, rate, elapsed)
            }
            "SESSION_STOP" -> CliEvent.SessionStop
            "SUMMARY" -> CliEvent.Summary(parts.getOrNull(2)?.toLongOrNull() ?: 0L)
            else -> null
        }
    }
}

data class PolledMetrics(
    val total: Long,
    val rate: Double,
    val elapsedSeconds: Long,
    val instanceMetrics: List<InstanceMetric>
)

class EngineProcess(private val context: Context) {

    private val nativeLibDir: String
        get() = context.applicationInfo.nativeLibraryDir

    val coreScriptFile: File
        get() = File(File(context.filesDir, "core"), "core.sh")

    val metricDir: File
        get() = File(context.cacheDir, "metrics")

    @Volatile
    private var activeProcess: Process? = null

    fun ensureCoreScriptCopied() {
        val coreDir = File(context.filesDir, "core")
        if (!coreDir.exists()) {
            coreDir.mkdirs()
        }
        val dest = coreScriptFile
        if (!dest.exists()) {
            try {
                context.assets.open("core/core.sh").use { input ->
                    dest.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                dest.setExecutable(true)
            } catch (_: Exception) {
                // Developer supplies assets/core/core.sh
            }
        }
    }

    fun clearMetricDir() {
        if (!metricDir.exists()) {
            metricDir.mkdirs()
            return
        }
        metricDir.listFiles()?.forEach { it.delete() }
    }

    fun start(args: List<String>): Process {
        ensureCoreScriptCopied()
        if (!metricDir.exists()) {
            metricDir.mkdirs()
        }

        val command = mutableListOf(
            "$nativeLibDir/libbash.so",
            coreScriptFile.absolutePath
        ).apply {
            addAll(args)
        }

        val process = ProcessBuilder(command).apply {
            environment()["HOME"] = context.filesDir.absolutePath
            environment()["PATH"] = "$nativeLibDir:/system/bin:/system/xbin"
            environment()["TMPDIR"] = context.cacheDir.absolutePath
        }.redirectErrorStream(false).start()

        activeProcess = process
        return process
    }

    suspend fun runOneShot(
        args: List<String>,
        onEvent: (CliEvent) -> Unit
    ): Int = withContext(Dispatchers.IO) {
        try {
            val process = start(args)
            val stderrDrainer = Thread {
                try {
                    BufferedReader(InputStreamReader(process.errorStream)).use { reader ->
                        while (reader.readLine() != null) {
                            // Human text on stderr is dropped
                        }
                    }
                } catch (_: Exception) {
                }
            }.apply {
                isDaemon = true
                start()
            }

            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    val event = CliEventParser.parse(line.trim())
                    if (event != null) {
                        onEvent(event)
                    }
                    line = reader.readLine()
                }
            }

            stderrDrainer.join(500)
            val code = process.waitFor()
            if (activeProcess === process) {
                activeProcess = null
            }
            code
        } catch (_: Exception) {
            activeProcess = null
            -1
        }
    }

    fun stopActiveProcess() {
        val process = activeProcess ?: return
        activeProcess = null
        try {
            process.destroy()
            val exited = process.waitFor(2, TimeUnit.SECONDS)
            if (!exited) {
                process.destroyForcibly()
            }
        } catch (_: Exception) {
            try {
                process.destroyForcibly()
            } catch (_: Exception) {
            }
        }
    }

    fun pollMetricDir(startTimeMillis: Long, expectedInstances: Int, expectedStreams: Int): PolledMetrics {
        val dir = metricDir
        val files = dir.listFiles().orEmpty()
        val instanceTotals = mutableMapOf<Int, Long>()
        val instanceStreamCounts = mutableMapOf<Int, MutableSet<Int>>()
        var total = 0L

        for (file in files) {
            val name = file.name
            if (!name.startsWith("count_")) continue
            val parts = name.split('_')
            val inst = parts.getOrNull(1)?.toIntOrNull() ?: continue
            val stream = parts.getOrNull(2)?.toIntOrNull() ?: 1
            val value = try {
                file.readText().trim().toLongOrNull() ?: 0L
            } catch (_: Exception) {
                0L
            }
            total += value
            instanceTotals[inst] = (instanceTotals[inst] ?: 0L) + value
            instanceStreamCounts.getOrPut(inst) { mutableSetOf() }.add(stream)
        }

        val elapsedSeconds = ((System.currentTimeMillis() - startTimeMillis) / 1000L).coerceAtLeast(1L)
        val rate = total.toDouble() / elapsedSeconds.toDouble()

        val maxInstance = maxOf(expectedInstances, instanceTotals.keys.maxOrNull() ?: expectedInstances)
        val rows = (1..maxInstance).map { idx ->
            val streamCount = maxOf(expectedStreams, instanceStreamCounts[idx]?.size ?: expectedStreams)
            InstanceMetric(
                instanceIndex = idx,
                count = instanceTotals[idx] ?: 0L,
                streams = streamCount
            )
        }

        return PolledMetrics(
            total = total,
            rate = rate,
            elapsedSeconds = elapsedSeconds,
            instanceMetrics = rows
        )
    }
}
