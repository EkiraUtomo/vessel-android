package com.vessel.app.engine

import android.content.Context
import android.system.Os
import com.vessel.app.model.BootstrapState
import com.vessel.app.model.BootstrapStep
import com.vessel.app.model.BootstrapStepId
import com.vessel.app.model.StepStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

class BootstrapManager(private val context: Context) {

    private val nativeLibDir: String
        get() = context.applicationInfo.nativeLibraryDir

    val prefixDir: File
        get() = File(context.filesDir, "usr")

    val homeDir: File
        get() = File(context.filesDir, "home")

    val prootTmpDir: File
        get() = File(context.cacheDir, "proot_tmp")

    val archRootfsDir: File
        get() = File(prefixDir, "var/lib/proot-distro/installed-rootfs/archlinux")

    private val markerFile: File
        get() = File(File(context.filesDir, ".vessel"), "bootstrap_ready")

    private val _state = MutableStateFlow(loadInitialState())
    val state: StateFlow<BootstrapState> = _state.asStateFlow()

    val isReady: Boolean
        get() = markerFile.exists()

    private fun loadInitialState(): BootstrapState {
        return if (markerFile.exists()) {
            BootstrapState(
                isComplete = true,
                running = false,
                steps = BootstrapState.defaultSteps().map { it.copy(status = StepStatus.DONE) },
                currentMessage = "Arch Linux ready"
            )
        } else {
            BootstrapState()
        }
    }

    fun isArchEnvironmentAvailable(): Boolean {
        val prootDistroBin = File(prefixDir, "bin/proot-distro")
        val archBash = File(archRootfsDir, "bin/bash")
        return prootDistroBin.exists() && archBash.exists()
    }

    suspend fun runSetup() = withContext(Dispatchers.IO) {
        if (_state.value.running) return@withContext

        _state.value = BootstrapState(
            isComplete = false,
            running = true,
            steps = BootstrapState.defaultSteps(),
            currentMessage = "Starting setup…"
        )

        try {
            // Step 1: Bootstrap runtime
            updateStep(BootstrapStepId.BOOTSTRAP, StepStatus.RUNNING, "Checking runtime files…")
            ensureDirs()
            if (!File(prefixDir, "bin/bash").exists()) {
                updateStep(BootstrapStepId.BOOTSTRAP, StepStatus.RUNNING, "Downloading bootstrap…")
                downloadAndExtractBootstrap()
                writeResolvConf(File(prefixDir, "etc/resolv.conf"))
            }
            updateStep(BootstrapStepId.BOOTSTRAP, StepStatus.DONE, "Runtime ready")

            // Step 2: Install proot-distro
            updateStep(BootstrapStepId.PROOT_DISTRO, StepStatus.RUNNING, "Preparing proot-distro…")
            if (!File(prefixDir, "bin/proot-distro").exists()) {
                installProotDistro()
            }
            updateStep(BootstrapStepId.PROOT_DISTRO, StepStatus.DONE, "proot-distro installed")

            // Step 3: Install Arch Linux
            updateStep(BootstrapStepId.ARCH_LINUX, StepStatus.RUNNING, "Installing Arch Linux…")
            if (!File(archRootfsDir, "bin/bash").exists()) {
                installArchLinux()
            }
            updateStep(BootstrapStepId.ARCH_LINUX, StepStatus.DONE, "Arch Linux installed")

            // Step 4: Verify login & bash
            updateStep(BootstrapStepId.VERIFY, StepStatus.RUNNING, "Verifying Arch Linux login…")
            verifyArchLogin()
            updateStep(BootstrapStepId.VERIFY, StepStatus.DONE, "Verified")

            markerFile.parentFile?.mkdirs()
            markerFile.writeText("ready\n")

            _state.update {
                it.copy(
                    isComplete = true,
                    running = false,
                    currentMessage = "Arch Linux ready",
                    errorMessage = null
                )
            }
        } catch (e: Exception) {
            val msg = e.message?.takeIf { it.isNotBlank() } ?: "Setup failed"
            _state.update { current ->
                val updatedSteps = current.steps.map { step ->
                    if (step.status == StepStatus.RUNNING) step.copy(status = StepStatus.FAILED, detail = msg)
                    else step
                }
                current.copy(
                    isComplete = false,
                    running = false,
                    steps = updatedSteps,
                    currentMessage = msg,
                    errorMessage = msg
                )
            }
        }
    }

    private fun ensureDirs() {
        prefixDir.mkdirs()
        homeDir.mkdirs()
        prootTmpDir.mkdirs()
        File(context.cacheDir, "metrics").mkdirs()
        File(context.filesDir, "core").mkdirs()
    }

    private fun baseEnv(): MutableMap<String, String> {
        val env = mutableMapOf<String, String>()
        env["HOME"] = homeDir.absolutePath
        env["PREFIX"] = prefixDir.absolutePath
        env["TMPDIR"] = context.cacheDir.absolutePath
        env["PROOT_TMP_DIR"] = prootTmpDir.absolutePath
        env["PATH"] = "${prefixDir.absolutePath}/bin:$nativeLibDir:/system/bin:/system/xbin"
        env["LD_LIBRARY_PATH"] = "${prefixDir.absolutePath}/lib:$nativeLibDir"
        env["TERM"] = "dumb"
        val loader = File(nativeLibDir, "libproot-loader.so")
        if (loader.exists()) {
            env["PROOT_LOADER"] = loader.absolutePath
        }
        return env
    }

