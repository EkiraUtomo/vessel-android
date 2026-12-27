package com.vessel.app.engine

import android.content.Context
import android.os.Build
import android.system.Os
import android.util.Log
import com.vessel.app.data.NetworkInfoProvider
import com.vessel.app.data.StorageConfig
import com.vessel.app.data.StorageMode
import com.vessel.app.model.BootstrapState
import com.vessel.app.model.BootstrapStepId
import com.vessel.app.model.CoreInstallResult
import com.vessel.app.model.StepStatus
import com.vessel.app.model.VesselDiagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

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

    val rootfsRootDir: File
        get() = File(archRootfsDir, "root")

    val rootfsCoreFile: File
        get() = File(rootfsRootDir, "core.sh")

    val rootfsWrappedCoreFile: File
        get() = File(rootfsRootDir, "core_wrapped.sh")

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

    private fun hasGuestDynamicLinker(): Boolean {
        val libLd = File(archRootfsDir, "lib/ld-linux-aarch64.so.1")
        val usrLibLd = File(archRootfsDir, "usr/lib/ld-linux-aarch64.so.1")
        return libLd.exists() || usrLibLd.exists()
    }

    fun isProotReady(): Boolean {
        return prootBin.exists() && prootLoader.exists()
    }

    fun isArchEnvironmentAvailable(): Boolean {
        val archBash = File(archRootfsDir, "usr/bin/bash")
        return prootBin.exists() && archBash.exists() && hasGuestDynamicLinker()
    }

    @Synchronized
    fun installCore(overrideBytes: ByteArray? = null): Result<CoreInstallResult> {
        return try {
            if (!isArchEnvironmentAvailable()) {
                val msg = "Arch rootfs is not ready"
                Log.e(TAG, "installCore failed: $msg")
                return Result.failure(IllegalStateException(msg))
            }

            val bytes = overrideBytes ?: try {
                context.assets.open(CORE_ASSET_PATH).use { it.readBytes() }
            } catch (_: FileNotFoundException) {
                val msg = "assets/core/core.sh not found"
                Log.e(TAG, "installCore failed: $msg")
                return Result.failure(IllegalStateException(msg))
            }

            if (bytes.isEmpty()) {
                val msg = "Core script bytes are empty"
                Log.e(TAG, "installCore failed: $msg")
                return Result.failure(IllegalStateException(msg))
            }

            val rootDir = rootfsRootDir
            if (!rootDir.exists() && !rootDir.mkdirs()) {
                val msg = "Failed to create ${rootDir.absolutePath}"
                Log.e(TAG, "installCore failed: $msg")
                return Result.failure(IOException(msg))
            }

            // Always overwrite <rootfs>/root/core.sh unconditionally
            val coreFile = rootfsCoreFile
            coreFile.writeBytes(bytes)

            // Always rewrite <rootfs>/root/core_wrapped.sh unconditionally
            val wrappedFile = rootfsWrappedCoreFile
            wrappedFile.writeText(buildWrapperScript())

            // chmod 700 both files
            chmod700(coreFile)
            chmod700(wrappedFile)

            val sha256 = sha256Hex(bytes)
            val lineCount = countLines(bytes)

            Log.i(
                TAG,
                "installCore ok hash=${sha256.take(12)} lines=$lineCount core=${coreFile.absolutePath}"
            )

            Result.success(
                CoreInstallResult(
                    sha256 = sha256,
                    lineCount = lineCount,
                    corePath = coreFile.absolutePath,
                    wrappedPath = wrappedFile.absolutePath
                )
            )
        } catch (e: Exception) {
            Log.e(TAG, "installCore exception: ${e.message}", e)
            Result.failure(e)
        }
    }

    fun collectDiagnostics(
        lastExitCode: Int?,
        lastError: String?
    ): VesselDiagnostics {
        val (versionName, versionCode) = readAppVersion()

        val assetBytes = try {
            context.assets.open(CORE_ASSET_PATH).use { it.readBytes() }
        } catch (_: Exception) {
            null
        }
        val assetHash = assetBytes?.let { sha256Hex(it).take(12) }
        val assetLines = assetBytes?.let { countLines(it) }

        val installedBytes = try {
            val f = rootfsCoreFile
            if (f.exists() && f.isFile) f.readBytes() else null
        } catch (_: Exception) {
            null
        }
        val installedHash = installedBytes?.let { sha256Hex(it).take(12) }
        val installedLines = installedBytes?.let { countLines(it) }

        val hashesMatch = assetHash != null && installedHash != null && assetHash == installedHash

        return VesselDiagnostics(
            versionName = versionName,
            versionCode = versionCode,
            assetHashPrefix = assetHash,
            assetLineCount = assetLines,
            installedHashPrefix = installedHash,
            installedLineCount = installedLines,
            hashesMatch = hashesMatch,
            bootstrapReady = isReady,
            prootReady = isProotReady(),
            archRootfsReady = isArchEnvironmentAvailable(),
            lastExitCode = lastExitCode,
            lastError = lastError
        )
    }

    private fun readAppVersion(): Pair<String, Long> {
        return try {
            val pkgInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            val name = pkgInfo.versionName ?: "unknown"
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.versionCode.toLong()
            }
            name to code
        } catch (_: Exception) {
            "unknown" to -1L
        }
    }

    private fun buildWrapperScript(): String {
        return buildString {
            append("#!/usr/bin/bash\n")
            append("set -u\n")
            append("export HOME=/root\n")
            append("export PATH=/usr/local/sbin:/usr/local/bin:/usr/bin:/bin\n")
            append("export TERM=dumb\n")
            append("exec /usr/bin/bash /root/core.sh \"\$@\"\n")
        }
    }

    private fun chmod700(file: File) {
        try {
            Os.chmod(file.absolutePath, 0b111000000)
        } catch (e: Exception) {
            Log.w(TAG, "Os.chmod 700 failed for ${file.absolutePath}: ${e.message}")
            file.setReadable(false, false)
            file.setWritable(false, false)
            file.setExecutable(false, false)
            file.setReadable(true, true)
            file.setWritable(true, true)
            file.setExecutable(true, true)
        }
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
            if (!isProotReady()) {
                throw IllegalStateException("Native proot runtime missing in app libraries")
            }
            updateStep(BootstrapStepId.VERIFY_PROOT, StepStatus.DONE, "proot runtime ready")

            val tarball = storageConfig.archiveFile()
            tarball.parentFile?.mkdirs()
            val archBash = File(archRootfsDir, "usr/bin/bash")
            val keepArchive = storageConfig.current.mode == StorageMode.EXTERNAL_FOLDER

            if (!archBash.exists() || !hasGuestDynamicLinker()) {
                // Step 2: Download Arch Linux ARM rootfs with HTTP Range resume
                if (tarball.exists() && tarball.length() > 100L * 1024L * 1024L) {
                    val mb = tarball.length() / (1024L * 1024L)
                    updateStep(BootstrapStepId.DOWNLOAD_ROOTFS, StepStatus.DONE, "Reused cached archive ($mb MB)")
                } else {
                    updateStep(BootstrapStepId.DOWNLOAD_ROOTFS, StepStatus.RUNNING, "Connecting…")
                    downloadResumableWithRetry(ARCH_ROOTFS_URL, tarball) { downloadedMb, totalMb, resuming ->
                        val verb = if (resuming) "Resuming" else "Downloading"
                        val detail = if (totalMb > 0) {
                            "$verb: $downloadedMb / $totalMb MB"
                        } else {
                            "$verb: $downloadedMb MB"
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
            Log.e(TAG, "Bootstrap failed: $msg", e)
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
        env["HOME"] = "/root"
        env["TMPDIR"] = context.cacheDir.absolutePath
        env["PROOT_TMP_DIR"] = prootTmpDir.absolutePath
        env["PROOT_NO_SECCOMP"] = "1"
        env["PATH"] = "/usr/local/sbin:/usr/local/bin:/usr/bin:/bin"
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

    private suspend fun downloadResumableWithRetry(
        urlString: String,
        dest: File,
        onProgress: (downloadedMb: Long, totalMb: Long, resuming: Boolean) -> Unit
    ) {
        val partFile = File(dest.parentFile, "${dest.name}.part")
        var attempt = 0
        val maxAttempts = 8
        var lastError: Exception? = null

        while (attempt < maxAttempts) {
            attempt++
            try {
                downloadOnceResumable(urlString, partFile, onProgress)
                if (dest.exists()) dest.delete()
                if (!partFile.renameTo(dest)) {
                    partFile.copyTo(dest, overwrite = true)
                    partFile.delete()
                }
                return
            } catch (e: IOException) {
                lastError = e
                val mb = partFile.length() / (1024L * 1024L)
                updateStep(
                    BootstrapStepId.DOWNLOAD_ROOTFS,
                    StepStatus.RUNNING,
                    "Network changed — retrying from $mb MB ($attempt/$maxAttempts)…"
                )
                delay(2500L)
            }
        }
        throw lastError ?: IOException("Download failed after $maxAttempts attempts")
    }

    private fun downloadOnceResumable(
        urlString: String,
        partFile: File,
        onProgress: (downloadedMb: Long, totalMb: Long, resuming: Boolean) -> Unit
    ) {
        val existingBytes = if (partFile.exists()) partFile.length() else 0L
        var currentUrl = urlString
        var redirects = 0
        var conn: HttpURLConnection

        while (true) {
            conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 45_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "Mozilla/5.0 (compatible; Vessel/1.0)")
                if (existingBytes > 0L) {
                    setRequestProperty("Range", "bytes=$existingBytes-")
                }
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308) && redirects < 5) {
                val next = conn.getHeaderField("Location")
                conn.disconnect()
                if (next.isNullOrBlank()) throw IOException("Empty redirect location")
                currentUrl = URL(URL(currentUrl), next).toString()
                redirects++
                continue
            }
            if (code == 416) {
                conn.disconnect()
                return
            }
            if (code !in listOf(200, 206)) {
                conn.disconnect()
                throw IOException("Download failed (HTTP $code)")
            }
            break
        }

        val isPartial = conn.responseCode == 206
        val startOffset = if (isPartial) existingBytes else 0L
        val remainingBytes = conn.contentLengthLong
        val totalBytes = if (remainingBytes > 0L) startOffset + remainingBytes else -1L
        val totalMb = if (totalBytes > 0L) totalBytes / (1024L * 1024L) else -1L

        try {
            var downloaded = startOffset
            var lastReportedMb = -1L
            val buffer = ByteArray(64 * 1024)

            conn.inputStream.use { input ->
                FileOutputStream(partFile, isPartial).use { output ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        val mb = downloaded / (1024L * 1024L)
                        if (mb != lastReportedMb) {
                            lastReportedMb = mb
                            onProgress(mb, totalMb, isPartial)
                        }
                    }
                }
            }

            if (totalBytes > 0L && downloaded < totalBytes) {
                throw IOException("Connection closed early ($downloaded / $totalBytes bytes)")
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
        val rootPath = destDir.toPath().toAbsolutePath().normalize()
        val pendingSymlinks = mutableListOf<Pair<String, File>>()
        val pendingHardlinks = mutableListOf<Pair<File, File>>()
        var count = 0

        BufferedInputStream(tarball.inputStream(), 64 * 1024).use { bis ->
            GzipCompressorInputStream(bis).use { gzis ->
                TarArchiveInputStream(gzis).use { tis ->
                    var entry = tis.nextEntry
                    while (entry != null) {
                        val cleanName = entry.name.removePrefix("./").trimStart('/')
                        if (cleanName.isNotEmpty() && !cleanName.split('/').any { it == ".." }) {
                            val outPath = rootPath.resolve(cleanName).normalize()
                            if (outPath.startsWith(rootPath)) {
                                val outFile = outPath.toFile()
                                when {
                                    entry.isDirectory -> outFile.mkdirs()
                                    entry.isSymbolicLink -> pendingSymlinks.add(entry.linkName to outFile)
                                    entry.isLink -> {
                                        val targetClean = entry.linkName.removePrefix("./").trimStart('/')
                                        val targetPath = rootPath.resolve(targetClean).normalize()
                                        if (targetPath.startsWith(rootPath)) {
                                            pendingHardlinks.add(targetPath.toFile() to outFile)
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

        for ((target, linkFile) in pendingHardlinks) {
            try {
                linkFile.parentFile?.mkdirs()
                try { Os.remove(linkFile.absolutePath) } catch (_: Exception) {}
                Os.link(target.absolutePath, linkFile.absolutePath)
            } catch (_: Exception) {
                try {
                    if (target.exists()) target.copyTo(linkFile, overwrite = true)
                } catch (_: Exception) {}
            }
        }

        for ((target, linkFile) in pendingSymlinks) {
            try {
                linkFile.parentFile?.mkdirs()
                try { Os.remove(linkFile.absolutePath) } catch (_: Exception) {}
                Os.symlink(target, linkFile.absolutePath)
            } catch (_: Exception) {}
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

    private fun appendMergedUsrBinds(cmd: MutableList<String>) {
        val usrLib = File(archRootfsDir, "usr/lib")
        val usrBin = File(archRootfsDir, "usr/bin")
        val libLd = File(archRootfsDir, "lib/ld-linux-aarch64.so.1")
        val usrLibLd = File(archRootfsDir, "usr/lib/ld-linux-aarch64.so.1")
        if (!libLd.exists() && usrLibLd.exists()) {
            cmd.add("-b"); cmd.add("${usrLib.absolutePath}:/lib")
            cmd.add("-b"); cmd.add("${usrLib.absolutePath}:/lib64")
        }
        val binSh = File(archRootfsDir, "bin/sh")
        val usrBinSh = File(archRootfsDir, "usr/bin/sh")
        if (!binSh.exists() && usrBinSh.exists()) {
            cmd.add("-b"); cmd.add("${usrBin.absolutePath}:/bin")
        }
    }

    private fun verifyArchLogin() {
        val cmd = mutableListOf(
            prootBin.absolutePath,
            "--link2symlink",
            "-0",
            "-r", archRootfsDir.absolutePath,
            "-b", "/dev",
            "-b", "/proc",
            "-b", "/sys"
        )
        appendMergedUsrBinds(cmd)
        cmd.addAll(
            listOf(
                "-w", "/root",
                "/usr/bin/bash", "-c", "exit 0"
            )
        )
        val pb = ProcessBuilder(cmd).redirectErrorStream(true)
        val env = prootEnv()
        env.remove("LD_PRELOAD")
        env.remove("LD_LIBRARY_PATH")
        pb.environment().putAll(env)
        val proc = pb.start()
        val lines = mutableListOf<String>()
        BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
            var line = reader.readLine()
            while (line != null) {
                val trimmed = line.trim()
                if (trimmed.isNotEmpty() && !trimmed.contains("--help")) {
                    lines.add(trimmed)
                }
                line = reader.readLine()
            }
        }
        val code = proc.waitFor()
        if (code != 0) {
            val diag = "bash=${File(archRootfsDir, "usr/bin/bash").exists()} " +
                "ld=${File(archRootfsDir, "lib/ld-linux-aarch64.so.1").exists()} " +
                "usr_ld=${File(archRootfsDir, "usr/lib/ld-linux-aarch64.so.1").exists()}"
            val detail = (lines.take(2) + diag).joinToString(" | ").take(260)
            throw IllegalStateException("Arch verify failed ($code): $detail")
        }
    }

    fun buildCoreCommand(
        coreScriptFile: File,
        metricDir: File,
        args: List<String>
    ): Pair<List<String>, Map<String, String>> {
        val env = prootEnv()
        val wifiIp = env["VESSEL_WIFI_IP"].orEmpty()
        val netType = env["VESSEL_NET_TYPE"].orEmpty()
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

            val useInstalledWrapped = rootfsWrappedCoreFile.exists() && rootfsCoreFile.exists()
            val targetScriptPath = if (useInstalledWrapped) {
                "/root/core_wrapped.sh"
            } else {
                "/root/core/${coreScriptFile.name}"
            }

            val cmd = mutableListOf(
                prootBin.absolutePath,
                "--link2symlink",
                "-0",
                "-r", archRootfsDir.absolutePath,
                "-b", "/dev",
                "-b", "/proc",
                "-b", "/sys",
                "-b", "${metricDir.absolutePath}:/tmp/metrics"
            )
            if (!useInstalledWrapped) {
                cmd.add("-b")
                cmd.add("${coreScriptFile.parentFile?.absolutePath}:/root/core")
            }
            appendMergedUsrBinds(cmd)
            if (externalBackup != null) {
                cmd.add("-b")
                cmd.add("${externalBackup.absolutePath}:/root/data")
            }
            cmd.addAll(
                listOf(
                    "-w", "/root",
                    "/usr/bin/bash",
                    "-c",
                    "export HOME=/root PATH=/usr/local/sbin:/usr/local/bin:/usr/bin:/bin TERM=dumb VESSEL_WIFI_IP=\"$wifiIp\" VESSEL_NET_TYPE=\"$netType\" VESSEL_DATA_DIR=/root/data; exec /usr/bin/bash \"$targetScriptPath\" \"\$@\"",
                    "vessel-core"
                )
            )
            cmd.addAll(mappedArgs)
            env.remove("LD_PRELOAD")
            env.remove("LD_LIBRARY_PATH")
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
        const val TAG = "Vessel"
        const val CORE_ASSET_PATH = "core/core.sh"
        private const val ARCH_ROOTFS_URL =
            "http://os.archlinuxarm.org/os/ArchLinuxARM-aarch64-latest.tar.gz"

        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            val sb = StringBuilder(digest.size * 2)
            for (b in digest) {
                sb.append(String.format("%02x", b))
            }
            return sb.toString()
        }

        fun countLines(bytes: ByteArray): Int {
            if (bytes.isEmpty()) return 0
            var count = 0
            for (b in bytes) {
                if (b == '\n'.code.toByte()) count++
            }
            return if (bytes.last() == '\n'.code.toByte()) count else count + 1
        }
    }
}
