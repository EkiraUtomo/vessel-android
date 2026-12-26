package com.vessel.app.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.vessel.app.model.CoreFileInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class CoreManager(private val context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

    val coreDir: File
        get() = File(context.filesDir, "core")

    val coreScriptFile: File
        get() = File(coreDir, "core.sh")

    private val _info = MutableStateFlow(loadInfo())
    val info: StateFlow<CoreFileInfo> = _info.asStateFlow()

    init {
        ensureAssetFallback()
        refresh()
    }

    @Synchronized
    fun refresh() {
        _info.value = loadInfo()
    }

    @Synchronized
    fun ensureAssetFallback() {
        if (!coreDir.exists()) coreDir.mkdirs()
        if (coreScriptFile.exists() && coreScriptFile.length() > 0L) return

        try {
            val rawBytes = context.assets.open("core/core.sh").use { it.readBytes() }
            val normalized = normalizeLineEndings(rawBytes)
            coreScriptFile.writeBytes(normalized)
            coreScriptFile.setExecutable(true)
            saveMetadata("core.sh", coreScriptFile.length(), "assets")
            _info.value = loadInfo()
        } catch (_: Exception) {
            // No bundled asset; user can upload core.sh directly from UI
        }
    }

    @Synchronized
    fun importFromUri(uri: Uri): Result<CoreFileInfo> {
        return try {
            if (!coreDir.exists()) coreDir.mkdirs()
            val displayName = resolveDisplayName(uri) ?: "core.sh"
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return Result.failure(IllegalStateException("Unable to read selected file"))

            if (bytes.isEmpty()) {
                return Result.failure(IllegalStateException("Selected file is empty"))
            }

            val normalized = normalizeLineEndings(bytes)
            coreScriptFile.writeBytes(normalized)
            coreScriptFile.setExecutable(true)

            saveMetadata(displayName, coreScriptFile.length(), "upload")
            val updated = loadInfo()
            _info.value = updated
            Result.success(updated)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun normalizeLineEndings(input: ByteArray): ByteArray {
        val text = input.toString(Charsets.UTF_8)
        return text.replace("\r\n", "\n").replace("\r", "\n").toByteArray(Charsets.UTF_8)
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) cursor.getString(idx) else null
                    } else {
                        null
                    }
                }
        } catch (_: Exception) {
            null
        }
    }

    private fun saveMetadata(fileName: String, sizeBytes: Long, source: String) {
        prefs.edit()
            .putString(KEY_NAME, fileName)
            .putLong(KEY_SIZE, sizeBytes)
            .putString(KEY_UPDATED, dateFormat.format(Date()))
            .putString(KEY_SOURCE, source)
            .apply()
    }

    private fun loadInfo(): CoreFileInfo {
        val exists = coreScriptFile.exists() && coreScriptFile.length() > 0L
        if (!exists) return CoreFileInfo(installed = false)
        return CoreFileInfo(
            installed = true,
            fileName = prefs.getString(KEY_NAME, "core.sh") ?: "core.sh",
            sizeBytes = coreScriptFile.length(),
            updatedAt = prefs.getString(KEY_UPDATED, "") ?: "",
            source = prefs.getString(KEY_SOURCE, "upload") ?: "upload"
        )
    }

    companion object {
        private const val PREFS_NAME = "vessel_core_prefs"
        private const val KEY_NAME = "core_name"
        private const val KEY_SIZE = "core_size"
        private const val KEY_UPDATED = "core_updated"
        private const val KEY_SOURCE = "core_source"
    }
}