    private fun downloadFile(urlString: String, dest: File) {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Vessel/1.0")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("Download failed (HTTP $code)")
            }
            conn.inputStream.use { input ->
                FileOutputStream(dest).use { output ->
                    input.copyTo(output)
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadAndExtractBootstrap() {
        val zipFile = File(context.cacheDir, "bootstrap-aarch64.zip")
        try {
            downloadFile(TERMUX_BOOTSTRAP_URL, zipFile)
            val symlinks = mutableListOf<Pair<String, String>>()

            ZipInputStream(zipFile.inputStream().buffered()).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val name = entry.name
                    if (name == "SYMLINKS.txt") {
                        val content = zis.readBytes().toString(Charsets.UTF_8)
                        content.lineSequence().forEach { line ->
                            val parts = line.split("←")
                            if (parts.size == 2) {
                                symlinks.add(parts[0].trim() to parts[1].trim())
                            }
                        }
                    } else {
                        val outFile = File(prefixDir, name)
                        if (entry.isDirectory) {
                            outFile.mkdirs()
                        } else {
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { out ->
                                zis.copyTo(out)
                            }
                            if (name.startsWith("bin/") || name.startsWith("libexec/")) {
                                outFile.setExecutable(true, false)
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }

            for ((target, linkPath) in symlinks) {
                val linkFile = File(prefixDir, linkPath)
                try {
                    linkFile.parentFile?.mkdirs()
                    if (linkFile.exists()) linkFile.delete()
                    Os.symlink(target, linkFile.absolutePath)
                } catch (_: Exception) {
                }
            }
        } finally {
            if (zipFile.exists()) zipFile.delete()
        }
    }

    private fun writeResolvConf(dest: File) {
        dest.parentFile?.mkdirs()
        dest.writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n")
    }

    private fun runPrefixCommand(vararg cmd: String): Int {
        val pb = ProcessBuilder(*cmd).redirectErrorStream(true)
        pb.environment().putAll(baseEnv())
        val proc = pb.start()
        BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
            while (reader.readLine() != null) {
                // Keep UI headless; discard raw stdout/stderr
            }
        }
        return proc.waitFor()
    }

    private fun installProotDistro() {
        val bash = File(prefixDir, "bin/bash").absolutePath
        val code = runPrefixCommand(bash, "-c", "pkg update -y && pkg install -y proot proot-distro")
        if (code != 0) {
            throw IllegalStateException("proot-distro install exited with code $code")
        }
    }

    private fun installArchLinux() {
        val prootDistro = File(prefixDir, "bin/proot-distro").absolutePath
        val code = runPrefixCommand(prootDistro, "install", "archlinux")
        if (code != 0) {
            throw IllegalStateException("Arch Linux install exited with code $code")
        }
        val archResolv = File(archRootfsDir, "etc/resolv.conf")
        writeResolvConf(archResolv)
    }

    private fun verifyArchLogin() {
        val prootDistro = File(prefixDir, "bin/proot-distro").absolutePath
        val code = runPrefixCommand(prootDistro, "login", "archlinux", "--", "bash", "-c", "exit 0")
        if (code != 0) {
            throw IllegalStateException("Arch Linux verification exited with code $code")
        }
    }

    fun buildCoreCommand(
        coreScriptFile: File,
        metricDir: File,
        args: List<String>
    ): Pair<List<String>, Map<String, String>> {
        val env = baseEnv()

        if (isArchEnvironmentAvailable()) {
            val mappedArgs = mutableListOf<String>()
            var i = 0
            while (i < args.size) {
                if (args[i] == "--metric-dir" && i + 1 < args.size) {
                    mappedArgs.add("--metric-dir")
                    mappedArgs.add("/tmp/metrics")
                    i += 2
                } else {
                    mappedArgs.add(args[i])
                    i += 1
                }
            }

            val prootDistro = File(prefixDir, "bin/proot-distro").absolutePath
            val cmd = mutableListOf(
                prootDistro,
                "login",
                "archlinux",
                "--bind", "${coreScriptFile.parentFile?.absolutePath}:/root/core",
                "--bind", "${metricDir.absolutePath}:/tmp/metrics",
                "--",
                "bash",
                "/root/core/${coreScriptFile.name}"
            ).apply {
                addAll(mappedArgs)
            }
            return cmd to env
        }

        // Fallback to native libbash.so or prefix bash if Arch is not set up yet
        val bashBin = when {
            File(nativeLibDir, "libbash.so").exists() -> File(nativeLibDir, "libbash.so").absolutePath
            File(prefixDir, "bin/bash").exists() -> File(prefixDir, "bin/bash").absolutePath
            else -> "/system/bin/sh"
        }

        val cmd = mutableListOf(bashBin, coreScriptFile.absolutePath).apply {
            addAll(args)
        }
        env["HOME"] = context.filesDir.absolutePath
        env["TMPDIR"] = context.cacheDir.absolutePath
        return cmd to env
    }

    private fun updateStep(id: BootstrapStepId, status: StepStatus, message: String) {
        _state.update { current ->
            val updated = current.steps.map { step ->
                if (step.id == id) step.copy(status = status, detail = message) else step
            }
            current.copy(
                steps = updated,
                currentMessage = message
            )
        }
    }

    companion object {
        private const val TERMUX_BOOTSTRAP_URL =
            "https://github.com/termux/termux-packages/releases/latest/download/bootstrap-aarch64.zip"
    }
}
