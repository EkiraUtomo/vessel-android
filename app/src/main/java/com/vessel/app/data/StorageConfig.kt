package com.vessel.app.data

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

enum class StorageMode {
    APP_INTERNAL,
    EXTERNAL_FOLDER
}

data class StorageSettings(
    val mode: StorageMode = StorageMode.APP_INTERNAL,
    val externalPath: String = ""
) {
    val label: String
        get() = when (mode) {
            StorageMode.APP_INTERNAL -> "App storage"
            StorageMode.EXTERNAL_FOLDER -> if (externalPath.isNotBlank()) externalPath else "External folder"
        }
}

class StorageConfig(private val context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<StorageSettings> = _settings.asStateFlow()

    val current: StorageSettings
        get() = _settings.value

    fun setAppInternal() {
        prefs.edit()
            .putString(KEY_MODE, StorageMode.APP_INTERNAL.name)
            .apply()
        _settings.value = load()
    }

    fun setExternalFromTreeUri(treeUri: Uri): Result<StorageSettings> {
        val resolved = resolveTreeUriToPath(treeUri)
            ?: return Result.failure(IllegalArgumentException("Unsupported folder location"))
        val dir = File(resolved)
        if (!dir.exists() && !dir.mkdirs()) {
            return Result.failure(IllegalStateException("Cannot create folder (check All files access)"))
        }
        prefs.edit()
            .putString(KEY_MODE, StorageMode.EXTERNAL_FOLDER.name)
            .putString(KEY_EXT_PATH, resolved)
            .apply()
        val updated = load()
        _settings.value = updated
        return Result.success(updated)
    }

    fun archiveFile(): File {
        val s = _settings.value
        return if (s.mode == StorageMode.EXTERNAL_FOLDER && s.externalPath.isNotBlank()) {
            File(s.externalPath, "archlinux-aarch64.tar.gz")
        } else {
            File(context.cacheDir, "archlinux-aarch64.tar.gz")
        }
    }

    fun backupDir(): File? {
        val s = _settings.value
        return if (s.mode == StorageMode.EXTERNAL_FOLDER && s.externalPath.isNotBlank()) {
            File(s.externalPath).apply { mkdirs() }
        } else {
            null
        }
    }

    fun rootfsDir(): File {
        // Rootfs lives in app-private ext4 storage so Linux symlinks and chmod +x always work
        return File(context.filesDir, "rootfs/archlinux")
    }

    private fun load(): StorageSettings {
        val modeName = prefs.getString(KEY_MODE, StorageMode.APP_INTERNAL.name)
        val mode = runCatching { StorageMode.valueOf(modeName ?: "") }.getOrDefault(StorageMode.APP_INTERNAL)
        val extPath = prefs.getString(KEY_EXT_PATH, "").orEmpty()
        return StorageSettings(mode = mode, externalPath = extPath)
    }

    private fun resolveTreeUriToPath(treeUri: Uri): String? {
        return try {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val split = docId.split(":")
            val type = split.getOrNull(0) ?: return null
            val rel = split.getOrNull(1).orEmpty().trimStart('/')
            if (type.equals("primary", ignoreCase = true)) {
                val base = Environment.getExternalStorageDirectory().absolutePath
                if (rel.isEmpty()) base else "$base/$rel"
            } else {
                val base = "/storage/$type"
                if (rel.isEmpty()) base else "$base/$rel"
            }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private const val PREFS_NAME = "vessel_storage_prefs"
        private const val KEY_MODE = "storage_mode"
        private const val KEY_EXT_PATH = "external_path"
    }
}
