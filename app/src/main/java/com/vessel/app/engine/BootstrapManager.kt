package com.vessel.app.engine

import android.content.Context
import android.system.Os
import com.vessel.app.data.NetworkInfoProvider
import com.vessel.app.data.StorageConfig
import com.vessel.app.data.StorageMode
import com.vessel.app.model.BootstrapState
import com.vessel.app.model.BootstrapStepId
import com.vessel.app.model.StepStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

class BootstrapManager(
    private val context: Context,
    private val networkInfoProvider: NetworkInfoProvider,
    private val storageConfig: StorageConfig
) {

    private val nativeLibDir: String
        get() = context.applicationInfo.nativeLibraryDir

    val prootBin: File
        get() = File(nativeLibDir, "libproot.so")

    val prootLoader: File
        get() = File(nativeLibDir, "libproot-loader.so")

    val prootLoader32: File
        get() = File(nativeLibDir, "libproot-loader32.so")

    val prootTmpDir: File
        get() = File(context.cacheDir, "proot_tmp")

    val archRootfsDir: File
        get() = storageConfig.rootfsDir()

    private val markerFile: File
        get() = File(File(context.filesDir, ".vessel"), "bootstrap_ready")

    private val _state = MutableStateFlow(loadInitialState())
    val state: StateFlow<BootstrapState> = _state.asStateFlow()

    val isReady: Boolean
        get() = markerFile.exists() && isArchEnvironmentAvailable()

    private fun loadInitialState(): BootstrapState {
        return if (markerFile.exists() && isArchEnvironmentAvailable()) {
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
        val archBash = File(archRootfsDir, "usr/bin/bash")
        return prootBin.exists() && archBash.exists()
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
            // Step 1: Verify native proot runtime in nativeLibraryDir (SELinux executable)
            updateStep(BootstrapStepId.VERIFY_PROOT, StepStatus.RUNNING, "Checking native proot…")
            ensureDirs()
            if (!prootBin.exists() || !prootLoader.exists()) {
                throw IllegalStateException("Native proot runtime missing in app libraries")
            }
            updateStep(BootstrapStepId.VERIFY_PROOT, StepStatus.DONE, "proot runtime ready")

            val tarball = storageConfig.archiveFile()
            tarball.parentFile?.mkdirs()
            val archBash = File(archRootfsDir, "usr/bin/bash")
            val keepArchive = storageConfig.current.mode == StorageMode.EXTERNAL_FOLDER

            if (!archBash.exists()) {
                // Step 2: Download Arch Linux ARM rootfs (or reuse cached external archive)
                if (tarball.exists() && tarball.length() > 100L * 1024L * 1024L) {
                    val mb = tarball.length() / (1024L * 1024L)
                    updateStep(BootstrapStepId.DOWNLOAD_ROOTFS, StepStatus.DONE, "Reused cached archive ($mb MB)")
                } else {
                    updateStep(BootstrapStepId.DOWNLOAD_ROOTFS, StepStatus.RUNNING, "Downloading rootfs…")
                    downloadWithProgress(ARCH_ROOTFS_URL, tarball) { downloadedMb, totalMb ->
                        val detail = if (totalMb > 0) {
                            "Downloading: $downloadedMb / $totalMb MB"
                        } else {
                            "Downloading: $downloadedMb MB"
                        }
                        updateStep(BootstrapStepId.DOWNLOAD_ROOTFS, StepStatus.RUNNING, detail)
                    }
                    updateStep(
                        BootstrapStepId.DOWNLOAD_ROOTFS,
                        StepStatus.DONE,
                        if (keepArchive) "Saved to external folder" else "Download complete"
                    )
                }

                // Step 3: Extract tar.gz in pure Kotlin/Java (ext4 filesDir preserves symlinks & modes)
                updateStep(BootstrapStepId.EXTRACT_ROOTFS, StepStatus.RUNNING, "Extracting Arch Linux…")
                if (archRootfsDir.exists()) {
                    archRootfsDir.deleteRecursively()
                }
                archRootfsDir.mkdirs()
                extractTarGz(tarball, archRootfsDir) { count ->
                    updateStep(BootstrapStepId.EXTRACT_ROOTFS, StepStatus.RUNNING, "Extracted $count entries…")
                }
                writeResolvConf(File(archRootfsDir, "etc/resolv.conf"))
                if (!keepArchive && tarball.exists()) {
                    tarball.delete()
                }
                updateStep(BootstrapStepId.EXTRACT_ROOTFS, StepStatus.DONE, "Extracted")
            } else {
                writeResolvConf(File(archRootfsDir, "etc/resolv.conf"))
                updateStep(BootstrapStepId.DOWNLOAD_ROOTFS, StepStatus.DONE, "Already present")
                updateStep(BootstrapStepId.EXTRACT_ROOTFS, StepStatus.DONE, "Already extracted")
            }

            // Step 4: Verify proot + Arch Linux bash
            updateStep(BootstrapStepId.VERIFY_ARCH, StepStatus.RUNNING, "Verifying Arch Linux bash…")
            verifyArchLogin()
            updateStep(BootstrapStepId.VERIFY_ARCH, StepStatus.DONE, "Verified")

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
        prootTmpDir.mkdirs()
        File(context.cacheDir, "metrics").mkdirs()
        File(context.filesDir, "core").mkdirs()
        File(context.filesDir, "rootfs").mkdirs()
        storageConfig.backupDir()?.mkdirs()
    }

    private fun prootEnv(): MutableMap<String, String> {
        val net = networkInfoProvider.getSnapshot()
        val env = mutableMapOf<String, String>()
        env["HOME"] = context.filesDir.absolutePath
        env["TMPDIR"] = context.cacheDir.absolutePath
        env["PROOT_TMP_DIR"] = prootTmpDir.absolutePath
        env["PROOT_NO_SECCOMP"] = "1"
        env["LD_LIBRARY_PATH"] = nativeLibDir
        env["PATH"] = "$nativeLibDir:/system/bin:/system/xbin"
        env["TERM"] = "dumb"
        if (prootLoader.exists()) {
            env["PROOT_LOADER"] = prootLoader.absolutePath
        }
        if (prootLoader32.exists()) {
            env["PROOT_LOADER_32"] = prootLoader32.absolutePath
        }
        if (net.wifiIp.isNotBlank()) {
            env["VESSEL_WIFI_IP"] = net.wifiIp
        }
        env["VESSEL_NET_TYPE"] = net.networkType
        return env
    }

    private fun downloadWithProgress(
        urlString: String,
        dest: File,
        onProgress: (downloadedMb: Long, totalMb: Long) -> Unit
    ) {
        var currentUrl = urlString
        var redirects = 0
        var conn: HttpURLConnection
        while (true) {
            conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "Mozilla/5.0 (compatible; Vessel/1.0)")
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308) && redirects < 5) {
                val next = conn.getHeaderField("Location")
                conn.disconnect()
                if (next.isNullOrBlank()) throw IllegalStateException("Empty redirect location")
                currentUrl = URL(URL(currentUrl), next).toString()
                redirects++
                continue
            }
            if (code !in 200..299) {
                conn.disconnect()
                throw IllegalStateException("Download failed (HTTP $code)")
            }
            break
        }

        try {
            val totalBytes = conn.contentLengthLong
            val totalMb = if (totalBytes > 0) totalBytes / (1024L * 1024L) else -1L
            var downloaded = 0L
            var lastReportedMb = -1L
            val buffer = ByteArray(64 * 1024)

            conn.inputStream.use { input ->
                FileOutputStream(dest).use { output ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        val mb = downloaded / (1024L * 1024L)
                        if (mb != lastReportedMb) {
                            lastReportedMb = mb
                            onProgress(mb, totalMb)
                        }
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun extractTarGz(
        tarball: File,
        destDir: File,
        onProgress: (entryCount: Int) -> Unit
    ) {
        val canonicalRoot = destDir.canonicalPath
        var count = 0

        BufferedInputStream(tarball.inputStream(), 64 * 1024).use { bis ->
            GzipCompressorInputStream(bis).use { gzis ->
                TarArchiveInputStream(gzis).use { tis ->
                    var entry = tis.nextEntry
                    while (entry != null) {
                        val cleanName = entry.name.removePrefix("./").trimStart('/')
                        if (cleanName.isNotEmpty() && !cleanName.contains("..")) {
                            val outFile = File(destDir, cleanName)
                            val outPath = outFile.canonicalPath
                            if (outPath.startsWith(canonicalRoot)) {
                                when {
                                    entry.isDirectory -> outFile.mkdirs()
                                    entry.isSymbolicLink -> {
                                        outFile.parentFile?.mkdirs()
                                        try { Os.remove(outFile.absolutePath) } catch (_: Exception) {}
                                        try { Os.symlink(entry.linkName, outFile.absolutePath) } catch (_: Exception) {}
                                    }
                                    entry.isLink -> {
                                        outFile.parentFile?.mkdirs()
                                        val linkTarget = File(destDir, entry.linkName.removePrefix("./").trimStart('/'))
                                        try { Os.remove(outFile.absolutePath) } catch (_: Exception) {}
                                        try {
                                            Os.link(linkTarget.absolutePath, outFile.absolutePath)
                                        } catch (_: Exception) {
                                            try {
                                                if (linkTarget.exists()) linkTarget.copyTo(outFile, overwrite = true)
                                            } catch (_: Exception) {}
                                        }
                                    }
                                    entry.isFile -> {
                                        outFile.parentFile?.mkdirs()
                                        try { Os.remove(outFile.absolutePath) } catch (_: Exception) {}
                                        FileOutputStream(outFile).use { out ->
                                            tis.copyTo(out, 64 * 1024)
                                        }
                                        try {
                                            val mode = entry.mode and 0b111111111
                                            if (mode != 0) Os.chmod(outFile.absolutePath, mode)
                                        } catch (_: Exception) {
                                            if ((entry.mode and 0b001001001) != 0) {
                                                outFile.setExecutable(true, false)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        count++
                        if (count % 500 == 0) onProgress(count)
                        entry = tis.nextEntry
                    }
                }
            }
        }
    }

    private fun writeResolvConf(dest: File) {
        dest.parentFile?.mkdirs()
        try {
            Os.remove(dest.absolutePath)
        } catch (_: Exception) {
            if (dest.exists()) dest.delete()
        }
        dest.writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n")
    }

    private fun verifyArchLogin() {
        val cmd = listOf(
            prootBin.absolutePath,
            "-0",
            "-r", archRootfsDir.absolutePath,
            "-b", "/dev",
            "-b", "/proc",
            "-b", "/sys",
            "-w", "/root",
            "/usr/bin/env", "-i",
            "HOME=/root",
            "PATH=/usr/local/sbin:/usr/local/bin:/usr/bin",
            "TERM=dumb",
            "/usr/bin/bash", "-c", "exit 0"
        )
        val pb = ProcessBuilder(cmd).redirectErrorStream(true)
        pb.environment().putAll(prootEnv())
        val proc = pb.start()
        val lastLine = StringBuilder()
        BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
            var line = reader.readLine()
            while (line != null) {
                lastLine.clear()
                lastLine.append(line)
                line = reader.readLine()
            }
        }
        val code = proc.waitFor()
        if (code != 0) {
            val detail = lastLine.toString().take(120)
            throw IllegalStateException(
                if (detail.isNotBlank()) "Arch verify failed ($code): $detail"
                else "Arch verify failed (exit $code)"
            )
        }
    }

    fun buildCoreCommand(
        coreScriptFile: File,
        metricDir: File,
        args: List<String>
    ): Pair<List<String>, Map<String, String>> {
        val env = prootEnv()
        val wifiIp = env["VESSEL_WIFI_IP"].orEmpty()
        val externalBackup = storageConfig.backupDir()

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

            val cmd = mutableListOf(
                prootBin.absolutePath,
                "-0",
                "-r", archRootfsDir.absolutePath,
                "-b", "/dev",
                "-b", "/proc",
                "-b", "/sys",
                "-b", "${coreScriptFile.parentFile?.absolutePath}:/root/core",
                "-b", "${metricDir.absolutePath}:/tmp/metrics"
            )
            if (externalBackup != null) {
                cmd.add("-b")
                cmd.add("${externalBackup.absolutePath}:/root/data")
            }
            cmd.addAll(
                listOf(
                    "-w", "/root",
                    "/usr/bin/env", "-i",
                    "HOME=/root",
                    "PATH=/usr/local/sbin:/usr/local/bin:/usr/bin",
                    "TERM=dumb",
                    "VESSEL_WIFI_IP=$wifiIp",
                    "VESSEL_NET_TYPE=${env["VESSEL_NET_TYPE"].orEmpty()}",
                    "VESSEL_DATA_DIR=/root/data",
                    "/usr/bin/bash",
                    "/root/core/${coreScriptFile.name}"
                )
            )
            cmd.addAll(mappedArgs)
            return cmd to env
        }

        val bashBin = when {
            File(nativeLibDir, "libbash.so").exists() -> File(nativeLibDir, "libbash.so").absolutePath
            else -> "/system/bin/sh"
        }

        val cmd = mutableListOf(bashBin, coreScriptFile.absolutePath).apply {
            addAll(args)
        }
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
        private const val ARCH_ROOTFS_URL =
            "http://os.archlinuxarm.org/os/ArchLinuxARM-aarch64-latest.tar.gz"
    }
}
