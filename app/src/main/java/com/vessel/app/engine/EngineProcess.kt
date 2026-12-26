package com.vessel.app.engine

import android.content.Context
import android.os.Process as AndroidProcess
import com.vessel.app.data.CoreManager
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

class EngineProcess(
    private val context: Context,
    private val coreManager: CoreManager,
    private val bootstrapManager: BootstrapManager
) {

    val coreScriptFile: File
        get() = coreManager.coreScriptFile

    val metricDir: File
        get() = File(context.cacheDir, "metrics")

    @Volatile
    private var activeProcess: Process? = null

    fun ensureCoreScriptCopied() {
        coreManager.ensureAssetFallback()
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

        val (command, env) = bootstrapManager.buildCoreCommand(
            coreScriptFile = coreScriptFile,
            metricDir = metricDir,
            args = args
        )

        val process = ProcessBuilder(command).apply {
            environment().putAll(env)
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

        val rootPid = extractPid(process)
        val descendants = if (rootPid != null) collectDescendantPids(rootPid) else emptyList()
        val allPids = if (rootPid != null) descendants.reversed() + rootPid else emptyList()

        // 1. SIGTERM all descendants and parent
        for (pid in allPids) {
            try {
                AndroidProcess.sendSignal(pid, 15)
            } catch (_: Exception) {
            }
        }
        try {
            process.destroy()
        } catch (_: Exception) {
        }

        // 2. Wait up to 1.5s for clean exit
        val exited = try {
            process.waitFor(1500, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            false
        }

        // 3. SIGKILL any surviving descendants and parent
        if (!exited || allPids.any { isPidAlive(it) }) {
            val survivors = if (rootPid != null) (collectDescendantPids(rootPid) + allPids).distinct() else emptyList()
            for (pid in survivors.reversed()) {
                try {
                    AndroidProcess.sendSignal(pid, 9)
                } catch (_: Exception) {
                }
            }
            try {
                process.destroyForcibly()
            } catch (_: Exception) {
            }
        }
    }

    private fun extractPid(process: Process): Int? {
        return try {
            val field = process.javaClass.getDeclaredField("pid").apply { isAccessible = true }
            (field.get(process) as? Int)?.takeIf { it > 0 }
        } catch (_: Exception) {
            null
        }
    }

    private fun collectDescendantPids(rootPid: Int): List<Int> {
        val result = mutableListOf<Int>()
        val queue = ArrayDeque<Int>()
        queue.add(rootPid)
        val visited = mutableSetOf(rootPid)

        while (queue.isNotEmpty()) {
            val parent = queue.removeFirst()
            val children = readChildPids(parent)
            for (child in children) {
                if (visited.add(child)) {
                    result.add(child)
                    queue.add(child)
                }
            }
        }
        return result
    }

    private fun readChildPids(parentPid: Int): List<Int> {
        val children = mutableSetOf<Int>()
        // Fast path via /proc/<pid>/task/<tid>/children
        try {
            val taskDir = File("/proc/$parentPid/task")
            taskDir.listFiles()?.forEach { tidDir ->
                val f = File(tidDir, "children")
                if (f.canRead()) {
                    f.readText().trim().split(Regex("\\s+")).forEach { token ->
                        token.toIntOrNull()?.let { children.add(it) }
                    }
                }
            }
        } catch (_: Exception) {
        }
        if (children.isNotEmpty()) return children.toList()

        // Fallback scanning /proc/*/stat for matching ppid
        try {
            val procDir = File("/proc")
            procDir.listFiles()?.forEach { entry ->
                val pid = entry.name.toIntOrNull() ?: return@forEach
                val statFile = File(entry, "stat")
                if (!statFile.canRead()) return@forEach
                try {
                    val stat = statFile.readText()
                    val rparen = stat.lastIndexOf(')')
                    if (rparen > 0 && rparen + 2 < stat.length) {
                        val fields = stat.substring(rparen + 2).trim().split(Regex("\\s+"))
                        val ppid = fields.getOrNull(1)?.toIntOrNull()
                        if (ppid == parentPid) {
                            children.add(pid)
                        }
                    }
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
        }
        return children.toList()
    }

    private fun isPidAlive(pid: Int): Boolean {
        return File("/proc/$pid").exists()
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
